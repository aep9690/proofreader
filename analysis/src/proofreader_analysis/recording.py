"""Load depth recordings made by the Proofreader app (format: docs/SPIKE.md).

A recording is a folder::

    meta.json        format version, device, depth image size
    frames.csv       one row per frame: timestamps, camera pose, camera intrinsics
    depth.u16        depth images, little-endian uint16 millimetres, frames back to back
    confidence.u8    confidence images (0-255), same layout

The binary files are memory-mapped, so loading a large recording is instant.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import numpy as np
import numpy.typing as npt
import proofreader_core

__all__ = ["FORMAT_VERSION", "Recording", "frame_points", "load_recording", "recording_points"]

FORMAT_VERSION = 1

FRAME_COLUMNS = (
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


@dataclass(frozen=True)
class Recording:
    """One recording: metadata, per-frame camera data and the image stacks."""

    path: Path
    meta: dict[str, Any]
    frames: npt.NDArray[np.void]
    depth_mm: npt.NDArray[np.uint16]
    confidence: npt.NDArray[np.uint8]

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


def load_recording(path: str | Path) -> Recording:
    """Load a recording folder.

    Tolerates a recording cut short (app killed mid-write): only frames present in
    all three files are kept.
    """
    root = Path(path).expanduser()
    meta = json.loads((root / "meta.json").read_text(encoding="utf-8"))
    version = meta.get("format_version")
    if version != FORMAT_VERSION:
        msg = f"unsupported recording format {version!r} (expected {FORMAT_VERSION})"
        raise ValueError(msg)
    width, height = int(meta["depth_width"]), int(meta["depth_height"])

    frames = np.genfromtxt(
        root / "frames.csv", delimiter=",", names=True, dtype=None, encoding="utf-8", ndmin=1
    )
    if frames.dtype.names is None or tuple(frames.dtype.names) != FRAME_COLUMNS:
        msg = f"unexpected frames.csv columns: {frames.dtype.names}"
        raise ValueError(msg)

    pixels = width * height
    depth = np.memmap(root / "depth.u16", dtype="<u2", mode="r")
    conf = np.memmap(root / "confidence.u8", dtype=np.uint8, mode="r")
    n = min(len(frames), depth.size // pixels, conf.size // pixels)
    return Recording(
        path=root,
        meta=meta,
        frames=frames[:n],
        depth_mm=depth[: n * pixels].reshape(n, height, width),
        confidence=conf[: n * pixels].reshape(n, height, width),
    )


def frame_points(
    rec: Recording, i: int, *, min_confidence: int = 128, max_depth_m: float = 1.5
) -> npt.NDArray[np.float32]:
    """World-frame points (N x 3, metres) from frame ``i``, via the Rust core."""
    f = rec.frames[i]
    k = proofreader_core.scale_intrinsics(
        (float(f["fx"]), float(f["fy"]), float(f["cx"]), float(f["cy"])),
        (int(f["image_width"]), int(f["image_height"])),
        (rec.width, rec.height),
    )
    pose = tuple(float(f[c]) for c in ("tx", "ty", "tz", "qx", "qy", "qz", "qw"))
    packed = proofreader_core.depth_to_world_points(
        np.ascontiguousarray(rec.depth_mm[i]),
        np.ascontiguousarray(rec.confidence[i]),
        rec.width,
        k,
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
