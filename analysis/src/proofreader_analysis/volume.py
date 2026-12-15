"""Numpy-friendly wrappers around the Rust volume functions."""

from __future__ import annotations

from typing import TYPE_CHECKING

import numpy as np
import proofreader_core
from proofreader_core import VolumeEstimate

if TYPE_CHECKING:
    from numpy.typing import ArrayLike

__all__ = ["VolumeEstimate", "core_version", "percent_rise", "volume_between"]


def core_version() -> str:
    """Return the version of the Rust core in use."""
    return proofreader_core.version()


def volume_between(surface: ArrayLike, reference: ArrayLike, cell_area_m2: float) -> VolumeEstimate:
    """Volume between two height fields (metres) on the same grid.

    NaN heights mark missing depth and are skipped. Raises ``ValueError`` if the
    grids differ in shape, the cell area is not positive, or no cell is valid.
    """
    s = np.ascontiguousarray(surface, dtype=np.float32)
    r = np.ascontiguousarray(reference, dtype=np.float32)
    if s.shape != r.shape:
        msg = f"grid shapes differ: surface {s.shape}, reference {r.shape}"
        raise ValueError(msg)
    return proofreader_core.volume_between(s, r, cell_area_m2)


def percent_rise(initial_m3: float, volume_m3: float) -> float:
    """Percent rise ΔV / V₀ × 100."""
    return proofreader_core.percent_rise(initial_m3, volume_m3)
