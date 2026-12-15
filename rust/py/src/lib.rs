//! Python module `proofreader_core`: the Rust core, callable from numpy code.
//!
//! Arrays come in through the buffer protocol, so a contiguous `numpy.float32`
//! array is copied once with `memcpy` rather than converted element by element.

use core_algos::CoreError;
use pyo3::buffer::PyBuffer;
use pyo3::exceptions::PyValueError;
use pyo3::prelude::*;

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

/// The Python module.
#[pymodule]
#[pyo3(name = "proofreader_core")]
fn py_module(m: &Bound<'_, PyModule>) -> PyResult<()> {
    m.add_class::<VolumeEstimate>()?;
    m.add_function(wrap_pyfunction!(version, m)?)?;
    m.add_function(wrap_pyfunction!(volume_between, m)?)?;
    m.add_function(wrap_pyfunction!(percent_rise, m)?)?;
    Ok(())
}
