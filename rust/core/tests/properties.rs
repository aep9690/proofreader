//! Property-based tests: random inputs, including NaN and extreme values,
//! must never panic and must satisfy invariants that hold for any dough.
#![allow(missing_docs)]

use proofreader_core::{CoreError, percent_rise, volume_between};
use proptest::prelude::*;

/// Heights as the depth pipeline might produce them, including missing (NaN) and garbage values.
fn height() -> impl Strategy<Value = f32> {
    prop_oneof![
        8 => -1.0_f32..1.0,
        1 => Just(f32::NAN),
        1 => prop::num::f32::ANY,
    ]
}

fn grids() -> impl Strategy<Value = (Vec<f32>, Vec<f32>)> {
    (0_usize..400).prop_flat_map(|n| {
        (
            prop::collection::vec(height(), n),
            prop::collection::vec(height(), n),
        )
    })
}

proptest! {
    #[test]
    fn never_panics_on_any_input(
        s in prop::collection::vec(height(), 0..50),
        r in prop::collection::vec(height(), 0..50),
        area in prop::num::f64::ANY,
    ) {
        let _ = volume_between(&s, &r, area);
    }

    #[test]
    fn volume_is_non_negative_and_coverage_bounded((s, r) in grids(), area in 1e-8_f64..1.0) {
        match volume_between(&s, &r, area) {
            Ok(est) => {
                prop_assert!(est.volume_m3.is_finite() && est.volume_m3 >= 0.0);
                prop_assert!(est.valid_cells <= est.total_cells);
                prop_assert!((0.0..=1.0).contains(&est.coverage()));
            }
            Err(e) => prop_assert_eq!(e, CoreError::NoValidCells),
        }
    }

    #[test]
    fn raising_the_surface_never_lowers_the_volume(
        (s, r) in grids(),
        lift in 0.0_f32..0.5,
    ) {
        let raised: Vec<f32> = s.iter().map(|h| h + lift).collect();
        if let (Ok(a), Ok(b)) = (volume_between(&s, &r, 1e-4), volume_between(&raised, &r, 1e-4))
            && a.volume_m3.is_finite()
            && b.volume_m3.is_finite()
        {
            prop_assert!(b.volume_m3 >= a.volume_m3 * (1.0 - 1e-9));
        }
    }

    #[test]
    fn percent_rise_round_trips(v0 in 1e-6_f64..1.0, ratio in 0.1_f64..5.0) {
        let p = percent_rise(v0, v0 * ratio).unwrap();
        prop_assert!((p - (ratio - 1.0) * 100.0).abs() < 1e-6);
    }
}

mod geometry {
    use proofreader_core::{Intrinsics, Pose, depth_to_world_points};
    use proptest::prelude::*;

    fn unit_quat() -> impl Strategy<Value = [f32; 4]> {
        prop::array::uniform4(-1.0_f32..1.0)
            .prop_filter("non-zero", |q| q.iter().map(|v| v * v).sum::<f32>() > 0.01)
    }

    proptest! {
        /// A rigid transform preserves distances: the camera-to-point distance in the
        /// world equals the length of the back-projected ray.
        #[test]
        fn rigid_transform_preserves_ray_length(
            d in 100_u16..5000,
            u in 0_usize..8,
            v in 0_usize..6,
            q in unit_quat(),
            t in prop::array::uniform3(-5.0_f32..5.0),
        ) {
            let width = 8;
            let mut depth = vec![0_u16; width * 6];
            depth[v * width + u] = d;
            let conf = vec![255_u8; depth.len()];
            let k = Intrinsics { fx: 50.0, fy: 50.0, cx: 3.5, cy: 2.5 };
            let pose = Pose { translation: t, rotation: q };
            let pts = depth_to_world_points(&depth, &conf, width, &k, &pose, 0, 10.0).unwrap();
            prop_assert_eq!(pts.len(), 1);
            let z = f32::from(d) / 1000.0;
            #[allow(clippy::cast_precision_loss)]
            let (x, y) = ((u as f32 - 3.5) * z / 50.0, (v as f32 - 2.5) * z / 50.0);
            let ray = (x * x + y * y + z * z).sqrt();
            let p = pts[0];
            let dist = ((p[0] - t[0]).powi(2) + (p[1] - t[1]).powi(2) + (p[2] - t[2]).powi(2)).sqrt();
            prop_assert!((dist - ray).abs() < 1e-3 * ray.max(1.0));
        }

        #[test]
        fn never_panics(
            depth in prop::collection::vec(any::<u16>(), 0..64),
            width in 0_usize..10,
            fx in prop::num::f32::ANY,
            q in prop::array::uniform4(prop::num::f32::ANY),
        ) {
            let conf = vec![255_u8; depth.len()];
            let k = Intrinsics { fx, fy: 1.0, cx: 0.0, cy: 0.0 };
            let pose = Pose { translation: [0.0; 3], rotation: q };
            let _ = depth_to_world_points(&depth, &conf, width, &k, &pose, 0, 10.0);
        }
    }
}
