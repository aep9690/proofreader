from collections.abc import Callable
from pathlib import Path

import numpy as np
import pytest
import simplejpeg

from proofreader_analysis.cli import volume_main
from proofreader_analysis.dough import longest_steady_run, measure_dough
from proofreader_analysis.recording import FRAME_COLUMNS, load_recording

COUNTER_Y = -0.4
RADIUS, TOP = 0.09, 0.07


def camera(angle: float) -> tuple[list[float], list[float], np.ndarray]:
    """Return position, quaternion and a ray per pixel for a camera circling the dough."""
    down = np.radians(50)
    sy, cy = np.sin(angle / 2), np.cos(angle / 2)
    sx, cx = np.sin(-down / 2), np.cos(-down / 2)
    out = 0.35 * np.cos(down)
    eye = [out * np.sin(angle), COUNTER_Y + 0.03 + 0.35 * np.sin(down), out * np.cos(angle)]
    x, y, z, w = quat = [cy * sx, sy * cx, -sy * sx, cy * cx]
    turn = np.array(
        [
            [1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
            [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
            [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)],
        ]
    )
    v, u = np.mgrid[:90, :160]
    ray = np.stack([(u - 79.5) / 120, -(v - 44.5) / 120, -np.ones(u.shape)], -1) @ turn.T
    return eye, quat, ray


type View = tuple[np.ndarray, np.ndarray, list[float], list[float]]


def render(angle: float, dough: bool) -> View:
    """Return depth, photo, position and quaternion for half an ellipsoid on the counter."""
    eye, quat, ray = camera(angle)
    t = (COUNTER_Y - eye[1]) / ray[..., 1]
    scale = np.array([RADIUS, TOP, RADIUS])
    a, b = ray / scale, (np.array(eye) - [0, COUNTER_Y, 0]) / scale
    qa, qb, qc = (a * a).sum(-1), (a * b).sum(-1), (b * b).sum() - 1
    disc = qb**2 - qa * qc
    hit = np.where(disc > 0, (-qb - np.sqrt(np.maximum(disc, 0))) / qa, np.inf)
    on_dough = dough & (hit < t)
    speckle = np.random.default_rng(1).integers(70, 180, (90, 160, 1))
    rgb = np.where(on_dough[..., None], np.array([220, 185, 135]), speckle).astype(np.uint8)
    depth = np.where(t > 0, np.where(on_dough, hit, t) * 1000, 0).clip(0, 9000).astype("<u2")
    return depth, rgb, eye, quat


def write_sweep(
    root: Path,
    *,
    dough: bool = True,
    tap: str = ",,",
    draw: Callable[[float, bool], View] = render,
) -> Path:
    root.mkdir()
    (root / "meta.json").write_text(
        '{"format_version": 4, "depth_width": 160, "depth_height": 90}', encoding="utf-8"
    )
    rows, depths = [",".join(FRAME_COLUMNS)], []
    k = "120,120,79.5,44.5,160,90"
    for i in range(16):
        depth, rgb, eye, quat = draw(i * 0.39, dough)
        depths.append(depth)
        jpeg = simplejpeg.encode_jpeg(np.ascontiguousarray(rgb), quality=95, colorspace="RGB")
        (root / f"snap-{i:06d}.jpg").write_bytes(jpeg)
        pose = ",".join(str(p) for p in [*eye, *quat])
        time = i * 1_000_000_000
        rows.append(f"{i},{time},{time},0,{pose},{k},{k},1,,{tap}")
    (root / "frames.csv").write_text("\n".join(rows) + "\n", encoding="utf-8")
    np.stack(depths).tofile(root / "depth.u16")
    np.full((16, 90, 160), 255, np.uint8).tofile(root / "confidence.u8")
    return root


@pytest.mark.parametrize("tap", [",,", f"0.02,{COUNTER_Y + TOP},0.01"])
def test_measures_dough_with_and_without_a_tap(tmp_path: Path, tap: str) -> None:
    dough = measure_dough(load_recording(write_sweep(tmp_path / "rec", tap=tap)))
    assert dough.volume_m3 == pytest.approx(2 / 3 * np.pi * RADIUS**2 * TOP, rel=0.08)
    assert dough.height_m == pytest.approx(TOP, abs=0.005)


def test_skips_a_damaged_photo(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    root = write_sweep(tmp_path / "rec")
    (root / "snap-000003.jpg").write_bytes(b"")
    assert measure_dough(load_recording(root)).volume_m3 > 1e-3
    assert "skipping snap-000003.jpg" in capsys.readouterr().out


def test_uses_the_longest_part_without_a_jump(tmp_path: Path) -> None:
    rec = load_recording(write_sweep(tmp_path / "rec"))
    rec.frames["tx"][:5] += 3
    assert longest_steady_run(rec) == range(5, 16)


def test_command_line(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    good, out = write_sweep(tmp_path / "good"), tmp_path / "clouds"
    assert volume_main([str(good), "--ply", str(out)]) == 0
    assert "good: 1." in capsys.readouterr().out
    assert (out / "good.ply").stat().st_size > 1000
    assert volume_main([str(tmp_path / "missing"), str(good)]) == 1
