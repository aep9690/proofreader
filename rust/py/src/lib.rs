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

/// Rescales `(fx, fy, cx, cy)` from image size `from_size` to `to_size` (each `(width, height)`).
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
    Ok(())
}
