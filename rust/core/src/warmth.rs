//! Turns temperature readings into "effective hours": the time the dough would have needed at
//! [`REFERENCE_C`] to ferment as far.
//!
//! Fermentation speeds up by a factor [`Q10`] per 10 °C. Between two dough readings the dough's
//! temperature is interpolated. After the last one it is predicted: dough, bowl and air exchange
//! heat, each at a rate proportional to their difference.

use crate::CoreError;

/// Rates are quoted at this dough temperature, which is also assumed if nothing was measured.
pub(crate) const REFERENCE_C: f64 = 25.0;
/// Yeast growing in liquid: 2.0–2.2 from 25 to 35 °C; yeast in sugar water: 2.4. Not measured in
/// dough; to be learned from bakes. Sources: `docs/RISE_RESEARCH.md`.
const Q10: f64 = 2.0;
/// Yeast gets no faster above this.
const FASTEST_C: f64 = 38.0;
/// Readings outside this range are typing or sensor errors.
const PLAUSIBLE_C: std::ops::RangeInclusive<f64> = -10.0..=60.0;

/// Longest rise considered.
pub(crate) const HORIZON_H: f64 = 96.0;
const STEPS_PER_H: f64 = 60.0;

/// Heat exchange, per hour: how fast the first closes its temperature gap to the second. Rough
/// estimates for 1 kg of dough in a mixing bowl; a loaf in the oven's proof setting will differ.
const DOUGH_TO_AIR: f64 = 0.35;
const DOUGH_TO_BOWL: f64 = 0.5;
const BOWL_TO_DOUGH: f64 = 2.0;
const BOWL_TO_AIR: f64 = 3.0;

/// One temperature reading.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Reading {
    /// Hours since the first scan; negative before it.
    pub time_h: f64,
    /// Temperature, °C.
    pub celsius: f64,
}

/// What was measured; any of them may be empty.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Temperatures {
    /// Air around the bowl.
    pub ambient: Vec<Reading>,
    /// The bowl itself.
    pub bowl: Vec<Reading>,
    /// Inside the dough.
    pub dough: Vec<Reading>,
}

/// Effective hours for every minute since the first scan.
#[derive(Debug)]
pub(crate) struct Clock {
    hours: Vec<f64>,
}

impl Clock {
    #[allow(clippy::cast_possible_truncation, clippy::cast_sign_loss)] // a small positive constant
    pub(crate) fn new(temperatures: &Temperatures) -> Result<Self, CoreError> {
        let ambient = Series::new(&temperatures.ambient)?;
        let bowl = Series::new(&temperatures.bowl)?;
        let dough = Series::new(&temperatures.dough)?;

        let start = |s: &Series| s.at(0.0).or(s.last());
        let mut dough_c = start(&dough)
            .or(start(&bowl))
            .or(start(&ambient))
            .unwrap_or(REFERENCE_C);
        let mut bowl_c = start(&bowl).or(start(&ambient)).unwrap_or(dough_c);

        let steps = (HORIZON_H * STEPS_PER_H) as u32;
        let mut hours = Vec::with_capacity(steps as usize + 1);
        let mut total = 0.0;
        for step in 0..=steps {
            let t = f64::from(step) / STEPS_PER_H;
            dough_c = dough.at(t).unwrap_or(dough_c);
            bowl_c = bowl.at(t).unwrap_or(bowl_c);
            hours.push(total);
            total += Q10.powf((dough_c.min(FASTEST_C) - REFERENCE_C) / 10.0) / STEPS_PER_H;

            // Without an air reading, assume the air matches whatever it touches.
            let air = ambient.at(t).or(ambient.last());
            let (gap_dough, gap_bowl) = (
                air.map_or(0.0, |a| a - dough_c),
                air.map_or(0.0, |a| a - bowl_c),
            );
            let contact = bowl_c - dough_c;
            dough_c += (DOUGH_TO_AIR * gap_dough + DOUGH_TO_BOWL * contact) / STEPS_PER_H;
            bowl_c += (BOWL_TO_AIR * gap_bowl - BOWL_TO_DOUGH * contact) / STEPS_PER_H;
        }
        Ok(Self { hours })
    }

    /// Effective hours at `time_h` hours after the first scan (0 to [`HORIZON_H`]).
    #[allow(clippy::cast_possible_truncation, clippy::cast_sign_loss)] // clamped to 0 or more
    pub(crate) fn effective(&self, time_h: f64) -> f64 {
        let position = (time_h * STEPS_PER_H).clamp(0.0, HORIZON_H * STEPS_PER_H);
        let i = position.floor() as usize;
        let low = self.hours.get(i).copied().unwrap_or(0.0);
        let high = self.hours.get(i + 1).copied().unwrap_or(low);
        low + (high - low) * position.fract()
    }

    /// The time at which `effective` hours are reached; `None` beyond the horizon.
    #[allow(clippy::cast_precision_loss)] // a few thousand steps
    pub(crate) fn time_at(&self, effective: f64) -> Option<f64> {
        let after = self.hours.partition_point(|&h| h < effective);
        let high = *self.hours.get(after)?;
        let Some(before) = after.checked_sub(1) else {
            return Some(0.0);
        };
        let low = *self.hours.get(before)?;
        Some((before as f64 + (effective - low) / (high - low)) / STEPS_PER_H)
    }
}

/// Readings in time order.
struct Series(Vec<Reading>);

impl Series {
    fn new(readings: &[Reading]) -> Result<Self, CoreError> {
        for r in readings {
            if !r.time_h.is_finite() || r.time_h.abs() > HORIZON_H {
                return Err(CoreError::InvalidTime(r.time_h));
            }
            if !PLAUSIBLE_C.contains(&r.celsius) {
                return Err(CoreError::InvalidTemperature(r.celsius));
            }
        }
        let mut sorted = readings.to_vec();
        sorted.sort_by(|a, b| a.time_h.total_cmp(&b.time_h));
        Ok(Self(sorted))
    }

    /// Interpolated temperature; the first reading also holds before it. `None` after the last.
    fn at(&self, time_h: f64) -> Option<f64> {
        let after = self.0.partition_point(|r| r.time_h < time_h);
        let b = self.0.get(after)?;
        let Some(a) = after.checked_sub(1).and_then(|i| self.0.get(i)) else {
            return Some(b.celsius);
        };
        let share = (time_h - a.time_h) / (b.time_h - a.time_h);
        Some(a.celsius + (b.celsius - a.celsius) * share)
    }

    fn last(&self) -> Option<f64> {
        self.0.last().map(|r| r.celsius)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use approx::assert_relative_eq;

    fn at(time_h: f64, celsius: f64) -> Reading {
        Reading { time_h, celsius }
    }

    #[test]
    fn no_readings_is_plain_time() {
        let clock = Clock::new(&Temperatures::default()).unwrap();
        for t in [0.0, 0.51, 3.0, 95.0] {
            assert_relative_eq!(clock.effective(t), t, epsilon = 1e-9);
            assert_relative_eq!(clock.time_at(t).unwrap(), t, epsilon = 1e-9);
        }
        assert_eq!(clock.time_at(97.0), None);
        assert_eq!(clock.time_at(-1.0), Some(0.0));
    }

    #[test]
    fn ten_degrees_warmer_is_twice_as_fast() {
        let dough = vec![at(0.0, 35.0), at(4.0, 35.0)];
        let clock = Clock::new(&Temperatures {
            dough,
            ..Default::default()
        })
        .unwrap();
        assert_relative_eq!(clock.effective(3.0), 6.0, epsilon = 1e-6);
    }

    #[test]
    fn dough_cools_towards_the_air_through_the_bowl() {
        let rate_at = |t: &Temperatures, time: f64| {
            let clock = Clock::new(t).unwrap();
            (clock.effective(time + 0.1) - clock.effective(time)) / 0.1
        };
        let mut t = Temperatures {
            ambient: vec![at(0.0, 15.0)],
            dough: vec![at(0.0, 25.0)],
            ..Default::default()
        };
        let (soon, late) = (rate_at(&t, 0.0), rate_at(&t, 24.0));
        assert!(soon > 0.95 && (late - 0.5).abs() < 0.01, "{soon} {late}");
        let cold_bowl = rate_at(&t, 0.5);
        t.bowl = vec![at(0.0, 40.0)];
        assert!(rate_at(&t, 0.5) > cold_bowl + 0.02);
    }

    /// The dough's temperature at `time_h`, from how fast the clock runs in that minute.
    fn dough_c(t: &Temperatures, time_h: f64) -> f64 {
        let clock = Clock::new(t).unwrap();
        let minute = clock.effective(time_h + 1.0 / 60.0) - clock.effective(time_h);
        25.0 + 10.0 * (minute * 60.0).log2()
    }

    #[test]
    fn heat_flows_as_worked_out_by_hand() {
        // With the gaps to the air x (dough) and y (bowl), per hour:
        //   x' = 0.35 (0 - x) + 0.5 (y - x)
        //   y' = 3 (0 - y) + 2 (x - y)
        // which decay at 0.6216 and 5.2284 per hour. Solved for each start:
        let warm_dough = Temperatures {
            ambient: vec![at(0.0, 20.0)],
            bowl: vec![at(0.0, 20.0)],
            dough: vec![at(0.0, 30.0)],
        };
        // x = 9.504 exp(-0.6216 t) + 0.496 exp(-5.2284 t)
        for (time_h, celsius) in [(0.25, 28.27), (1.0, 25.11), (2.0, 22.74)] {
            assert_relative_eq!(dough_c(&warm_dough, time_h), celsius, epsilon = 0.05);
        }
        let warm_bowl = Temperatures {
            bowl: vec![at(0.0, 40.0)],
            dough: vec![at(0.0, 20.0)],
            ..warm_dough
        };
        // x = 2.171 (exp(-0.6216 t) - exp(-5.2284 t))
        for (time_h, celsius) in [(0.25, 21.27), (1.0, 21.15), (2.0, 20.63)] {
            assert_relative_eq!(dough_c(&warm_bowl, time_h), celsius, epsilon = 0.05);
        }
    }

    #[test]
    fn interpolates_between_readings() {
        let t = Temperatures {
            dough: vec![at(1.0, 20.0), at(5.0, 30.0), at(7.0, 26.0)],
            ..Default::default()
        };
        for (time_h, celsius) in [
            (0.0, 20.0),
            (2.0, 22.5),
            (4.0, 27.5),
            (6.0, 28.0),
            (7.0, 26.0),
        ] {
            assert_relative_eq!(dough_c(&t, time_h), celsius, epsilon = 1e-6);
        }
    }

    #[test]
    fn readings_may_be_unsorted_and_repeated() {
        let dough = vec![at(2.0, 30.0), at(0.0, 20.0), at(2.0, 30.0)];
        let clock = Clock::new(&Temperatures {
            dough,
            ..Default::default()
        })
        .unwrap();
        assert!(clock.effective(96.0).is_finite());
    }

    #[test]
    fn rejects_impossible_readings() {
        for bad in [
            at(f64::NAN, 20.0),
            at(1e9, 20.0),
            at(0.0, f64::NAN),
            at(0.0, 212.0),
        ] {
            let t = Temperatures {
                ambient: vec![bad],
                ..Default::default()
            };
            assert!(Clock::new(&t).is_err());
        }
    }
}
