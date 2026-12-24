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

def depth_to_world_points(
    depth_mm: Buffer,
    confidence: Buffer,
    width: int,
    intrinsics: tuple[float, float, float, float],
    pose: tuple[float, float, float, float, float, float, float],
    min_confidence: int,
    max_depth_m: float,
) -> bytes:
    """Back-project a uint16 mm depth image to world points (packed little-endian float32 xyz)."""

def scale_intrinsics(
    intrinsics: tuple[float, float, float, float],
    from_size: tuple[int, int],
    to_size: tuple[int, int],
) -> tuple[float, float, float, float]:
    """Rescale (fx, fy, cx, cy) from one image size (width, height) to another (uniform scale, centre crop)."""

def dough_mask(rgb: Buffer, width: int, seed: tuple[float, float]) -> tuple[int, int, bytes] | None:
    """Find the dough in a packed uint8 RGB photo from a point on it (fractions of width, height).

    Returns (width, height, one byte per mask pixel) of a mask at most 160 pixels on its
    longer side, or None if the seed is outside the photo or the dough can't be told from its
    background.
    """
