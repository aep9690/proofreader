//! Estimates how the dough rises, and when it will reach a target, from a few scans.
//!
//! The rise follows a Gompertz curve in effective hours (see `warmth`): slow at first, fastest in
//! the middle, then levelling off. Three numbers describe it: the final rise, the fastest rate,
//! and the delay before it gets going. A few noisy scans can't pin those down, so instead of one
//! best curve this weighs a grid of curves by how well each fits the scans and how plausible it
//! was beforehand. The spread of the likely curves gives the ranges.

use crate::CoreError;
use crate::warmth::{Clock, HORIZON_H, Temperatures};

/// Scan-to-scan error of a volume, as a fraction. Pairs of scans of the same dough on 2026-12-24
/// differed by 0 and 17 %, which is about this much per scan.
const SCAN_ERROR: f64 = 0.08;

/// What to expect of an unknown dough at 25 °C: (typical, spread), until there are past bakes of
/// the same recipe. The first two spreads are factors: 0.5 means mostly within 1.6 times more or
/// less. Rises here are relative to the volume before any growth.
///
/// Checked against published doughs (`docs/RISE_RESEARCH.md`), converted to 25 °C with `Q10`:
/// final rise 0.8–4.2, rate 0.4–4.4 per hour, delay 0.3–1.5 h. The rate is a judgement between
/// them: it doubles in about 1.5 h, within the usual baking advice. The spreads are wide because
/// the studies disagree.
const FINAL_RISE: (f64, f64) = (2.5, 0.5);
const RATE_PER_H: (f64, f64) = (1.0, 0.8);
const DELAY_H: (f64, f64) = (0.4, 0.5);

/// Grid over each of the three: points, and how many spreads it reaches either way.
const GRID: u32 = 41;
const REACH: f64 = 3.0;
/// Curves this much less likely than the best (as a log) are skipped.
const NEGLIGIBLE: f64 = 14.0;

/// One volume measurement.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RiseScan {
    /// Hours since the first scan.
    pub time_h: f64,
    /// Volume, m³.
    pub volume_m3: f64,
}

/// A likely range: 1 in 10 below `low`, half below `middle`, 1 in 10 above `high`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Likely {
    /// 10th percentile.
    pub low: f64,
    /// Median.
    pub middle: f64,
    /// 90th percentile.
    pub high: f64,
}

/// What [`estimate_rise`] found. Rises are fractions of the starting volume (1 = doubled).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RiseEstimate {
    /// Volume at the first scan according to the curve, m³.
    pub start_volume_m3: f64,
    /// Rise at the time asked for.
    pub rise: Likely,
    /// Rise when the dough stops rising.
    pub final_rise: Likely,
    /// When the target is reached, in hours since the first scan. Infinite where it may never be.
    pub target_time_h: Likely,
    /// Chance that the target is ever reached, 0 to 1.
    pub target_chance: f64,
}

/// Fits the rise to `scans` and predicts when it reaches `target` (1 = doubled). `rise` in the
/// result is for `time_h` hours after the first scan, which may lie in the future.
///
/// # Errors
/// [`CoreError::NoScans`] without scans; [`CoreError::InvalidVolume`],
/// [`CoreError::InvalidTime`], [`CoreError::InvalidTemperature`] or
/// [`CoreError::InvalidTarget`] for values that make no sense.
pub fn estimate_rise(
    scans: &[RiseScan],
    temperatures: &Temperatures,
    target: f64,
    time_h: f64,
) -> Result<RiseEstimate, CoreError> {
    if scans.is_empty() {
        return Err(CoreError::NoScans);
    }
    if !(target.is_finite() && target > 0.0) {
        return Err(CoreError::InvalidTarget(target));
    }
    if let Some(s) = scans
        .iter()
        .find(|s| !(s.volume_m3.is_finite() && s.volume_m3 > 0.0))
    {
        return Err(CoreError::InvalidVolume(s.volume_m3));
    }
    let mut times = scans.iter().map(|s| s.time_h).chain([time_h]);
    if let Some(bad) = times.find(|t| !(0.0..=HORIZON_H).contains(t)) {
        return Err(CoreError::InvalidTime(bad));
    }

    let clock = Clock::new(temperatures)?;
    let now = clock.effective(time_h);
    // (effective hours, log volume)
    let points: Vec<(f64, f64)> = scans
        .iter()
        .map(|s| (clock.effective(s.time_h), s.volume_m3.ln()))
        .collect();

    // Score every curve, then keep the likely ones.
    let scored: Vec<(Curve, f64, f64)> = grid()
        .map(|(curve, prior)| {
            let (start, misfit) = curve.fit(&points);
            (curve, start, prior - misfit)
        })
        .collect();
    let best = scored.iter().map(|c| c.2).fold(f64::NEG_INFINITY, f64::max);
    let likely = scored.iter().filter(|c| c.2 > best - NEGLIGIBLE);
    let mut starts = Vec::new();
    let mut rises = Vec::new();
    let mut finals = Vec::new();
    let mut arrivals = Vec::new();
    for (curve, start, score) in likely {
        let weight = (score - best).exp();
        starts.push((start.exp(), weight));
        rises.push((curve.rise(now), weight));
        finals.push((curve.rise(f64::INFINITY), weight));
        let arrival = curve.reaches(target).and_then(|h| clock.time_at(h));
        arrivals.push((arrival.unwrap_or(f64::INFINITY), weight));
    }
    let total: f64 = arrivals.iter().map(|a| a.1).sum();
    let reached = arrivals
        .iter()
        .map(|a| if a.0.is_finite() { a.1 } else { 0.0 });
    let target_chance = reached.sum::<f64>() / total;
    Ok(RiseEstimate {
        start_volume_m3: likely_range(starts).middle,
        rise: likely_range(rises),
        final_rise: likely_range(finals),
        target_time_h: likely_range(arrivals),
        target_chance,
    })
}

/// A Gompertz curve: growth from 0 to `size`, at most `rate` per hour, after about `delay` hours.
/// Its size and rate are relative to the volume before any growth.
#[derive(Debug, Clone, Copy)]
struct Curve {
    size: f64,
    rate: f64,
    delay: f64,
}

impl Curve {
    fn growth(&self, hours: f64) -> f64 {
        use std::f64::consts::E;
        self.size * (-(self.rate * E / self.size * (self.delay - hours) + 1.0).exp()).exp()
    }

    /// Rise since the first scan (0 hours).
    fn rise(&self, hours: f64) -> f64 {
        (1.0 + self.growth(hours)) / (1.0 + self.growth(0.0)) - 1.0
    }

    /// Effective hours until the rise is `target`; `None` if it never is.
    fn reaches(&self, target: f64) -> Option<f64> {
        use std::f64::consts::E;
        let growth = (1.0 + target) * (1.0 + self.growth(0.0)) - 1.0;
        let share = growth / self.size;
        (share < 1.0).then(|| self.delay - ((-share.ln()).ln() - 1.0) * self.size / (self.rate * E))
    }

    /// The log volume at the first scan that suits `points` best, and how badly they still fit
    /// (half the sum of squares, in scan errors).
    #[allow(clippy::cast_precision_loss)] // a handful of scans
    fn fit(&self, points: &[(f64, f64)]) -> (f64, f64) {
        let starts = points.iter().map(|(h, ln_v)| ln_v - self.rise(*h).ln_1p());
        let mean = starts.clone().sum::<f64>() / points.len() as f64;
        let squares: f64 = starts.map(|s| (s - mean).powi(2)).sum();
        (mean, squares / (2.0 * SCAN_ERROR * SCAN_ERROR))
    }
}

/// All curves considered, each with the log of how plausible it is before seeing any scan.
fn grid() -> impl Iterator<Item = (Curve, f64)> {
    let steps = || (0..GRID).map(|i| (f64::from(i) / f64::from(GRID - 1) * 2.0 - 1.0) * REACH);
    steps().flat_map(move |a| {
        steps().flat_map(move |b| {
            steps().map(move |c| {
                let curve = Curve {
                    size: FINAL_RISE.0 * (FINAL_RISE.1 * a).exp(),
                    rate: RATE_PER_H.0 * (RATE_PER_H.1 * b).exp(),
                    delay: DELAY_H.0 + DELAY_H.1 * c,
                };
                (curve, -(a * a + b * b + c * c) / 2.0)
            })
        })
    })
}

/// Percentiles of weighted values.
fn likely_range(mut values: Vec<(f64, f64)>) -> Likely {
    values.sort_unstable_by(|a, b| a.0.total_cmp(&b.0));
    let total: f64 = values.iter().map(|v| v.1).sum();
    let at = |share: f64| {
        let mut sum = 0.0;
        let found = values.iter().find(|(_, weight)| {
            sum += weight;
            sum >= share * total
        });
        found.or(values.last()).map_or(f64::NAN, |v| v.0)
    };
    Likely {
        low: at(0.1),
        middle: at(0.5),
        high: at(0.9),
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::warmth::Reading;
    use approx::assert_relative_eq;

    const TRUTH: Curve = Curve {
        size: 1.8,
        rate: 1.1,
        delay: 0.3,
    };

    /// Scans of a 1 litre dough at `times`, each off by the matching share of `errors`.
    fn scans(times: &[f64], errors: &[f64]) -> Vec<RiseScan> {
        let errors = errors.iter().chain(std::iter::repeat(&0.0));
        let scan = |(&time_h, error): (&f64, &f64)| RiseScan {
            time_h,
            volume_m3: 1e-3 * (1.0 + TRUTH.rise(time_h)) * (1.0 + error),
        };
        times.iter().zip(errors).map(scan).collect()
    }

    fn estimate(scans: &[RiseScan], target: f64) -> RiseEstimate {
        estimate_rise(scans, &Temperatures::default(), target, 0.0).unwrap()
    }

    #[test]
    fn curve_reaches_what_it_says() {
        let h = TRUTH.reaches(1.0).unwrap();
        assert_relative_eq!(TRUTH.rise(h), 1.0, epsilon = 1e-9);
        assert_eq!(TRUTH.reaches(5.0), None);
        assert_relative_eq!(TRUTH.rise(0.0), 0.0);
    }

    #[test]
    fn predicts_doubling_from_the_first_half() {
        let truth = TRUTH.reaches(1.0).unwrap();
        let errors = [0.04, -0.05, 0.03, -0.02, 0.05];
        let e = estimate(&scans(&[0.0, 0.2, 0.4, 0.6, 0.8], &errors), 1.0);
        let t = e.target_time_h;
        assert!(t.low < truth && truth < t.high, "{truth} not in {t:?}");
        assert!((t.middle - truth).abs() < 0.35, "{truth} against {t:?}");
        assert_relative_eq!(e.start_volume_m3, 1e-3, max_relative = 0.05);
    }

    #[test]
    fn follows_the_rise_after_the_first_scan() {
        let scans = scans(&[0.0, 0.3, 0.6, 0.9, 1.2, 1.5, 1.8], &[]);
        for time_h in [0.5, 1.0, 1.8, 2.3] {
            let truth = TRUTH.rise(time_h);
            let rise = estimate_rise(&scans, &Temperatures::default(), 1.0, time_h)
                .unwrap()
                .rise;
            assert_relative_eq!(rise.middle, truth, max_relative = 0.1);
            assert!(rise.low < truth && truth < rise.high, "{truth} {rise:?}");
        }
    }

    #[test]
    fn warm_dough_rises_further_in_the_same_time() {
        let rise = |celsius, time_h| {
            let reading = |time_h| Reading { time_h, celsius };
            let t = Temperatures {
                dough: vec![reading(0.0), reading(4.0)],
                ..Default::default()
            };
            let e = estimate_rise(&scans(&[0.0], &[]), &t, 1.0, time_h);
            e.unwrap().rise.middle
        };
        assert_relative_eq!(rise(35.0, 1.0), rise(25.0, 2.0), max_relative = 1e-6);
        assert!(rise(35.0, 1.0) > 1.5 * rise(25.0, 1.0));
    }

    #[test]
    fn more_scans_narrow_the_range() {
        let width = |times: &[f64]| {
            // A modest target: nearly every curve gets there, so the range has an end.
            let t = estimate(&scans(times, &[]), 0.4).target_time_h;
            t.high - t.low
        };
        let one = width(&[0.0]);
        let few = width(&[0.0, 0.4, 0.8]);
        let many = width(&[0.0, 0.2, 0.4, 0.6, 0.8, 1.0, 1.1, 1.2]);
        assert!(many < few && few < one, "{many} {few} {one}");
        assert!(many > 0.02, "claims to know too much: {many}");
    }

    #[test]
    fn says_when_the_target_is_out_of_reach() {
        let times: Vec<f64> = (0..12).map(|i| f64::from(i) * 0.5).collect();
        let e = estimate(&scans(&times, &[]), 4.0);
        assert!(e.target_chance < 0.05, "{e:?}");
        assert!(e.target_time_h.middle.is_infinite());
        let absurd = estimate(&scans(&times, &[]), 1e6).target_chance;
        assert_eq!(absurd.to_bits(), 0, "not plain zero: {absurd}");
        let end = TRUTH.rise(f64::INFINITY);
        assert!((e.final_rise.middle - end).abs() < 0.15, "{end} {e:?}");
    }

    #[test]
    fn warm_dough_gets_there_sooner() {
        let scans = scans(&[0.0], &[]);
        let time = |celsius| {
            let reading = |time_h| Reading { time_h, celsius };
            let t = Temperatures {
                ambient: vec![reading(0.0)],
                dough: vec![reading(0.0)],
                ..Default::default()
            };
            estimate_rise(&scans, &t, 1.0, 0.0)
                .unwrap()
                .target_time_h
                .middle
        };
        assert_relative_eq!(time(20.0) / time(30.0), 2.0, max_relative = 0.01);
    }

    #[test]
    fn rejects_bad_input() {
        let good = scans(&[0.0, 1.0], &[]);
        let none = Temperatures::default();
        assert_eq!(estimate_rise(&[], &none, 1.0, 0.0), Err(CoreError::NoScans));
        for target in [0.0, -1.0, f64::NAN, f64::INFINITY] {
            assert!(estimate_rise(&good, &none, target, 0.0).is_err());
        }
        for time in [-0.1, f64::NAN, 1e6] {
            assert!(estimate_rise(&good, &none, 1.0, time).is_err());
            let scan = RiseScan {
                time_h: time,
                volume_m3: 1e-3,
            };
            assert!(estimate_rise(&[scan], &none, 1.0, 0.0).is_err());
        }
        for volume_m3 in [0.0, -1.0, f64::NAN, f64::INFINITY] {
            let scan = RiseScan {
                time_h: 0.0,
                volume_m3,
            };
            assert!(estimate_rise(&[scan], &none, 1.0, 0.0).is_err());
        }
    }

    #[test]
    fn wildly_inconsistent_scans_still_give_numbers() {
        let volumes = [1e-6, 10.0, 1e-3, 500.0];
        let scans: Vec<RiseScan> = (0..4)
            .zip(volumes)
            .map(|(i, volume_m3)| RiseScan {
                time_h: f64::from(i),
                volume_m3,
            })
            .collect();
        let e = estimate(&scans, 1.0);
        assert!(e.rise.middle.is_finite() && e.final_rise.high.is_finite());
    }

    /// Repeatable random numbers (splitmix64), here as standard normal values.
    struct Random(u64);

    impl Random {
        #[allow(clippy::cast_precision_loss)]
        fn uniform(&mut self) -> f64 {
            self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
            let mut z = self.0;
            z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
            z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
            ((z ^ (z >> 31)) >> 11) as f64 / (1_u64 << 53) as f64
        }

        fn normal(&mut self) -> f64 {
            let radius = (-2.0 * (1.0 - self.uniform()).ln()).sqrt();
            radius * (std::f64::consts::TAU * self.uniform()).cos()
        }
    }

    /// Which doughs to simulate.
    #[derive(Debug, Clone, Copy)]
    enum Doughs {
        Any,
        /// Rate one spread below typical, delay one above.
        Slow,
        /// The same with two spreads.
        VerySlow,
        /// Rate one spread above typical, delay one below.
        Fast,
    }

    /// What the estimate can't know.
    #[derive(Debug, Clone, Copy)]
    struct Truth {
        /// The scan after the last one used.
        next: RiseScan,
        /// True rise at that time.
        rise: f64,
        /// When the dough has doubled; infinite if never.
        doubled_h: f64,
    }

    /// Written out, not `SCAN_ERROR`, so that a wrong one there fails the test.
    const SIMULATED_ERROR: f64 = 0.08;
    const HOURS_BETWEEN_SCANS: f64 = 0.5;

    /// The noisy scans of a random dough, the truth, and the estimate from those scans of when it
    /// doubles and of its rise at the next scan.
    fn simulate(seed: u64, scans: u32, doughs: Doughs) -> (Vec<RiseScan>, Truth, RiseEstimate) {
        let mut random = Random(seed << 32);
        let (a, b, c) = (random.normal(), random.normal(), random.normal());
        let (rate, delay) = match doughs {
            Doughs::Any => (b, c),
            Doughs::Slow => (-1.0, 1.0),
            Doughs::VerySlow => (-2.0, 2.0),
            Doughs::Fast => (1.0, -1.0),
        };
        let dough = Curve {
            size: FINAL_RISE.0 * (FINAL_RISE.1 * a).exp(),
            rate: RATE_PER_H.0 * (RATE_PER_H.1 * rate).exp(),
            delay: DELAY_H.0 + DELAY_H.1 * delay,
        };
        let scan = |i| {
            let time_h = f64::from(i) * HOURS_BETWEEN_SCANS;
            let error = (SIMULATED_ERROR * random.normal()).exp();
            let volume_m3 = 1e-3 * (1.0 + dough.rise(time_h)) * error;
            RiseScan { time_h, volume_m3 }
        };
        let mut measured: Vec<RiseScan> = (0..=scans).map(scan).collect();
        let next = measured.pop().unwrap();
        let truth = Truth {
            next,
            rise: dough.rise(next.time_h),
            doubled_h: dough.reaches(1.0).unwrap_or(f64::INFINITY),
        };
        let e = estimate_rise(&measured, &Temperatures::default(), 1.0, next.time_h).unwrap();
        (measured, truth, e)
    }

    pub(crate) fn in_parallel<T: Send>(seeds: &[u64], run: impl Fn(u64) -> T + Sync) -> Vec<T> {
        let threads = std::thread::available_parallelism().map_or(1, usize::from);
        std::thread::scope(|scope| {
            let workers: Vec<_> = seeds
                .chunks(seeds.len().div_ceil(threads))
                .map(|chunk| scope.spawn(|| chunk.iter().map(|&s| run(s)).collect::<Vec<_>>()))
                .collect();
            let results = workers.into_iter().flat_map(|w| w.join().unwrap());
            results.collect()
        })
    }

    fn holds(truth: f64, range: Likely) -> bool {
        range.low <= truth && truth <= range.high
    }

    #[allow(clippy::cast_precision_loss)]
    fn share<T>(all: &[T], is: impl Fn(&T) -> bool) -> f64 {
        all.iter().filter(|x| is(x)).count() as f64 / all.len() as f64
    }

    /// Doughs as varied as the first guess says, with scans as noisy as assumed: then the
    /// percentiles must come true, within three standard deviations for this many doughs.
    #[test]
    fn ranges_hold_the_truth_as_often_as_they_say() {
        const COUNT: u32 = 1000;
        let seeds: Vec<u64> = (1..=u64::from(COUNT)).collect();
        let doughs = in_parallel(&seeds, |seed| {
            let scans = 1 + u32::try_from(seed % 6).unwrap();
            let (_, truth, e) = simulate(seed, scans, Doughs::Any);
            (truth, e)
        });
        let check = |what: &str, expected: f64, is: &dyn Fn(&(Truth, RiseEstimate)) -> bool| {
            let measured = share(&doughs, is);
            let deviation = (expected * (1.0 - expected) / f64::from(COUNT)).sqrt();
            assert!(
                (measured - expected).abs() < 3.0 * deviation,
                "{what}: {measured:.3} of doughs, not {expected}"
            );
        };
        check("rise in range", 0.8, &|(t, e)| holds(t.rise, e.rise));
        check("rise below low", 0.1, &|(t, e)| t.rise < e.rise.low);
        check("rise above high", 0.1, &|(t, e)| t.rise > e.rise.high);
        check("rise below middle", 0.5, &|(t, e)| t.rise < e.rise.middle);
        // Not the high end: it is often infinite, and then nothing is above it.
        check("doubled before low", 0.1, &|(t, e)| {
            t.doubled_h < e.target_time_h.low
        });
    }

    /// The table in `docs/RISE_RESEARCH.md`:
    /// `cargo test --release -p proofreader-core coverage_table -- --ignored --nocapture`
    #[test]
    #[ignore = "prints a table, checks nothing"]
    #[allow(clippy::print_stdout)]
    fn coverage_table() {
        let seeds: Vec<u64> = (1..=2000).collect();
        for doughs in [Doughs::Any, Doughs::Slow, Doughs::VerySlow, Doughs::Fast] {
            for scans in [1, 2, 3, 4, 5, 6, 12] {
                let all = in_parallel(&seeds, |seed| {
                    let (measured, truth, e) = simulate(seed, scans, doughs);
                    // As `proofreader-rise --check`: when is the next scan's volume reached?
                    let target = truth.next.volume_m3 / e.start_volume_m3 - 1.0;
                    let forecast = (target > 0.0).then(|| estimate(&measured, target));
                    (truth, e, forecast)
                });
                let doubling: Vec<_> = all.iter().filter(|a| a.0.doubled_h.is_finite()).collect();
                let forecast: Vec<_> = all.iter().filter(|a| a.2.is_some()).collect();
                let in_time =
                    |(t, e, _): &(Truth, RiseEstimate, _)| holds(t.doubled_h, e.target_time_h);
                println!(
                    "| {doughs:?} | {scans} | {:.0} % | {:.0} % | {:.0} % | {:.0} % | {:.0} % |",
                    100.0 * share(&all, |(t, e, _)| holds(t.rise, e.rise)),
                    100.0 * share(&all, in_time),
                    100.0 * share(&doubling, |a| in_time(a)),
                    100.0 * share(&doubling, |a| a.0.doubled_h > a.1.target_time_h.high),
                    100.0
                        * share(&forecast, |a| {
                            a.2.is_some_and(|f| holds(a.0.next.time_h, f.target_time_h))
                        }),
                );
            }
        }
    }
}
