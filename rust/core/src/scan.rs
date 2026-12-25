//! Measures the dough in one sweep: separates it from the counter, the bowl and the kitchen,
//! then adds up its height above the counter.
//!
//! 1. Fit a near-level plane to the counter (RANSAC).
//! 2. Raise or lower each depth image to match the others (see `align`). This needs the counter's
//!    points too.
//! 3. Fit the counter again, and drop everything close to it or below.
//! 4. Keep points that fall inside the dough's outline in most photos that show them. A few bad
//!    outlines don't matter.
//! 5. Keep only the connected cluster of points at the dough.
//! 6. Take the median height in each 5 mm square and add up the squares.
//!
//! The gap under the dough's rounded sides, and the thickness of a bowl's base, count as dough.

use std::ops::{Range, RangeInclusive};

use crate::align::align_heights;
use crate::bowl::Bowl;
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

/// Points this close to the counter are counter. A lower limit changes the dough's volume by less
/// than 1 % and can let in more counter (docs/SPIKE.md).
const COUNTER_MARGIN_M: f32 = 0.01;
/// If the dough's lowest points (5th percentile) are higher than this, the plane isn't what it
/// stands on.
pub(crate) const MAX_GAP_M: f32 = 0.05;
/// The counter's normal must be this close to vertical (cosine of 16 degrees).
const MIN_LEVEL: f32 = 0.96;
const RANSAC_ROUNDS: usize = 300;
const RANSAC_POINTS: usize = 20_000;
const REFITS: usize = 50;
/// The starting point may be a guess, so it can be this far below the counter.
const LOWEST_SPOT_M: f32 = -0.02;

/// A point is dough if at least this share of the photos showing it agree...
const VOTE_SHARE: f32 = 0.6;
/// ...and at least this many photos show it.
const MIN_PHOTOS: u16 = 3;

/// Cluster cells, and points needed to fill one.
const VOXEL_M: f32 = 0.006;
const VOXEL_POINTS: u32 = 3;
/// Height-map squares, and points needed to trust one.
pub(crate) const CELL_M: f32 = 0.005;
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
    /// doesn't show enough. Each half is measured on its own, with its own counter plane; only
    /// the photos and the starting point are shared. A large difference means a poor scan, but a
    /// small one doesn't prove the volume right: both halves can be wrong in the same way.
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
        self.measure_with_gap(MAX_GAP_M)
    }

    /// As [`Self::measure`], still from the dough's top down to the counter, but for dough that
    /// may stay well above the counter because it is in `bowl`. [`Bowl::dough_volume`] takes the
    /// space under it off.
    ///
    /// # Errors
    /// As [`Self::measure`].
    pub fn measure_in(&self, bowl: &Bowl) -> Result<DoughVolume, CoreError> {
        #[allow(clippy::cast_possible_truncation)] // metres; f32 is plenty
        self.measure_with_gap(MAX_GAP_M + bowl.rim_height() as f32)
    }

    fn measure_with_gap(&self, max_gap_m: f32) -> Result<DoughVolume, CoreError> {
        let voters: Vec<(Projector, &DoughMask)> = self
            .photos
            .iter()
            .map(|(camera, mask)| Ok((camera.projector()?, mask)))
            .collect::<Result<_, CoreError>>()?;
        let mut whole = self.measure_part(0..self.ends.len(), &voters, max_gap_m)?;
        let middle = self.ends.len() / 2;
        let half = |images| {
            let part = self.measure_part(images, &voters, max_gap_m);
            part.map_or(0.0, |v| v.volume_m3)
        };
        whole.half_volumes_m3 = [half(0..middle), half(middle..self.ends.len())];
        Ok(whole)
    }

    /// Measures from some of the depth images; leaves `half_volumes_m3` at 0.
    fn measure_part(
        &self,
        images: Range<usize>,
        voters: &[(Projector, &DoughMask)],
        max_gap_m: f32,
    ) -> Result<DoughVolume, CoreError> {
        let before = |image: usize| {
            let last = image.checked_sub(1).and_then(|i| self.ends.get(i));
            last.copied().unwrap_or(0)
        };
        let start = before(images.start);
        let points = self.points.get(start..before(images.end));
        let points = points.unwrap_or_default();
        let ends = self.ends.get(images).unwrap_or_default();
        let ends: Vec<usize> = ends.iter().map(|e| e - start).collect();

        // Line up the images, as heights above the counter, then fit the counter again.
        let rough = Plane::fit(points, self.spot).ok_or(CoreError::NoCounter)?;
        let mut lined_up: Vec<[f32; 3]> = points
            .iter()
            .map(|p| [p[0] - self.spot[0], rough.height(p), p[2] - self.spot[2]])
            .collect();
        align_heights(&mut lined_up, &ends);
        let above = [0.0, rough.height(&self.spot), 0.0];
        let counter = Plane::fit(&lined_up, above).ok_or(CoreError::NoCounter)?;

        let candidates: Vec<[f32; 3]> = lined_up
            .iter()
            .zip(points)
            .filter(|(p, _)| counter.height(p) > COUNTER_MARGIN_M && p[0].hypot(p[2]) < REACH_M)
            // The photos go with the points as recorded.
            .filter(|(_, recorded)| is_dough(recorded, voters))
            .map(|(p, _)| [p[0] + self.spot[0], counter.height(p), p[2] + self.spot[2]])
            .collect();
        let spot = [self.spot[0], counter.height(&above), self.spot[2]];
        let points = cluster_at(&candidates, spot);
        if points.len() < MIN_DOUGH_POINTS {
            return Err(CoreError::NoDough);
        }

        let mut heights: Vec<f32> = points.iter().map(|p| p[1]).collect();
        let low = heights.len() / 20;
        if *heights.select_nth_unstable_by(low, f32::total_cmp).1 > max_gap_m {
            return Err(CoreError::NoCounter);
        }
        let map = HeightMap::new(&points, spot).ok_or(CoreError::NoDough)?;
        // Heights are perpendicular to the counter but the squares are level, so they cover more
        // counter than their own size if it is tilted.
        let tilt = f64::from(1.0 / rough.level);
        let top = heights.len() * 98 / 100;
        Ok(DoughVolume {
            volume_m3: map.volume() * tilt,
            half_volumes_m3: [0.0; 2],
            footprint_m2: map.area() * tilt,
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
        Self::fit_from(points, spot, 0x9E37_79B9_7F4A_7C15)
    }

    fn fit_from(points: &[[f32; 3]], spot: [f32; 3], seed: u64) -> Option<Self> {
        let step = points.len().div_ceil(RANSAC_POINTS).max(1);
        let sample: Vec<[f32; 3]> = points.iter().step_by(step).copied().collect();
        let on = |plane: &Self, margin: f32| {
            let count = sample.iter().filter(|p| plane.height(p).abs() < margin);
            count.count()
        };
        let mut random = Random(seed);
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
            if plane.height(&spot) < LOWEST_SPOT_M {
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
        // Refit until it settles: the result must not depend on which three points won.
        for _ in 0..REFITS {
            let near = sample.iter().filter(|p| plane.height(p).abs() < 0.012);
            let next = Self::least_squares(near.copied())?;
            let moved = (next.height(&spot) - plane.height(&spot)).abs();
            let turned = (next.a - plane.a).hypot(next.b - plane.b);
            plane = next;
            if moved < 1e-6 && turned < 1e-6 {
                break;
            }
        }
        // Refitting may have moved it.
        (plane.height(&spot) >= LOWEST_SPOT_M).then_some(plane)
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
fn cluster_at(points: &[[f32; 3]], spot: [f32; 3]) -> Vec<[f32; 3]> {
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
    for p in points {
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
        .filter(|p| best.1 != 0 && index(p).and_then(|i| group.get(i)) == Some(&best.1))
        .copied()
        .collect()
}

/// Dough height in each square of the counter; `None` outside the dough.
pub(crate) struct HeightMap {
    pub(crate) cells: Vec<Option<f32>>,
    /// Share of the footprint that was filled in.
    filled: f64,
}

impl HeightMap {
    /// Squares each way: 56 cm.
    pub(crate) const N: usize = 112;

    /// From points as (x, height, z). `None` if no square has enough points.
    #[allow(clippy::cast_precision_loss)] // at most N² squares
    pub(crate) fn new(points: &[[f32; 3]], spot: [f32; 3]) -> Option<Self> {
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

    pub(crate) fn volume(&self) -> f64 {
        let sum: f64 = self.cells.iter().flatten().map(|&h| f64::from(h)).sum();
        sum * f64::from(CELL_M).powi(2)
    }

    #[allow(clippy::cast_precision_loss)] // at most N² squares
    pub(crate) fn area(&self) -> f64 {
        self.cells.iter().flatten().count() as f64 * f64::from(CELL_M).powi(2)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{Intrinsics, Pose, look_at_point};
    use approx::assert_relative_eq;
    use std::sync::LazyLock;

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
    fn render(cam: &Camera) -> (Vec<u16>, Vec<u8>) {
        let (mut depth, mut rgb) = (Vec::new(), Vec::new());
        let o = cam.pose.translation;
        for i in 0..W * H {
            let (u, v) = ((i % W) as f32, (i / W) as f32);
            let k = &cam.intrinsics;
            let ahead = [(u - k.cx) / k.fx, -(v - k.cy) / k.fy, -1.0];
            let p = cam.pose.transform(ahead).unwrap();
            let d = [p[0] - o[0], p[1] - o[1], p[2] - o[2]];
            let mut t = (COUNTER_Y - o[1]) / d[1];
            // A low red wall touching the dough, as clutter.
            let side = (R + 0.003 - o[0]) / d[0];
            let y = o[1] + side * d[1] - COUNTER_Y;
            let mut colour = None;
            if side > 0.0 && side < t && y < 0.03 {
                t = side;
                colour = Some([150, 30, 30]);
            }
            let scaled = |v: [f32; 3]| [v[0] / R, v[1] / TOP, v[2] / R];
            let (a, b) = (scaled(d), scaled([o[0], o[1] - COUNTER_Y, o[2]]));
            let dot = |a: [f32; 3], b: [f32; 3]| a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
            let (qa, qb, qc) = (dot(a, a), dot(a, b), dot(b, b) - 1.0);
            let disc = qb * qb - qa * qc;
            if disc > 0.0 {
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

    /// Rendering takes seconds in a debug build, so the tests share one sweep.
    static SWEEP: LazyLock<DoughScan> = LazyLock::new(|| {
        let cameras: Vec<Camera> = (0..16_u8).map(|i| camera(f32::from(i) * 0.39)).collect();
        let poses: Vec<Pose> = cameras.iter().map(|c| c.pose).collect();
        let mut scan = DoughScan::new(look_at_point(&poses).unwrap());
        for c in &cameras {
            let (depth, rgb) = render(c);
            scan.add_depth(&depth, &vec![255; W * H], W, c).unwrap();
            scan.add_photo(&rgb, W, c).unwrap();
        }
        scan
    });

    /// All photos of the sweep, but only some of its depth images, each raised by `drift(image)`.
    #[allow(clippy::cast_precision_loss)]
    fn drifting(images: Range<usize>, drift: impl Fn(f32) -> f32) -> DoughScan {
        let mut scan = SWEEP.clone();
        scan.points.clear();
        scan.ends.clear();
        for i in images {
            let start = if i == 0 { 0 } else { SWEEP.ends[i - 1] };
            let up = drift(i as f32);
            let image = &SWEEP.points[start..SWEEP.ends[i]];
            scan.points
                .extend(image.iter().map(|&[x, y, z]| [x, y + up, z]));
            scan.ends.push(scan.points.len());
        }
        scan
    }

    #[test]
    fn measures_half_an_ellipsoid_beside_clutter() {
        let v = SWEEP.measure().unwrap();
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
    fn halves_are_the_first_and_second_part_of_the_sweep() {
        let mut scan = SWEEP.clone();
        let first = scan.ends[7];
        scan.points.truncate(first);
        for end in &mut scan.ends[8..] {
            *end = first;
        }
        let [a, b] = scan.measure().unwrap().half_volumes_m3;
        assert!(a > 5e-4 && b == 0.0, "{a} {b}");
    }

    #[test]
    fn each_half_is_measured_like_a_scan_of_its_own() {
        let part = |images| drifting(images, |i| 0.004 * (0.4 * i).sin()).measure();
        let halves = [0..8, 8..16].map(|images| part(images).unwrap().volume_m3);
        assert_eq!(part(0..16).unwrap().half_volumes_m3, halves);
    }

    #[test]
    fn a_drift_in_height_is_removed() {
        let height = |drift: fn(f32) -> f32| {
            let scan = drifting(0..16, drift);
            scan.measure().unwrap().height_m
        };
        let steady = height(|_| 0.0);
        let drifting = height(|i| 0.004 * (0.4 * i).sin());
        assert_relative_eq!(drifting, steady, epsilon = 0.001);
    }

    #[test]
    fn the_counter_is_fitted_again_after_lining_up() {
        let height = |raised: f32| {
            // These images look from one side, so they tilt the first fit.
            let scan = drifting(0..16, |i| if i < 5.0 { raised } else { 0.0 });
            scan.measure().unwrap().height_m
        };
        assert_relative_eq!(height(0.01), height(0.0), epsilon = 0.001);
    }

    #[test]
    fn a_tilted_counter_gives_the_same_volume() {
        let level = SWEEP.clone();
        let mut tilted = level.clone();
        let (sin, cos) = 14_f32.to_radians().sin_cos();
        let turn = |[x, y, z]: [f32; 3]| [cos * x - sin * y, sin * x + cos * y, z];
        for p in &mut tilted.points {
            *p = turn(*p);
        }
        tilted.spot = turn(level.spot);
        let (qs, qc) = 7_f32.to_radians().sin_cos();
        for (camera, _) in &mut tilted.photos {
            let [x, y, z, w] = camera.pose.rotation;
            camera.pose.translation = turn(camera.pose.translation);
            // (0, 0, qs, qc) times the camera's quaternion.
            camera.pose.rotation = [
                qc * x - qs * y,
                qc * y + qs * x,
                qc * z + qs * w,
                qc * w - qs * z,
            ];
        }
        let (a, b) = (level.measure().unwrap(), tilted.measure().unwrap());
        assert_relative_eq!(a.volume_m3, b.volume_m3, max_relative = 0.015);
    }

    #[test]
    fn keeps_only_the_cluster_at_the_spot() {
        let lump = |x: f32| {
            (0..4000_u16).map(move |i| {
                let at = |n: u16| f32::from(n) * 0.002;
                [x + at(i % 20), at(i / 20 % 10), at(i / 200)]
            })
        };
        let points: Vec<_> = lump(0.0).chain(lump(0.15)).collect();
        let kept = cluster_at(&points, [0.01, 0.01, 0.01]);
        assert_eq!(kept.len(), 4000);
        assert!(kept.iter().all(|p| p[0] < 0.1));
    }

    #[test]
    fn holes_are_filled_from_around_them() {
        let mut points = Vec::new();
        for i in 0..40_u8 {
            for j in 0..40_u8 {
                let hole = (15..25).contains(&i) && (15..25).contains(&j);
                if !hole {
                    let at = |n: u8| f32::from(n) * 0.0025 - 0.05 + 0.001;
                    points.push([at(i), 0.05, at(j)]);
                }
            }
        }
        let map = HeightMap::new(&points, [0.0; 3]).unwrap();
        assert_relative_eq!(map.volume(), 0.1 * 0.1 * 0.05, max_relative = 1e-4);
        assert!(map.filled > 0.05, "filled {}", map.filled);
    }

    #[test]
    fn plane_is_under_the_spot_and_measures_perpendicular() {
        let mut points = Vec::new();
        for i in 0..80_u8 {
            for j in 0..80_u8 {
                let (x, z) = (f32::from(i) * 0.005, f32::from(j) * 0.005);
                points.push([x, 0.4, z]); // a shelf above, with more points
                if i < 40 {
                    points.push([x, 0.25 * x, z]);
                }
            }
        }
        let plane = Plane::fit(&points, [0.1, 0.1, 0.1]).unwrap();
        assert_relative_eq!(plane.a, 0.25, epsilon = 1e-3);
        let above = plane.height(&[0.0, 1.0, 0.0]);
        assert_relative_eq!(above, 0.25_f32.atan().cos(), epsilon = 1e-3);
    }

    #[test]
    fn plane_does_not_depend_on_the_random_start() {
        // A noisy counter that curves up gently on one side, so there is no sharp edge.
        let mut random = Random(7);
        let steps: Vec<f32> = (0..1000_u16).map(|i| f32::from(i) / 1000.0).collect();
        let mut next = || random.pick(&steps).unwrap();
        let points: Vec<[f32; 3]> = (0..20_000)
            .map(|_| {
                let (x, z) = (0.6 * next(), 0.6 * next());
                let noise = 0.012 * (next() + next() - 1.0);
                [x, 0.25 * (x - 0.2).max(0.0).powi(2) + noise, z]
            })
            .collect();
        let heights: Vec<f32> = (1..=8)
            .map(|seed| {
                let plane = Plane::fit_from(&points, [0.1, 0.1, 0.3], seed * 0x9E37_79B9);
                plane.unwrap().height(&[0.1, 0.1, 0.3])
            })
            .collect();
        let low = heights.iter().copied().fold(f32::INFINITY, f32::min);
        let high = heights.iter().copied().fold(f32::NEG_INFINITY, f32::max);
        assert!(high - low < 1e-4, "{heights:?}");
    }

    #[test]
    fn says_what_is_missing() {
        let empty = DoughScan::new([0.0; 3]);
        assert_eq!(empty.measure(), Err(CoreError::NoCounter));
        // Without photos nothing is recognised as dough.
        let mut scan = SWEEP.clone();
        scan.photos.clear();
        assert_eq!(scan.measure(), Err(CoreError::NoDough));
    }

    #[test]
    fn a_floating_dough_is_an_error() {
        let mut scan = SWEEP.clone();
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
        assert!(SWEEP.clone().add_photo(&[0; 30], 5, &c).is_err());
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
