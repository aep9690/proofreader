//! Python module `proofreader_core`: the Rust core, callable from numpy code.
//!
//! Arrays come in through the buffer protocol, so a contiguous `numpy.float32`
//! array is copied once with `memcpy` rather than converted element by element.

use core_algos::CoreError;
use pyo3::buffer::PyBuffer;
use pyo3::exceptions::PyValueError;
use pyo3::prelude::*;
use pyo3::types::PyBytes;

#[allow(clippy::needless_pass_by_value)] // used as `map_err(to_py_err)`
fn to_py_err(e: CoreError) -> PyErr {
    PyValueError::new_err(e.to_string())
}

/// Result of `volume_between`.
#[pyclass(frozen, get_all, module = "proofreader_core")]
#[derive(Debug, Clone, Copy)]
struct VolumeEstimate {
    volume_m3: f64,
    valid_cells: u64,
    total_cells: u64,
    coverage: f64,
}

#[pymethods]
impl VolumeEstimate {
    fn __repr__(&self) -> String {
        format!(
            "VolumeEstimate(volume_m3={}, valid_cells={}, total_cells={}, coverage={})",
            self.volume_m3, self.valid_cells, self.total_cells, self.coverage
        )
    }
}

/// Version of the Rust core.
#[pyfunction]
fn version() -> &'static str {
    core_algos::version()
}

/// Volume between two float32 height fields of the same size (any shape, row-major).
#[pyfunction]
fn volume_between(
    py: Python<'_>,
    surface: &Bound<'_, PyAny>,
    reference: &Bound<'_, PyAny>,
    cell_area_m2: f64,
) -> PyResult<VolumeEstimate> {
    let surface = PyBuffer::<f32>::get(surface)?.to_vec(py)?;
    let reference = PyBuffer::<f32>::get(reference)?.to_vec(py)?;
    let est = core_algos::volume_between(&surface, &reference, cell_area_m2).map_err(to_py_err)?;
    Ok(VolumeEstimate {
        volume_m3: est.volume_m3,
        valid_cells: est.valid_cells,
        total_cells: est.total_cells,
        coverage: est.coverage(),
    })
}

/// Percent rise ΔV / V₀ × 100.
#[pyfunction]
fn percent_rise(initial_m3: f64, volume_m3: f64) -> PyResult<f64> {
    core_algos::percent_rise(initial_m3, volume_m3).map_err(to_py_err)
}

/// Back-projects a depth image (uint16 mm) to world points; returns packed float32 x, y, z.
///
/// `intrinsics` is `(fx, fy, cx, cy)` at the depth image's resolution; `pose` is
/// `(tx, ty, tz, qx, qy, qz, qw)`, ARCore's camera-to-world pose.
#[pyfunction]
#[allow(clippy::too_many_arguments)]
fn depth_to_world_points<'py>(
    py: Python<'py>,
    depth_mm: &Bound<'py, PyAny>,
    confidence: &Bound<'py, PyAny>,
    width: usize,
    intrinsics: (f32, f32, f32, f32),
    pose: (f32, f32, f32, f32, f32, f32, f32),
    min_confidence: u8,
    max_depth_m: f32,
) -> PyResult<Bound<'py, PyBytes>> {
    let depth = PyBuffer::<u16>::get(depth_mm)?.to_vec(py)?;
    let conf = PyBuffer::<u8>::get(confidence)?.to_vec(py)?;
    let (fx, fy, cx, cy) = intrinsics;
    let (tx, ty, tz, qx, qy, qz, qw) = pose;
    let points = core_algos::depth_to_world_points(
        &depth,
        &conf,
        width,
        &core_algos::Intrinsics { fx, fy, cx, cy },
        &core_algos::Pose {
            translation: [tx, ty, tz],
            rotation: [qx, qy, qz, qw],
        },
        min_confidence,
        max_depth_m,
    )
    .map_err(to_py_err)?;
    let bytes: Vec<u8> = points
        .iter()
        .flatten()
        .flat_map(|v| v.to_le_bytes())
        .collect();
    Ok(PyBytes::new(py, &bytes))
}

/// Finds the dough in a packed uint8 RGB photo from a point on it, `(u, v)` as fractions of the
/// width and height. Returns `(width, height, mask)`, one byte per mask pixel, or `None`.
#[pyfunction]
fn dough_mask<'py>(
    py: Python<'py>,
    rgb: &Bound<'py, PyAny>,
    width: usize,
    seed: (f32, f32),
) -> PyResult<Option<(usize, usize, Bound<'py, PyBytes>)>> {
    let rgb = PyBuffer::<u8>::get(rgb)?.to_vec(py)?;
    let mask = core_algos::dough_mask(&rgb, width, seed).map_err(to_py_err)?;
    Ok(mask.map(|m| {
        let bytes: Vec<u8> = m.inside.iter().map(|&b| u8::from(b)).collect();
        (m.width, m.height, PyBytes::new(py, &bytes))
    }))
}

type PyIntrinsics = (f32, f32, f32, f32);
type PyPose = (f32, f32, f32, f32, f32, f32, f32);

fn pose_from((tx, ty, tz, qx, qy, qz, qw): PyPose) -> core_algos::Pose {
    core_algos::Pose {
        translation: [tx, ty, tz],
        rotation: [qx, qy, qz, qw],
    }
}

fn camera_from(
    (fx, fy, cx, cy): PyIntrinsics,
    size: (u32, u32),
    pose: PyPose,
) -> core_algos::Camera {
    core_algos::Camera {
        intrinsics: core_algos::Intrinsics { fx, fy, cx, cy },
        size,
        pose: pose_from(pose),
    }
}

/// The world point closest to the optical axes of all poses.
#[pyfunction]
#[allow(clippy::needless_pass_by_value)] // PyO3 converts the list to an owned Vec
fn look_at_point(poses: Vec<PyPose>) -> PyResult<(f32, f32, f32)> {
    let poses: Vec<_> = poses.into_iter().map(pose_from).collect();
    let [x, y, z] = core_algos::look_at_point(&poses).map_err(to_py_err)?;
    Ok((x, y, z))
}

/// Whether the camera moved too far in `dt_s` seconds to be a slow sweep.
#[pyfunction]
fn is_tracking_jump(distance_m: f32, dt_s: f32) -> bool {
    core_algos::is_tracking_jump(distance_m, dt_s)
}

/// Collects one sweep's depth images and photos and measures the dough.
#[pyclass(module = "proofreader_core")]
struct DoughScan(core_algos::DoughScan);

/// Result of `DoughScan.measure`.
#[pyclass(frozen, module = "proofreader_core")]
struct DoughVolume(core_algos::DoughVolume);

#[pymethods]
impl DoughVolume {
    #[getter]
    fn volume_m3(&self) -> f64 {
        self.0.volume_m3
    }

    #[getter]
    fn half_volumes_m3(&self) -> (f64, f64) {
        self.0.half_volumes_m3.into()
    }

    #[getter]
    fn footprint_m2(&self) -> f64 {
        self.0.footprint_m2
    }

    #[getter]
    fn height_m(&self) -> f64 {
        self.0.height_m
    }

    #[getter]
    fn filled(&self) -> f64 {
        self.0.filled
    }

    #[getter]
    fn points<'py>(&self, py: Python<'py>) -> Bound<'py, PyBytes> {
        let values = self.0.points.iter().flatten();
        let bytes: Vec<u8> = values.flat_map(|x| x.to_le_bytes()).collect();
        PyBytes::new(py, &bytes)
    }
}

/// The inside of a round bowl standing on the counter.
#[pyclass(frozen, module = "proofreader_core")]
struct Bowl(core_algos::Bowl);

/// Result of `Bowl.dough_volume`.
#[pyclass(frozen, get_all, module = "proofreader_core")]
struct BowlVolume {
    volume_m3: f64,
    range_m3: (f64, f64),
    centre: (f32, f32),
    touching: f64,
}

#[pymethods]
impl Bowl {
    #[staticmethod]
    #[pyo3(signature = (steps, rim_width_m, base_height_m, depth_m=None))]
    #[allow(clippy::needless_pass_by_value)] // PyO3 converts the list to an owned Vec
    fn from_water(
        steps: Vec<(f64, f64)>,
        rim_width_m: f64,
        base_height_m: f64,
        depth_m: Option<f64>,
    ) -> PyResult<Self> {
        let step = |&(grams, depth_m): &(f64, f64)| core_algos::WaterStep { grams, depth_m };
        let steps: Vec<_> = steps.iter().map(step).collect();
        core_algos::Bowl::from_water(&steps, rim_width_m, depth_m, base_height_m)
            .map(Self)
            .map_err(to_py_err)
    }

    #[staticmethod]
    fn from_ruler(
        rim_width_m: f64,
        base_width_m: f64,
        depth_m: f64,
        base_height_m: f64,
    ) -> PyResult<Self> {
        core_algos::Bowl::from_ruler(rim_width_m, base_width_m, depth_m, base_height_m)
            .map(Self)
            .map_err(to_py_err)
    }

    fn radius_at(&self, height_m: f64) -> f64 {
        self.0.radius_at(height_m)
    }

    fn volume_to(&self, height_m: f64) -> f64 {
        self.0.volume_to(height_m)
    }

    #[pyo3(signature = (dough, centre=None))]
    fn dough_volume(
        &self,
        dough: &DoughVolume,
        centre: Option<(f32, f32)>,
    ) -> PyResult<BowlVolume> {
        let centre = centre.map(|(x, z)| [x, z]);
        let v = self.0.dough_volume(&dough.0, centre).map_err(to_py_err)?;
        Ok(BowlVolume {
            volume_m3: v.volume_m3,
            range_m3: v.range_m3.into(),
            centre: v.centre.into(),
            touching: v.touching,
        })
    }
}

/// Result of `check_weight`.
#[pyclass(frozen, get_all, module = "proofreader_core")]
struct WeightCheck {
    fresh_m3: f64,
    too_small: bool,
    too_large: bool,
}

/// Compares a scan with the volume that `grams` of fresh dough have.
#[pyfunction]
#[pyo3(signature = (grams, volume_m3, in_bowl=None, *, fresh))]
fn check_weight(
    grams: f64,
    volume_m3: f64,
    in_bowl: Option<&BowlVolume>,
    fresh: bool,
) -> PyResult<WeightCheck> {
    let in_bowl = in_bowl.map(|b| core_algos::BowlVolume {
        volume_m3: b.volume_m3,
        range_m3: b.range_m3.into(),
        centre: b.centre.into(),
        touching: b.touching,
    });
    let check = core_algos::check_weight(grams, volume_m3, in_bowl.as_ref(), fresh);
    let check = check.map_err(to_py_err)?;
    Ok(WeightCheck {
        fresh_m3: check.fresh_m3,
        too_small: check.fit == core_algos::WeightFit::TooSmall,
        too_large: check.fit == core_algos::WeightFit::TooLarge,
    })
}

#[pymethods]
impl DoughScan {
    #[new]
    fn new(spot: (f32, f32, f32)) -> Self {
        Self(core_algos::DoughScan::new([spot.0, spot.1, spot.2]))
    }

    #[allow(clippy::too_many_arguments)]
    fn add_depth(
        &mut self,
        py: Python<'_>,
        depth_mm: &Bound<'_, PyAny>,
        confidence: &Bound<'_, PyAny>,
        width: usize,
        intrinsics: PyIntrinsics,
        size: (u32, u32),
        pose: PyPose,
    ) -> PyResult<()> {
        let depth = PyBuffer::<u16>::get(depth_mm)?.to_vec(py)?;
        let conf = PyBuffer::<u8>::get(confidence)?.to_vec(py)?;
        self.0
            .add_depth(&depth, &conf, width, &camera_from(intrinsics, size, pose))
            .map_err(to_py_err)
    }

    fn add_photo(
        &mut self,
        py: Python<'_>,
        rgb: &Bound<'_, PyAny>,
        width: usize,
        intrinsics: PyIntrinsics,
        size: (u32, u32),
        pose: PyPose,
    ) -> PyResult<bool> {
        let rgb = PyBuffer::<u8>::get(rgb)?.to_vec(py)?;
        self.0
            .add_photo(&rgb, width, &camera_from(intrinsics, size, pose))
            .map_err(to_py_err)
    }

    #[pyo3(signature = (bowl=None))]
    fn measure(&self, bowl: Option<&Bowl>) -> PyResult<DoughVolume> {
        let volume = match bowl {
            Some(bowl) => self.0.measure_in(&bowl.0),
            None => self.0.measure(),
        };
        volume.map(DoughVolume).map_err(to_py_err)
    }
}

/// `(low, middle, high)`.
type PyLikely = (f64, f64, f64);
/// `(hours since the first scan, value)`.
type PySeries = Vec<(f64, f64)>;

/// Result of `estimate_rise`.
#[pyclass(frozen, get_all, module = "proofreader_core")]
struct RiseEstimate {
    start_volume_m3: f64,
    rise: PyLikely,
    final_rise: PyLikely,
    target_time_h: PyLikely,
    target_chance: f64,
}

/// Fits the rise to scans `(hours, m³)` and temperatures `(hours, °C)`.
#[pyfunction]
fn estimate_rise(
    scans: PySeries,
    ambient: PySeries,
    bowl: PySeries,
    dough: PySeries,
    target: f64,
    time_h: f64,
) -> PyResult<RiseEstimate> {
    let scans: Vec<_> = scans
        .into_iter()
        .map(|(time_h, volume_m3)| core_algos::RiseScan { time_h, volume_m3 })
        .collect();
    let readings = |series: PySeries| -> Vec<core_algos::Reading> {
        let reading = |(time_h, celsius)| core_algos::Reading { time_h, celsius };
        series.into_iter().map(reading).collect()
    };
    let temperatures = core_algos::Temperatures {
        ambient: readings(ambient),
        bowl: readings(bowl),
        dough: readings(dough),
    };
    let e = core_algos::estimate_rise(&scans, &temperatures, target, time_h).map_err(to_py_err)?;
    let likely = |l: core_algos::Likely| (l.low, l.middle, l.high);
    Ok(RiseEstimate {
        start_volume_m3: e.start_volume_m3,
        rise: likely(e.rise),
        final_rise: likely(e.final_rise),
        target_time_h: likely(e.target_time_h),
        target_chance: e.target_chance,
    })
}

/// Rescales `(fx, fy, cx, cy)` from image size `from_size` to `to_size` (each `(width, height)`).
/// For depth images, start from the camera texture's, not the CPU image's.
#[pyfunction]
fn scale_intrinsics(
    intrinsics: (f32, f32, f32, f32),
    from_size: (u32, u32),
    to_size: (u32, u32),
) -> PyResult<(f32, f32, f32, f32)> {
    let (fx, fy, cx, cy) = intrinsics;
    let k = core_algos::Intrinsics { fx, fy, cx, cy }
        .scaled(from_size, to_size)
        .map_err(to_py_err)?;
    Ok((k.fx, k.fy, k.cx, k.cy))
}

/// The Python module.
#[pymodule]
#[pyo3(name = "proofreader_core")]
fn py_module(m: &Bound<'_, PyModule>) -> PyResult<()> {
    m.add_class::<VolumeEstimate>()?;
    m.add_function(wrap_pyfunction!(version, m)?)?;
    m.add_function(wrap_pyfunction!(volume_between, m)?)?;
    m.add_function(wrap_pyfunction!(percent_rise, m)?)?;
    m.add_function(wrap_pyfunction!(depth_to_world_points, m)?)?;
    m.add_function(wrap_pyfunction!(scale_intrinsics, m)?)?;
    m.add_function(wrap_pyfunction!(dough_mask, m)?)?;
    m.add_function(wrap_pyfunction!(look_at_point, m)?)?;
    m.add_function(wrap_pyfunction!(is_tracking_jump, m)?)?;
    m.add_class::<DoughScan>()?;
    m.add_function(wrap_pyfunction!(estimate_rise, m)?)?;
    m.add_class::<RiseEstimate>()?;
    m.add_class::<DoughVolume>()?;
    m.add_class::<Bowl>()?;
    m.add_class::<BowlVolume>()?;
    m.add_function(wrap_pyfunction!(check_weight, m)?)?;
    m.add_class::<WeightCheck>()?;
    Ok(())
}
