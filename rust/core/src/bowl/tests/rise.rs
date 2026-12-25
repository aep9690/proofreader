//! What a bowl does to the measured rise and the predicted time, for dough that grows in the
//! made-up bowls.

use super::*;
use crate::rise::tests::in_parallel;
use crate::rise::{RiseEstimate, RiseScan, estimate_rise};
use crate::scan::MAX_GAP_M;
use crate::warmth::Temperatures;
use std::f64::consts::E;

mod weight;

/// How the dough lies in the bowl as it grows.
#[derive(Clone, Copy)]
enum Growth {
    /// Gets larger in all directions, until the wall stops it.
    Ball(Dough),
    /// Starts as this ball, sinks out to the wall, then fills the bowl.
    Spreading(Dough),
    /// At the wall from the start.
    Filling,
}

/// The balls start with a round, a normal and a flat underside.
fn growths() -> Vec<(&'static str, Vec<Growth>)> {
    let each = |ball: Dough, growth: fn(Dough) -> Growth| {
        let curves = [2.0, 2.5, 4.0].map(|curve| growth(Dough { curve, ..ball }));
        curves.to_vec()
    };
    vec![
        ("ball, stays round", each(BALL, Growth::Ball)),
        ("tight ball, stays round", each(SPHERE, Growth::Ball)),
        ("ball, spreads to the wall", each(BALL, Growth::Spreading)),
        (
            "tight ball, spreads to the wall",
            each(SPHERE, Growth::Spreading),
        ),
        ("at the wall from the start", vec![Growth::Filling]),
    ]
}

/// Dough of one size, seen by a perfect scan. Volumes in m³.
#[derive(Clone, Copy)]
struct Seen {
    truth: f64,
    /// Down to the counter, as without the bowl.
    plain: f64,
    /// Whether that scan is refused, because the dough is too high above the counter.
    refused: bool,
    /// With the bowl: least, likely, most.
    inside: [f64; 3],
}

/// One dough at sizes from about 1 litre to well over double.
fn grow(real: &Real, growth: Growth) -> Vec<Seen> {
    let bowl = Bowl::from_water(&real.water(&mut Noise(1), 0.0), RIM, None, BASE).unwrap();
    let dough = |size: f64| match growth {
        Growth::Ball(ball) => {
            let scale = 0.95 + 0.4 * size;
            Dough {
                wide: ball.wide * scale,
                widest_at: BASE + (ball.widest_at - BASE) * scale,
                dome: ball.dome * scale,
                ..ball
            }
        }
        Growth::Spreading(ball) => {
            // At the wall halfway, when it has risen by about half.
            let (spread, filled) = ((2.0 * size).min(1.0), (2.0 * size - 1.0).max(0.0));
            #[allow(clippy::cast_precision_loss)]
            let depth = real.volume.partition_point(|v| *v < 0.9e-3) as f64 * FINE;
            let at_wall = filling(real, depth + 0.04 * filled);
            let mix = |a: f64, b: f64| a + spread * (b - a);
            Dough {
                wide: mix(0.95 * ball.wide, at_wall.wide),
                widest_at: mix(ball.widest_at, at_wall.widest_at),
                dome: mix(ball.dome, at_wall.dome),
                curve: 1.0 / mix(1.0 / ball.curve, 1.0 / at_wall.curve),
                aside: 0.0,
            }
        }
        Growth::Filling => filling(real, 0.03 + 0.07 * size),
    };
    let sizes = (0..=20).map(|i| f64::from(i) / 20.0);
    let seen = sizes.filter_map(|size| {
        let (scan, truth) = dough(size).scan(real, EXACT, &mut Noise(1));
        let inside = bowl.dough_volume(&scan, None).ok()?;
        let mut heights: Vec<f32> = scan.points.iter().map(|p| p[1]).collect();
        heights.sort_unstable_by(f32::total_cmp);
        Some(Seen {
            truth,
            plain: scan.volume_m3,
            refused: heights[heights.len() / 20] > MAX_GAP_M,
            inside: [inside.range_m3[0], inside.volume_m3, inside.range_m3[1]],
        })
    });
    seen.collect()
}

/// The dough when it has risen by `rise`, between the two nearest sizes.
fn at_rise(grown: &[Seen], rise: f64) -> Seen {
    let truth = grown[0].truth * (1.0 + rise);
    let above = grown.partition_point(|s| s.truth <= truth);
    assert!(above > 0 && above < grown.len(), "no dough risen by {rise}");
    let (a, b) = (grown[above - 1], grown[above]);
    let share = (truth - a.truth) / (b.truth - a.truth);
    let mix = |a: f64, b: f64| a + share * (b - a);
    Seen {
        truth,
        plain: mix(a.plain, b.plain),
        refused: if share < 0.5 { a.refused } else { b.refused },
        inside: std::array::from_fn(|i| mix(a.inside[i], b.inside[i])),
    }
}

/// A Gompertz curve like those in `rise.rs`, written out: final rise, rate per hour and delay.
#[derive(Clone, Copy)]
struct Curve([f64; 3]);

const TYPICAL_CURVE: Curve = Curve([2.5, 1.0, 0.4]);

impl Curve {
    fn rise(self, hours: f64) -> f64 {
        let Self([size, rate, delay]) = self;
        let growth = |h: f64| size * (-(rate * E / size * (delay - h) + 1.0).exp()).exp();
        (1.0 + growth(hours)) / (1.0 + growth(0.0)) - 1.0
    }

    /// Hours until it has doubled; infinite if that takes over 96 h.
    fn doubled_h(self) -> f64 {
        let (mut low, mut high) = (0.0, 96.0);
        if self.rise(high) < 1.0 {
            return f64::INFINITY;
        }
        for _ in 0..50 {
            let middle = f64::midpoint(low, high);
            if self.rise(middle) < 1.0 {
                low = middle;
            } else {
                high = middle;
            }
        }
        high
    }
}

/// Which volume the estimate is given; `None` if there is none.
type Volume = fn(&Seen) -> Option<f64>;

const TRUTH: Volume = |s| Some(s.truth);
const PLAIN: Volume = |s| (!s.refused).then_some(s.plain);
/// As if no scan were refused.
const ANY_PLAIN: Volume = |s| Some(s.plain);
const LEAST: Volume = |s| Some(s.inside[0]);
const LIKELY: Volume = |s| Some(s.inside[1]);
const MOST: Volume = |s| Some(s.inside[2]);

/// The estimate for these scans (hours, dough, share off), and the time of the first one used.
fn estimate(scans: &[(f64, Seen, f64)], volume: Volume) -> Option<(RiseEstimate, f64)> {
    let mut used = Vec::new();
    for (time_h, seen, off) in scans {
        if let Some(v) = volume(seen) {
            used.push(RiseScan {
                time_h: *time_h,
                volume_m3: v * off,
            });
        }
    }
    let start = used.first()?.time_h;
    for scan in &mut used {
        scan.time_h -= start;
    }
    let now = used.last()?.time_h;
    let e = estimate_rise(&used, &Temperatures::default(), 1.0, now).unwrap();
    Some((e, start))
}

/// Minutes by which the predicted doubling is off, from perfect scans at 0, 0.5 and 1 hour (risen
/// by about half), compared with what the true volumes give.
fn minutes_off(grown: &[Seen], volume: Volume) -> Option<f64> {
    let scan = |t| (t, at_rise(grown, TYPICAL_CURVE.rise(t)), 1.0);
    let scans = [0.0, 0.5, 1.0].map(scan);
    let doubled =
        |volume| estimate(&scans, volume).map(|(e, start)| start + e.target_time_h.middle);
    Some(60.0 * (doubled(volume)? - doubled(TRUTH)?))
}

/// Measured rise less the true one, in percentage points.
fn points_off(grown: &[Seen], rise: f64, volume: Volume) -> f64 {
    let [start, now] = [0.0, rise].map(|r| volume(&at_rise(grown, r)).unwrap());
    100.0 * (now / start - 1.0 - rise)
}

/// Least and most.
#[derive(Clone, Copy)]
struct Span(f64, f64);

impl Span {
    fn of(values: impl Iterator<Item = f64>) -> Self {
        let start = Self(f64::INFINITY, f64::NEG_INFINITY);
        values.fold(start, |s, v| Self(s.0.min(v), s.1.max(v)))
    }

    fn worst(self) -> f64 {
        self.0.abs().max(self.1.abs())
    }
}

impl std::fmt::Display for Span {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{:+.0} to {:+.0}", self.0, self.1)
    }
}

/// In every bowl, with every underside.
fn all_grown(growths: &[Growth]) -> Vec<Vec<Seen>> {
    let bowls = SHAPES.map(|(_, shape)| Real::new(shape));
    let grown = bowls
        .iter()
        .flat_map(|b| growths.iter().map(|g| grow(b, *g)));
    grown.collect()
}

/// `docs/SPIKE.md`, "The rise of dough in a bowl", has the results of
/// `cargo test --release -p proofreader-core in_a_bowl -- --include-ignored --nocapture`
#[test]
fn rise_in_a_bowl() {
    for (what, growths) in growths() {
        let all = all_grown(&growths);
        for rise in [0.5, 1.0] {
            let [with, without] = [LIKELY, ANY_PLAIN]
                .map(|v| Span::of(all.iter().map(|grown| points_off(grown, rise, v))));
            let refused = all.iter().filter(|g| at_rise(g, rise).refused).count();
            eprintln!(
                "{what}, risen by {rise}: {with} points, without the bowl {without}, where \
                 {refused} of {} scans are refused",
                all.len()
            );
            if matches!(growths[..], [Growth::Filling]) {
                assert!(with.worst() < 5.0 && refused == all.len());
            }
        }
        // Per bowl, because errors that cancel in one add up in another.
        for ((name, _), undersides) in SHAPES.iter().zip(all.chunks(growths.len())) {
            let doubled = |volume| {
                let rises = undersides
                    .iter()
                    .map(|g| format!("{:.0}", 100.0 + points_off(g, 1.0, volume)));
                rises.collect::<Vec<_>>().join("/")
            };
            let (with, without) = (doubled(LIKELY), doubled(ANY_PLAIN));
            eprintln!("{what}, {name}, doubled: {with} %, without the bowl {without} %");
        }
    }
}

#[test]
fn forecast_for_dough_at_the_wall() {
    for grown in all_grown(&[Growth::Filling]) {
        let off = minutes_off(&grown, LIKELY).unwrap();
        assert!(off.abs() < 5.0, "{off} min");
    }
}

#[test]
#[ignore = "prints a table, checks nothing"]
fn forecast_in_a_bowl() {
    for (what, growths) in growths() {
        let all = all_grown(&growths);
        let which: Vec<u64> = (0..).take(all.len()).collect();
        let minutes = in_parallel(&which, |i| {
            let grown = &all[usize::try_from(i).unwrap()];
            [LIKELY, ANY_PLAIN, PLAIN].map(|v| minutes_off(grown, v))
        });
        let [with, any, without] = [0, 1, 2].map(|i| Span::of(minutes.iter().filter_map(|m| m[i])));
        let made = minutes.iter().filter(|m| m[2].is_some()).count();
        eprintln!(
            "{what}, forecast: {with} min; without the bowl {without} for {made} of {}, or {any} \
             if no scan were refused",
            all.len(),
        );
    }
}

/// How often the likely range of the doubling time holds the true one, for doughs as varied as
/// `rise.rs` expects and scans 8 % off, every half hour until risen by 0.6. Compare the rows with
/// "true volumes": always stopping just before 0.6 makes even those miss more than 20 %.
#[test]
#[ignore = "prints a table, checks nothing"]
fn ranges_in_a_bowl() {
    const WAYS: [(&str, &[Volume]); 5] = [
        ("true volumes", &[TRUTH]),
        ("with the bowl", &[LIKELY]),
        ("with the bowl, hidden air added", &[LIKELY, LEAST, MOST]),
        ("without the bowl, nothing refused", &[ANY_PLAIN]),
        ("without the bowl", &[PLAIN]),
    ];
    let seeds: Vec<u64> = (1..=600).collect();
    for (what, growths) in growths() {
        let all = all_grown(&growths);
        let results = in_parallel(&seeds, |seed| {
            let mut noise = Noise(seed << 32);
            let curve = Curve([
                2.5 * noise.normal(0.5).exp(),
                noise.normal(0.8).exp(),
                0.4 + noise.normal(0.5),
            ]);
            let grown = &all[usize::try_from(seed).unwrap() % all.len()];
            let scans: Vec<_> = (0..6)
                .map(|i| f64::from(i) / 2.0)
                .take_while(|t| curve.rise(*t) < 0.6)
                .map(|t| (t, at_rise(grown, curve.rise(t)), noise.normal(0.08).exp()))
                .collect();
            let truth = curve.doubled_h();
            WAYS.map(|(_, volumes)| {
                let ranges: Vec<_> = volumes
                    .iter()
                    .filter_map(|v| estimate(&scans, *v))
                    .collect();
                let too_late = ranges.iter().all(|(e, h)| h + e.target_time_h.low > truth);
                let too_early = ranges.iter().all(|(e, h)| h + e.target_time_h.high < truth);
                (!ranges.is_empty()).then_some((too_early, too_late))
            })
        });
        for (i, (way, _)) in WAYS.iter().enumerate() {
            let made: Vec<_> = results.iter().filter_map(|r| r[i]).collect();
            let percent = |count: usize| 100 * count / made.len().max(1);
            eprintln!(
                "{what}, {way}: {} forecasts, {} % too early, {} % too late",
                made.len(),
                percent(made.iter().filter(|m| m.0).count()),
                percent(made.iter().filter(|m| m.1).count()),
            );
        }
    }
}
