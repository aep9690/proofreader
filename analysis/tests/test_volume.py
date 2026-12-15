"""Check the Rust core against an independent numpy reference implementation."""

import math

import numpy as np
import pytest
from hypothesis import given, settings
from hypothesis import strategies as st
from hypothesis.extra.numpy import arrays

from proofreader_analysis import core_version, percent_rise, volume_between


def numpy_reference(surface: np.ndarray, reference: np.ndarray, cell_area: float) -> float:
    s = surface.astype(np.float64)
    r = reference.astype(np.float64)
    valid = np.isfinite(s) & np.isfinite(r)
    return float(np.clip(s[valid] - r[valid], 0.0, None).sum() * cell_area)


def test_core_version_is_semver() -> None:
    assert len(core_version().split(".")) == 3


def test_bowl_shaped_dough() -> None:
    # 1 cm grid over a 20 cm square; dough is a 3 cm-thick dome inside a 9 cm radius.
    y, x = np.mgrid[-10:10, -10:10] * 0.01
    reference = np.zeros_like(x, dtype=np.float32)
    dome = np.maximum(0.0, 0.03 * (1 - (x**2 + y**2) / 0.09**2)).astype(np.float32)
    est = volume_between(dome, reference, 1e-4)
    assert est.coverage == 1.0
    assert est.volume_m3 == pytest.approx(numpy_reference(dome, reference, 1e-4), rel=1e-6)


def test_missing_depth_reduces_coverage() -> None:
    surface = np.array([[0.01, np.nan], [0.01, 0.01]])
    est = volume_between(surface, np.zeros((2, 2)), 1.0)
    assert est.valid_cells == 3
    assert est.coverage == pytest.approx(0.75)


@pytest.mark.parametrize(
    ("surface", "reference", "area"),
    [
        (np.zeros(3), np.zeros(4), 1.0),
        (np.zeros(3), np.zeros(3), 0.0),
        (np.full(3, np.nan), np.zeros(3), 1.0),
    ],
)
def test_bad_input_raises(surface: np.ndarray, reference: np.ndarray, area: float) -> None:
    with pytest.raises(ValueError):  # noqa: PT011
        volume_between(surface, reference, area)


def test_percent_rise() -> None:
    assert percent_rise(1.0, 2.0) == pytest.approx(100.0)
    with pytest.raises(ValueError, match="volume"):
        percent_rise(0.0, 1.0)


heights = st.floats(-1.0, 1.0, width=32) | st.just(math.nan)


@settings(max_examples=300)
@given(
    arrays(np.float32, st.tuples(st.integers(1, 30), st.integers(1, 30)), elements=heights),
    st.floats(1e-6, 1.0),
)
def test_matches_numpy_reference(surface: np.ndarray, area: float) -> None:
    reference = np.zeros_like(surface)
    if not np.isfinite(surface).any():
        with pytest.raises(ValueError, match="no cell"):
            volume_between(surface, reference, area)
        return
    est = volume_between(surface, reference, area)
    assert est.volume_m3 == pytest.approx(
        numpy_reference(surface, reference, area), rel=1e-9, abs=1e-12
    )
