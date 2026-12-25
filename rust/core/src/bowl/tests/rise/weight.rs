//! Does the dough's weight help? As a warning for a wrong scan, and as the starting volume.

use super::*;
use crate::weight::{WeightFit, check_weight};

/// What is left of the scan error of 8 % after the errors that `TYPICAL` simulates.
const OTHER_ERROR: f64 = 0.06;
/// Of the density of fresh dough.
const DENSITY_ERROR: f64 = 0.08;

/// Fresh dough on the bare counter, without a bowl: round at first, and slumping or not.
fn on_the_counter(ball: Dough, slumps: bool) -> Vec<Seen> {
    let flat = Real {
        radius: vec![1.0; 1101],
        volume: vec![0.0; 1101],
    };
    let sizes = (0..=20).map(|i| f64::from(i) / 20.0);
    let seen = sizes.map(|size| {
        let dough = if slumps {
            let mix = |a: f64, b: f64| a + size * (b - a);
            Dough {
                wide: mix(0.95 * ball.wide, 0.145),
                widest_at: mix(ball.widest_at, BASE + 0.025),
                dome: mix(ball.dome, 0.045),
                ..ball
            }
        } else {
            let scale = 0.95 + 0.4 * size;
            Dough {
                wide: ball.wide * scale,
                widest_at: BASE + (ball.widest_at - BASE) * scale,
                dome: ball.dome * scale,
                ..ball
            }
        };
        let (scan, truth) = dough.scan(&flat, EXACT, &mut Noise(1));
        let plain = scan.volume_m3 - BASE * scan.footprint_m2;
        Seen {
            truth,
            plain,
            refused: false,
            inside: [plain; 3],
        }
    });
    seen.collect()
}

/// Which start is used: the scan's, the weight's, or both together (their errors are equal).
#[derive(Clone, Copy)]
enum Start {
    Scan,
    Weight,
    Both,
}

const STARTS: [Start; 3] = [Start::Scan, Start::Weight, Start::Both];

impl Start {
    /// The volumes at the first scan.
    fn volumes(self, scanned: f64, weighed: f64) -> Vec<f64> {
        match self {
            Self::Scan => vec![scanned],
            Self::Weight => vec![weighed],
            Self::Both => vec![scanned, weighed],
        }
    }
}

/// The volume of the fresh dough by its weight, if it rose by `before` until the first scan.
fn weighed(grown: &[Seen], before: f64, noise: &mut Noise) -> f64 {
    grown[0].truth / (1.0 + before) * noise.normal(DENSITY_ERROR).exp()
}

/// Root mean square error of the rise measured when truly doubled, in points, per kind of start.
#[allow(clippy::cast_precision_loss)]
fn rise_errors(all: &[Vec<Seen>], volume: Volume, before: f64) -> [f64; 3] {
    const TRIALS: usize = 2000;
    let mut noise = Noise(1);
    let mut sums = [0.0; 3];
    for i in 0..TRIALS {
        let grown = &all[i % all.len()];
        let [first, last] = [0.0, 1.0].map(|r| at_rise(grown, r));
        let mut scan = |s: &Seen| volume(s).unwrap() * noise.normal(0.08).exp();
        let (scanned, now) = (scan(&first), scan(&last));
        let weighed = weighed(grown, before, &mut noise);
        for (sum, start) in sums.iter_mut().zip(STARTS) {
            let v = start.volumes(scanned, weighed);
            let base = (v.iter().map(|v| v.ln()).sum::<f64>() / v.len() as f64).exp();
            *sum += (100.0 * (now / base - 2.0)).powi(2);
        }
    }
    sums.map(|s| (s / TRIALS as f64).sqrt())
}

/// For doughs as varied as `rise.rs` expects that do double, scanned at 0, 0.5 and 1 h: median
/// error of the predicted time in minutes, and the share (%) that doubled before and after the
/// likely range.
fn forecast_errors(all: &[Vec<Seen>], volume: Volume, before: f64, trials: u64) -> [[f64; 3]; 3] {
    let seeds: Vec<u64> = (1..=trials).collect();
    let results = in_parallel(&seeds, |seed| {
        let mut noise = Noise(seed << 32);
        let (curve, truth) = loop {
            let curve = Curve([
                2.5 * noise.normal(0.5).exp(),
                noise.normal(0.8).exp(),
                0.4 + noise.normal(0.5),
            ]);
            let truth = curve.doubled_h();
            if truth.is_finite() {
                break (curve, truth);
            }
        };
        let grown = &all[usize::try_from(seed).unwrap() % all.len()];
        let seen: Vec<_> = [0.0, 0.5, 1.0]
            .into_iter()
            .take_while(|t| curve.rise(*t) < 0.9)
            .map(|t| (t, at_rise(grown, curve.rise(t))))
            .collect();
        let scan = |time_h, volume_m3| RiseScan { time_h, volume_m3 };
        let scans: Vec<_> = seen
            .iter()
            .map(|(t, s)| scan(*t, volume(s).unwrap() * noise.normal(0.08).exp()))
            .collect();
        let weighed = weighed(grown, before, &mut noise);
        STARTS.map(|start| {
            let first = start.volumes(scans[0].volume_m3, weighed);
            let used = first.into_iter().map(|v| scan(0.0, v));
            let used: Vec<_> = used.chain(scans[1..].iter().copied()).collect();
            let e = estimate_rise(&used, &Temperatures::default(), 1.0, 1.0).unwrap();
            let range = e.target_time_h;
            [
                60.0 * (range.middle - truth).abs(),
                f64::from(u8::from(truth < range.low)),
                f64::from(u8::from(truth > range.high)),
            ]
        })
    });
    std::array::from_fn(|start| {
        #[allow(clippy::cast_precision_loss)]
        let percent = |i: usize| {
            100.0 * results.iter().map(|r| r[start][i]).sum::<f64>() / results.len() as f64
        };
        let minutes = median(results.iter().map(|r| r[start][0])).unwrap();
        [minutes, percent(1), percent(2)]
    })
}

fn table_row(what: &str, all: &[Vec<Seen>], volume: Volume, before: f64, trials: u64) {
    let rises = rise_errors(all, volume, before).map(|r| format!("{r:3.0}"));
    let times = forecast_errors(all, volume, before, trials)
        .map(|[m, early, late]| format!("{m:3.0} min {early:2.0}/{late:2.0} %"));
    eprintln!("{what:52} | {} | {}", rises.join(" "), times.join(" | "));
}

/// The dough's weight as the starting volume, `docs/SPIKE.md` "The dough's weight":
/// `cargo test --release -p proofreader-core starting_volume -- --ignored --nocapture`.
/// For a start from the scan, the weight, and both: `rise_errors`, then `forecast_errors`. Scans
/// that all read 10 % too large do the same as dough that rose by 10 % before the first one.
#[test]
#[ignore = "prints a table, checks nothing"]
fn starting_volume() {
    for (what, growths) in growths() {
        let all = all_grown(&growths);
        table_row(&format!("{what}, true volumes"), &all, TRUTH, 0.0, 200);
        for before in [0.0, 0.1, 0.2] {
            let what = format!("{what}, bowl, risen {before} before");
            table_row(&what, &all, LIKELY, before, 200);
        }
        table_row(&format!("{what}, no file"), &all, ANY_PLAIN, 0.0, 200);
        for ((name, _), all) in SHAPES.iter().zip(all.chunks(growths.len())) {
            for (how, volume) in [("bowl", LIKELY), ("no file", ANY_PLAIN)] {
                table_row(&format!("{what}, {name}, {how}"), all, volume, 0.0, 60);
            }
        }
    }
    for (what, ball, slumps) in [
        ("ball", BALL, false),
        ("tight ball", SPHERE, false),
        ("ball, slumps", BALL, true),
        ("tight ball, slumps", SPHERE, true),
    ] {
        let all = [2.0, 2.5, 4.0].map(|curve| on_the_counter(Dough { curve, ..ball }, slumps));
        for before in [0.0, 0.2] {
            let what = format!("counter, {what}, risen {before} before");
            table_row(&what, &all, ANY_PLAIN, before, 100);
        }
    }
}

/// Share of scans, in %.
#[derive(Default, Clone, Copy)]
struct Warned {
    small: f64,
    large: f64,
    /// Already refused, because the dough can't lie in the bowl like this.
    refused: f64,
}

/// How often `check_weight` warns about noisy scans of this dough in all bowls, with the counter
/// found this far too low. `before` is the rise before the scan that the density does not include;
/// from 0.5 on it is a later scan.
fn warned(doughs: impl Fn(&Real) -> Vec<Dough>, too_low: f32, before: f64, file: bool) -> Warned {
    const DENSITIES: u32 = 20;
    let mut noise = Noise(1);
    let mut counts = Warned::default();
    let mut all = 0.0;
    for (_, shape) in SHAPES {
        let real = Real::new(shape);
        for dough in doughs(&real) {
            for _ in 0..trials() {
                all += 1.0;
                let (scan, truth) = dough.scan(&real, TYPICAL, &mut noise);
                let mut scan = lifted(&scan, too_low);
                scan.volume_m3 *= noise.normal(OTHER_ERROR).exp();
                let base = BASE + noise.normal(0.001);
                let steps = real.water(&mut noise, 0.001);
                let bowl = Bowl::from_water(&steps, RIM, None, base).unwrap();
                let inside = bowl.dough_volume(&scan, None);
                if file && inside.is_err() {
                    counts.refused += 1.0;
                    continue;
                }
                let inside = inside.ok().filter(|_| file);
                for _ in 0..DENSITIES {
                    let density = 1060.0 * noise.normal(DENSITY_ERROR).exp() / (1.0 + before);
                    let grams = truth * density * 1000.0;
                    let check = check_weight(grams, scan.volume_m3, inside.as_ref(), before < 0.5);
                    match check.unwrap().fit {
                        WeightFit::Fits => {}
                        WeightFit::TooSmall => counts.small += 1.0 / f64::from(DENSITIES),
                        WeightFit::TooLarge => counts.large += 1.0 / f64::from(DENSITIES),
                    }
                }
            }
        }
    }
    let Warned {
        small,
        large,
        refused,
    } = counts;
    let [small, large, refused] = [small, large, refused].map(|n| 100.0 * n / all);
    Warned {
        small,
        large,
        refused,
    }
}

/// `docs/SPIKE.md`, "The dough's weight", has the results of
/// `BOWL_TRIALS=40 cargo test --release -p proofreader-core weight_warns -- --nocapture`
#[test]
fn weight_warns_about_a_wrong_counter() {
    let balls = |ball: Dough| {
        [2.0, 2.5, 4.0]
            .map(|curve| Dough { curve, ..ball })
            .to_vec()
    };
    let at_wall = |bowl: &Real| {
        #[allow(clippy::cast_precision_loss)]
        let depth = bowl.volume.partition_point(|v| *v < 0.8e-3) as f64 * FINE;
        vec![filling(bowl, depth)]
    };
    let report = |what: &str, dough: &dyn Fn(&Real) -> Vec<Dough>| {
        let cases = [
            ("right counter", 0.0, 0.0, true),
            ("right counter, 10 % risen before", 0.0, 0.1, true),
            ("right counter, 20 % risen before", 0.0, 0.2, true),
            (
                "right counter, second rise",
                0.0,
                1060.0 / 860.0 - 1.0,
                true,
            ),
            ("counter 2 cm too high", -0.02, 0.0, true),
            ("counter 2 cm too low", 0.02, 0.0, true),
            ("counter 2 cm too high, 50 % risen", -0.02, 0.5, true),
            ("right counter, no file", 0.0, 0.0, false),
            ("counter 2 cm too high, no file", -0.02, 0.0, false),
        ];
        cases.map(|(case, too_low, before, file)| {
            let w = warned(dough, too_low, before, file);
            eprintln!(
                "{what}, {case}: {:.1} % too small, {:.1} % too large, {:.1} % refused",
                w.small, w.large, w.refused
            );
            w
        })
    };
    for (what, high) in [("ball", 40.0), ("tight ball", 0.0), ("at the wall", 90.0)] {
        let dough = |bowl: &Real| match what {
            "ball" => balls(BALL),
            "tight ball" => balls(SPHERE),
            _ => at_wall(bowl),
        };
        let [right, _, _, _, too_high, _, _, no_file, _] = report(what, &dough);
        assert!(right.small + right.large < 6.0, "{what}: false warnings");
        assert!(too_high.small >= high, "{what}: missed");
        assert!(no_file.small < 1.0 && no_file.large == 0.0, "{what}");
    }
}
