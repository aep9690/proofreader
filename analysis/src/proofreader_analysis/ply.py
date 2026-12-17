"""Write point clouds as PLY files, viewable in MeshLab, CloudCompare, f3d or Blender."""

from __future__ import annotations

from typing import TYPE_CHECKING

import numpy as np

if TYPE_CHECKING:
    from pathlib import Path

    import numpy.typing as npt

__all__ = ["write_ply"]


def write_ply(path: Path, points: npt.NDArray[np.float32]) -> None:
    """Write an N x 3 float32 array as a binary little-endian PLY point cloud."""
    pts = np.ascontiguousarray(points, dtype="<f4")
    if pts.ndim != 2 or pts.shape[1] != 3:
        msg = f"expected N x 3 points, got shape {pts.shape}"
        raise ValueError(msg)
    header = (
        "ply\nformat binary_little_endian 1.0\n"
        f"element vertex {len(pts)}\n"
        "property float x\nproperty float y\nproperty float z\nend_header\n"
    )
    with path.open("wb") as f:
        f.write(header.encode("ascii"))
        f.write(pts.tobytes())
