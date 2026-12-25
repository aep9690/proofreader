//! Finds the dough in a camera photo, starting from a point known to be on it.
//!
//! The photo is shrunk to at most 160 pixels on its longer side (for any normal photo shape). Two colour models (small sets of Gaussians),
//! one for the dough and one for everything else, label each pixel, and are then refitted to
//! the result a few times. Colour counts more than brightness, which helps to keep shaded dough.
//! The outline is the connected region around the starting point.

use crate::CoreError;
use crate::grid::Grid;

/// Longest side of the shrunk image, pixels.
const MAX_SIDE: usize = 160;
/// Radius of the first dough guess around the starting point, shrunk pixels.
const SEED_RADIUS: f32 = 6.0;
/// Refits of the colour models.
const ROUNDS: usize = 6;
/// A smaller result, in shrunk pixels, is only the starting disc: nothing was found.
const MIN_DOUGH: usize = 60;
const DOUGH_COLOURS: usize = 2;
const OTHER_COLOURS: usize = 5;
/// Weight of brightness and of texture against the two colour channels.
const LIGHTNESS_WEIGHT: f32 = 0.2;
const TEXTURE_WEIGHT: f32 = 0.8;
/// Added to every standard deviation, so a very even patch still accepts similar colours.
const SPREAD_FLOOR: f32 = 1.2;
/// One pixel's evidence is limited to this log-likelihood ratio.
const EVIDENCE_LIMIT: f32 = 8.0;
/// Least difference between the two sides of the outline, in weighted feature units. Smooth
/// gradients have 0.9 or less and soft round highlights up to 1.8. In the dough photos, outlines
/// mostly on the dough have 6.9 or more; wrong ones on the glass bowl go down to 5.2. An empty bowl
/// goes down to 3.7, so a higher limit can't be used to catch it.
const MIN_EDGE_STEP: f32 = 2.0;

/// Lightness, two colour channels (CIE Lab) and local texture, weighted.
type Feature = [f32; 4];

/// Which pixels of the shrunk photo show dough. Each mask pixel is a square block of photo pixels;
/// up to one block at the photo's right and bottom edges is left out.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DoughMask {
    /// Mask width, pixels.
    pub width: usize,
    /// Mask height, pixels.
    pub height: usize,
    /// Row by row, `true` on the dough.
    pub inside: Vec<bool>,
}

impl DoughMask {
    /// Whether the point at these fractions (0 to 1) of the width and height is dough.
    #[allow(
        clippy::cast_precision_loss,
        clippy::cast_possible_truncation,
        clippy::cast_sign_loss
    )] // a small image; negative values become 0
    pub(crate) fn contains(&self, u: f32, v: f32) -> bool {
        let (x, y) = (
            (u * self.width as f32) as usize,
            (v * self.height as f32) as usize,
        );
        x < self.width && self.inside.get(y * self.width + x) == Some(&true)
    }
}

/// Finds the dough in a packed 8-bit sRGB photo. `(u, v)` is a point on the dough, as
/// fractions (0 to 1) of the image's width and height.
///
/// Returns `None` if the point is outside the image, or if the dough can't be told from its
/// background. A mask doesn't prove that there is dough: anything with a clear edge around the
/// point gives one, such as an empty bowl. Compare several photos before trusting it.
///
/// # Errors
/// [`CoreError::InvalidImageShape`] if `rgb` isn't whole rows of `width` pixels, or the image is
/// smaller than 16 pixels either way.
#[allow(
    clippy::cast_precision_loss,
    clippy::cast_possible_truncation,
    clippy::cast_sign_loss
)] // the shrunk image is a few hundred pixels wide, and u, v are checked to be in 0..1
pub fn dough_mask(
    rgb: &[u8],
    width: usize,
    (u, v): (f32, f32),
) -> Result<Option<DoughMask>, CoreError> {
    let (pixels, rest) = rgb.as_chunks::<3>();
    let bad = CoreError::InvalidImageShape {
        len: pixels.len(),
        width,
    };
    if width < 16
        || !rest.is_empty()
        || !pixels.len().is_multiple_of(width)
        || pixels.len() / width < 16
    {
        return Err(bad);
    }
    if !((0.0..1.0).contains(&u) && (0.0..1.0).contains(&v)) {
        return Ok(None);
    }
    let (small, grid) = shrink(pixels, width);
    let features = features(&small, grid);
    let at = |i: usize| ((i % grid.w) as f32, (i / grid.w) as f32);
    let (su, sv) = (u * grid.w as f32, v * grid.h as f32);
    let seed = sv as usize * grid.w + su as usize;
    let near = |i: usize, r: f32| {
        let (x, y) = at(i);
        (x + 0.5 - su).hypot(y + 0.5 - sv) <= r
    };
    let n = grid.w * grid.h;
    let mut dough: Vec<bool> = (0..n).map(|i| near(i, SEED_RADIUS)).collect();
    let mut other: Vec<bool> = (0..n)
        .map(|i| grid.border_distance(i) < 4 && !near(i, SEED_RADIUS))
        .collect();
    for _ in 0..ROUNDS {
        let (Some(d), Some(o)) = (
            ColourModel::fit(&features, &dough, DOUGH_COLOURS),
            ColourModel::fit(&features, &other, OTHER_COLOURS),
        ) else {
            return Ok(None);
        };
        let evidence: Vec<f32> = features
            .iter()
            .map(|f| {
                (d.log_likelihood(f) - o.log_likelihood(f)).clamp(-EVIDENCE_LIMIT, EVIDENCE_LIMIT)
            })
            .collect();
        let raw: Vec<bool> = grid.smooth(&evidence).iter().map(|&e| e > 0.0).collect();
        // Opening (shrink, then grow) cuts thin bridges to things of a similar colour.
        let mut opened = grid.grow(&grid.erode(&raw, 2), 2);
        for (i, m) in opened.iter_mut().enumerate() {
            *m |= near(i, 3.0) || i == seed;
        }
        dough = grid.fill_holes(&grid.connected(&opened, [seed]));
        other = grid.grow(&dough, 2).iter().map(|&m| !m).collect();
    }
    let size = dough.iter().filter(|&&d| d).count();
    let step = edge_step(&features, &dough, grid);
    if size < MIN_DOUGH || step < MIN_EDGE_STEP {
        return Ok(None);
    }
    Ok(Some(DoughMask {
        width: grid.w,
        height: grid.h,
        inside: dough,
    }))
}

/// Averages square blocks of pixels, in linear light. Leftover pixels at the right and bottom
/// edges are dropped.
#[allow(clippy::cast_precision_loss)] // blocks are far below 2^24 pixels
fn shrink(pixels: &[[u8; 3]], width: usize) -> (Vec<[f32; 3]>, Grid) {
    let height = pixels.len() / width;
    let block = width.max(height).div_ceil(MAX_SIDE).min(width.min(height));
    let grid = Grid {
        w: width / block,
        h: height / block,
    };
    let linear: Vec<f32> = (0..=u8::MAX).map(srgb_to_linear).collect();
    let mut sums = vec![[0.0_f32; 3]; grid.w * grid.h];
    for (y, row) in pixels.chunks_exact(width).enumerate() {
        for (x, p) in row.iter().enumerate() {
            let (gx, gy) = (x / block, y / block);
            if gx >= grid.w {
                continue;
            }
            if let Some(sum) = sums.get_mut(gy * grid.w + gx) {
                for (s, c) in sum.iter_mut().zip(p) {
                    *s += linear.get(usize::from(*c)).copied().unwrap_or(0.0);
                }
            }
        }
    }
    let scale = 1.0 / (block * block) as f32;
    for s in sums.iter_mut().flatten() {
        *s *= scale;
    }
    (sums, grid)
}

fn srgb_to_linear(c: u8) -> f32 {
    let c = f32::from(c) / 255.0;
    if c <= 0.04045 {
        c / 12.92
    } else {
        ((c + 0.055) / 1.055).powf(2.4)
    }
}

/// CIE Lab (D65 white) from linear RGB.
fn lab([r, g, b]: [f32; 3]) -> [f32; 3] {
    let f = |t: f32| {
        if t > 0.008_856 {
            t.cbrt()
        } else {
            7.787 * t + 16.0 / 116.0
        }
    };
    let x = f((0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.9505);
    let y = f(0.2126 * r + 0.7152 * g + 0.0722 * b);
    let z = f((0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.089);
    [116.0 * y - 16.0, 500.0 * (x - y), 200.0 * (y - z)]
}

fn features(small: &[[f32; 3]], grid: Grid) -> Vec<Feature> {
    let lab: Vec<[f32; 3]> = small.iter().map(|&p| lab(p)).collect();
    (0..lab.len())
        .zip(&lab)
        .map(|(i, &[l, a, b])| {
            // Texture: standard deviation of the lightness in a 3 x 3 window.
            let (mut n, mut sum, mut squares) = (0.0_f32, 0.0_f32, 0.0_f32);
            for j in grid.window(i, 1) {
                if let Some(&[l, _, _]) = lab.get(j) {
                    n += 1.0;
                    sum += l;
                    squares += l * l;
                }
            }
            let mean = sum / n;
            let deviation = (squares / n - mean * mean).max(0.0).sqrt();
            [LIGHTNESS_WEIGHT * l, a, b, TEXTURE_WEIGHT * deviation]
        })
        .collect()
}

/// How much the two sides of the outline differ: at each pixel along it, the distance between the
/// average features inside and outside, within 3 pixels; then the average of that. 0 without an
/// outline.
fn edge_step(features: &[Feature], mask: &[bool], grid: Grid) -> f32 {
    let inside = |i: usize| mask.get(i) == Some(&true);
    let (mut total, mut n) = (0.0_f32, 0.0_f32);
    for i in (0..mask.len()).filter(|&i| inside(i) && grid.neighbours(i).any(|j| !inside(j))) {
        let (mut within, mut beyond) = (Stats::default(), Stats::default());
        for j in grid.window(i, 3) {
            if let Some(f) = features.get(j) {
                if inside(j) { &mut within } else { &mut beyond }.add(f);
            }
        }
        let squares = within.mean().into_iter().zip(beyond.mean());
        total += squares.map(|(a, b)| (a - b).powi(2)).sum::<f32>().sqrt();
        n += 1.0;
    }
    if n > 0.0 { total / n } else { 0.0 }
}

/// A mixture of Gaussians with independent channels.
struct ColourModel(Vec<Gaussian>);

struct Gaussian {
    mean: Feature,
    deviation: Feature,
    /// Logarithm of weight / product of deviations.
    log_scale: f32,
}

impl ColourModel {
    /// Fits `k` colours to the selected pixels by k-means; `None` if no colour has 5 pixels.
    #[allow(clippy::cast_precision_loss)] // at most a few 10,000 pixels
    fn fit(features: &[Feature], selected: &[bool], k: usize) -> Option<Self> {
        let chosen: Vec<Feature> = features
            .iter()
            .zip(selected)
            .filter_map(|(f, &s)| s.then_some(*f))
            .collect();
        if chosen.len() < 5 {
            return None;
        }
        // Start from evenly spaced pixels, so the result is always the same.
        let mut centres: Vec<Feature> = (0..k)
            .filter_map(|i| chosen.get(i * (chosen.len() - 1) / (k - 1).max(1)).copied())
            .collect();
        for _ in 0..8 {
            let stats = cluster(&chosen, &centres);
            for (c, s) in centres.iter_mut().zip(&stats) {
                if s.count > 0.0 {
                    *c = s.mean();
                }
            }
        }
        let gaussians: Vec<Gaussian> = cluster(&chosen, &centres)
            .iter()
            .filter(|s| s.count >= 5.0)
            .map(|s| {
                let deviation = s.deviation().map(|d| d + SPREAD_FLOOR);
                let weight = s.count / chosen.len() as f32;
                Gaussian {
                    mean: s.mean(),
                    deviation,
                    log_scale: weight.ln() - deviation.iter().map(|d| d.ln()).sum::<f32>(),
                }
            })
            .collect();
        (!gaussians.is_empty()).then_some(Self(gaussians))
    }

    fn log_likelihood(&self, f: &Feature) -> f32 {
        let logs = self.0.iter().map(|g| {
            let distance: f32 = f
                .iter()
                .zip(&g.mean)
                .zip(&g.deviation)
                .map(|((x, m), d)| ((x - m) / d).powi(2))
                .sum();
            g.log_scale - 0.5 * distance
        });
        // log(sum(exp)), without underflow far from every colour.
        logs.fold(f32::NEG_INFINITY, |a, b| {
            let (high, low) = if a > b { (a, b) } else { (b, a) };
            high + (low - high).exp().ln_1p()
        })
    }
}

#[derive(Clone, Copy, Default)]
struct Stats {
    count: f32,
    sum: Feature,
    squares: Feature,
}

impl Stats {
    fn add(&mut self, f: &Feature) {
        self.count += 1.0;
        for ((sum, square), x) in self.sum.iter_mut().zip(&mut self.squares).zip(f) {
            *sum += x;
            *square += x * x;
        }
    }

    fn mean(&self) -> Feature {
        self.sum.map(|s| s / self.count)
    }

    fn deviation(&self) -> Feature {
        let mut out = self.squares;
        for (o, m) in out.iter_mut().zip(self.mean()) {
            *o = (*o / self.count - m * m).max(0.0).sqrt();
        }
        out
    }
}

/// Assigns every pixel to its nearest centre.
fn cluster(pixels: &[Feature], centres: &[Feature]) -> Vec<Stats> {
    let mut stats = vec![Stats::default(); centres.len()];
    for p in pixels {
        let distance = |c: &Feature| -> f32 { p.iter().zip(c).map(|(a, b)| (a - b).powi(2)).sum() };
        let nearest = stats
            .iter_mut()
            .zip(centres)
            .min_by(|(_, a), (_, b)| distance(a).total_cmp(&distance(b)));
        if let Some((s, _)) = nearest {
            s.add(p);
        }
    }
    stats
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    const W: usize = 640;
    const H: usize = 360;

    /// A tan disc, darker towards one side, on grey speckle.
    #[allow(
        clippy::cast_precision_loss,
        clippy::cast_possible_truncation,
        clippy::cast_sign_loss
    )]
    fn photo(cx: f32, cy: f32, r: f32) -> Vec<u8> {
        (0..W * H)
            .flat_map(|i| {
                let (x, y) = ((i % W) as f32, (i / W) as f32);
                let noise = ((i * 7919) % 101) as f32 / 101.0;
                if (x - cx).hypot(y - cy) < r {
                    let shade = 0.75 + 0.25 * (x - cx) / r;
                    [225.0, 190.0, 140.0].map(|c: f32| (c * shade + 6.0 * noise) as u8)
                } else {
                    [(70.0 + 110.0 * noise) as u8; 3]
                }
            })
            .collect()
    }

    /// Overlap divided by union with the true disc.
    #[allow(clippy::cast_precision_loss)]
    fn overlap(mask: &DoughMask, cx: f32, cy: f32, r: f32) -> f32 {
        let block = (W / mask.width) as f32;
        let (mut both, mut either) = (0.0, 0.0);
        for (i, &m) in mask.inside.iter().enumerate() {
            let x = ((i % mask.width) as f32 + 0.5) * block;
            let y = ((i / mask.width) as f32 + 0.5) * block;
            let disc = (x - cx).hypot(y - cy) < r;
            both += f32::from(u8::from(m && disc));
            either += f32::from(u8::from(m || disc));
        }
        both / either
    }

    #[test]
    fn finds_a_shaded_disc() {
        let rgb = photo(300.0, 170.0, 100.0);
        for seed in [(0.47, 0.47), (0.40, 0.55)] {
            let mask = dough_mask(&rgb, W, seed).unwrap().unwrap();
            assert_eq!((mask.width, mask.height), (160, 90));
            let o = overlap(&mask, 300.0, 170.0, 100.0);
            assert!(o > 0.93, "overlap {o} from {seed:?}");
        }
    }

    #[test]
    fn finds_dough_cut_off_by_the_edge() {
        let rgb = photo(320.0, 330.0, 100.0);
        let mask = dough_mask(&rgb, W, (0.5, 0.85)).unwrap().unwrap();
        let o = overlap(&mask, 320.0, 330.0, 100.0);
        assert!(o > 0.9, "overlap {o}");
    }

    /// A photo of 160 x 90 pixels, small enough not to be shrunk. `colour` gets the pixel's position
    /// and three fixed pseudo-random numbers from -0.5 to 0.5.
    #[allow(
        clippy::cast_precision_loss,
        clippy::cast_possible_truncation,
        clippy::cast_sign_loss
    )]
    fn small_photo(colour: impl Fn(f32, f32, [f32; 3]) -> [f32; 3]) -> Vec<u8> {
        (0..160 * 90)
            .flat_map(|i| {
                let (x, y) = (i % 160, i / 160);
                let random = [1, 2, 3].map(|k| {
                    let n = i as u64 * 3 + k;
                    let n = (n ^ (n >> 7)).wrapping_mul(0x9E37_79B9_7F4A_7C15);
                    let n = (n ^ (n >> 32)).wrapping_mul(0xD6E8_FEB8_6659_FD93);
                    (n >> 40) as f32 / (1_u32 << 24) as f32 - 0.5
                });
                colour(x as f32 + 0.5, y as f32 + 0.5, random).map(|c| c as u8)
            })
            .collect()
    }

    const TAN: [f32; 3] = [215.0, 180.0, 130.0];
    const GREY: [f32; 3] = [120.0; 3];

    /// Needs the opening: without it the lump belongs to the dough.
    #[test]
    fn cuts_a_thin_bridge_to_another_lump() {
        for width in [2.0, 3.0] {
            let rgb = small_photo(|x, y, _| {
                let bridge = (50.0..120.0).contains(&x) && (45.0..45.0 + width).contains(&y);
                let dough = (x - 50.0).hypot(y - 45.0) < 25.0;
                let lump = (x - 120.0).hypot(y - 45.0) < 15.0;
                if dough || lump || bridge { TAN } else { GREY }
            });
            let mask = dough_mask(&rgb, 160, (50.0 / 160.0, 0.5)).unwrap().unwrap();
            let o = overlap(&mask, 200.0, 180.0, 100.0);
            assert!(o > 0.85, "overlap {o}, bridge {width}");
        }
    }

    /// Needs the smoothing: many single pixels have the colour of the other side.
    #[test]
    fn finds_dough_in_a_noisy_photo() {
        let rgb = small_photo(|x, y, random| {
            let dough = (x - 75.0).hypot(y - 42.5) < 25.0;
            let base = if dough { TAN } else { GREY };
            [0, 1, 2].map(|c| base[c] + 150.0 * random[c])
        });
        let mask = dough_mask(&rgb, 160, (0.47, 0.47)).unwrap().unwrap();
        let o = overlap(&mask, 300.0, 170.0, 100.0);
        assert!(o > 0.8, "overlap {o}");
    }

    /// Needs the texture: shaded, smooth dough on a rough surface with the same colours.
    #[test]
    fn tells_dough_from_a_rough_surface_of_its_colour() {
        let rgb = small_photo(|x, y, [random, ..]| {
            let dough = (x - 75.0).hypot(y - 42.5) < 25.0;
            let light = if dough { (x - 75.0) / 50.0 } else { random };
            TAN.map(|c| c * (0.95 + 0.36 * light))
        });
        let mask = dough_mask(&rgb, 160, (0.47, 0.47)).unwrap().unwrap();
        let o = overlap(&mask, 300.0, 170.0, 100.0);
        assert!(o > 0.8, "overlap {o}");
    }

    /// Its colours do separate into two regions, but there is no edge between them.
    #[test]
    fn finds_nothing_in_a_smooth_gradient() {
        for (across, down) in [(1.0, 0.0), (0.0, 1.0), (0.5, 0.5)] {
            let rgb = small_photo(|x, y, _| {
                let t = across * x / 160.0 + down * y / 90.0;
                TAN.map(|c| c * (0.5 + 0.5 * t))
            });
            let found = dough_mask(&rgb, 160, (0.5, 0.5)).unwrap();
            assert_eq!(found, None, "{across} {down}");
        }
    }

    /// Between two colours both count: the sum of their likelihoods, not the larger one.
    #[test]
    fn adds_the_likelihoods_of_all_colours() {
        let gaussian = |a: f32| Gaussian {
            mean: [0.0, a, 0.0, 0.0],
            deviation: [1.0; 4],
            log_scale: 0.0,
        };
        let of = |means: &[f32]| {
            ColourModel(means.iter().map(|&a| gaussian(a)).collect()).log_likelihood(&[0.0; 4])
        };
        assert!((of(&[1.0]) + 0.5).abs() < 1e-5);
        assert!((of(&[1.0, -1.0]) - (2.0_f32.ln() - 0.5)).abs() < 1e-5);
        // The colours are far apart: adding a remote one changes nothing.
        assert!((of(&[1.0, 1000.0]) + 0.5).abs() < 1e-5);
    }

    #[test]
    fn colours_match_known_lab_values() {
        // sRGB red and mid grey, D65.
        let of = |rgb: [u8; 3]| lab(rgb.map(srgb_to_linear));
        for (rgb, known) in [
            ([255, 0, 0], [53.2, 80.1, 67.2]),
            ([128, 128, 128], [53.6, 0.0, 0.0]),
        ] {
            for (a, b) in of(rgb).iter().zip(known) {
                assert!((a - b).abs() < 0.3, "{rgb:?}: {a} against {b}");
            }
        }
    }

    #[test]
    fn finds_nothing_when_all_looks_the_same() {
        for value in [0, 128, 255] {
            let rgb = vec![value; 160 * 90 * 3];
            assert_eq!(dough_mask(&rgb, 160, (0.5, 0.5)), Ok(None), "{value}");
        }
    }

    /// A dark spot on the dough is part of it; a second lump beside it isn't.
    #[test]
    fn fills_spots_and_ignores_other_lumps() {
        let mut rgb = photo(200.0, 180.0, 90.0);
        let other = photo(520.0, 180.0, 60.0);
        for y in 0..H {
            for x in 0..W {
                let i = 3 * (y * W + x);
                if x > 400 {
                    rgb[i..i + 3].copy_from_slice(&other[i..i + 3]);
                } else if (190..215).contains(&x) && (200..225).contains(&y) {
                    rgb[i..i + 3].fill(20);
                }
            }
        }
        let mask = dough_mask(&rgb, W, (0.28, 0.42)).unwrap().unwrap();
        let o = overlap(&mask, 200.0, 180.0, 90.0);
        assert!(o > 0.92, "overlap {o}");
        // The middle of the spot, at 4 photo pixels per mask pixel.
        assert!(mask.inside[53 * mask.width + 50]);
    }

    #[test]
    fn grid_operations() {
        let grid = Grid { w: 6, h: 5 };
        let read = |s: &str| s.chars().filter(|c| *c != ' ').map(|c| c == '#').collect();
        let ring: Vec<bool> = read("#.... . .###.. .#.#.. .###.. ......");
        let filled: Vec<bool> = read("#..... .###.. .###.. .###.. ......");
        assert_eq!(grid.fill_holes(&ring), filled);
        let block: Vec<bool> = read("...... .###.. .###.. .###.. ......");
        assert_eq!(grid.connected(&filled, [14]), block);
        let centre: Vec<bool> = read("...... ...... ..#... ...... ......");
        assert_eq!(grid.erode(&block, 1), centre);
        let cross: Vec<bool> = read("...... ..#... .###.. ..#... ......");
        assert_eq!(grid.grow(&centre, 1), cross);
        // The image edge doesn't eat into a region that touches it.
        assert_eq!(grid.erode(&[true; 30], 3), [true; 30]);
        // Growing doesn't wrap from one row to the next.
        let edge: Vec<bool> = read(".....# ...... ...... ...... ......");
        let grown: Vec<bool> = read("....## .....# ...... ...... ......");
        assert_eq!(grid.grow(&edge, 1), grown);
    }

    #[test]
    fn long_images_are_shrunk_too() {
        let rgb = vec![90; 16 * 40_000 * 3];
        let (small, grid) = shrink(rgb.as_chunks::<3>().0, 16);
        assert_eq!((grid.w, grid.h, small.len()), (1, 2500, 2500));
    }

    #[test]
    fn rejects_bad_input() {
        let rgb = photo(300.0, 170.0, 100.0);
        assert_eq!(dough_mask(&rgb, W, (1.0, 0.5)), Ok(None));
        assert_eq!(dough_mask(&rgb, W, (f32::NAN, 0.5)), Ok(None));
        for (image, width) in [
            (&rgb[1..], W),
            (&rgb[..], W + 1),
            (&rgb[..], 0),
            (&[][..], W),
        ] {
            assert!(dough_mask(image, width, (0.5, 0.5)).is_err());
        }
    }

    proptest! {
        #![proptest_config(ProptestConfig::with_cases(48))]
        #[test]
        fn never_panics(
            w in 16_usize..400, h in 16_usize..60, u in 0.0_f32..1.0, v in 0.0_f32..1.0,
            pixels in prop::collection::vec(any::<u8>(), 400 * 60 * 3),
        ) {
            if let Some(m) = dough_mask(&pixels[..w * h * 3], w, (u, v)).unwrap() {
                prop_assert_eq!(m.inside.len(), m.width * m.height);
            }
        }
    }
}
