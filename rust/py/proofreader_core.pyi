"""Type stubs for the Rust extension module, read by mypy and editors."""

from collections.abc import Buffer
from typing import final

@final
class VolumeEstimate:
    @property
    def volume_m3(self) -> float: ...
    @property
    def valid_cells(self) -> int: ...
    @property
    def total_cells(self) -> int: ...
    @property
    def coverage(self) -> float: ...

def version() -> str: ...
def volume_between(surface: Buffer, reference: Buffer, cell_area_m2: float) -> VolumeEstimate:
    """Volume between two float32 height fields of the same size. Raises ValueError."""

def percent_rise(initial_m3: float, volume_m3: float) -> float:
    """Percent rise ΔV / V₀ × 100. Raises ValueError for non-positive volumes."""
