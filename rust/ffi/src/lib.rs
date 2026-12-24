//! Kotlin-facing wrapper around [`proofreader_core`].
//!
//! uniffi reads the `#[uniffi::export]` items below and generates Kotlin
//! classes and functions that call them through JNA. Keep this layer thin:
//! convert types, call the core, convert errors. A Rust panic here becomes a
//! Kotlin `InternalException` rather than a crash, because the release profile
//! keeps `panic = "unwind"`.

uniffi::setup_scaffolding!();

/// Why a measurement could not be made. Mirrors [`proofreader_core::CoreError`].
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum MeasureError {
    /// The two grids have different sizes.
    #[error("grid sizes differ: surface {surface}, reference {reference}")]
    LengthMismatch {
        /// Cells in the dough-surface grid.
        surface: u64,
        /// Cells in the reference grid.
        reference: u64,
    },
    /// Cell area not finite and positive.
    #[error("invalid cell area {area}")]
    InvalidCellArea {
        /// The rejected area.
        area: f64,
    },
    /// No cell had valid depth in both scans.
    #[error("no cell has valid depth in both scans")]
    NoValidCells,
    /// An image is not a whole number of rows, or images differ in size.
    #[error("invalid image shape: {len} pixels, width {width}")]
    InvalidImageShape {
        /// Pixels in the buffer.
        len: u64,
        /// Row width.
        width: u64,
    },
    /// Camera intrinsics are invalid.
    #[error("invalid camera intrinsics")]
    InvalidIntrinsics,
    /// Camera pose is invalid.
    #[error("invalid camera pose")]
    InvalidPose,
    /// A volume was not finite and positive.
    #[error("invalid volume {volume}")]
    InvalidVolume {
        /// The rejected volume.
        volume: f64,
    },
}

impl From<proofreader_core::CoreError> for MeasureError {
    fn from(e: proofreader_core::CoreError) -> Self {
        use proofreader_core::CoreError as E;
        match e {
            E::LengthMismatch { surface, reference } => Self::LengthMismatch {
                surface: surface as u64,
                reference: reference as u64,
            },
            E::InvalidCellArea(area) => Self::InvalidCellArea { area },
            E::NoValidCells => Self::NoValidCells,
            E::InvalidVolume(volume) => Self::InvalidVolume { volume },
            E::InvalidImageShape { len, width } => Self::InvalidImageShape {
                len: len as u64,
                width: width as u64,
            },
            E::InvalidIntrinsics => Self::InvalidIntrinsics,
            E::InvalidPose => Self::InvalidPose,
        }
    }
}

/// Result of [`volume_between`].
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct VolumeEstimate {
    /// Volume between the surfaces, in cubic metres.
    pub volume_m3: f64,
    /// Cells where both grids had valid heights.
    pub valid_cells: u64,
    /// All cells in the grid.
    pub total_cells: u64,
    /// `valid_cells / total_cells`, from 0 to 1.
    pub coverage: f64,
}

/// Version of the Rust core inside this app build.
#[uniffi::export]
#[must_use]
pub fn core_version() -> String {
    proofreader_core::version().to_owned()
}

/// See [`proofreader_core::volume_between`].
///
/// # Errors
/// See [`MeasureError`].
#[uniffi::export]
#[allow(clippy::needless_pass_by_value)] // uniffi passes owned values across the FFI
pub fn volume_between(
    surface: Vec<f32>,
    reference: Vec<f32>,
    cell_area_m2: f64,
) -> Result<VolumeEstimate, MeasureError> {
    let est = proofreader_core::volume_between(&surface, &reference, cell_area_m2)?;
    Ok(VolumeEstimate {
        volume_m3: est.volume_m3,
        valid_cells: est.valid_cells,
        total_cells: est.total_cells,
        coverage: est.coverage(),
    })
}

/// See [`proofreader_core::percent_rise`].
///
/// # Errors
/// [`MeasureError::InvalidVolume`] if either volume is not finite and positive.
#[uniffi::export]
pub fn percent_rise(initial_m3: f64, volume_m3: f64) -> Result<f64, MeasureError> {
    Ok(proofreader_core::percent_rise(initial_m3, volume_m3)?)
}

/// See [`proofreader_core::center_distance_mm`]. `depth` is the image as recorded:
/// little-endian `u16` millimetres, tightly packed.
///
/// # Errors
/// [`MeasureError::InvalidImageShape`] if the buffer is not a whole number of rows.
#[uniffi::export]
#[allow(clippy::needless_pass_by_value)] // uniffi passes owned values across the FFI
pub fn center_distance_mm(depth: Vec<u8>, width: u32) -> Result<Option<u16>, MeasureError> {
    let (pixels, rest) = depth.as_chunks::<2>();
    if !rest.is_empty() {
        return Err(MeasureError::InvalidImageShape {
            len: pixels.len() as u64,
            width: u64::from(width),
        });
    }
    let mm: Vec<u16> = pixels.iter().map(|&b| u16::from_le_bytes(b)).collect();
    Ok(proofreader_core::center_distance_mm(&mm, width as usize)?)
}
