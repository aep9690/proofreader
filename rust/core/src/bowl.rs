//! The inside of a round bowl, and how much of a scan's volume is really dough.
//!
//! [`crate::DoughScan`] measures from the dough's top down to the counter. Here the bowl's inside
//! is taken off again, and so is the air between the wall and the rounded underside of dough that
//! doesn't reach it. That air can't be seen, so it is estimated, with a range.

use std::f64::consts::{FRAC_PI_2, PI, TAU};

use crate::CoreError;
use crate::geometry::solve3;
use crate::grid::Grid;
use crate::scan::{CELL_M, DoughVolume, HeightMap};

/// Reading errors to expect: a ruler in water, a ruler across the rim, and a kitchen scale.
const DEPTH_ERROR_M: f64 = 0.001;
const WIDTH_ERROR_M: f64 = 0.003;
const WEIGHT_ERROR_M3: f64 = 3e-6;
/// A reading this far from the fitted bowl is a mistake.
const MAX_MISS_M: f64 = 0.006;
/// Water steps needed to fit a bowl.
const MIN_STEPS: usize = 3;

/// Directions in which the dough's edge is looked at.
const SECTORS: usize = 24;
/// Edge this close above the wall counts as touching it.
const TOUCHING_M: f64 = 0.015;
/// Dough this far outside the bowl means the bowl is wrong, or in the wrong place.
const MAX_OUTSIDE_M: f64 = 0.015;
/// An edge higher above the bowl than this isn't resting on it. Dough shaped into a tight ball can
/// be widest 7 cm up, and errors in its outline make that seem 2 cm more.
const MAX_CLEAR_M: f64 = 0.1;
/// The water's surface can have a radius this much larger than the rim's before the sizes contradict each
/// other: reading errors, and a rim that is rolled inwards.
const MAX_BULGE_M: f64 = 0.02;
/// How wide the hidden side curves in, relative to its height: a circle is the best guess, and
/// a curve twice as wide the most air to expect.
const LIKELY_CURVE: f64 = 1.0;
const WIDEST_CURVE: f64 = 2.0;

/// Water in a bowl.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WaterStep {
    /// All the water in the bowl so far, grams (1 g = 1 mL).
    pub grams: f64,
    /// Its depth in the middle, m.
    pub depth_m: f64,
}

/// The inside of a round bowl standing on the counter.
///
/// The area of its cross-section is a quadratic function of the height. That covers cones,
/// spheres, ellipsoids and paraboloids, with or without a flat bottom, and can't follow reading
/// errors the way a free curve would.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Bowl {
    /// Inside bottom above the counter, m.
    base_m: f64,
    /// Height above the bottom up to which `area` was fitted, m.
    top_m: f64,
    /// Area at the bottom (m²), and how fast it grows there and at `top_m` (m² per m).
    area: [f64; 3],
    rim_radius_m: f64,
    rim_height_m: Option<f64>,
}

/// Dough in a bowl, from [`Bowl::dough_volume`].
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BowlVolume {
    /// Volume of the dough, m³.
    pub volume_m3: f64,
    /// The least and the most it can reasonably be, given that the air under the dough's edge
    /// can't be seen. Errors in the scan and in the bowl's sizes come on top.
    pub range_m3: [f64; 2],
    /// The bowl's centre that was used: x, z in the world frame.
    pub centre: [f32; 2],
    /// Share of the dough's edge that is at the bowl's wall (0 to 1).
    pub touching: f64,
}

impl Bowl {
    /// A bowl from at least three water steps, in the order they were poured. `depth_m` is the
    /// inside depth from rim to bottom, if known; it makes the part above the water certain.
    ///
    /// # Errors
    /// [`CoreError::InvalidBowl`] if the numbers can't belong to one round bowl.
    pub fn from_water(
        steps: &[WaterStep],
        rim_width_m: f64,
        depth_m: Option<f64>,
        base_height_m: f64,
    ) -> Result<Self, CoreError> {
        check_sizes(rim_width_m, depth_m, base_height_m)?;
        if steps.len() < MIN_STEPS {
            return invalid("it needs at least 3 water steps");
        }
        let mut before = WaterStep {
            grams: 0.0,
            depth_m: 0.0,
        };
        for step in steps {
            // Written so that NaN fails too.
            if !(step.grams > before.grams && step.depth_m > before.depth_m) {
                return invalid("weight and depth must both increase with every water step");
            }
            before = *step;
        }
        if !(before.grams < 20_000.0 && before.depth_m < 0.4) {
            return invalid("the water is more than 20 kg or 40 cm deep");
        }
        if depth_m.is_some_and(|d| before.depth_m > d + 2.0 * DEPTH_ERROR_M) {
            return invalid("the water is deeper than the bowl");
        }
        let rim_area = circle(rim_width_m / 2.0);
        if before.grams * 1e-6 > rim_area * (before.depth_m + 2.0 * DEPTH_ERROR_M) * 1.05 {
            return invalid("this much water doesn't fit at this depth and rim width");
        }

        let mut bowl = Self {
            base_m: base_height_m,
            top_m: depth_m.unwrap_or(0.0).max(before.depth_m),
            area: [rim_area, 0.0, 0.0],
            rim_radius_m: rim_width_m / 2.0,
            rim_height_m: depth_m,
        };
        let mut surface_radius = None;
        // How much a wrong depth matters depends on the area there, so repeat with a better one.
        for _ in 0..8 {
            let mut rows: Vec<Row> = steps
                .iter()
                .map(|s| Row {
                    factors: bowl.volume_factors(s.depth_m),
                    value: s.grams * 1e-6,
                    error: (DEPTH_ERROR_M * bowl.area_at(s.depth_m)).hypot(WEIGHT_ERROR_M3),
                })
                .collect();
            let mut fitted = fit(&rows);
            surface_radius = fitted.map(|area| Self { area, ..bowl }.radius_at(before.depth_m));
            let too_wide = |area: [f64; 3]| Self { area, ..bowl }.area_at(bowl.top_m) > rim_area;
            if depth_m.is_some() || fitted.is_some_and(too_wide) {
                rows.push(Row {
                    factors: bowl.area_factors(bowl.top_m),
                    value: rim_area,
                    error: PI * rim_width_m / 2.0 * WIDTH_ERROR_M,
                });
                fitted = fit(&rows);
            }
            let Some(area) = fitted else {
                return invalid("no round bowl fits these water steps");
            };
            bowl.area = area;
        }
        let rim_radius = rim_width_m / 2.0;
        if surface_radius.is_some_and(|r| r < rim_radius / 2.0) {
            return invalid(
                "the water steps give a bowl far narrower than its rim: weights must be in grams",
            );
        }
        if surface_radius.is_some_and(|r| r > rim_radius + MAX_BULGE_M) {
            return invalid("the water steps give a bowl far wider than its rim");
        }
        for step in steps {
            let miss = bowl.volume_to(step.depth_m) - step.grams * 1e-6;
            if miss.abs() / bowl.area_at(step.depth_m) > MAX_MISS_M {
                return Err(CoreError::InvalidBowl(format!(
                    "the step at {:.0} g doesn't fit the others",
                    step.grams
                )));
            }
        }
        if depth_m.is_some_and(|d| (bowl.radius_at(d) - rim_radius).abs() > 0.015) {
            return invalid("the rim width doesn't fit the water steps");
        }
        Ok(bowl)
    }

    /// A bowl from ruler sizes: the width inside the rim, the width of the flat inside bottom (0
    /// if it is round), the inside depth, and the bottom's height above the counter. The wall's
    /// curve is a guess, halfway between a cone and a sphere.
    ///
    /// # Errors
    /// [`CoreError::InvalidBowl`] for sizes no bowl has.
    pub fn from_ruler(
        rim_width_m: f64,
        base_width_m: f64,
        depth_m: f64,
        base_height_m: f64,
    ) -> Result<Self, CoreError> {
        check_sizes(rim_width_m, Some(depth_m), base_height_m)?;
        if !(0.0..=rim_width_m).contains(&base_width_m) {
            return invalid("the bottom must not be wider than the rim");
        }
        let [bottom, rim] = [base_width_m, rim_width_m].map(|w| circle(w / 2.0));
        let growth = (rim - bottom) / depth_m;
        Ok(Self {
            base_m: base_height_m,
            top_m: depth_m,
            area: [bottom, 1.3 * growth, 0.7 * growth],
            rim_radius_m: rim_width_m / 2.0,
            rim_height_m: Some(depth_m),
        })
    }

    /// Inside radius at a height above the bowl's bottom, m.
    #[must_use]
    pub fn radius_at(&self, height_m: f64) -> f64 {
        (self.area_at(height_m) / PI).sqrt()
    }

    /// Volume inside the bowl up to a height above its bottom, m³.
    #[must_use]
    pub fn volume_to(&self, height_m: f64) -> f64 {
        let h = height_m.max(0.0);
        let inside = h.min(self.top_m);
        let above = h - inside;
        dot(self.volume_factors(inside), self.area)
            + above * (self.area_at(self.top_m) + self.area_at(h)) / 2.0
    }

    /// Height of the inside surface above the counter at a distance from the bowl's centre, m.
    /// Outside the rim it stays at the rim's height, if that is known.
    #[must_use]
    pub fn height_at(&self, radius_m: f64) -> f64 {
        let [bottom, low, high] = self.area;
        let more = circle(radius_m) - bottom;
        if more <= 0.0 {
            return self.base_m;
        }
        let beyond = circle(radius_m) - self.area_at(self.top_m);
        let height = if beyond > 0.0 {
            self.top_m + beyond / self.growth_above()
        } else {
            // Of the two ways to write a quadratic's root, the one without a division by zero.
            let bend = (high - low) / (2.0 * self.top_m);
            let root = (low * low + 4.0 * bend * more).max(0.0).sqrt();
            (2.0 * more / (low + root)).min(self.top_m)
        };
        self.base_m + self.rim_height_m.map_or(height, |rim| height.min(rim))
    }

    /// Height of the rim above the counter, m; a guess if the inside depth isn't known.
    pub(crate) fn rim_height(&self) -> f64 {
        self.height_at(self.rim_radius_m)
    }

    /// Takes the bowl, and the air between it and the dough, off a scanned volume.
    ///
    /// `centre` is the bowl's centre (x, z in the world frame). Without it, the bowl is taken to be
    /// centred on the dough: a few millimetres hardly matter, because what one side gains the
    /// other loses, but dough leaning on one side of the bowl can come out about 8 % too large.
    ///
    /// # Errors
    /// [`CoreError::BowlMismatch`] if the dough can't lie in this bowl, or
    /// [`CoreError::DoughFloats`] if it is too far above it.
    pub fn dough_volume(
        &self,
        dough: &DoughVolume,
        centre: Option<[f32; 2]>,
    ) -> Result<BowlVolume, CoreError> {
        let top = Top::new(dough).ok_or(CoreError::NoDough)?;
        let [middle_x, middle_z] = top.middle;
        let [cx, cz] = match centre {
            Some([x, z]) => [f64::from(x) - middle_x, f64::from(z) - middle_z],
            None => [0.0; 2],
        };
        if !(cx.is_finite() && cz.is_finite()) {
            return Err(CoreError::BowlMismatch);
        }
        let bowl_at = |x: f64, z: f64| self.height_at((x - cx).hypot(z - cz));

        let gap = |e: &Edge| e.height - bowl_at(e.reach * e.along[0], e.reach * e.along[1]);
        let gaps: Vec<f64> = top.edges.iter().map(gap).collect();
        #[allow(clippy::cast_precision_loss)] // at most 24 edges and 112 x 112 squares
        let share = |count: usize, of: usize| count as f64 / of.max(1) as f64;
        let through_wall = |e: &&Edge| {
            let [x, z] = e.along.map(|a| a * e.reach);
            (x - cx).hypot(z - cz) > self.radius_at(e.height - self.base_m) + MAX_OUTSIDE_M
        };
        let through = top.edges.iter().filter(through_wall).count();
        let floating = gaps.iter().filter(|&&g| g > MAX_CLEAR_M).count();
        let far = self.rim_radius_m + MAX_OUTSIDE_M;
        let outside = top
            .cells
            .iter()
            .filter(|c| (c.x - cx).hypot(c.z - cz) > far);
        if share(through, gaps.len()) > 0.5 || share(outside.count(), top.cells.len()) > 0.05 {
            return Err(CoreError::BowlMismatch);
        }

        if share(floating, gaps.len()) > 0.5 {
            return Err(CoreError::DoughFloats);
        }

        // The volume above the bowl's surface, then less the air for each guess at the hidden side.
        let mut under = 0.0;
        let [mut air, mut most_air] = [0.0; 2];
        let sides: Vec<[Side; 2]> = top
            .edges
            .iter()
            .map(|e| [LIKELY_CURVE, WIDEST_CURVE].map(|curve| Side::new(e, curve, self, &bowl_at)))
            .collect();
        for cell in &top.cells {
            let bowl = bowl_at(cell.x, cell.z);
            under += bowl;
            let reach = cell.x.hypot(cell.z);
            if let Some([likely, widest]) = sides.get(cell.edge) {
                air += (likely.height_at(reach) - bowl).max(0.0);
                most_air += (widest.height_at(reach) - bowl).max(0.0);
            }
        }
        let volume = |under: f64| dough.volume_m3 - under * top.cell_area;
        let (likely, least) = (volume(under + air), volume(under + most_air));
        if least.is_nan() || likely <= 0.0 {
            return Err(CoreError::BowlMismatch);
        }
        let touching = gaps.iter().filter(|&&g| g < TOUCHING_M).count();
        #[allow(clippy::cast_possible_truncation)] // metres; f32 is plenty
        Ok(BowlVolume {
            volume_m3: likely,
            range_m3: [least.clamp(0.0, likely), volume(under)],
            centre: [(cx + middle_x) as f32, (cz + middle_z) as f32],
            touching: share(touching, gaps.len()),
        })
    }

    /// Cross-section at a height above the bottom, m².
    fn area_at(&self, height: f64) -> f64 {
        let h = height.max(0.0);
        dot(self.area_factors(h.min(self.top_m)), self.area)
            + (h - self.top_m).max(0.0) * self.growth_above()
    }

    /// Growth of the area above `top_m`: as at `top_m`, but never so slow that a few millimetres
    /// more radius would take the wall up without limit.
    fn growth_above(&self) -> f64 {
        self.area[2].max(circle(self.rim_radius_m) / (4.0 * self.top_m))
    }

    /// `area_factors(h) · area` is the cross-section at `h`, up to `top_m`.
    fn area_factors(&self, h: f64) -> [f64; 3] {
        let bend = h * h / (2.0 * self.top_m);
        [1.0, h - bend, bend]
    }

    /// `volume_factors(h) · area` is the volume up to `h`, up to `top_m`.
    fn volume_factors(&self, h: f64) -> [f64; 3] {
        let bend = h * h * h / (6.0 * self.top_m);
        [h, h * h / 2.0 - bend, bend]
    }
}

fn invalid<T>(why: &str) -> Result<T, CoreError> {
    Err(CoreError::InvalidBowl(why.to_owned()))
}

fn check_sizes(rim: f64, depth: Option<f64>, base_height: f64) -> Result<(), CoreError> {
    if !(0.05..=0.6).contains(&rim) {
        return invalid("the rim must be 5 to 60 cm wide");
    }
    if depth.is_some_and(|d| !(0.01..=0.4).contains(&d)) {
        return invalid("the inside must be 1 to 40 cm deep");
    }
    if !(0.0..=0.1).contains(&base_height) {
        return invalid("the inside bottom must be 0 to 10 cm above the counter");
    }
    Ok(())
}

fn circle(radius: f64) -> f64 {
    PI * radius * radius
}

fn dot(a: [f64; 3], b: [f64; 3]) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

/// One measurement: `factors` · unknowns = `value`, give or take `error`.
struct Row {
    factors: [f64; 3],
    value: f64,
    error: f64,
}

/// Least squares with unknowns that are at least 0, so the bowl never gets narrower upwards. Tries
/// every choice of unknowns to leave at 0.
fn fit(rows: &[Row]) -> Option<[f64; 3]> {
    let mut best: Option<(f64, [f64; 3])> = None;
    for used in 1..8_u8 {
        let mut m = [[0.0; 3]; 3];
        let mut r = [0.0; 3];
        let uses = [1, 2, 4].map(|bit| used & bit != 0);
        for row in rows {
            let weight = 1.0 / (row.error * row.error);
            let [a, b, c] = row.factors;
            let [ua, ub, uc] = uses.map(|u| if u { 1.0 } else { 0.0 });
            let factors = [a * ua, b * ub, c * uc];
            for ((cells, ri), x) in m.iter_mut().zip(&mut r).zip(factors) {
                for (cell, y) in cells.iter_mut().zip(factors) {
                    *cell += weight * x * y;
                }
                *ri += weight * x * row.value;
            }
        }
        // An unknown left out gets the equation x = 0.
        let [[aa, ..], [_, bb, _], [.., cc]] = &mut m;
        for (diagonal, _) in [aa, bb, cc].into_iter().zip(uses).filter(|(_, u)| !u) {
            *diagonal = 1.0;
        }
        let Some(x) = solve3(m, r).filter(|x| x.iter().all(|v| *v >= 0.0)) else {
            continue;
        };
        let miss = |row: &Row| ((dot(row.factors, x) - row.value) / row.error).powi(2);
        let cost: f64 = rows.iter().map(miss).sum();
        if cost.is_finite() && best.is_none_or(|(least, _)| cost < least) {
            best = Some((cost, x));
        }
    }
    best.map(|(_, x)| x)
}

/// The dough's top. Positions are relative to the middle of the dough.
struct Top {
    /// In the world frame: x, z.
    middle: [f64; 2],
    cells: Vec<Cell>,
    edges: Vec<Edge>,
    /// Counter area per cell, m².
    cell_area: f64,
}

/// A square of the height map.
struct Cell {
    x: f64,
    z: f64,
    /// Index of the edge in its direction.
    edge: usize,
}

/// The dough's edge in one direction.
struct Edge {
    /// Unit vector from the middle: x, z.
    along: [f64; 2],
    /// Distance from the middle, m.
    reach: f64,
    /// Height above the counter, m.
    height: f64,
}

impl Top {
    #[allow(
        clippy::cast_precision_loss,
        clippy::cast_possible_truncation,
        clippy::cast_sign_loss
    )] // a map of 112 x 112 squares and 24 sectors
    fn new(dough: &DoughVolume) -> Option<Self> {
        const N: usize = HeightMap::N;
        let range = |axis: fn(&[f32; 3]) -> f32| {
            let values = dough.points.iter().map(axis);
            let ends = (f32::INFINITY, f32::NEG_INFINITY);
            values.fold(ends, |(low, high), v| (low.min(v), high.max(v)))
        };
        let (x, z) = (range(|p| p[0]), range(|p| p[2]));
        let about = [f32::midpoint(x.0, x.1), 0.0, f32::midpoint(z.0, z.1)];
        let map = HeightMap::new(&dough.points, about)?;
        let cell = f64::from(CELL_M);
        let centre_of = |i: usize| (i as f64 + 0.5 - N as f64 / 2.0) * cell;
        let filled: Vec<bool> = map.cells.iter().map(Option::is_some).collect();
        let squares: Vec<(usize, f64, f64, f64)> = map
            .cells
            .iter()
            .enumerate()
            .filter_map(|(i, h)| Some((i, centre_of(i % N), centre_of(i / N), f64::from((*h)?))))
            .collect();
        let count = squares.len() as f64;
        let middle_x = squares.iter().map(|s| s.1).sum::<f64>() / count;
        let middle_z = squares.iter().map(|s| s.2).sum::<f64>() / count;
        let sector = |x: f64, z: f64| {
            let turn = z.atan2(x) / TAU + 1.0; // 0.5 to 1.5
            (turn * SECTORS as f64) as usize % SECTORS
        };

        let grid = Grid { w: N, h: N };
        let mut rims: Vec<Vec<(f64, f64)>> = vec![Vec::new(); SECTORS];
        for &(i, x, z, height) in &squares {
            let inner = |j: usize| filled.get(j) == Some(&true);
            if grid.neighbours(i).any(|j| !inner(j)) {
                let (x, z) = (x - middle_x, z - middle_z);
                if let Some(rim) = rims.get_mut(sector(x, z)) {
                    rim.push((x.hypot(z), height));
                }
            }
        }
        // A sector may have no edge in it; its squares then use the next one that has.
        let mut edges = Vec::new();
        let mut edge_of = vec![None; SECTORS];
        for (i, rim) in rims.iter().enumerate() {
            let reach = median(rim.iter().map(|r| r.0));
            let height = median(rim.iter().map(|r| r.1));
            if let Some((reach, height)) = reach.zip(height) {
                let (sin, cos) = ((i as f64 + 0.5) / SECTORS as f64 * TAU).sin_cos();
                if let Some(slot) = edge_of.get_mut(i) {
                    *slot = Some(edges.len());
                }
                edges.push(Edge {
                    along: [cos, sin],
                    // The dough ends about half a square beyond the middle of the last one.
                    reach: reach + cell / 2.0,
                    height,
                });
            }
        }
        let next_edge = |s: usize| {
            let mut turn = edge_of.iter().cycle().skip(s).take(SECTORS);
            turn.find_map(|e| *e)
        };
        let cells = squares
            .iter()
            .map(|&(_, x, z, _)| {
                let (x, z) = (x - middle_x, z - middle_z);
                let edge = next_edge(sector(x, z))?;
                Some(Cell { x, z, edge })
            })
            .collect::<Option<Vec<Cell>>>()?;
        Some(Self {
            middle: [
                f64::from(about[0]) + middle_x,
                f64::from(about[2]) + middle_z,
            ],
            cells,
            edges,
            // The same area as in the scan, whose squares may lie differently.
            cell_area: dough.footprint_m2 / count,
        })
    }
}

fn median(values: impl Iterator<Item = f64>) -> Option<f64> {
    let mut values: Vec<f64> = values.collect();
    values.sort_unstable_by(f64::total_cmp);
    values.get(values.len() / 2).copied()
}

/// The dough's hidden side in one direction: a quarter of an ellipse from its widest point down to
/// where it touches the bowl. Inside that, dough lies on the bowl.
struct Side {
    reach: f64,
    height: f64,
    /// The quarter ellipse's width and height.
    size: [f64; 2],
    /// Distance from the middle to where the dough leaves the bowl.
    contact: f64,
}

impl Side {
    /// The largest curve that stays above the bowl.
    fn new(edge: &Edge, curve: f64, bowl: &Bowl, bowl_at: &impl Fn(f64, f64) -> f64) -> Self {
        const SAMPLES: u8 = 24;
        let side = |tall: f64, contact: f64| Self {
            reach: edge.reach,
            height: edge.height,
            size: [(curve * tall).min(edge.reach), tall],
            contact,
        };
        // Least distance above the bowl, and where that is.
        let clearance = |tall: f64| {
            let side = side(tall, 0.0);
            let mut least = (f64::INFINITY, edge.reach);
            for i in 0..=SAMPLES {
                let x = (f64::from(i) / f64::from(SAMPLES) * FRAC_PI_2).sin();
                let at = edge.reach - side.size[0] * (1.0 - x);
                let above = side.height_at(at) - bowl_at(at * edge.along[0], at * edge.along[1]);
                if above < least.0 {
                    least = (above, at);
                }
            }
            least
        };
        let (mut fits, mut too_tall) = (0.0, (edge.height - bowl.base_m).max(0.0));
        for _ in 0..24 {
            let tall = f64::midpoint(fits, too_tall);
            if clearance(tall).0 >= 0.0 {
                fits = tall;
            } else {
                too_tall = tall;
            }
        }
        side(fits, clearance(fits).1)
    }

    /// Height of the underside above the counter; meaningless (minus infinity) where the dough
    /// lies on the bowl.
    fn height_at(&self, reach: f64) -> f64 {
        let [wide, tall] = self.size;
        if tall <= 0.0 || reach < self.contact {
            return f64::NEG_INFINITY;
        }
        let x = (1.0 - (self.reach - reach) / wide).clamp(0.0, 1.0);
        self.height - tall * (1.0 - x * x).sqrt()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use approx::assert_relative_eq;
    use proptest::prelude::*;

    mod rise;

    const DEPTH: f64 = 0.11;
    const RIM: f64 = 0.26;
    const BASE: f64 = 0.004;
    const STEPS: [f64; 8] = [250., 500., 750., 1000., 1500., 2000., 2500., 3000.];

    type Shape = (&'static str, fn(f64) -> f64);

    /// Made-up bowls: inside radius (cm) at a share of the depth. All have a 26 cm rim.
    const SHAPES: [Shape; 6] = [
        ("cone", |u| 6.0 + 7.0 * u),
        ("sphere", |u| {
            (169.0 - (12.0 - 11.0 * u).powi(2)).sqrt() * 13.0 / 168_f64.sqrt()
        }),
        ("round wall", |u| {
            5.0 + 8.0 * (1.0 - (1.0 - u).powi(2)).sqrt()
        }),
        ("steep", |u| 7.0 + 6.0 * u.powf(0.6)),
        ("round corner", |u| {
            let corner = (1.0 - u / 0.3).max(0.0);
            6.0 + 3.0 * (1.0 - corner * corner).sqrt() + 4.0 * (u - 0.3).max(0.0) / 0.7
        }),
        // Like a deep steel mixing bowl: small flat bottom, round corner, nearly upright wall.
        ("steel", |u| {
            let corner = (1.0 - u / 0.45).max(0.0);
            5.0 + 6.5 * (1.0 - corner * corner).sqrt() + 1.5 * (u - 0.45).max(0.0) / 0.55
        }),
    ];

    /// Repeatable pseudo-random numbers.
    struct Noise(u64);

    impl Noise {
        #[allow(clippy::cast_precision_loss)]
        fn uniform(&mut self) -> f64 {
            self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
            let mut x = self.0;
            x = (x ^ (x >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
            x = (x ^ (x >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
            ((x ^ (x >> 31)) >> 11) as f64 / 2_f64.powi(53)
        }

        fn normal(&mut self, spread: f64) -> f64 {
            let size = (-2.0 * (1.0 - self.uniform()).ln()).sqrt();
            spread * size * (TAU * self.uniform()).cos()
        }
    }

    /// The true bowl: radius and volume at every 0.1 mm of height above the bottom.
    struct Real {
        radius: Vec<f64>,
        volume: Vec<f64>,
    }

    const FINE: f64 = 1e-4;

    #[allow(
        clippy::cast_precision_loss,
        clippy::cast_possible_truncation,
        clippy::cast_sign_loss
    )]
    impl Real {
        fn new(shape: fn(f64) -> f64) -> Self {
            Self::with_depth(shape, 1100)
        }

        /// `depth` in steps of 0.1 mm.
        fn with_depth(shape: fn(f64) -> f64, depth: u16) -> Self {
            let radius: Vec<f64> = (0..=depth)
                .map(|i| shape(f64::from(i) / f64::from(depth)) / 100.0)
                .collect();
            let mut sum = 0.0;
            let slices = radius.windows(2).map(|r| {
                sum += FINE * (circle(r[0]) + circle(r[1])) / 2.0;
                sum
            });
            let volume = std::iter::once(0.0).chain(slices).collect();
            Self { radius, volume }
        }

        /// Above the counter.
        fn height_at(&self, r: f64) -> f64 {
            BASE + self.radius.partition_point(|x| *x < r) as f64 * FINE
        }

        fn radius_at(&self, h: f64) -> f64 {
            self.radius[((h / FINE) as usize).min(self.radius.len() - 1)]
        }

        fn water(&self, noise: &mut Noise, depth_error: f64) -> Vec<WaterStep> {
            let full = self.volume.last().unwrap();
            let steps = STEPS.iter().filter(|g| **g * 1e-6 < 0.95 * full);
            steps
                .map(|grams| {
                    let depth = self.volume.partition_point(|v| *v < grams * 1e-6) as f64 * FINE;
                    let read = depth + noise.normal(depth_error);
                    WaterStep {
                        grams: grams + noise.normal(3.0),
                        // A ruler has 1 mm marks.
                        depth_m: (read * 1000.0).round() / 1000.0,
                    }
                })
                .collect()
        }
    }

    /// Errors of a scan: per point, of the counter's height, and of the dough's outline, m.
    #[derive(Clone, Copy)]
    struct ScanErrors {
        point: f64,
        counter: f64,
        outline: f64,
    }

    const EXACT: ScanErrors = ScanErrors {
        point: 0.0,
        counter: 0.0,
        outline: 0.0,
    };
    const TYPICAL: ScanErrors = ScanErrors {
        point: 0.004,
        counter: 0.0015,
        outline: 0.002,
    };

    #[derive(Clone, Copy)]
    struct Dough {
        /// Radius and height of the widest part, and height of the dome above that.
        wide: f64,
        widest_at: f64,
        dome: f64,
        /// Exponent of the underside: 2 is an ellipse, more is flatter.
        curve: f64,
        /// Distance from the bowl's centre.
        aside: f64,
    }

    impl Dough {
        /// Scans the dough. Also returns its true volume.
        fn scan(&self, bowl: &Real, errors: ScanErrors, noise: &mut Noise) -> (DoughVolume, f64) {
            const STEP: f64 = 0.002;
            let counter = noise.normal(errors.counter);
            let grown = noise.normal(errors.outline);
            let mut truth = 0.0;
            let mut points = Vec::new();
            let mut see = |x: f64, y: f64, z: f64| {
                #[allow(clippy::cast_possible_truncation)]
                points.push([0.3 + self.aside + x, y + counter, z - 0.2].map(|v| v as f32));
            };
            for i in -75..=75 {
                for j in -75..=75 {
                    let (x, z) = (f64::from(i) * STEP, f64::from(j) * STEP);
                    let s = x.hypot(z) / self.wide;
                    let top = self.widest_at + self.dome * (1.0 - (s * s).min(1.0)).sqrt();
                    // Dough can't be inside the wall.
                    if top < bowl.height_at((x + self.aside).hypot(z)) {
                        continue;
                    }
                    if s < 1.0 {
                        let round = (1.0 - s.powf(self.curve)).powf(1.0 / self.curve);
                        let under = self.widest_at - (self.widest_at - BASE) * round;
                        let under = under.max(bowl.height_at((x + self.aside).hypot(z)));
                        truth += (top - under).max(0.0) * STEP * STEP;
                    }
                    if x.hypot(z) < self.wide + grown {
                        see(x, top + noise.normal(errors.point), z);
                    }
                }
            }
            let map = HeightMap::new(&points, [0.3, 0.0, -0.2]).unwrap();
            let dough = DoughVolume {
                volume_m3: map.volume(),
                half_volumes_m3: [0.0; 2],
                footprint_m2: map.area(),
                height_m: self.widest_at + self.dome + counter,
                filled: 0.0,
                points,
            };
            (dough, truth)
        }
    }

    /// Dough that fills the bowl to `depth` above its bottom.
    fn filling(bowl: &Real, depth: f64) -> Dough {
        Dough {
            wide: bowl.radius_at(depth),
            widest_at: BASE + depth,
            dome: 0.03,
            curve: 1000.0,
            aside: 0.0,
        }
    }

    /// Freshly shaped dough, about a litre.
    const BALL: Dough = Dough {
        wide: 0.085,
        widest_at: BASE + 0.035,
        dome: 0.045,
        curve: 2.5,
        aside: 0.0,
    };

    /// How often each case with reading errors is simulated. `docs/SPIKE.md` has the results of
    /// `BOWL_TRIALS=200 cargo test --release -p proofreader-core bowl -- --nocapture`.
    fn trials() -> u32 {
        let set = std::env::var("BOWL_TRIALS").ok();
        set.and_then(|n| n.parse().ok()).unwrap_or(10)
    }

    /// Mean and spread of the volume's error, % of the true volume; the worst bowl of each.
    /// `readings` is the ruler's error, and `centre` what is known of the centre (x, z). Hardly
    /// any scan may be rejected.
    fn volume_errors(
        what: &str,
        dough: impl Fn(&Real) -> Dough,
        readings: f64,
        errors: ScanErrors,
        centre: Option<[f32; 2]>,
    ) -> (f64, f64) {
        let mut noise = Noise(1);
        let trials = if readings > 0.0 { trials() } else { 2 };
        let mut worst = (0.0_f64, 0.0_f64);
        let mut all_rejected = 0;
        for (name, shape) in SHAPES {
            let real = Real::new(shape);
            let dough = dough(&real);
            let (mut found, mut raw, mut rejected, mut clear) = (Vec::new(), 0.0, 0, 0);
            for _ in 0..trials {
                let (scan, truth) = dough.scan(&real, errors, &mut noise);
                let steps = real.water(&mut noise, readings);
                let base = BASE + noise.normal(readings);
                let bowl = Bowl::from_water(&steps, RIM, None, base);
                raw += 100.0 * (scan.volume_m3 / truth - 1.0) / f64::from(trials);
                match bowl.and_then(|b| b.dough_volume(&scan, centre)) {
                    Ok(v) => {
                        found.push(100.0 * (v.volume_m3 / truth - 1.0));
                        clear += u32::from(v.touching == 0.0);
                    }
                    Err(e) => {
                        eprintln!("{what}, {name}: {e}");
                        rejected += 1;
                    }
                }
            }
            let count = f64::from(u32::try_from(found.len()).unwrap().max(1));
            let mean = found.iter().sum::<f64>() / count;
            let squares: f64 = found.iter().map(|e| (e - mean).powi(2)).sum();
            let spread = (squares / count).sqrt();
            eprintln!(
                "{what}, {name}: {mean:+.1} % ± {spread:.1} %, without the bowl {raw:+.0} %, \
                 rejected {rejected} of {trials}, 0 % at the wall in {clear}"
            );
            worst = (worst.0.max(mean.abs()), worst.1.max(spread));
            all_rejected += rejected;
        }
        assert!(all_rejected * 200 <= 6 * trials, "{what}: rejected scans"); // 0.5 %
        worst
    }

    #[test]
    fn water_steps_give_the_bowl_despite_reading_errors() {
        let mut noise = Noise(3);
        for (name, shape) in SHAPES {
            let real = Real::new(shape);
            for known in [None, Some(DEPTH)] {
                for _ in 0..100 {
                    let steps = real.water(&mut noise, 0.001);
                    let bowl = Bowl::from_water(&steps, RIM, known, BASE).unwrap();
                    for h in [0.03, 0.05, 0.07] {
                        let miss = bowl.radius_at(h) - real.radius_at(h);
                        assert!(miss.abs() < 0.008, "{name} at {h}: {miss}");
                    }
                }
            }
        }
    }

    #[test]
    fn accepts_a_rim_rolled_inwards() {
        let mut noise = Noise(4);
        for (name, shape) in SHAPES {
            let real = Real::new(shape);
            for _ in 0..100 {
                // 5 mm all round.
                let bowl = Bowl::from_water(&real.water(&mut noise, 0.001), RIM - 0.01, None, BASE);
                assert!(bowl.is_ok(), "{name}: {bowl:?}");
            }
        }
    }

    #[test]
    fn radius_height_and_volume_agree() {
        let real = Real::new(SHAPES[0].1);
        let water = Bowl::from_water(&real.water(&mut Noise(1), 0.0), RIM, None, BASE).unwrap();
        let ruler = Bowl::from_ruler(RIM, 0.12, DEPTH, BASE).unwrap();
        assert_relative_eq!(ruler.radius_at(0.0), 0.06, epsilon = 1e-9);
        assert_relative_eq!(ruler.radius_at(DEPTH), 0.13, epsilon = 1e-9);
        assert_relative_eq!(ruler.height_at(0.2), BASE + DEPTH, epsilon = 1e-9);
        for bowl in [water, ruler] {
            assert_relative_eq!(bowl.height_at(0.0), BASE);
            let mut sum = 0.0;
            for i in 1..=105 {
                let h = f64::from(i) * 0.001;
                sum += circle(bowl.radius_at(h - 0.0005)) * 0.001;
                assert_relative_eq!(bowl.volume_to(h), sum, max_relative = 1e-3);
                let back = bowl.height_at(bowl.radius_at(h));
                assert_relative_eq!(back, BASE + h, epsilon = 1e-6);
            }
        }
    }

    #[test]
    fn dough_against_the_wall() {
        for depth in [0.04, 0.06, 0.08] {
            let dough = |bowl: &Real| filling(bowl, depth);
            let at = |what: &str| format!("{what}, filled to {depth} m");
            let (mean, _) = volume_errors(&at("exact"), dough, 0.0, EXACT, None);
            assert!(mean < 3.0);
            let (mean, spread) = volume_errors(&at("readings"), dough, 0.001, EXACT, None);
            assert!(mean < 5.0 && spread < 4.0);
            let aside = Some([0.303, -0.196]); // 5 mm from the true centre
            let (mean, _) = volume_errors(&at("centre"), dough, 0.0, EXACT, aside);
            assert!(mean < 6.0);
            let (mean, spread) = volume_errors(&at("everything"), dough, 0.001, TYPICAL, None);
            assert!(mean < 9.0 && spread < 9.0);
        }
    }

    #[test]
    fn dough_away_from_the_wall() {
        for curve in [2.0, 2.5, 4.0] {
            let dough = Dough { curve, ..BALL };
            let what = format!("ball, curve {curve}");
            let (mean, _) = volume_errors(&what, |_| dough, 0.0, EXACT, None);
            assert!(mean < 10.0);
            for (name, shape) in SHAPES {
                let real = Real::new(shape);
                let (scan, truth) = dough.scan(&real, EXACT, &mut Noise(1));
                let bowl = Bowl::from_water(&real.water(&mut Noise(1), 0.0), RIM, None, BASE);
                let v = bowl.unwrap().dough_volume(&scan, None).unwrap();
                let [low, high] = v.range_m3.map(|v| 100.0 * (v / truth - 1.0));
                eprintln!("{what}, {name}: range {low:+.1} to {high:+.1} %");
                assert!(low < 3.0 && high > 0.0);
            }
        }
        let what = "ball, everything";
        let (mean, spread) = volume_errors(what, |_| BALL, 0.001, TYPICAL, None);
        assert!(mean < 8.0 && spread < 10.0);
    }

    /// Tight, and as tall as it is wide.
    const SPHERE: Dough = Dough {
        wide: 0.065,
        widest_at: BASE + 0.065,
        dome: 0.065,
        curve: 2.0,
        aside: 0.0,
    };

    #[test]
    fn tall_dough_is_not_rejected() {
        for up in [0.04, 0.045, 0.05] {
            let dough = Dough {
                widest_at: BASE + up,
                ..BALL
            };
            let what = format!("ball widest {up} m up, everything");
            let (mean, spread) = volume_errors(&what, |_| dough, 0.001, TYPICAL, None);
            assert!(mean < 12.0 && spread < 10.0);
        }
        let (mean, spread) =
            volume_errors("tight sphere, everything", |_| SPHERE, 0.001, TYPICAL, None);
        assert!(mean < 15.0 && spread < 12.0);
    }

    fn lifted(scan: &DoughVolume, up: f32) -> DoughVolume {
        let mut scan = scan.clone();
        for p in &mut scan.points {
            p[1] += up;
        }
        scan.height_m += f64::from(up);
        scan.volume_m3 += f64::from(up) * scan.footprint_m2;
        scan
    }

    #[test]
    fn floating_dough_is_an_error() {
        for (name, shape) in SHAPES {
            let real = Real::new(shape);
            let steps = real.water(&mut Noise(1), 0.0);
            let bowl = Bowl::from_water(&steps, RIM, None, BASE).unwrap();
            for (what, dough) in [("ball", BALL), ("sphere", SPHERE)] {
                let (scan, truth) = dough.scan(&real, EXACT, &mut Noise(1));
                for mm in [-20_i8, 20, 40, 60, 80, 100] {
                    let wrong = lifted(&scan, f32::from(mm) / 1000.0);
                    match bowl.dough_volume(&wrong, None) {
                        Ok(v) => {
                            let error = 100.0 * (v.volume_m3 / truth - 1.0);
                            let wall = 100.0 * v.touching;
                            eprintln!(
                                "{what}, counter off {mm} mm, {name}: {error:+.0} %, wall {wall:.0} %"
                            );
                        }
                        Err(e) => eprintln!("{what}, counter off {mm} mm, {name}: {e}"),
                    }
                }
                let result = bowl.dough_volume(&lifted(&scan, 0.11), None);
                assert_eq!(result, Err(CoreError::DoughFloats), "{what}, {name}");
            }
        }
    }

    #[test]
    fn reports_the_wall_and_the_centre() {
        let real = Real::new(SHAPES[0].1);
        let bowl = Bowl::from_water(&real.water(&mut Noise(1), 0.0), RIM, None, BASE).unwrap();
        let (full, _) = filling(&real, 0.06).scan(&real, EXACT, &mut Noise(1));
        let v = bowl.dough_volume(&full, None).unwrap();
        assert!(v.touching > 0.9, "{}", v.touching);
        assert!((v.centre[0] - 0.3).hypot(v.centre[1] + 0.2) < 0.003);
        let v = bowl.dough_volume(&full, Some([0.304, -0.203])).unwrap();
        assert!((v.centre[0] - 0.304).hypot(v.centre[1] + 0.203) < 1e-6);

        let wide = Bowl::from_ruler(0.4, 0.3, DEPTH, BASE).unwrap();
        let v = wide.dough_volume(&full, None).unwrap();
        assert!(v.touching < 0.01, "{}", v.touching);
    }

    #[test]
    fn a_tilted_counter_scales_the_bowl_too() {
        let real = Real::new(SHAPES[0].1);
        let bowl = Bowl::from_ruler(RIM, 0.12, DEPTH, BASE).unwrap();
        let (level, _) = filling(&real, 0.06).scan(&real, EXACT, &mut Noise(1));
        // What `DoughScan` does for a tilt.
        let tilted = DoughVolume {
            volume_m3: level.volume_m3 * 1.04,
            footprint_m2: level.footprint_m2 * 1.04,
            ..level.clone()
        };
        let [a, b] = [level, tilted].map(|d| bowl.dough_volume(&d, None).unwrap().volume_m3);
        assert_relative_eq!(b, 1.04 * a, max_relative = 1e-9);
    }

    #[test]
    fn dough_leaning_on_one_side() {
        for (name, shape) in SHAPES {
            let real = Real::new(shape);
            let leaning = Dough {
                aside: real.radius_at(0.035) - 0.07,
                ..BALL
            };
            let (scan, truth) = leaning.scan(&real, EXACT, &mut Noise(1));
            let bowl = Bowl::from_water(&real.water(&mut Noise(1), 0.0), RIM, None, BASE).unwrap();
            let error = |centre| {
                let v = bowl.dough_volume(&scan, centre).unwrap();
                100.0 * (v.volume_m3 / truth - 1.0)
            };
            let (guessed, known) = (error(None), error(Some([0.3, -0.2])));
            let aside = leaning.aside * 1000.0;
            eprintln!("{aside:.0} mm aside, {name}: {guessed:+.1} %, centre known {known:+.1} %");
            assert!(guessed.abs() < 8.0 && known.abs() < 3.0);
        }
        // Wide and shallow, so there is room to lean.
        let real = Real::with_depth(|u| 16.0 * u.sqrt(), 700);
        let leaning = Dough {
            aside: real.radius_at(0.035) - 0.07,
            ..BALL
        };
        let (scan, truth) = leaning.scan(&real, EXACT, &mut Noise(1));
        let bowl = Bowl::from_water(&real.water(&mut Noise(1), 0.0), 0.32, None, BASE).unwrap();
        let error = 100.0 * (bowl.dough_volume(&scan, None).unwrap().volume_m3 / truth - 1.0);
        let aside = leaning.aside * 1000.0;
        eprintln!("{aside:.0} mm aside, wide and shallow: {error:+.1} %");
        assert!(error.abs() < 15.0);
    }

    #[test]
    fn ruler_sizes_are_a_rougher_guess() {
        for (name, shape) in SHAPES {
            let real = Real::new(shape);
            let bowl = Bowl::from_ruler(RIM, 2.0 * real.radius[0], DEPTH, BASE).unwrap();
            let error = |dough: Dough| {
                let (scan, truth) = dough.scan(&real, EXACT, &mut Noise(1));
                100.0 * (bowl.dough_volume(&scan, None).unwrap().volume_m3 / truth - 1.0)
            };
            let (ball, filled) = (error(BALL), error(filling(&real, 0.06)));
            eprintln!("ruler, {name}: ball {ball:+.1} %, filled {filled:+.1} %");
            assert!(ball.abs() < 8.0 && filled.abs() < 30.0);
        }
    }

    #[test]
    fn rejects_impossible_bowls() {
        let step = |grams, depth_m| WaterStep { grams, depth_m };
        let good = [step(500.0, 0.02), step(1000.0, 0.035), step(2000.0, 0.06)];
        assert!(Bowl::from_water(&good, 0.26, Some(0.11), 0.004).is_ok());
        let bad = |steps: &[WaterStep], rim, depth, base| {
            let result = Bowl::from_water(steps, rim, depth, base);
            assert!(
                matches!(result, Err(CoreError::InvalidBowl(_))),
                "{result:?}"
            );
        };
        bad(&good[..2], 0.26, None, 0.004);
        bad(&good, f64::NAN, None, 0.004);
        bad(&good, 0.13, None, 0.004); // the radius instead of the width
        bad(&good, 0.26, None, 0.4);
        bad(&good, 0.26, Some(0.05), 0.004); // shallower than the water
        bad(&good, 0.5, Some(0.07), 0.004); // much too wide a rim
        for (i, wrong) in [
            (0, step(-500.0, 0.02)),
            (1, step(1000.0, 0.02)),
            (1, step(400.0, 0.035)),
            (1, step(1000.0, 0.055)),
            (2, step(2000.0, f64::NAN)),
            (2, step(f64::INFINITY, 0.06)),
            (2, step(2000.0, 0.6)),
        ] {
            let mut steps = good;
            steps[i] = wrong;
            bad(&steps, 0.26, None, 0.004);
        }
        let why = |steps: &[WaterStep], rim, depth| {
            let result = Bowl::from_water(steps, rim, depth, 0.004);
            result.map_or_else(|e| e.to_string(), |_| String::new())
        };
        // Water steps of a narrow glass, with a rim much wider than it can have.
        let glass = [
            step(118.6, 0.03215),
            step(212.5, 0.0635),
            step(308.4, 0.0965),
        ];
        let error = why(&glass, 0.1087, Some(0.0999));
        assert!(error.contains("the rim width"), "{error}");
        for unit in [1000.0, 28.35, 453.6] {
            let steps = good.map(|s| step(s.grams / unit, s.depth_m));
            let error = why(&steps, 0.26, None);
            assert!(error.contains("in grams"), "{unit}: {error}");
            assert!(!why(&steps, 0.26, Some(0.11)).is_empty(), "{unit}");
        }
        // A bowl 28 cm wide, with a 20 cm rim typed in.
        let real = Real::new(|u| 4.0 + 10.0 * u);
        let error = why(&real.water(&mut Noise(1), 0.0), 0.2, None);
        assert!(error.contains("far wider than its rim"), "{error}");
        for (rim, base, depth) in [
            (0.26, 0.3, 0.1),
            (0.26, -0.1, 0.1),
            (0.26, 0.1, 0.0),
            (0.0, 0.0, 0.1),
        ] {
            assert!(Bowl::from_ruler(rim, base, depth, 0.004).is_err());
        }
    }

    #[test]
    fn rejects_dough_that_does_not_fit() {
        let real = Real::new(SHAPES[0].1);
        let (scan, _) = filling(&real, 0.06).scan(&real, EXACT, &mut Noise(1));
        let bowl = Bowl::from_ruler(RIM, 0.12, DEPTH, BASE).unwrap();
        assert!(bowl.dough_volume(&scan, None).is_ok());
        let small = Bowl::from_ruler(0.14, 0.08, DEPTH, BASE).unwrap();
        for (bowl, centre) in [
            (small, None),
            (bowl, Some([0.4, -0.2])),
            (bowl, Some([f32::NAN, 0.0])),
        ] {
            let result = bowl.dough_volume(&scan, centre);
            assert_eq!(result, Err(CoreError::BowlMismatch));
        }
        let mismatch = |bowl: Bowl, scan: &DoughVolume| {
            assert_eq!(bowl.dough_volume(scan, None), Err(CoreError::BowlMismatch));
        };
        // Narrower than the dough low down, though the rim is wide enough.
        mismatch(Bowl::from_ruler(0.3, 0.02, 0.3, BASE).unwrap(), &scan);
        // Only the rim is too narrow: the wall, extended upwards, would hold the dough.
        let tray = Bowl::from_ruler(0.15, 0.12, 0.02, BASE).unwrap();
        mismatch(tray, &lifted(&scan, 0.02));
        let empty = DoughVolume {
            points: Vec::new(),
            ..scan
        };
        assert_eq!(bowl.dough_volume(&empty, None), Err(CoreError::NoDough));
    }

    proptest! {
        #[test]
        fn never_panics_and_never_narrows(
            steps in prop::collection::vec((1.0..900.0_f64, 0.0005..0.03_f64), 0..9),
            rim in 0.04..0.4_f64,
            depth in prop::option::of(0.02..0.2_f64),
        ) {
            let mut sum = WaterStep { grams: 0.0, depth_m: 0.0 };
            let steps: Vec<WaterStep> = steps
                .iter()
                .map(|(grams, depth)| {
                    sum = WaterStep { grams: sum.grams + grams, depth_m: sum.depth_m + depth };
                    sum
                })
                .collect();
            if let Ok(bowl) = Bowl::from_water(&steps, rim, depth, 0.0) {
                let mut before = 0.0;
                for i in 0..100 {
                    let radius = bowl.radius_at(f64::from(i) * 0.002);
                    prop_assert!(radius.is_finite() && radius >= before);
                    before = radius;
                }
                prop_assert!(bowl.height_at(rim).is_finite());
            }
        }

        #[test]
        fn any_points_are_safe(points in prop::collection::vec(prop::array::uniform3(-0.4..0.4_f32), 0..300)) {
            let bowl = Bowl::from_ruler(0.26, 0.12, 0.11, 0.004).unwrap();
            let dough = DoughVolume {
                volume_m3: 0.001,
                half_volumes_m3: [0.0; 2],
                footprint_m2: 0.02,
                height_m: 0.1,
                filled: 0.0,
                points,
            };
            if let Ok(v) = bowl.dough_volume(&dough, None) {
                prop_assert!(v.volume_m3 > 0.0 && v.range_m3[0] <= v.volume_m3);
            }
        }
    }
}
