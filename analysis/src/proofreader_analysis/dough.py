"""Measures the dough in a recording; the algorithm is ``rust/core/src/scan.rs``."""

from __future__ import annotations

import itertools
from typing import TYPE_CHECKING

import numpy as np
import proofreader_core
import simplejpeg

if TYPE_CHECKING:
    from proofreader_core import Bowl, DoughVolume

    from proofreader_analysis.recording import Recording

__all__ = ["longest_steady_run", "measure_dough"]

type _Pose = tuple[float, float, float, float, float, float, float]
type _View = tuple[tuple[float, float, float, float], tuple[int, int], _Pose]


def _pose(rec: Recording, i: int) -> _Pose:
    tx, ty, tz, qx, qy, qz, qw = (
        float(rec.frames[i][c]) for c in ("tx", "ty", "tz", "qx", "qy", "qz", "qw")
    )
    return tx, ty, tz, qx, qy, qz, qw


def _view(rec: Recording, i: int, prefix: str, size: str) -> _View:
    f = rec.frames[i]
    fx, fy, cx, cy = (float(f[prefix + c]) for c in ("fx", "fy", "cx", "cy"))
    return (fx, fy, cx, cy), (int(f[f"{size}_width"]), int(f[f"{size}_height"])), _pose(rec, i)


def longest_steady_run(rec: Recording) -> range:
    """Return the longest run of frames without a tracking jump."""
    f = rec.frames
    where = np.column_stack([f["tx"], f["ty"], f["tz"]])
    steps = np.linalg.norm(np.diff(where, axis=0), axis=1)
    seconds = np.diff(f["frame_timestamp_ns"]) / 1e9
    jumps = [
        i + 1
        for i, (step, dt) in enumerate(zip(steps, seconds, strict=True))
        if proofreader_core.is_tracking_jump(float(step), float(dt))
    ]
    edges = [0, *jumps, len(rec)]
    runs = [range(a, b) for a, b in itertools.pairwise(edges)]
    return max(runs, key=len)


def _spot(rec: Recording, run: range) -> tuple[float, float, float]:
    """Return the tapped spot on the dough or, without a tap, what the camera circled around."""
    tapped = rec.dough_points()
    if tapped is not None:
        known = tapped[run.start : run.stop]
        known = known[np.isfinite(known).all(axis=1)]
        if len(known):
            x, y, z = (float(v) for v in np.median(known, axis=0))
            return x, y, z
    return proofreader_core.look_at_point([_pose(rec, i) for i in run])


def measure_dough(rec: Recording, bowl: Bowl | None = None) -> DoughVolume:
    """Measure the dough, using the longest part of the recording without a tracking jump.

    With a bowl the dough may be higher above the counter, but the volume is still down to the
    counter; ``bowl.dough_volume`` takes off the space under it.

    Raises ``ValueError`` if the counter or the dough can't be found, or for a version 1
    recording (no photos).
    """
    if "snapshot" not in (rec.frames.dtype.names or ()):
        msg = "measuring dough needs photos, which format version 1 doesn't have"
        raise ValueError(msg)
    run = longest_steady_run(rec)
    scan = proofreader_core.DoughScan(_spot(rec, run))
    for i in run:
        scan.add_depth(
            np.ascontiguousarray(rec.depth_mm[i]),
            np.ascontiguousarray(rec.confidence[i]),
            rec.width,
            *_view(rec, i, "tex_", "tex"),
        )
        photo = rec.snapshot_path(i)
        if photo is not None:
            try:
                rgb = simplejpeg.decode_jpeg(photo.read_bytes(), "RGB")
            except ValueError as e:
                print(f"{rec.path.name}: skipping {photo.name}: {e}")
                continue
            intrinsics, _, pose = _view(rec, i, "", "image")
            size = (rgb.shape[1], rgb.shape[0])
            scan.add_photo(rgb.reshape(-1), rgb.shape[1], intrinsics, size, pose)
    return scan.measure(bowl)
