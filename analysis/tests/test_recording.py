"""Write a synthetic recording in the app's format and read it back."""

import json
from pathlib import Path

import numpy as np
import pytest

from proofreader_analysis.cli import ply_main
from proofreader_analysis.recording import (
    FRAME_COLUMNS,
    FRAME_COLUMNS_V1,
    FRAME_COLUMNS_V2,
    frame_points,
    load_recording,
)

W, H = 8, 6


def write_recording(  # noqa: PLR0913
    root: Path,
    n: int,
    *,
    depth_mm: int = 500,
    extra_bytes: int = 0,
    version: int = 3,
    pressure: str = "1013.25",
) -> Path:
    """Camera at (0, 0, 1) looking down -z, identity rotation; intrinsics for a 2x image."""
    root.mkdir()
    meta: dict[str, object] = {"format_version": version, "depth_width": W, "depth_height": H}
    if version >= 2:
        meta |= {"notes": "flat wall", "depth_mode": "automatic", "smooth_depth": True}
    (root / "meta.json").write_text(json.dumps(meta))
    if version == 1:
        rows = [",".join(FRAME_COLUMNS_V1)]
        rows += [f"{i},{i * 33},{i * 33},0,0,1,0,0,0,1,40,40,7,5,16,12" for i in range(n)]
    else:
        columns = FRAME_COLUMNS_V2 if version == 2 else FRAME_COLUMNS
        tail = "" if version == 2 else f",{pressure}"
        rows = [",".join(columns)]
        rows += [
            f"{i},{i * 33},{i * 33},{i * 33},0,0,1,0,0,0,1,40,40,7,5,16,12,"
            f"20,20,3.5,2.5,8,6,{int(i == 0)}{tail}"
            for i in range(n)
        ]
    (root / "frames.csv").write_text("\n".join(rows) + "\n")
    depth = np.full((n, H, W), depth_mm, dtype="<u2")
    depth[:, 0, 0] = 0  # one missing pixel per frame
    (root / "depth.u16").write_bytes(depth.tobytes() + b"\0" * extra_bytes)
    (root / "confidence.u8").write_bytes(np.full((n, H, W), 255, np.uint8).tobytes())
    if version >= 2:
        (root / "depth_smooth.u16").write_bytes(np.full((n, H, W), depth_mm, "<u2").tobytes())
        (root / "snap-000000.jpg").write_bytes(b"\xff\xd8\xff\xd9")
    return root


def test_load_and_backproject(tmp_path: Path) -> None:
    rec = load_recording(write_recording(tmp_path / "rec", 3))
    assert len(rec) == 3
    assert (rec.width, rec.height) == (W, H)
    pts = frame_points(rec, 0)
    assert pts.shape == (W * H - 1, 3)
    # Flat surface 0.5 m in front of a camera at z = 1 looking down -z: world z = 0.5.
    np.testing.assert_allclose(pts[:, 2], 0.5, atol=1e-6)


def test_backprojection_uses_texture_intrinsics(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 1)
    expected = frame_points(load_recording(root), 0)
    # A 16:9 CPU image cropped from the 4:3 sensor, while the texture and depth stay 4:3.
    csv = root / "frames.csv"
    csv.write_text(csv.read_text().replace(",40,40,7,5,16,12,", ",80,80,15.5,8.5,32,18,"))
    np.testing.assert_allclose(frame_points(load_recording(root), 0), expected, atol=1e-6)


def test_version_2_extras(tmp_path: Path) -> None:
    rec = load_recording(write_recording(tmp_path / "rec", 3))
    assert rec.notes == "flat wall"
    assert rec.smooth_mm is not None
    assert rec.smooth_mm.shape == (3, H, W)
    assert rec.snapshot_path(0) == rec.path / "snap-000000.jpg"
    assert rec.snapshot_path(1) is None


def test_pressure(tmp_path: Path) -> None:
    rec = load_recording(write_recording(tmp_path / "rec", 2))
    np.testing.assert_allclose(rec.frames["pressure_hpa"], 1013.25)


def test_missing_pressure_is_nan(tmp_path: Path) -> None:
    rec = load_recording(write_recording(tmp_path / "rec", 2, pressure=""))
    assert rec.frames["pressure_hpa"].dtype == np.float64
    assert np.isnan(rec.frames["pressure_hpa"]).all()
    assert len(rec.frames["tx"]) == 2


def test_loads_version_2(tmp_path: Path) -> None:
    rec = load_recording(write_recording(tmp_path / "rec", 2, version=2))
    assert rec.notes == "flat wall"
    assert "pressure_hpa" not in (rec.frames.dtype.names or ())


def test_loads_version_1(tmp_path: Path) -> None:
    rec = load_recording(write_recording(tmp_path / "rec", 2, version=1))
    assert len(rec) == 2
    assert rec.smooth_mm is None
    assert rec.notes == ""
    assert rec.snapshot_path(0) is None
    np.testing.assert_allclose(frame_points(rec, 0)[:, 2], 0.5, atol=1e-6)


def test_truncated_recording_keeps_complete_frames(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 3, extra_bytes=10)
    (root / "confidence.u8").write_bytes(np.zeros(2 * W * H + 5, np.uint8).tobytes())
    assert len(load_recording(root)) == 2


def test_half_written_csv_line_is_ignored(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 3)
    csv = root / "frames.csv"
    csv.write_text(csv.read_text()[:-20])
    assert len(load_recording(root)) == 2


@pytest.mark.parametrize("keep_lines", [0, 1])
def test_recording_without_frames_is_rejected(tmp_path: Path, keep_lines: int) -> None:
    root = write_recording(tmp_path / "rec", 3)
    csv = root / "frames.csv"
    csv.write_text("".join(csv.read_text().splitlines(keepends=True)[:keep_lines]))
    with pytest.raises(ValueError, match="no complete frame"):
        load_recording(root)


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
