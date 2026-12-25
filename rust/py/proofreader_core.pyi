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
    """Rescale (fx, fy, cx, cy) from one image size (width, height) to another (uniform scale, centre crop).

    For depth images, start from the camera texture's, not the CPU image's.
    """

def dough_mask(rgb: Buffer, width: int, seed: tuple[float, float]) -> tuple[int, int, bytes] | None:
    """Find the dough in a packed uint8 RGB photo from a point on it (fractions of width, height).

    Returns (width, height, one byte per mask pixel) of a mask at most 160 pixels on its
    longer side, or None if the seed is outside the photo or the dough can't be told from its
    background.
    """

type _Intrinsics = tuple[float, float, float, float]
type _Size = tuple[int, int]
type _Pose = tuple[float, float, float, float, float, float, float]

def look_at_point(poses: list[_Pose]) -> tuple[float, float, float]:
    """World point closest to the optical axes of all poses. Raises ValueError."""

def is_tracking_jump(distance_m: float, dt_s: float) -> bool:
    """Whether the camera moved too far in dt_s seconds to be a slow sweep."""

@final
class DoughVolume:
    @property
    def volume_m3(self) -> float: ...
    @property
    def half_volumes_m3(self) -> tuple[float, float]:
        """From only the first and only the second half of the sweep (0 if not enough).

        Each is measured on its own, apart from the photos and the starting point. Agreement
        doesn't prove the volume right: both can be wrong in the same way.
        """
    @property
    def footprint_m2(self) -> float: ...
    @property
    def height_m(self) -> float: ...
    @property
    def filled(self) -> float:
        """Share of the footprint without depth, filled in from its surroundings (0 to 1)."""
    @property
    def points(self) -> bytes:
        """Dough surface, packed little-endian float32: world x, height above counter, world z."""

@final
class DoughScan:
    """One sweep: add depth images and photos in order, then measure."""

    def __new__(cls, spot: tuple[float, float, float]) -> DoughScan: ...
    def add_depth(
        self,
        depth_mm: Buffer,
        confidence: Buffer,
        width: int,
        intrinsics: _Intrinsics,
        size: _Size,
        pose: _Pose,
    ) -> None:
        """Add a depth image. Intrinsics and size are the camera texture's."""

    def add_photo(
        self, rgb: Buffer, width: int, intrinsics: _Intrinsics, size: _Size, pose: _Pose
    ) -> bool:
        """Add a uint8 RGB photo. Returns whether the dough was found in it."""

    def measure(self, bowl: Bowl | None = None) -> DoughVolume:
        """Measure from the dough's top down to the counter.

        A bowl only allows dough higher above the counter; Bowl.dough_volume takes off the space
        under it. Raises ValueError if the counter or the dough can't be found.
        """

@final
class BowlVolume:
    @property
    def volume_m3(self) -> float: ...
    @property
    def range_m3(self) -> tuple[float, float]:
        """Least and most it can reasonably be, as the air under the dough's edge is hidden."""
    @property
    def centre(self) -> tuple[float, float]:
        """World x, z of the bowl's centre that was used."""
    @property
    def touching(self) -> float:
        """Share of the dough's edge that is at the bowl's wall (0 to 1)."""

@final
class Bowl:
    """The inside of a round bowl standing on the counter. Sizes in metres."""

    @staticmethod
    def from_water(
        steps: list[tuple[float, float]],
        rim_width_m: float,
        base_height_m: float,
        depth_m: float | None = None,
    ) -> Bowl:
        """From (grams of water so far, its depth). Raises ValueError if no round bowl fits."""

    @staticmethod
    def from_ruler(
        rim_width_m: float, base_width_m: float, depth_m: float, base_height_m: float
    ) -> Bowl:
        """From sizes only; the wall's curve is a guess. Raises ValueError."""

    def radius_at(self, height_m: float) -> float:
        """Inside radius at a height above the bowl's bottom."""

    def volume_to(self, height_m: float) -> float:
        """Volume (m³) inside the bowl up to a height above its bottom."""

    def dough_volume(
        self, dough: DoughVolume, centre: tuple[float, float] | None = None
    ) -> BowlVolume:
        """Take the bowl and the air under the dough off a scanned volume.

        Without a centre (world x, z), the bowl is taken to be centred on the dough. Raises
        ValueError if the dough can't lie in this bowl.
        """

@final
class WeightCheck:
    @property
    def fresh_m3(self) -> float:
        """Volume of this much dough when fresh."""
    @property
    def too_small(self) -> bool:
        """Smaller than even fresh dough of this weight."""
    @property
    def too_large(self) -> bool:
        """Larger than fresh dough of this weight."""

def check_weight(
    grams: float, volume_m3: float, in_bowl: BowlVolume | None = None, *, fresh: bool
) -> WeightCheck:
    """Compare a scan with the volume that this much fresh dough has.

    volume_m3 is down to the counter. Too large is only reported for fresh dough with in_bowl,
    as the space under the dough is in the volume otherwise. Raises ValueError for numbers that
    aren't finite and positive.
    """

type _Likely = tuple[float, float, float]
"""10th percentile, median, 90th percentile."""

type _Series = list[tuple[float, float]]
"""(hours since the first scan, value)."""

@final
class RiseEstimate:
    """Rises are fractions of the starting volume (1 = doubled)."""

    @property
    def start_volume_m3(self) -> float: ...
    @property
    def rise(self) -> _Likely:
        """Rise at the time asked for."""
    @property
    def final_rise(self) -> _Likely:
        """Rise when the dough stops rising."""
    @property
    def target_time_h(self) -> _Likely:
        """Hours from the first scan to the target; infinite where it may never be reached."""
    @property
    def target_chance(self) -> float:
        """Chance that the target is ever reached (0 to 1)."""

def estimate_rise(
    scans: _Series,
    ambient: _Series,
    bowl: _Series,
    dough: _Series,
    target: float,
    time_h: float,
) -> RiseEstimate:
    """Fit the rise to volumes (m³) and temperatures (°C). Raises ValueError for bad input."""
