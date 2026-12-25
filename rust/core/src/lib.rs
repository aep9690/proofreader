//! Proofreader's measurement and model algorithms.
//!
//! This crate is pure Rust with no platform code. The same compiled logic runs
//! on the phone (through the `proofreader-ffi` crate and its generated Kotlin
//! bindings) and on a computer (through the `proofreader-py` Python module), so
//! an algorithm prototyped offline is the one that ships.
//!
//! Library code never panics on bad input: every fallible function returns
//! [`CoreError`], and the clippy lints in the workspace enforce that.
#![forbid(unsafe_code)]

mod align;
mod bowl;
mod error;
mod geometry;
mod grid;
mod outline;
mod rise;
mod scan;
mod volume;
mod warmth;
mod weight;

pub use bowl::{Bowl, BowlVolume, WaterStep};
pub use error::CoreError;
pub use geometry::{
    Camera, Intrinsics, Pose, center_distance_mm, depth_to_world_points, is_tracking_jump,
    look_at_point, pixel_to_world,
};
pub use outline::{DoughMask, dough_mask};
pub use rise::{Likely, RiseEstimate, RiseScan, estimate_rise};
pub use scan::{DoughScan, DoughVolume};
pub use volume::{VolumeEstimate, percent_rise, volume_between};
pub use warmth::{Reading, Temperatures};
pub use weight::{WeightCheck, WeightFit, check_weight};

/// Version of this crate, so the app and the analysis tools can report which
/// algorithm build produced a result.
#[must_use]
pub fn version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}
