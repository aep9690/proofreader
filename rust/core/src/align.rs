//! Lines up the depth images of a sweep in height.
//!
//! Whole images sit a few millimetres too high or too low, and the offset changes slowly during a
//! sweep: the camera's position drifts, or depth errors depend on the viewing direction. Here
//! each image is raised or lowered to the surface all images agree on, repeated a few times.
//!
//! Only the height is corrected. Tried on the recordings of 2026-12-24, also letting images move
//! sideways and turn smeared the dough's edge (15 % more footprint for dough on a bare counter)
//! and made the two halves of a sweep agree less.
//!
//! Points are (x, height above the counter, z) in metres, with x and z relative to the dough.

use crate::grid::Grid;

const ROUNDS: usize = 8;
/// Neighbouring images on each side that share a correction; the offsets change slowly.
const NEIGHBOURS: usize = 2;
/// Height map used as the common surface: squares each way, their size, and points for one.
const N: usize = 112;
const CELL_M: f32 = 0.005;
const CELL_POINTS: usize = 20;
/// Steeper parts of the surface (rise over run) aren't used; a height map is poor there.
const MAX_SLOPE: f32 = 1.2;
/// Points further from the surface than this are something else.
const MAX_MISS_M: f32 = 0.012;
/// Points used per image, and the fewest that allow a correction.
const IMAGE_POINTS: usize = 600;
const MIN_POINTS: usize = 200;

/// Raises or lowers each image's points. `ends` holds how many points there are after each image.
pub(crate) fn align_heights(points: &mut [[f32; 3]], ends: &[usize]) {
    let images: Vec<(usize, usize)> = std::iter::once(0)
        .chain(ends.iter().copied())
        .zip(ends.iter().copied())
        .collect();
    for _ in 0..ROUNDS {
        let surface = Surface::new(points);
        let misses: Vec<Vec<f32>> = images
            .iter()
            .map(|&(start, end)| {
                let image = points.get(start..end).unwrap_or_default();
                let step = image.len().div_ceil(IMAGE_POINTS).max(1);
                let some = image.iter().step_by(step);
                some.filter_map(|p| surface.miss(p)).collect()
            })
            .collect();
        for (i, &(start, end)) in images.iter().enumerate() {
            let first = i.saturating_sub(NEIGHBOURS);
            let group = misses.iter().skip(first).take(i + NEIGHBOURS + 1 - first);
            let mut group: Vec<f32> = group.flatten().copied().collect();
            if group.len() < MIN_POINTS {
                continue;
            }
            let middle = group.len() / 2;
            let offset = *group.select_nth_unstable_by(middle, f32::total_cmp).1;
            for p in points.get_mut(start..end).unwrap_or_default() {
                p[1] -= offset;
            }
        }
    }
}

/// The surface all images agree on: a smoothed map of median heights.
struct Surface {
    heights: Vec<Option<f32>>,
}

impl Surface {
    fn new(points: &[[f32; 3]]) -> Self {
        let mut columns: Vec<Vec<f32>> = vec![Vec::new(); N * N];
        for p in points {
            if let Some(column) = index(p).and_then(|(x, z)| columns.get_mut(z * N + x)) {
                column.push(p[1]);
            }
        }
        let medians: Vec<Option<f32>> = columns
            .iter_mut()
            .map(|c| {
                let middle = c.len() / 2;
                (c.len() >= CELL_POINTS)
                    .then(|| *c.select_nth_unstable_by(middle, f32::total_cmp).1)
            })
            .collect();
        let grid = Grid { w: N, h: N };
        let heights = (0..medians.len())
            .map(|i| {
                medians.get(i).copied().flatten()?;
                let around = grid.window(i, 1).filter_map(|j| medians.get(j).copied()?);
                let (n, sum) = around.fold((0.0_f32, 0.0), |(n, sum), h| (n + 1.0, sum + h));
                Some(sum / n)
            })
            .collect();
        Self { heights }
    }

    /// How far `p` is above the surface. `None` off the surface, on steep parts, or if `p` is too
    /// far away to belong to it.
    #[allow(clippy::cast_precision_loss)] // indices below N
    fn miss(&self, p: &[f32; 3]) -> Option<f32> {
        let (x, z) = index(p)?;
        let at = |x: usize, z: usize| {
            let inside = x < N && z < N;
            self.heights
                .get(z * N + x)
                .copied()
                .flatten()
                .filter(|_| inside)
        };
        let across = |low: f32, high: f32| (high - low) / (2.0 * CELL_M);
        let slope = [
            across(at(x.checked_sub(1)?, z)?, at(x + 1, z)?),
            across(at(x, z.checked_sub(1)?)?, at(x, z + 1)?),
        ];
        if slope[0].hypot(slope[1]) > MAX_SLOPE {
            return None;
        }
        let centre = |i: usize| (i as f32 + 0.5 - N as f32 / 2.0) * CELL_M;
        let expected = at(x, z)? + slope[0] * (p[0] - centre(x)) + slope[1] * (p[2] - centre(z));
        let miss = p[1] - expected;
        (miss.abs() < MAX_MISS_M).then_some(miss)
    }
}

/// The map square holding a point, as (x, z) indices.
#[allow(
    clippy::cast_possible_truncation,
    clippy::cast_sign_loss,
    clippy::cast_precision_loss
)] // checked to be in 0..N
fn index(p: &[f32; 3]) -> Option<(usize, usize)> {
    let cell = |v: f32| {
        let i = (v / CELL_M + N as f32 / 2.0).floor();
        (i >= 0.0 && i < N as f32).then_some(i as usize)
    };
    Some((cell(p[0])?, cell(p[2])?))
}

#[cfg(test)]
mod tests {
    use super::*;
    use approx::assert_relative_eq;

    /// Images of a dome on a counter, each raised by `offset(image)`.
    #[allow(clippy::cast_precision_loss)]
    fn images(offset: impl Fn(f32) -> f32) -> (Vec<[f32; 3]>, Vec<usize>) {
        const POINTS: usize = 8000;
        let (mut points, mut ends) = (Vec::new(), Vec::new());
        for i in 0..20 {
            for j in 0..POINTS {
                // Spread evenly, differently in each image.
                let t = (i * POINTS + j) as f64;
                #[allow(clippy::cast_possible_truncation)]
                let place = |step: f64| ((t * step).fract() * 0.4 - 0.2) as f32;
                let (x, z) = (place(0.618_034), place(0.754_878));
                points.push([x, dome(x, z) + offset(i as f32), z]);
            }
            ends.push(points.len());
        }
        (points, ends)
    }

    fn dome(x: f32, z: f32) -> f32 {
        0.07 * (1.0 - (x * x + z * z) / (0.09 * 0.09)).max(0.0).sqrt()
    }

    /// Lowest and highest mean height error of the images.
    #[allow(clippy::cast_precision_loss)]
    fn errors(points: &[[f32; 3]], ends: &[usize]) -> (f32, f32) {
        let mut start = 0;
        let mut range = (f32::INFINITY, f32::NEG_INFINITY);
        for &end in ends {
            let image = &points[start..end];
            let sum: f32 = image.iter().map(|&[x, y, z]| y - dome(x, z)).sum();
            let mean = sum / image.len() as f32;
            range = (range.0.min(mean), range.1.max(mean));
            start = end;
        }
        range
    }

    #[test]
    fn removes_a_slow_drift() {
        let (mut points, ends) = images(|i| 0.004 * (i * 0.3).sin());
        let (low, high) = errors(&points, &ends);
        assert!(high - low > 0.007);
        align_heights(&mut points, &ends);
        let (low, high) = errors(&points, &ends);
        assert!(high - low < 0.0015, "{low} to {high}");
    }

    #[test]
    fn leaves_aligned_images_alone() {
        let (original, ends) = images(|_| 0.0);
        let mut points = original.clone();
        align_heights(&mut points, &ends);
        for (a, b) in points.iter().zip(&original) {
            assert_relative_eq!(a[1], b[1], epsilon = 5e-4);
        }
    }

    #[test]
    fn images_with_few_points_use_their_neighbours() {
        let (all, all_ends) = images(|i| 0.004 * (i * 0.3).sin());
        let (mut points, mut ends) = (Vec::new(), Vec::new());
        let mut start = 0;
        for (i, &end) in all_ends.iter().enumerate() {
            // Three images in a row have too few points, even together.
            let step = if (4..7).contains(&i) { 160 } else { 1 };
            points.extend(all[start..end].iter().step_by(step));
            ends.push(points.len());
            start = end;
        }
        align_heights(&mut points, &ends);
        let (low, high) = errors(&points, &ends);
        assert!(high - low < 0.003, "{low} to {high}");
    }

    #[test]
    fn steep_parts_are_not_used() {
        // A slope at 45 degrees to the map's squares, `steep` up for 1 along.
        let used = |steep: f32| {
            let height = |x: f32, z: f32| steep * (x + z) / 2.0_f32.sqrt();
            let steps = || (-50_i16..50).map(|i| (f32::from(i) + 0.5) * 0.001);
            let points: Vec<[f32; 3]> = steps()
                .flat_map(|x| steps().map(move |z| [x, height(x, z), z]))
                .collect();
            let miss = Surface::new(&points).miss(&[0.001, height(0.001, 0.001) + 0.002, 0.001]);
            if let Some(miss) = miss {
                assert_relative_eq!(miss, 0.002, epsilon = 1e-4);
            }
            miss.is_some()
        };
        assert!(used(1.1));
        assert!(!used(1.3));
    }

    #[test]
    fn copes_with_empty_and_bad_input() {
        align_heights(&mut [], &[]);
        let mut few = [[0.0, 0.0, 0.0], [f32::NAN, 1.0, 0.0]];
        align_heights(&mut few, &[0, 1, 1, 2, 9]);
        assert_eq!(few[0], [0.0; 3]);
    }
}
