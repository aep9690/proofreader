//! Measures the dough in one sweep: separates it from the counter, the bowl and the kitchen,
//! then adds up its height above the counter.
//!
//! 1. Fit a near-level plane to the counter (RANSAC) and drop everything close to it or below.
//! 2. Keep points that fall inside the dough's outline in most photos that show them. A few bad
//!    outlines don't matter.
//! 3. Keep only the connected cluster of points at the dough.
//! 4. Take the median height in each 5 mm square and add up the squares.
//!
//! The gap under the dough's rounded sides, and the thickness of a bowl's base, count as dough.

use std::ops::RangeInclusive;

use crate::geometry::{Projector, depth_to_world_points, solve3};
use crate::grid::Grid;
use crate::outline::{DoughMask, dough_mask};
use crate::{Camera, CoreError};

/// Depth pixels less certain or further away than this are ignored.
const MIN_CONFIDENCE: u8 = 40;
const MAX_DEPTH_M: f32 = 1.0;
/// Points further from the dough than this, horizontally, are ignored. Wide enough to see the
/// counter around a bowl; wider, a larger surface at another height could be taken for it.
const SURROUNDINGS_M: f32 = 0.3;
/// The dough must lie within this distance of the starting point.
const REACH_M: f32 = 0.28;

/// Points this close to the counter are counter.
const COUNTER_MARGIN_M: f32 = 0.01;
/// If the dough's lowest points (5th percentile) are higher than this, the plane isn't what it
/// stands on.
const MAX_GAP_M: f32 = 0.05;
/// The counter's normal must be this close to vertical (cosine of 16 degrees).
const MIN_LEVEL: f32 = 0.96;
const RANSAC_ROUNDS: usize = 300;
const RANSAC_POINTS: usize = 20_000;

/// A point is dough if at least this share of the photos showing it agree...
const VOTE_SHARE: f32 = 0.6;
/// ...and at least this many photos show it.
const MIN_PHOTOS: u16 = 3;

/// Cluster cells, and points needed to fill one.
const VOXEL_M: f32 = 0.006;
const VOXEL_POINTS: u32 = 3;
/// Height-map squares, and points needed to trust one.
const CELL_M: f32 = 0.005;
const CELL_POINTS: usize = 4;
/// Fewer dough points than this can't be measured.
const MIN_DOUGH_POINTS: usize = 200;

/// Collects the depth images and photos of one sweep. Add them in the order they were taken.
#[derive(Debug, Clone)]
pub struct DoughScan {
    spot: [f32; 3],
    points: Vec<[f32; 3]>,
    /// How many points there were after each depth image.
    ends: Vec<usize>,
    photos: Vec<(Camera, DoughMask)>,
}

/// The dough found by [`DoughScan::measure`].
#[derive(Debug, Clone, PartialEq)]
pub struct DoughVolume {
    /// Volume between the dough's surface and the counter, m³.
    pub volume_m3: f64,
    /// The volume from only the first and only the second half of the sweep; 0 if a half
    /// doesn't show enough. A large difference means a poor scan.
    pub half_volumes_m3: [f64; 2],
    /// Counter area under the dough, m².
    pub footprint_m2: f64,
    /// Height of the dough above the counter, m (98th percentile).
    pub height_m: f64,
    /// Share of the footprint without depth, filled in from its surroundings (0 to 1).
    pub filled: f64,
    /// The points on the dough's surface: x, z as in the world frame, y above the counter, m.
    pub points: Vec<[f32; 3]>,
}

impl DoughScan {
    /// Starts a scan of the dough at `spot`, a world point on (or just inside) the dough.
    #[must_use]
    pub fn new(spot: [f32; 3]) -> Self {
        Self {
            spot,
            points: Vec::new(),
            ends: Vec::new(),
            photos: Vec::new(),
        }
    }

    /// Adds a depth image; see [`depth_to_world_points`]. `camera` has the texture intrinsics.
    ///
    /// # Errors
    /// [`CoreError::InvalidImageShape`], [`CoreError::InvalidIntrinsics`] or
    /// [`CoreError::InvalidPose`] for bad input.
    pub fn add_depth(
        &mut self,
        depth_mm: &[u16],
        confidence: &[u8],
        width: usize,
        camera: &Camera,
    ) -> Result<(), CoreError> {
        let bad_shape = CoreError::InvalidImageShape {
            len: depth_mm.len(),
            width,
        };
        let height = depth_mm.len().checked_div(width).unwrap_or(0);
        let (Ok(w), Ok(h)) = (u32::try_from(width), u32::try_from(height)) else {
            return Err(bad_shape);
        };
        if w == 0 || h == 0 {
            return Err(bad_shape);
        }
        let points = depth_to_world_points(
            depth_mm,
            confidence,
            width,
            &camera.intrinsics.scaled(camera.size, (w, h))?,
            &camera.pose,
            MIN_CONFIDENCE,
            MAX_DEPTH_M,
        )?;
        let near = points
            .into_iter()
            .filter(|p| self.distance(p) < SURROUNDINGS_M);
        let near: Vec<[f32; 3]> = near.collect();
        self.points.extend(near);
        self.ends.push(self.points.len());
        Ok(())
    }

    /// Adds a photo (packed 8-bit sRGB) taken by `camera`. Returns whether it was used: the
    /// dough's outline must be found in it.
    ///
    /// # Errors
    /// As [`Self::add_depth`].
    pub fn add_photo(
        &mut self,
        rgb: &[u8],
        width: usize,
        camera: &Camera,
    ) -> Result<bool, CoreError> {
        let Some(spot) = camera.projector()?.project(self.spot) else {
            return Ok(false);
        };
        let Some(mask) = dough_mask(rgb, width, spot)? else {
            return Ok(false);
        };
        self.photos.push((*camera, mask));
        Ok(true)
    }

    /// Finds the dough and measures it.
    ///
    /// # Errors
    /// [`CoreError::NoCounter`] or [`CoreError::NoDough`] if either can't be found.
    pub fn measure(&self) -> Result<DoughVolume, CoreError> {
        let counter = Plane::fit(&self.points, self.spot).ok_or(CoreError::NoCounter)?;
        let voters: Vec<(Projector, &DoughMask)> = self
            .photos
            .iter()
            .map(|(camera, mask)| Ok((camera.projector()?, mask)))
            .collect::<Result<_, CoreError>>()?;
        // (which half of the sweep, x and z in the world, height above the counter)
        let middle = self
            .ends
            .get((self.ends.len() / 2).saturating_sub(1))
            .copied()
            .unwrap_or(0);
        let candidates: Vec<(bool, [f32; 3])> = self
            .points
            .iter()
            .enumerate()
            .filter(|(_, p)| counter.height(p) > COUNTER_MARGIN_M && self.distance(p) < REACH_M)
            .filter(|(_, p)| is_dough(p, &voters))
            .map(|(i, p)| (i >= middle, [p[0], counter.height(p), p[2]]))
            .collect();
        let spot = [self.spot[0], counter.height(&self.spot), self.spot[2]];
        let dough = cluster_at(&candidates, spot);
        if dough.len() < MIN_DOUGH_POINTS {
            return Err(CoreError::NoDough);
        }

        let points: Vec<[f32; 3]> = dough.iter().map(|&(_, p)| p).collect();
        let mut heights: Vec<f32> = points.iter().map(|p| p[1]).collect();
        let low = heights.len() / 20;
        if *heights.select_nth_unstable_by(low, f32::total_cmp).1 > MAX_GAP_M {
            return Err(CoreError::NoCounter);
        }
        let map = HeightMap::new(&points, spot).ok_or(CoreError::NoDough)?;
        let half = |second: bool| {
            let part = dough.iter().filter(|(s, _)| *s == second);
            let part: Vec<[f32; 3]> = part.map(|&(_, p)| p).collect();
            HeightMap::new(&part, spot).map_or(0.0, |m| m.volume())
        };
        let top = heights.len() * 98 / 100;
        Ok(DoughVolume {
            volume_m3: map.volume(),
            half_volumes_m3: [half(false), half(true)],
            footprint_m2: map.area(),
            height_m: f64::from(*heights.select_nth_unstable_by(top, f32::total_cmp).1),
            filled: map.filled,
            points,
        })
    }

    /// Horizontal distance from the starting point.
    fn distance(&self, p: &[f32; 3]) -> f32 {
        (p[0] - self.spot[0]).hypot(p[2] - self.spot[2])
    }
}

/// Whether enough photos have `p` inside the dough's outline.
fn is_dough(p: &[f32; 3], voters: &[(Projector, &DoughMask)]) -> bool {
    let (mut seen, mut inside) = (0_u16, 0_u16);
    for (projector, mask) in voters {
        if let Some((u, v)) = projector.project(*p) {
            seen = seen.saturating_add(1);
            inside = inside.saturating_add(u16::from(mask.contains(u, v)));
        }
    }
    seen >= MIN_PHOTOS && f32::from(inside) >= VOTE_SHARE * f32::from(seen)
}

/// A near-level plane: height y = a x + b z + c.
#[derive(Debug, Clone, Copy)]
struct Plane {
    a: f32,
    b: f32,
    c: f32,
    /// Cosine of the tilt, which turns vertical into perpendicular distance.
    level: f32,
}

impl Plane {
    fn new(a: f32, b: f32, c: f32) -> Option<Self> {
        let level = 1.0 / (1.0 + a * a + b * b).sqrt();
        (level >= MIN_LEVEL && c.is_finite()).then_some(Self { a, b, c, level })
    }

    /// Distance above the plane.
    fn height(&self, p: &[f32; 3]) -> f32 {
        (p[1] - self.a * p[0] - self.b * p[2] - self.c) * self.level
    }

    /// The near-level plane with the most points on it, not above `spot`.
    fn fit(points: &[[f32; 3]], spot: [f32; 3]) -> Option<Self> {
        let step = points.len().div_ceil(RANSAC_POINTS).max(1);
        let sample: Vec<[f32; 3]> = points.iter().step_by(step).copied().collect();
        let on = |plane: &Self, margin: f32| {
            let count = sample.iter().filter(|p| plane.height(p).abs() < margin);
            count.count()
        };
        let mut random = Random(0x9E37_79B9_7F4A_7C15);
        let mut best: Option<(usize, Self)> = None;
        for _ in 0..RANSAC_ROUNDS {
            let three = [
                random.pick(&sample)?,
                random.pick(&sample)?,
                random.pick(&sample)?,
            ];
            let Some(plane) = Self::least_squares(three.into_iter()) else {
                continue;
            };
            // The counter is under the dough. A little slack: the starting point may be a guess.
            if plane.height(&spot) < -0.02 {
                continue;
            }
            let count = on(&plane, 0.008);
            if best.as_ref().is_none_or(|(most, _)| count > *most) {
                best = Some((count, plane));
            }
        }
        let (count, mut plane) = best?;
        if count < sample.len() / 20 || count < 50 {
            return None;
        }
        for _ in 0..3 {
            let near = sample.iter().filter(|p| plane.height(p).abs() < 0.012);
            plane = Self::least_squares(near.copied())?;
        }
        Some(plane)
    }

    fn least_squares(points: impl Iterator<Item = [f32; 3]>) -> Option<Self> {
        let mut origin: Option<[f64; 3]> = None;
        let mut m = [[0.0_f64; 3]; 3];
        let mut r = [0.0_f64; 3];
        for p in points {
            let p = p.map(f64::from);
            // Relative to the first point, which keeps the sums well-conditioned.
            let o = *origin.get_or_insert(p);
            let row = [p[0] - o[0], p[2] - o[2], 1.0];
            for ((cells, ri), x) in m.iter_mut().zip(&mut r).zip(row) {
                for (cell, y) in cells.iter_mut().zip(row) {
                    *cell += x * y;
                }
                *ri += x * (p[1] - o[1]);
            }
        }
        let o = origin?;
        let [a, b, c] = solve3(m, r)?;
        #[allow(clippy::cast_possible_truncation)] // metres; f32 is plenty
        Self::new(a as f32, b as f32, (c + o[1] - a * o[0] - b * o[2]) as f32)
    }
}

/// Xorshift generator. Fixed seed, so the same scan always gives the same result.
struct Random(u64);

impl Random {
    fn pick<T: Copy>(&mut self, items: &[T]) -> Option<T> {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        let n = u64::try_from(items.len()).ok()?;
        let i = (self.0 >> 16).checked_rem(n)?;
        items.get(usize::try_from(i).ok()?).copied()
    }
}

/// Index of the `size`-wide cell holding `x`, in a row of `n` cells centred on 0.
#[allow(
    clippy::cast_possible_truncation,
    clippy::cast_sign_loss,
    clippy::cast_precision_loss
)] // checked to be in 0..n, and n is about 100
fn cell(x: f32, size: f32, n: usize) -> Option<usize> {
    let i = (x / size + n as f32 / 2.0).floor();
    (i >= 0.0 && i < n as f32).then_some(i as usize)
}

/// The points in the connected group of filled voxels at `spot`.
fn cluster_at(points: &[(bool, [f32; 3])], spot: [f32; 3]) -> Vec<(bool, [f32; 3])> {
    /// Voxels each way: 60 cm.
    const N: usize = 100;
    /// The dough has voxels within this many of the starting point (7 cm).
    const NEAR: usize = 12;
    let index = |&[x, y, z]: &[f32; 3]| {
        let x = cell(x - spot[0], VOXEL_M, N)?;
        let y = cell(y - spot[1], VOXEL_M, N)?;
        Some((x * N + y) * N + cell(z - spot[2], VOXEL_M, N)?)
    };
    let around =
        |i: usize, r: usize| -> RangeInclusive<usize> { i.saturating_sub(r)..=(i + r).min(N - 1) };
    let block = |x: usize, y: usize, z: usize, r: usize| {
        around(x, r).flat_map(move |x| {
            around(y, r).flat_map(move |y| around(z, r).map(move |z| (x * N + y) * N + z))
        })
    };
    let mut count = vec![0_u32; N * N * N];
    for (_, p) in points {
        if let Some(c) = index(p).and_then(|i| count.get_mut(i)) {
            *c += 1;
        }
    }
    let filled = |i: usize| count.get(i).is_some_and(|&c| c >= VOXEL_POINTS);
    // 0: not visited; otherwise the group's number.
    let mut group = vec![0_u32; count.len()];
    let mut best = (0_usize, 0_u32);
    let mut groups = 0_u32;
    for start in block(N / 2, N / 2, N / 2, NEAR) {
        if !filled(start) || group.get(start) != Some(&0) {
            continue;
        }
        groups += 1;
        let mut size = 0_usize;
        let mut todo = vec![start];
        while let Some(i) = todo.pop() {
            let Some(g) = group.get_mut(i) else { continue };
            if *g != 0 {
                continue;
            }
            *g = groups;
            size += 1;
            todo.extend(block(i / (N * N), i / N % N, i % N, 1).filter(|&j| filled(j)));
        }
        best = best.max((size, groups));
    }
    points
        .iter()
        .filter(|(_, p)| best.1 != 0 && index(p).and_then(|i| group.get(i)) == Some(&best.1))
        .copied()
        .collect()
}

/// Dough height in each square of the counter; `None` outside the dough.
struct HeightMap {
    cells: Vec<Option<f32>>,
    /// Share of the footprint that was filled in.
    filled: f64,
}

impl HeightMap {
    /// Squares each way: 56 cm.
    const N: usize = 112;

    /// From points as (x, height, z). `None` if no square has enough points.
    #[allow(clippy::cast_precision_loss)] // at most N² squares
    fn new(points: &[[f32; 3]], spot: [f32; 3]) -> Option<Self> {
        let grid = Grid {
            w: Self::N,
            h: Self::N,
        };
        let mut columns: Vec<Vec<f32>> = vec![Vec::new(); Self::N * Self::N];
        for [x, y, z] in points {
            let at = cell(x - spot[0], CELL_M, Self::N).zip(cell(z - spot[2], CELL_M, Self::N));
            if let Some(column) = at.and_then(|(x, z)| columns.get_mut(z * Self::N + x)) {
                column.push(*y);
            }
        }
        let mut cells: Vec<Option<f32>> = columns
            .iter_mut()
            .map(|c| {
                let middle = c.len() / 2;
                (c.len() >= CELL_POINTS)
                    .then(|| *c.select_nth_unstable_by(middle, f32::total_cmp).1)
            })
            .collect();
        let measured = cells.iter().flatten().count();
        if measured == 0 {
            return None;
        }
        // Fill the holes from their edges inwards.
        let known: Vec<bool> = cells.iter().map(Option::is_some).collect();
        let whole = grid.fill_holes(&known);
        let footprint = whole.iter().filter(|&&w| w).count();
        for _ in 0..Self::N {
            let mut next = cells.clone();
            for (i, _) in whole.iter().enumerate().filter(|&(_, &w)| w) {
                if cells.get(i) == Some(&None) {
                    let around = grid.window(i, 1).filter_map(|j| cells.get(j).copied()?);
                    let (n, sum) = around.fold((0.0_f32, 0.0), |(n, sum), h| (n + 1.0, sum + h));
                    if let Some(c) = next.get_mut(i)
                        && n > 0.0
                    {
                        *c = Some(sum / n);
                    }
                }
            }
            if next == cells {
                break;
            }
            cells = next;
        }
        Some(Self {
            cells,
            filled: 1.0 - measured as f64 / footprint as f64,
        })
    }

    fn volume(&self) -> f64 {
        let sum: f64 = self.cells.iter().flatten().map(|&h| f64::from(h)).sum();
        sum * f64::from(CELL_M).powi(2)
    }

    #[allow(clippy::cast_precision_loss)] // at most N² squares
    fn area(&self) -> f64 {
        self.cells.iter().flatten().count() as f64 * f64::from(CELL_M).powi(2)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{Intrinsics, Pose, look_at_point};
    use approx::assert_relative_eq;

    const W: usize = 160;
    const H: usize = 90;
    /// Half an ellipsoid on the counter: horizontal and vertical radius.
    const R: f32 = 0.09;
    const TOP: f32 = 0.07;
    const COUNTER_Y: f32 = -0.4;

    fn camera(angle: f32) -> Camera {
        // On a circle around the dough, 35 cm away, looking 50 degrees down.
        let down = 50_f32.to_radians();
        let (sy, cy) = (angle / 2.0).sin_cos();
        let (sx, cx) = (-down / 2.0).sin_cos();
        let out = 0.35 * down.cos();
        Camera {
            intrinsics: Intrinsics {
                fx: 120.0,
                fy: 120.0,
                cx: 79.5,
                cy: 44.5,
            },
            size: (160, 90),
            pose: Pose {
                translation: [
                    out * angle.sin(),
                    COUNTER_Y + 0.03 + 0.35 * down.sin(),
                    out * angle.cos(),
                ],
                rotation: [cy * sx, sy * cx, -sy * sx, cy * cx],
            },
        }
    }

    /// Depth image and photo of the scene, by casting a ray through every pixel.
    #[allow(
        clippy::cast_precision_loss,
        clippy::cast_possible_truncation,
        clippy::cast_sign_loss
    )]
    fn render(cam: &Camera, with_dough: bool) -> (Vec<u16>, Vec<u8>) {
        let (mut depth, mut rgb) = (Vec::new(), Vec::new());
        let o = cam.pose.translation;
        for i in 0..W * H {
            let (u, v) = ((i % W) as f32, (i / W) as f32);
            let k = &cam.intrinsics;
            let ahead = [(u - k.cx) / k.fx, -(v - k.cy) / k.fy, -1.0];
            let p = cam.pose.transform(ahead).unwrap();
            let d = [p[0] - o[0], p[1] - o[1], p[2] - o[2]];
            let mut t = (COUNTER_Y - o[1]) / d[1];
            // A box beside the dough, as clutter.
            let side = (0.2 - o[0]) / d[0];
            let y = o[1] + side * d[1] - COUNTER_Y;
            let mut colour = None;
            if side > 0.0 && side < t && y < 0.15 {
                t = side;
                colour = Some([150, 30, 30]);
            }
            let scaled = |v: [f32; 3]| [v[0] / R, v[1] / TOP, v[2] / R];
            let (a, b) = (scaled(d), scaled([o[0], o[1] - COUNTER_Y, o[2]]));
            let dot = |a: [f32; 3], b: [f32; 3]| a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
            let (qa, qb, qc) = (dot(a, a), dot(a, b), dot(b, b) - 1.0);
            let disc = qb * qb - qa * qc;
            if with_dough && disc > 0.0 {
                let hit = (-qb - disc.sqrt()) / qa;
                if hit > 0.0 && hit < t {
                    t = hit;
                    colour = Some([220, 185, 135]);
                }
            }
            let grey = 70 + ((i * 7919) % 101) as u8;
            depth.push(if t > 0.0 {
                (t * 1000.0).min(9000.0) as u16
            } else {
                0
            });
            rgb.extend(colour.unwrap_or([grey; 3]));
        }
        (depth, rgb)
    }

    #[allow(clippy::cast_precision_loss)]
    fn sweep(with_dough: bool) -> DoughScan {
        let cameras: Vec<Camera> = (0..16).map(|i| camera(i as f32 * 0.39)).collect();
        let poses: Vec<Pose> = cameras.iter().map(|c| c.pose).collect();
        let mut scan = DoughScan::new(look_at_point(&poses).unwrap());
        for c in &cameras {
            let (depth, rgb) = render(c, with_dough);
            scan.add_depth(&depth, &vec![255; W * H], W, c).unwrap();
            scan.add_photo(&rgb, W, c).unwrap();
        }
        scan
    }

    #[test]
    fn measures_half_an_ellipsoid_beside_clutter() {
        let v = sweep(true).measure().unwrap();
        let truth = f64::from(2.0 / 3.0 * std::f32::consts::PI * R * R * TOP);
        assert_relative_eq!(v.volume_m3, truth, max_relative = 0.06);
        assert_relative_eq!(v.height_m, f64::from(TOP), epsilon = 0.004);
        for half in v.half_volumes_m3 {
            assert_relative_eq!(half, truth, max_relative = 0.12);
        }
        assert!(v.filled < 0.05, "filled {}", v.filled);
        assert!(v.points.iter().all(|p| p[0].hypot(p[2]) < R + 0.01));
    }

    #[test]
    fn says_what_is_missing() {
        let empty = DoughScan::new([0.0; 3]);
        assert_eq!(empty.measure(), Err(CoreError::NoCounter));
        // Without photos nothing is recognised as dough.
        let mut scan = sweep(true);
        scan.photos.clear();
        assert_eq!(scan.measure(), Err(CoreError::NoDough));
    }

    #[test]
    fn a_floating_dough_is_an_error() {
        let mut scan = sweep(true);
        // Lift everything but the counter, as if it stood on an unseen box.
        for p in scan.points.iter_mut().filter(|p| p[1] > COUNTER_Y + 0.002) {
            p[1] += 0.08;
        }
        let up = 0.08;
        for (camera, _) in &mut scan.photos {
            camera.pose.translation[1] += up;
        }
        scan.spot[1] += up;
        assert_eq!(scan.measure(), Err(CoreError::NoCounter));
    }

    #[test]
    fn rejects_bad_images() {
        let mut scan = DoughScan::new([0.0; 3]);
        let c = camera(0.0);
        assert!(scan.add_depth(&[], &[], 0, &c).is_err());
        assert!(scan.add_depth(&[1, 2, 3], &[1, 2, 3], 2, &c).is_err());
        assert!(sweep(true).add_photo(&[0; 30], 5, &c).is_err());
    }

    #[test]
    fn plane_ignores_what_stands_on_it() {
        let mut points = Vec::new();
        for i in 0..60_u8 {
            for j in 0..60_u8 {
                let (x, z) = (f32::from(i) * 0.01, f32::from(j) * 0.01);
                points.push([x, 0.05 * x - 0.02 * z - 0.3, z]);
                if i < 20 {
                    points.push([x, 0.1, z]);
                }
            }
        }
        let plane = Plane::fit(&points, [0.1, 0.0, 0.1]).unwrap();
        assert_relative_eq!(plane.a, 0.05, epsilon = 1e-3);
        assert_relative_eq!(plane.b, -0.02, epsilon = 1e-3);
        assert_relative_eq!(plane.c, -0.3, epsilon = 1e-3);
    }
}
