"""Load depth recordings made by the Proofreader app (format: docs/SPIKE.md).

A recording is a folder::

    meta.json          format version, device, depth image size; v2: notes and capture settings;
                       v3: barometer name; v4: scan type, dough weight and temperature;
                       v5: air and bowl temperature; v6: experiment
    meta-start.json    the same as known at the start, used if meta.json is missing or cut short
                       (the app was killed or storage ran out); not in older recordings
    frames.csv         one row per frame: timestamps, camera pose, camera intrinsics;
                       v3: air pressure (hPa, NaN without a barometer);
                       v4: the tapped spot on the dough (world metres, NaN if not marked)
    depth.u16          raw depth images, little-endian uint16 millimetres, frames back to back
    confidence.u8      confidence images (0-255), same layout
    depth_smooth.u16   v2, depth mode "automatic" only: ARCore's smoothed depth, same layout
    snap-NNNNNN.jpg    v2: camera image taken with frame NNNNNN, about once per second

The binary files are memory-mapped, so loading a large recording is instant. Version 1
recordings load too; the v2-only fields are then absent (``smooth_mm`` is None).
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import numpy as np
import numpy.typing as npt
import proofreader_core

__all__ = [
    "FORMAT_VERSION",
    "Recording",
    "frame_points",
    "load_recording",
    "recording_points",
]

FORMAT_VERSION = 6

FRAME_COLUMNS_V1 = (
    "index",
    "frame_timestamp_ns",
    "depth_timestamp_ns",
    "tx",
    "ty",
    "tz",
    "qx",
    "qy",
    "qz",
    "qw",
    "fx",
    "fy",
    "cx",
    "cy",
    "image_width",
    "image_height",
)

FRAME_COLUMNS_V2 = (
    *FRAME_COLUMNS_V1[:3],
    "smooth_timestamp_ns",
    *FRAME_COLUMNS_V1[3:],
    "tex_fx",
    "tex_fy",
    "tex_cx",
    "tex_cy",
    "tex_width",
    "tex_height",
    "snapshot",
)

FRAME_COLUMNS_V3 = (*FRAME_COLUMNS_V2, "pressure_hpa")

FRAME_COLUMNS = (*FRAME_COLUMNS_V3, "dough_x", "dough_y", "dough_z")

_COLUMNS = {
    1: FRAME_COLUMNS_V1,
    2: FRAME_COLUMNS_V2,
    3: FRAME_COLUMNS_V3,
    4: FRAME_COLUMNS,
    5: FRAME_COLUMNS,
    6: FRAME_COLUMNS,
}


@dataclass(frozen=True)
class Recording:
    """One recording: metadata, per-frame camera data and the image stacks."""

    path: Path
    meta: dict[str, Any]
    frames: npt.NDArray[np.void]
    depth_mm: npt.NDArray[np.uint16]
    confidence: npt.NDArray[np.uint8]
    smooth_mm: npt.NDArray[np.uint16] | None = None

    @property
    def width(self) -> int:
        """Depth image width in pixels."""
        return int(self.depth_mm.shape[2])

    @property
    def height(self) -> int:
        """Depth image height in pixels."""
        return int(self.depth_mm.shape[1])

    def __len__(self) -> int:
        """Return the number of complete frames."""
        return int(self.depth_mm.shape[0])

    @property
    def notes(self) -> str:
        """Notes typed in the app (empty for version 1 recordings)."""
        return str(self.meta.get("notes") or "")

    @property
    def scan_type(self) -> str | None:
        """``empty_bowl``, ``start_of_rise``, ``rising``, ``end_of_rise`` or ``other`` (v4)."""
        value = self.meta.get("scan_type")
        return None if value is None else str(value)

    @property
    def experiment(self) -> str | None:
        """Id of the experiment on the app's To do screen this belongs to (v6), if any."""
        value = self.meta.get("experiment")
        return None if value is None else str(value)

    def dough_points(self) -> npt.NDArray[np.float64] | None:
        """Return the spot the user tapped on the dough, per frame (N x 3, NaN where unknown)."""
        if "dough_x" not in (self.frames.dtype.names or ()):
            return None
        return np.column_stack([self.frames[c] for c in ("dough_x", "dough_y", "dough_z")])

    def snapshot_path(self, i: int) -> Path | None:
        """Camera image taken with frame ``i``, if there is one."""
        names = self.frames.dtype.names or ()
        if "snapshot" not in names or not int(self.frames[i]["snapshot"]):
            return None
        path = self.path / f"snap-{int(self.frames[i]['index']):06d}.jpg"
        return path if path.exists() else None


def load_recording(path: str | Path) -> Recording:
    """Load a recording folder.

    Tolerates files cut short at any byte (app killed mid-write): only frames complete in
    all files are kept, and a half-written last CSV line is ignored. Raises
    ``ValueError`` if no complete frame is left.
    """
    root = Path(path).expanduser()
    meta = _load_meta(root)
    if not isinstance(meta, dict):
        msg = "the metadata is not a JSON object"
        raise ValueError(msg)
    version = meta.get("format_version")
    if version is None:
        msg = "meta.json has no format version"
        raise ValueError(msg)
    if type(version) is not int:  # not isinstance: true is an int in Python
        msg = f"the format version in meta.json is not a whole number: {version!r}"
        raise ValueError(msg)
    if version not in _COLUMNS:
        msg = f"unsupported recording format {version} (expected 1 to {FORMAT_VERSION})"
        raise ValueError(msg)
    width, height = meta.get("depth_width"), meta.get("depth_height")
    if not (isinstance(width, int) and isinstance(height, int) and min(width, height) > 0):
        msg = f"meta.json has no usable depth image size: {width!r} x {height!r}"
        raise ValueError(msg)

    lines = (root / "frames.csv").read_text(encoding="utf-8").splitlines(keepends=True)
    lines = [line for line in lines if line.endswith("\n")]
    if len(lines) < 2:  # header plus one frame
        msg = f"no complete frame in {root / 'frames.csv'}"
        raise ValueError(msg)
    frames = np.genfromtxt(lines, delimiter=",", names=True, dtype=None, encoding="utf-8", ndmin=1)
    if frames.dtype.names is None or tuple(frames.dtype.names) != _COLUMNS[version]:
        msg = f"unexpected frames.csv columns: {frames.dtype.names}"
        raise ValueError(msg)

    for name in ("pressure_hpa", "dough_x", "dough_y", "dough_z"):
        if name in frames.dtype.names:
            frames = _float_column(frames, name)

    depth = _map_frames(root / "depth.u16", "<u2", height, width)
    conf = _map_frames(root / "confidence.u8", "u1", height, width)
    smooth_file = root / "depth_smooth.u16"
    smooth = _map_frames(smooth_file, "<u2", height, width) if smooth_file.exists() else None
    n = min(len(frames), len(depth), len(conf))
    if smooth is not None:
        n = min(n, len(smooth))
    return Recording(
        path=root,
        meta=meta,
        frames=frames[:n],
        depth_mm=depth[:n],
        confidence=conf[:n],
        smooth_mm=None if smooth is None else smooth[:n],
    )


def _map_frames(file: Path, dtype: str, height: int, width: int) -> npt.NDArray[Any]:
    """Memory-map the complete images in ``file``; a cut one at the end is left out."""
    n = file.stat().st_size // (np.dtype(dtype).itemsize * height * width)
    if n == 0:
        msg = f"no complete frame in {file}"
        raise ValueError(msg)
    return np.memmap(file, dtype=dtype, mode="r", shape=(n, height, width))


def _load_meta(root: Path) -> Any:  # noqa: ANN401 - whatever the JSON holds
    """Read ``meta.json``, or ``meta-start.json`` if the app never finished the former."""
    try:
        return json.loads((root / "meta.json").read_text(encoding="utf-8"))
    except (FileNotFoundError, ValueError):
        start = root / "meta-start.json"
        if not start.exists():
            raise
        return json.loads(start.read_text(encoding="utf-8"))


def _float_column(frames: npt.NDArray[np.void], name: str) -> npt.NDArray[np.void]:
    """Make ``name`` float64.

    NumPy reads a column with no values at all (say, no barometer) as bool; it becomes all NaN.
    """
    if frames.dtype[name] == np.float64:
        return frames
    names = frames.dtype.names or ()
    dtype = np.dtype([(n, np.float64 if n == name else frames.dtype[n]) for n in names])
    out = np.empty(frames.shape, dtype=dtype)
    for n in names:
        out[n] = np.nan if n == name else frames[n]
    return out


def _depth_intrinsics(rec: Recording, i: int) -> tuple[float, float, float, float]:
    """Intrinsics (fx, fy, cx, cy) of frame ``i``'s depth image.

    The depth image has the field of view of the GPU camera texture, not of the CPU image,
    and the two can be cropped differently. Version 1 has only the CPU image's intrinsics;
    those recordings used a 4:3 image, for which the centre crop is right.
    """
    f = rec.frames[i]
    has_texture = "tex_fx" in (rec.frames.dtype.names or ())
    prefix, size = ("tex_", "tex") if has_texture else ("", "image")
    return proofreader_core.scale_intrinsics(
        (
            float(f[f"{prefix}fx"]),
            float(f[f"{prefix}fy"]),
            float(f[f"{prefix}cx"]),
            float(f[f"{prefix}cy"]),
        ),
        (int(f[f"{size}_width"]), int(f[f"{size}_height"])),
        (rec.width, rec.height),
    )


def frame_points(
    rec: Recording, i: int, *, min_confidence: int = 128, max_depth_m: float = 1.5
) -> npt.NDArray[np.float32]:
    """World-frame points (N x 3, metres) from frame ``i``, via the Rust core."""
    f = rec.frames[i]
    pose = tuple(float(f[c]) for c in ("tx", "ty", "tz", "qx", "qy", "qz", "qw"))
    packed = proofreader_core.depth_to_world_points(
        np.ascontiguousarray(rec.depth_mm[i]),
        np.ascontiguousarray(rec.confidence[i]),
        rec.width,
        _depth_intrinsics(rec, i),
        (pose[0], pose[1], pose[2], pose[3], pose[4], pose[5], pose[6]),
        min_confidence,
        max_depth_m,
    )
    return np.frombuffer(packed, dtype="<f4").reshape(-1, 3)


def recording_points(
    rec: Recording, *, every: int = 1, min_confidence: int = 128, max_depth_m: float = 1.5
) -> npt.NDArray[np.float32]:
    """Points from every ``every``-th frame, stacked into one N x 3 array."""
    chunks = [
        frame_points(rec, i, min_confidence=min_confidence, max_depth_m=max_depth_m)
        for i in range(0, len(rec), every)
    ]
    return np.concatenate(chunks) if chunks else np.empty((0, 3), dtype=np.float32)
