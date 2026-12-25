"""Write a synthetic recording in the app's format and read it back."""

import json
import shutil
from bisect import bisect_right
from pathlib import Path
from typing import TYPE_CHECKING

import numpy as np
import pytest

from proofreader_analysis.cli import ply_main, rise_main, volume_main
from proofreader_analysis.recording import (
    FRAME_COLUMNS,
    FRAME_COLUMNS_V1,
    FRAME_COLUMNS_V2,
    FRAME_COLUMNS_V3,
    Recording,
    frame_points,
    load_recording,
)

if TYPE_CHECKING:
    from collections.abc import Callable

W, H = 8, 6

# fx, fy, cx, cy, width, height
type _Camera = tuple[float, float, float, float, int, int]


def write_recording(  # noqa: PLR0913
    root: Path,
    n: int,
    *,
    depth_mm: int = 500,
    extra_bytes: int = 0,
    version: int = 6,
    pressure: str = "1013.25",
    dough: str = "0.1,0.2,0.3",
    size: tuple[int, int] = (W, H),
    image: _Camera = (40, 40, 7.5, 5.5, 16, 12),
    texture: _Camera = (60, 60, 11.5, 8.5, 24, 18),
) -> Path:
    """Camera at (0, 0, 1) looking down -z, identity rotation, f = 20 depth pixels by default."""
    w, h = size
    image_k, texture_k = (",".join(map(str, k)) for k in (image, texture))
    root.mkdir()
    meta: dict[str, object] = {"format_version": version, "depth_width": w, "depth_height": h}
    if version >= 2:
        if version >= 4:
            meta |= {"scan_type": "start_of_rise", "dough_weight_g": 1080.0, "dough_temp_c": None}
        meta |= {"notes": "flat wall", "depth_mode": "automatic", "smooth_depth": True}
    (root / "meta.json").write_text(json.dumps(meta))
    if version == 1:
        rows = [",".join(FRAME_COLUMNS_V1)]
        rows += [f"{i},{i * 33},{i * 33},0,0,1,0,0,0,1,{image_k}" for i in range(n)]
    else:
        columns = {2: FRAME_COLUMNS_V2, 3: FRAME_COLUMNS_V3}.get(version, FRAME_COLUMNS)
        tail = {2: "", 3: f",{pressure}"}.get(version, f",{pressure},{dough}")
        rows = [",".join(columns)]
        rows += [
            f"{i},{i * 33},{i * 33},{i * 33},0,0,1,0,0,0,1,{image_k},"
            f"{texture_k},{int(i == 0)}{tail}"
            for i in range(n)
        ]
    (root / "frames.csv").write_text("\n".join(rows) + "\n")
    depth = np.full((n, h, w), depth_mm, dtype="<u2")
    depth[:, 0, 0] = 0  # one missing pixel per frame
    (root / "depth.u16").write_bytes(depth.tobytes() + b"\0" * extra_bytes)
    (root / "confidence.u8").write_bytes(np.full((n, h, w), 255, np.uint8).tobytes())
    if version >= 2:
        (root / "depth_smooth.u16").write_bytes(np.full((n, h, w), depth_mm, "<u2").tobytes())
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


@pytest.mark.parametrize(
    ("size", "image", "texture", "depth_k"),
    [
        # A 16:9 CPU image cropped from the 4:3 sensor, while the texture and depth stay 4:3.
        ((8, 6), (80, 80, 15.5, 8.5, 32, 18), (60, 60, 11.5, 8.5, 24, 18), (20, 20, 3.5, 2.5)),
        # The app's setup, with an off-centre lens; 1/8 scale.
        (
            (160, 90),
            (920, 928, 643.5, 367.5, 1280, 720),
            (920, 928, 643.5, 367.5, 1280, 720),
            (115, 116, 80, 45.5),
        ),
    ],
)
def test_backprojection_scales_texture_intrinsics(
    tmp_path: Path,
    size: tuple[int, int],
    image: _Camera,
    texture: _Camera,
    depth_k: tuple[float, float, float, float],
) -> None:
    rec = load_recording(
        write_recording(tmp_path / "rec", 1, size=size, image=image, texture=texture)
    )
    fx, fy, cx, cy = depth_k
    v, u = np.divmod(np.arange(1, size[0] * size[1]), size[0])  # pixel 0 has no depth
    z = 0.5
    expected = np.column_stack([(u - cx) * z / fx, -(v - cy) * z / fy, np.full(len(u), 1 - z)])
    np.testing.assert_allclose(frame_points(rec, 0), expected, atol=1e-6)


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


def test_scan_details_and_dough_spot(tmp_path: Path) -> None:
    rec = load_recording(write_recording(tmp_path / "rec", 2))
    assert rec.scan_type == "start_of_rise"
    assert rec.meta["dough_weight_g"] == 1080.0
    dough = rec.dough_points()
    assert dough is not None
    np.testing.assert_allclose(dough, [[0.1, 0.2, 0.3]] * 2)


def test_unmarked_dough_is_nan(tmp_path: Path) -> None:
    dough = load_recording(write_recording(tmp_path / "rec", 2, dough=",,")).dough_points()
    assert dough is not None
    assert np.isnan(dough).all()


def test_loads_version_3(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 2, version=3)
    (root / "depth_smooth.u16").unlink()  # not written since app 0.1.30
    rec = load_recording(root)
    assert len(rec) == 2
    assert rec.smooth_mm is None
    assert rec.scan_type is None
    assert rec.dough_points() is None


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


def _write_distinct_recording(root: Path, n: int, version: int) -> dict[str, bytes]:
    """Write a recording with a different value in every number; return its files."""
    write_recording(root, n, version=version)
    count = n * W * H
    (root / "depth.u16").write_bytes(np.arange(1, count + 1, dtype="<u2").tobytes())
    (root / "confidence.u8").write_bytes((np.arange(count) % 251).astype(np.uint8).tobytes())
    names = ["frames.csv", "depth.u16", "confidence.u8"]
    if version >= 2:
        (root / "depth_smooth.u16").write_bytes(
            np.arange(1000, 1000 + count, dtype="<u2").tobytes()
        )
        names.append("depth_smooth.u16")
    header, *rows = (root / "frames.csv").read_text().splitlines()
    for i, row in enumerate(rows):
        cells = row.split(",")
        cells[header.split(",").index("tx")] = f"-{i}.123456"
        cells[-1] = f"{i + 1}234" if version == 1 else f"{i}.98765"
        rows[i] = ",".join(cells)
    (root / "frames.csv").write_text("\n".join([header, *rows]) + "\n")
    return {name: (root / name).read_bytes() for name in names}


def _frame_ends(name: str, data: bytes) -> list[int]:
    """Return the file's length after 0, 1, 2... complete frames."""
    if name == "frames.csv":
        return [i + 1 for i, byte in enumerate(data) if byte == ord("\n")]
    size = W * H * (1 if name == "confidence.u8" else 2)
    return list(range(0, len(data) + 1, size))


def _check_cut(root: Path, whole: Recording, n: int) -> None:
    """Check that exactly the first ``n`` frames load, unchanged."""
    if n == 0:
        with pytest.raises(ValueError, match="no complete frame"):
            load_recording(root)
        return
    rec = load_recording(root)
    assert len(rec) == len(rec.frames) == len(rec.confidence) == n
    assert rec.frames.tolist() == whole.frames[:n].tolist()
    np.testing.assert_array_equal(rec.depth_mm, whole.depth_mm[:n])
    np.testing.assert_array_equal(rec.confidence, whole.confidence[:n])
    assert (rec.smooth_mm is None) == (whole.smooth_mm is None)
    if rec.smooth_mm is not None and whole.smooth_mm is not None:
        np.testing.assert_array_equal(rec.smooth_mm, whole.smooth_mm[:n])


@pytest.mark.parametrize(
    ("version", "name"),
    [
        (1, "frames.csv"),
        (6, "frames.csv"),
        (6, "depth.u16"),
        (6, "confidence.u8"),
        (6, "depth_smooth.u16"),
    ],
)
def test_one_file_cut_anywhere(tmp_path: Path, version: int, name: str) -> None:
    files = _write_distinct_recording(tmp_path / "whole", 3, version)
    whole = load_recording(tmp_path / "whole")
    root = tmp_path / "cut"
    shutil.copytree(tmp_path / "whole", root)
    data = files[name]
    ends = _frame_ends(name, data)
    cuts = {end + d for end in ends for d in range(-3, 4)}
    cuts |= set(np.random.default_rng(30).integers(0, len(data), 20).tolist())
    if name == "frames.csv":
        cuts |= set(range(ends[-2], len(data)))  # everywhere in the last line
    for cut in sorted(c for c in cuts if 0 <= c <= len(data)):
        (root / name).write_bytes(data[:cut])
        _check_cut(root, whole, max(0, bisect_right(ends, cut) - 1))


def test_all_files_cut_at_different_places(tmp_path: Path) -> None:
    files = _write_distinct_recording(tmp_path / "whole", 5, 6)
    whole = load_recording(tmp_path / "whole")
    root = tmp_path / "cut"
    shutil.copytree(tmp_path / "whole", root)
    rng = np.random.default_rng(30)
    for _ in range(100):
        complete = []
        for name, data in files.items():
            ends = _frame_ends(name, data)
            cut = int(rng.integers(ends[1], len(data) + 1))
            (root / name).write_bytes(data[:cut])
            complete.append(bisect_right(ends, cut) - 1)
        _check_cut(root, whole, min(complete))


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


@pytest.mark.parametrize(
    ("text", "reason"),
    [
        ("[]", "not a JSON object"),
        ("null", "not a JSON object"),
        ("[1]", "not a JSON object"),
        ("{}", "no format version"),
        *(
            (f'{{"format_version": {version}}}', "not a whole number")
            for version in ("[]", "[6]", "{}", '"6"', "true", "6.0", "6.5", "NaN")
        ),
        ('{"format_version": 6}', "no usable depth image size"),
        ('{"format_version": 6, "depth_width": 0, "depth_height": 90}', "size: 0 x 90"),
    ],
)
def test_rejects_unusable_metadata(tmp_path: Path, text: str, reason: str) -> None:
    root = write_recording(tmp_path / "rec", 1)
    (root / "meta.json").write_text(text, encoding="utf-8")
    with pytest.raises(ValueError, match=reason):
        load_recording(root)


@pytest.mark.parametrize("command", [volume_main, rise_main])
def test_commands_report_a_bad_format_version(
    tmp_path: Path, capsys: pytest.CaptureFixture[str], command: Callable[[list[str]], int]
) -> None:
    root = write_recording(tmp_path / "rec", 1)
    (root / "meta.json").write_text('{"format_version": []}')
    assert command([str(root)]) == 1
    assert "rec: " in (out := capsys.readouterr().out)
    assert "not a whole number: []" in out


def test_ply_cli(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 4)
    out = tmp_path / "cloud.ply"
    assert ply_main([str(root), str(out), "--every", "2"]) == 0
    data = out.read_bytes()
    header, _, body = data.partition(b"end_header\n")
    assert b"element vertex 94" in header  # 2 frames x 47 valid pixels
    assert len(body) == 94 * 12


def test_ply_names_a_bad_recording(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    root = write_recording(tmp_path / "rec", 2)
    (root / "meta.json").write_text('{"format_version": []}')
    assert ply_main([str(root), str(tmp_path / "cloud.ply")]) == 1
    assert capsys.readouterr().out.startswith("rec: ")
    assert not (tmp_path / "cloud.ply").exists()


def test_experiment(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 2)
    assert load_recording(root).experiment is None
    meta = json.loads((root / "meta.json").read_text(encoding="utf-8"))
    (root / "meta.json").write_text(json.dumps(meta | {"experiment": "known_box"}))
    assert load_recording(root).experiment == "known_box"


@pytest.mark.parametrize("final", [None, "", '{"format_version": 6, "notes": "fl'])
def test_unfinished_metadata_falls_back_to_the_start(tmp_path: Path, final: str | None) -> None:
    root = write_recording(tmp_path / "rec", 2)
    (root / "meta.json").rename(root / "meta-start.json")
    if final is not None:
        (root / "meta.json").write_text(final)
    rec = load_recording(root)
    assert rec.notes == "flat wall"
    assert len(rec) == 2


def test_finished_metadata_wins_over_the_start(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 1)
    meta = json.loads((root / "meta.json").read_text(encoding="utf-8"))
    (root / "meta-start.json").write_text(json.dumps(meta | {"notes": "typed too early"}))
    assert load_recording(root).notes == "flat wall"


def test_damaged_metadata_without_a_start_is_rejected(tmp_path: Path) -> None:
    root = write_recording(tmp_path / "rec", 1)
    (root / "meta.json").write_text("")
    with pytest.raises(ValueError, match="Expecting value"):
        load_recording(root)
