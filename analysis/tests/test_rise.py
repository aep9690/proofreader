import json
import math
from pathlib import Path

import pytest
from test_dough import write_sweep

from proofreader_analysis.cli import rise_main
from proofreader_analysis.recording import load_recording
from proofreader_analysis.rise import Bake, load_ready


def recorded(root: Path, time: str, **meta: object) -> Path:
    """Write a sweep of the test dough with these details."""
    write_sweep(root)
    known = json.loads((root / "meta.json").read_text(encoding="utf-8"))
    known |= {"started_at": f"2026-12-24T{time}Z"} | meta
    (root / "meta.json").write_text(json.dumps(known), encoding="utf-8")
    return root


def test_bake_collects_times_and_temperatures(tmp_path: Path) -> None:
    first = load_recording(recorded(tmp_path / "a", "20:00:00", dough_temp_c=30, bowl_temp_c=None))
    later = load_recording(recorded(tmp_path / "b", "20:30:00.5", ambient_temp_c=20.5))
    bake = Bake.starting_with(first)
    bake.add(first, 1e-3)
    bake.add(later, 1.5e-3)
    assert bake.volumes == [(0, 1e-3), (pytest.approx(0.5, abs=1e-3), 1.5e-3)]
    assert bake.temperatures["dough"] == [(0, 30)]
    assert bake.temperatures["bowl"] == []
    assert len(bake.temperatures["ambient"]) == 1
    assert bake.until(0.1).volumes == [(0, 1e-3)]
    assert bake.until(0.1).temperatures["ambient"] == []


def test_estimate_uses_the_temperatures(tmp_path: Path) -> None:
    rec = load_recording(recorded(tmp_path / "a", "20:00:00"))
    times = []
    for celsius in (20.0, 30.0):
        bake = Bake.starting_with(rec)
        bake.add(rec, 1e-3)
        bake.temperatures["ambient"].append((0, celsius))
        times.append(bake.estimate(1, 0).target_time_h[1])
    assert math.isfinite(times[0])
    assert times[0] == pytest.approx(2 * times[1], rel=0.01)


def test_leaves_out_ready_marks_of_other_bakes(tmp_path: Path) -> None:
    rec = load_recording(recorded(tmp_path / "a", "20:00:00"))
    bake = Bake.starting_with(rec)
    bake.add(rec, 1e-3)
    for time in ("2026-12-24T19:50:00Z", "2026-12-26T20:00:00Z", "2027-01-24T20:00:00Z"):
        assert bake.add_ready({"ready_at": time, "dough_temp_c": 30.0}) is None
    assert bake.temperatures["dough"] == []
    assert bake.add_ready({"ready_at": "2026-12-24T21:00:00Z", "dough_temp_c": 30.0}) == 1
    assert bake.temperatures["dough"] == [(1, 30)]


@pytest.mark.parametrize(
    "text",
    [
        "",
        "[]",
        "{}",
        '{"ready_at": null}',
        '{"ready_at": "noon"}',
        '{"ready_at": "2026-12-24T21:00"}',
    ],
)
def test_rejects_a_damaged_ready_mark(tmp_path: Path, text: str) -> None:
    (tmp_path / "ready.json").write_text(text, encoding="utf-8")
    with pytest.raises(ValueError, match=r"."):
        load_ready(tmp_path)


def test_command_line(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    later = recorded(tmp_path / "later", "20:40:00")
    first = recorded(tmp_path / "first", "20:00:00", scan_type="start_of_rise")
    bowl = recorded(tmp_path / "bowl", "19:00:00", scan_type="empty_bowl")
    counter = recorded(tmp_path / "counter", "21:10:00", scan_type="other")
    # Given out of order: the recording times count.
    ready = tmp_path / "ready"
    ready.mkdir()
    (ready / "ready.json").write_text(
        '{"ready_at": "2026-12-24T21:00:00Z", "ambient_temp_c": 24.0, "dough_temp_c": null}',
        encoding="utf-8",
    )
    broken = tmp_path / "broken"
    broken.mkdir()
    (broken / "ready.json").touch()
    paths = [str(p) for p in (later, bowl, counter, ready, first, broken, tmp_path / "missing")]
    assert rise_main([*paths, "--check"]) == 0
    out = capsys.readouterr().out
    assert "missing: skipped" in out
    assert "first:    0 min" in out
    assert "later:   40 min" in out
    assert "bowl: skipped: type empty_bowl" in out
    assert "counter: skipped: type other" in out
    assert "target 100%: at" in out
    assert "check: the last scan" in out
    assert "judged ready at 60 min" in out
    assert "broken: skipped" in out
    assert rise_main([str(tmp_path / "missing")]) == 1
