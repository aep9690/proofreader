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
    /// No level surface was found around the dough.
    #[error("could not find the counter around the dough")]
    NoCounter,
    /// Too few points were recognised as dough.
    #[error("could not find the dough in the scan")]
    NoDough,
    /// A volume was not finite and positive.
    #[error("invalid volume {volume}")]
    InvalidVolume {
        /// The rejected volume.
        volume: f64,
    },
    /// Measurements that no round bowl has, or that don't fit the dough.
    #[error("{reason}")]
    InvalidBowl {
        /// What is wrong with them.
        reason: String,
    },
    /// The rise can't be estimated from this input.
    #[error("{reason}")]
    InvalidRiseInput {
        /// What is wrong with it.
        reason: String,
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
            E::NoCounter => Self::NoCounter,
            E::NoDough => Self::NoDough,
            E::InvalidBowl(_) | E::BowlMismatch | E::DoughFloats => Self::InvalidBowl {
                reason: e.to_string(),
            },
            E::NoScans
            | E::InvalidWeight(_)
            | E::InvalidTime(_)
            | E::InvalidTemperature(_)
            | E::InvalidTarget(_) => Self::InvalidRiseInput {
                reason: e.to_string(),
            },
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
    let mm = depth_from_bytes(&depth, width)?;
    Ok(proofreader_core::center_distance_mm(&mm, width as usize)?)
}

/// Little-endian `u16` pixels, as recorded, to numbers.
fn depth_from_bytes(depth: &[u8], width: u32) -> Result<Vec<u16>, MeasureError> {
    let (pixels, rest) = depth.as_chunks::<2>();
    if !rest.is_empty() {
        return Err(MeasureError::InvalidImageShape {
            len: pixels.len() as u64,
            width: u64::from(width),
        });
    }
    Ok(pixels.iter().map(|&b| u16::from_le_bytes(b)).collect())
}

/// See [`proofreader_core::Camera`]. Take the intrinsics from ARCore's
/// `camera.textureIntrinsics`, not `imageIntrinsics`.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TextureCamera {
    /// Focal length x, pixels.
    pub fx: f32,
    /// Focal length y, pixels.
    pub fy: f32,
    /// Principal point x, pixels.
    pub cx: f32,
    /// Principal point y, pixels.
    pub cy: f32,
    /// Texture width, pixels.
    pub width: u32,
    /// Texture height, pixels.
    pub height: u32,
    /// Camera-to-world translation, metres: x, y, z.
    pub translation: Vec<f32>,
    /// Camera-to-world rotation quaternion: x, y, z, w.
    pub rotation: Vec<f32>,
}

/// A point in ARCore's world frame, metres.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct WorldPoint {
    /// Right.
    pub x: f32,
    /// Up.
    pub y: f32,
    /// Towards the viewer at the start of the session.
    pub z: f32,
}

/// See [`proofreader_core::pixel_to_world`]. `depth` is little-endian `u16` millimetres.
///
/// # Errors
/// See [`MeasureError`].
#[uniffi::export]
#[allow(clippy::needless_pass_by_value)] // uniffi passes owned values across the FFI
pub fn pixel_to_world(
    depth: Vec<u8>,
    width: u32,
    u: f32,
    v: f32,
    camera: TextureCamera,
) -> Result<Option<WorldPoint>, MeasureError> {
    let mm = depth_from_bytes(&depth, width)?;
    let (Ok(translation), Ok(rotation)) = (
        <[f32; 3]>::try_from(camera.translation),
        <[f32; 4]>::try_from(camera.rotation),
    ) else {
        return Err(MeasureError::InvalidPose);
    };
    let cam = proofreader_core::Camera {
        intrinsics: proofreader_core::Intrinsics {
            fx: camera.fx,
            fy: camera.fy,
            cx: camera.cx,
            cy: camera.cy,
        },
        size: (camera.width, camera.height),
        pose: proofreader_core::Pose {
            translation,
            rotation,
        },
    };
    let point = proofreader_core::pixel_to_world(&mm, width as usize, (u, v), &cam)?;
    Ok(point.map(|[x, y, z]| WorldPoint { x, y, z }))
}

/// See [`proofreader_core::is_tracking_jump`].
#[uniffi::export]
#[must_use]
pub fn is_tracking_jump(distance_m: f32, dt_s: f32) -> bool {
    proofreader_core::is_tracking_jump(distance_m, dt_s)
}
