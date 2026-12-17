"""Write a synthetic recording in the app's format and read it back."""

import json
from pathlib import Path

import numpy as np
import pytest

from proofreader_analysis.cli import ply_main
from proofreader_analysis.recording import FRAME_COLUMNS, frame_points, load_recording

W, H = 8, 6


def write_recording(root: Path, n: int, *, depth_mm: int = 500, extra_bytes: int = 0) -> Path:
    root.mkdir()
    (root / "meta.json").write_text(
        json.dumps({"format_version": 1, "depth_width": W, "depth_height": H})
    )
    # Camera at (0, 0, 1) looking down -z, identity rotation; intrinsics for a 2x image.
    rows = [",".join(FRAME_COLUMNS)]
    rows += [f"{i},{i * 33},{i * 33},0,0,1,0,0,0,1,40,40,7,5,16,12" for i in range(n)]
    (root / "frames.csv").write_text("\n".join(rows) + "\n")
    depth = np.full((n, H, W), depth_mm, dtype="<u2")
    depth[:, 0, 0] = 0  # one missing pixel per frame
    (root / "depth.u16").write_bytes(depth.tobytes() + b"\0" * extra_bytes)
    (root / "confidence.u8").write_bytes(np.full((n, H, W), 255, np.uint8).tobytes())
    return root


def test_load_and_backproject(tmp_path: Path) -> None:
    rec = load_recording(write_recording(tmp_path / "rec", 3))
    assert len(rec) == 3
    assert (rec.width, rec.height) == (W, H)
    pts = frame_points(rec, 0)
    assert pts.shape == (W * H - 1, 3)
    # Flat surface 0.5 m in front of a camera at z = 1 looking down -z: world z = 0.5.
    np.testing.assert_allclose(pts[:, 2], 0.5, atol=1e-6)


def test_truncated_recording_keeps_complete_frames(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 3, extra_bytes=10)
    (root / "confidence.u8").write_bytes(np.zeros(2 * W * H + 5, np.uint8).tobytes())
    assert len(load_recording(root)) == 2


def test_rejects_unknown_format(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 1)
    (root / "meta.json").write_text(json.dumps({"format_version": 99}))
    with pytest.raises(ValueError, match="unsupported recording format"):
        load_recording(root)


def test_ply_cli(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 4)
    out = tmp_path / "cloud.ply"
    assert ply_main([str(root), str(out), "--every", "2"]) == 0
    data = out.read_bytes()
    header, _, body = data.partition(b"end_header\n")
    assert b"element vertex 94" in header  # 2 frames x 47 valid pixels
    assert len(body) == 94 * 12
