import json
import re
import shutil
from functools import partial
from pathlib import Path

import numpy as np
import pytest
from proofreader_core import Bowl
from test_dough import COUNTER_Y, View, camera, write_sweep

from proofreader_analysis.bowl import load_bowl
from proofreader_analysis.cli import rise_main, volume_main
from proofreader_analysis.dough import measure_dough
from proofreader_analysis.recording import load_recording

# A made-up bowl: a cone, 13 cm wide inside at the bottom and 24 cm at the rim.
BOTTOM_R, RIM_R, DEPTH, BASE = 0.065, 0.12, 0.1, 0.004
SLOPE = (RIM_R - BOTTOM_R) / DEPTH
# Dough filling it to 5 cm, with a 3 cm dome on top.
FILL, DOME = 0.05, 0.03


def water(depth: float) -> float:
    """Return the volume of water this deep, m³."""
    r = BOTTOM_R + SLOPE * depth
    return np.pi * depth / 3 * (BOTTOM_R**2 + BOTTOM_R * r + r**2)


def filled(fill: float) -> float:
    """Return the volume of dough filling the bowl this deep, with its dome, m³."""
    return float(water(fill) + np.pi * (BOTTOM_R + SLOPE * fill) ** 2 * DOME / 2)


TRUTH = filled(FILL)


def in_bowl(angle: float, dough: bool, fill: float = FILL) -> View:
    """Draw dough in the bowl, by stepping along every ray until something is hit."""
    dough_r = BOTTOM_R + SLOPE * fill
    eye, quat, ray = camera(angle)
    eye_up = eye[1] - COUNTER_Y
    t = np.full(ray.shape[:2], np.inf)
    on_dough = np.zeros(t.shape, bool)
    for s in np.arange(0.9, 0.1, -0.001):
        y = eye_up + s * ray[..., 1]
        r = np.hypot(eye[0] + s * ray[..., 0], eye[2] + s * ray[..., 2])
        inside = BOTTOM_R + SLOPE * (y - BASE)
        wall = (y < BASE + DEPTH) & (r > inside) & (r < inside + 0.003)
        floor = (y < BASE) & (r < BOTTOM_R + 0.003)
        top = BASE + fill + DOME * (1 - (r / dough_r) ** 2)
        filled = dough & (r < inside) & (r < dough_r) & (y < top) & (y > BASE)
        hit = (y < 0) | wall | floor | filled
        t = np.where(hit, s, t)
        on_dough = np.where(hit, filled & ~wall, on_dough)
    random = np.random.default_rng(int(angle * 100))
    grey = random.integers(70, 180, (*t.shape, 1))
    rgb = np.where(on_dough[..., None], np.array([220, 185, 135]), grey).astype(np.uint8)
    noisy = 1000 * t + random.normal(0, 3, t.shape)
    return np.where(np.isfinite(t), noisy, 0).round().astype("<u2"), rgb, eye, quat


def write_bowl(path: Path, extra: str = "") -> Path:
    steps = []
    for grams in (250, 500, 750, 1000, 1500, 2000, 2500):
        depths = np.linspace(0, DEPTH, 1001)
        mm = 1000 * float(np.interp(grams / 1e6, [water(d) for d in depths], depths))
        steps.append(f"[{grams}, {mm:.0f}]")
    sizes = f"rim_width_mm = {2000 * RIM_R}\nbase_height_mm = {1000 * BASE}\n"
    path.write_text(f"{sizes}water_g_mm = [{', '.join(steps)}]\n{extra}", encoding="utf-8")
    return path


def test_from_recording_to_dough_in_a_bowl(
    tmp_path: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    root = write_sweep(tmp_path / "rec", draw=in_bowl)
    bowl_file = write_bowl(tmp_path / "bowl.toml")
    bowl = load_bowl(bowl_file)
    dough = measure_dough(load_recording(root), bowl)
    inside = bowl.dough_volume(dough)
    print(f"{TRUTH * 1000:.3f} L, counter {dough.volume_m3 * 1000:.3f}, {inside.volume_m3 * 1000}")
    assert dough.volume_m3 > 1.25 * TRUTH
    assert inside.volume_m3 == pytest.approx(TRUTH, rel=0.08)
    assert inside.range_m3[0] <= inside.volume_m3 <= inside.range_m3[1]
    assert np.hypot(*inside.centre) < 0.01
    capsys.readouterr()

    # Without the bowl, dough this high above the counter looks like a mistake.
    assert volume_main([str(root)]) == 1
    assert "could not find the counter" in capsys.readouterr().out
    assert volume_main([str(root), "--bowl", str(bowl_file)]) == 0
    out = capsys.readouterr().out
    assert "in the bowl: " in out
    assert "hint" not in out

    wide = tmp_path / "wide.toml"
    wide.write_text(WIDE, encoding="utf-8")
    assert volume_main([str(root), "--bowl", str(wide)]) == 0
    assert "hint: 0%" in capsys.readouterr().out


WIDE = "rim_width_mm = 400\nbase_width_mm = 300\ndepth_mm = 100\nbase_height_mm = 4\n"
"""A much wider bowl, in which the same dough is nowhere at the wall."""


def with_details(root: Path, time: str, scan_type: str | None, grams: object = None) -> str:
    meta = json.loads((root / "meta.json").read_text(encoding="utf-8"))
    meta |= {"started_at": f"2026-12-24T{time}:00Z", "scan_type": scan_type}
    meta["dough_weight_g"] = grams
    (root / "meta.json").write_text(json.dumps(meta), encoding="utf-8")
    return str(root)


def test_rise_of_dough_in_a_bowl(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    fills = {"start": 0.02, "later": 0.035, "last": 0.05}
    for name, fill in fills.items():
        write_sweep(tmp_path / name, draw=partial(in_bowl, fill=fill))
    for name in ("counter", "untyped"):
        shutil.copytree(tmp_path / "last", tmp_path / name)
    recordings = [
        with_details(tmp_path / "start", "20:00", "start_of_rise"),
        with_details(tmp_path / "later", "20:40", "rising"),
        with_details(tmp_path / "last", "21:20", "end_of_rise"),
        with_details(tmp_path / "counter", "21:30", "other"),
        with_details(tmp_path / "untyped", "21:40", None),
    ]
    bowl_file = str(write_bowl(tmp_path / "bowl.toml"))

    # Without the bowl, the last scan can't be used.
    assert rise_main(recordings) == 0
    out = capsys.readouterr().out
    assert "last: skipped: could not find the counter" in out
    assert "the rest uses only" not in out
    assert "hidden air" not in out

    assert rise_main([*recordings, "--bowl", bowl_file, "--check"]) == 0
    out = capsys.readouterr().out
    for name, fill in fills.items():
        found = re.search(rf"{name}: +\d+ min  ([\d.]+) L \(([\d.]+) to ([\d.]+)\)", out)
        assert found is not None
        volume, low, high = (float(v) / 1000 for v in found.groups())
        assert volume == pytest.approx(filled(fill), rel=0.08)
        assert low <= volume <= high
    assert "counter: skipped: type other, so not taken to be dough in the bowl" in out
    assert "untyped: skipped: it has no scan type" in out
    assert "hidden air under the dough makes no difference" in out
    assert "the rest uses only" not in out
    rise = re.compile(r"rise at 80 min: (\d+)% \(likely (\d+) to (\d+)%\)")
    truth = 100 * (filled(fills["last"]) / filled(fills["start"]) - 1)
    [(middle, _, _)] = rise.findall(out)
    assert int(middle) == pytest.approx(truth, abs=15)

    # Away from the wall, there is hidden air to count.
    wide = tmp_path / "wide.toml"
    wide.write_text(WIDE, encoding="utf-8")
    assert rise_main([*recordings, "--bowl", str(wide)]) == 0
    out = capsys.readouterr().out
    assert "counting the hidden air under the dough:\n  rise at 80 min: " in out
    assert out.index("the rest uses only the likely volumes") < out.index("chance of ever")
    (middle, low, high), (same, lower, higher) = [[int(v) for v in r] for r in rise.findall(out)]
    assert same == middle
    assert lower <= low
    assert high <= higher
    assert higher - lower > high - low


def test_warns_if_the_volume_does_not_fit_the_weight(
    tmp_path: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    root = write_sweep(tmp_path / "rec", draw=in_bowl)
    bowl = ["--bowl", str(write_bowl(tmp_path / "bowl.toml"))]
    right = round(TRUTH * 1.06e6)

    def output(scan_type: str | None, grams: object, *options: str) -> str:
        rec = with_details(root, "20:00", scan_type, grams)
        assert volume_main([rec, *bowl, *options]) == 0
        volume = capsys.readouterr().out
        assert rise_main([rec, *bowl, *options]) == (0 if scan_type else 1)
        rise = capsys.readouterr().out
        if scan_type:
            assert ("  warning: " in volume) == ("  warning: " in rise)
        return volume

    plain = output("start_of_rise", None)
    assert "weight" not in plain
    fits = output("start_of_rise", right)
    assert fits.startswith(plain)
    assert f"  by weight: {right} g of fresh dough is about {TRUTH * 1000:.2f} L\n" in fits
    assert "warning" not in fits
    for scan_type in ("start_of_rise", "rising", None):
        assert f"too small for {2 * right} g" in output(scan_type, 2 * right)
    assert "too large for" in output("start_of_rise", right // 2)
    assert "warning" not in output("rising", right // 2)
    # The option is only for recordings without a weight.
    assert "too small for 5000 g" in output("start_of_rise", None, "--weight", "5000")
    assert output("start_of_rise", right, "--weight", "5000") == fits
    for bad in ("heavy", -5, 1.09, 10**400, float("nan")):
        out = output("start_of_rise", bad)
        assert f"dough_weight_g must be 50 to 20000 grams, got {bad!r:.20}\n" in out
        assert "warning" not in out
        assert "too small for 5000 g" in output("start_of_rise", bad, "--weight", "5000")


@pytest.mark.parametrize("scan_type", ["empty_bowl", "other"])
def test_does_not_weigh_scans_that_may_not_be_of_the_dough(
    tmp_path: Path, capsys: pytest.CaptureFixture[str], scan_type: str
) -> None:
    bowl = ["--bowl", str(write_bowl(tmp_path / "bowl.toml"))]
    root = write_sweep(tmp_path / "rec", draw=in_bowl)
    for grams in (None, 5000, "heavy"):
        rec = with_details(root, "20:00", scan_type, grams)
        assert volume_main([rec, *bowl, "--weight", "5000"]) == 0
        out = capsys.readouterr().out
        assert "in the bowl: " in out
        assert "weight" not in out
        assert "warning" not in out


def test_later_scans_use_the_weight_of_the_first(
    tmp_path: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    for name in ("start", "later"):
        write_sweep(tmp_path / name, draw=in_bowl)
    recordings = [
        with_details(tmp_path / "start", "20:00", "start_of_rise", 5000),
        with_details(tmp_path / "later", "20:40", "rising"),
    ]
    assert rise_main([*recordings, "--bowl", str(write_bowl(tmp_path / "bowl.toml"))]) == 0
    out = capsys.readouterr().out
    assert out.count("too small for 5000 g") == 2
    assert "is it the same dough?" not in out


def test_rise_says_if_the_weight_changes(
    tmp_path: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    for name in ("start", "later"):
        write_sweep(tmp_path / name, draw=in_bowl)
    recordings = [
        with_details(tmp_path / "start", "20:00", "start_of_rise", 1090),
        with_details(tmp_path / "later", "20:40", "rising", 1500),
    ]
    assert rise_main([*recordings, "--bowl", str(write_bowl(tmp_path / "bowl.toml"))]) == 0
    assert "the weight is now 1500 g, was 1090 g" in capsys.readouterr().out


@pytest.mark.parametrize("grams", ["1.09", "nan", "a lot"])
def test_rejects_an_impossible_weight(grams: str, capsys: pytest.CaptureFixture[str]) -> None:
    with pytest.raises(SystemExit):
        volume_main(["rec", "--weight", grams])
    assert "must be 50 to 20000 grams" in capsys.readouterr().err


def test_rise_says_what_is_wrong_with_the_bowl(
    tmp_path: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    missing = tmp_path / "missing.toml"
    assert rise_main([str(tmp_path), "--bowl", str(missing)]) == 1
    assert capsys.readouterr().out.startswith(f"{missing}: ")


def test_water_and_ruler_files_agree(tmp_path: Path) -> None:
    by_water = load_bowl(write_bowl(tmp_path / "water.toml", f"depth_mm = {1000 * DEPTH}\n"))
    ruler = tmp_path / "ruler.toml"
    ruler.write_text(
        "rim_width_mm = 240\nbase_width_mm = 130\ndepth_mm = 100\nbase_height_mm = 4\n",
        encoding="utf-8",
    )
    by_ruler = load_bowl(ruler)
    assert isinstance(by_ruler, Bowl)
    for height in (0.0, 0.05, 0.1):
        assert by_water.radius_at(height) == pytest.approx(by_ruler.radius_at(height), abs=0.01)
    assert by_water.volume_to(0.1) == pytest.approx(water(0.1), rel=0.02)


@pytest.mark.parametrize(
    ("text", "message"),
    [
        ("rim_width_mm = 240", "missing: base_height_mm, base_width_mm, depth_mm"),
        ("rim_width = 240", "unknown: rim_width"),
        ("rim_width_mm = '24 cm'\nbase_height_mm = 4\nwater_g_mm = []", "must be a number"),
        ("rim_width_mm = 240\nbase_height_mm = 4\nwater_g_mm = [250, 20]", "must be a list"),
        ("rim_width_mm = 240\nbase_height_mm = 4\nwater_g_mm = [[250, 20]]", "at least 3"),
        ("rim_width_mm = ", "Invalid value"),
    ],
)
def test_says_what_is_wrong_with_a_file(
    tmp_path: Path, capsys: pytest.CaptureFixture[str], text: str, message: str
) -> None:
    path = tmp_path / "bowl.toml"
    path.write_text(text, encoding="utf-8")
    with pytest.raises(ValueError, match=message):
        load_bowl(path)
    for command in (volume_main, rise_main):
        assert command([str(tmp_path), "--bowl", str(path)]) == 1
        out = capsys.readouterr().out
        assert out.startswith(f"{path}: ")
        assert message in out


def test_wrong_bowl_is_an_error(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    root = write_sweep(tmp_path / "rec")
    small = tmp_path / "bowl.toml"
    small.write_text(
        "rim_width_mm = 100\nbase_width_mm = 60\ndepth_mm = 50\nbase_height_mm = 3\n",
        encoding="utf-8",
    )
    assert volume_main([str(root), "--bowl", str(small)]) == 1
    assert "doesn't fit in this bowl" in capsys.readouterr().out
