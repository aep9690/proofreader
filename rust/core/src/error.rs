//! Errors returned by the algorithms.

/// Why an algorithm could not produce a trustworthy result.
///
/// The app shows these to the user rather than guessing ("garbage in, garbage
/// out"), so each variant should map to something the user can fix.
#[derive(Debug, Clone, PartialEq, thiserror::Error)]
pub enum CoreError {
    /// Two grids that must line up cell for cell have different sizes.
    #[error("grid sizes differ: surface has {surface} cells, reference has {reference}")]
    LengthMismatch {
        /// Cells in the dough-surface grid.
        surface: usize,
        /// Cells in the reference (empty container or counter) grid.
        reference: usize,
    },
    /// The area of one grid cell is zero, negative, infinite or NaN.
    #[error("cell area must be finite and positive, got {0}")]
    InvalidCellArea(f64),
    /// No cell had valid depth in both grids, so there is nothing to measure.
    #[error("no cell has valid depth in both scans")]
    NoValidCells,
    /// An image buffer is not a whole number of rows, or two images differ in size.
    #[error(
        "image of {len} pixels does not fit rows of width {width}, is too small, or sizes differ"
    )]
    InvalidImageShape {
        /// Pixels in the depth buffer.
        len: usize,
        /// Row width in pixels.
        width: usize,
    },
    /// Camera intrinsics are not finite or have non-positive focal lengths.
    #[error("invalid camera intrinsics")]
    InvalidIntrinsics,
    /// Camera pose has a zero or non-finite quaternion, or non-finite translation.
    #[error("invalid camera pose")]
    InvalidPose,
    /// No level surface was found around the dough.
    #[error("could not find the counter around the dough")]
    NoCounter,
    /// Too few points were recognised as dough.
    #[error("could not find the dough in the scan")]
    NoDough,
    /// A volume is zero, negative, infinite or NaN where a positive one is needed.
    #[error("volume must be finite and positive, got {0}")]
    InvalidVolume(f64),
    /// A weight is zero, negative, infinite or NaN.
    #[error("dough weight must be finite and positive, got {0}")]
    InvalidWeight(f64),
    /// A rise can't be estimated without a single scan.
    #[error("no scans to estimate the rise from")]
    NoScans,
    /// A time is before the first scan, more than 96 hours away, or not a number.
    #[error("time must be within 96 hours of the first scan")]
    InvalidTime(f64),
    /// A temperature no dough, bowl or kitchen has.
    #[error("implausible temperature: {0} °C")]
    InvalidTemperature(f64),
    /// The target rise is zero, negative, infinite or NaN.
    #[error("target rise must be finite and positive, got {0}")]
    InvalidTarget(f64),
    /// Measurements that no round bowl has.
    #[error("bowl: {0}")]
    InvalidBowl(String),
    /// The dough lies outside or below the bowl it should be in.
    #[error("the dough doesn't fit in this bowl")]
    BowlMismatch,
    /// The dough is too high above the bowl to be resting on it.
    #[error("the dough seems to float above the bowl: check the counter and base_height_mm")]
    DoughFloats,
}
