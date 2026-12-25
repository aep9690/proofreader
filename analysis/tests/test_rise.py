import json
import math
from datetime import UTC, datetime
from pathlib import Path
from types import SimpleNamespace

import pytest
from test_dough import write_sweep

from proofreader_analysis import cli
from proofreader_analysis.cli import rise_main
from proofreader_analysis.recording import Recording, load_recording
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


START = datetime(2026, 12, 24, 20, tzinfo=UTC)
GROWING = [(0.0, 1.0e-3), (0.5, 1.15e-3), (1.0, 1.55e-3), (1.5, 2.0e-3)]
"""Hours and volumes of a dough that doubles in an hour and a half."""


def test_forecasts_the_last_scan_from_the_earlier_ones() -> None:
    forecasts = Bake(START, GROWING).forecasts()
    assert [hours for hours, _ in forecasts] == [0, 0.5, 1]
    last = forecasts[-1][1]
    assert last is not None
    assert last[0] < 1.5 < last[2]
    assert last[1] == pytest.approx(1.5, abs=0.25)


def test_the_hidden_scan_does_not_influence_the_forecast() -> None:
    def forecasts(hidden_at: float, celsius: float) -> object:
        bake = Bake(START, [*GROWING[:-1], (hidden_at, GROWING[-1][1])])
        bake.temperatures["dough"] += [(0, 25), (hidden_at, celsius)]
        return bake.forecasts()

    # Only its volume may count, because that is what is forecast.
    assert forecasts(1.5, 25) == forecasts(5, 35)


def test_a_scan_given_twice_is_not_its_own_forecast() -> None:
    bake = Bake(START, [*GROWING, GROWING[-1]])
    assert bake.forecasts() == Bake(START, GROWING).forecasts()


def test_hidden_air_widens_both_ends() -> None:
    bake = Bake(START, GROWING)
    # More hidden air makes this rise larger and the target sooner; less, the reverse.
    share = [(0.8, 1.3), (0.9, 1.2), (0.95, 1.1), (1.0, 1.0)]
    ranges = [(v * low, v * high) for (_, v), (low, high) in zip(GROWING, share, strict=True)]
    now = GROWING[-1][0]
    least, most = (
        Bake(START, [(h, r[i]) for (h, _), r in zip(GROWING, ranges, strict=True)]).estimate(1, now)
        for i in (0, 1)
    )
    likely = bake.estimate(1, now)
    assert least.rise[2] > likely.rise[2]
    assert most.rise[0] < likely.rise[0]
    assert least.target_time_h[0] < likely.target_time_h[0]
    assert most.target_time_h[2] > likely.target_time_h[2]
    assert cli._with_hidden_air(bake, ranges, 1) == (
        (most.rise[0], likely.rise[1], least.rise[2]),
        (least.target_time_h[0], likely.target_time_h[1], most.target_time_h[2]),
    )


def test_skips_a_scan_that_could_be_all_hidden_air(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    def measured(rec: Recording, _bowl: object) -> SimpleNamespace:
        low = 0.0 if rec.path.name == "bad" else 0.9e-3
        return SimpleNamespace(volume_m3=1e-3, range_m3=(low, 1.1e-3), touching=0.0)

    monkeypatch.setattr(cli, "measure_dough", measured)
    bowl = SimpleNamespace(dough_volume=lambda dough: dough)
    monkeypatch.setattr(cli, "load_bowl", lambda _path: bowl)
    folders = [
        str(recorded(tmp_path / name, time, scan_type="rising"))
        for name, time in (("bad", "20:00:00"), ("good", "20:30:00"))
    ]
    assert rise_main([*folders, "--bowl", "bowl.toml"]) == 0
    out = capsys.readouterr().out
    assert "bad: skipped: nearly all of it could be hidden air" in out
    assert "good:    0 min  1.00 L (0.90 to 1.10)" in out


def run(
    root: Path, monkeypatch: pytest.MonkeyPatch, litres: list[float], *options: str, **meta: object
) -> int:
    """Run the command on half-hourly scans of these volumes; ``meta`` is for the last one."""
    folders = [
        recorded(root / f"scan{i}", f"{20 + i // 2}:{30 * (i % 2):02}:00", **details)
        for i, details in enumerate([*[{}] * (len(litres) - 1), meta])
    ]
    volumes = {f.name: v / 1000 for f, v in zip(folders, litres, strict=True)}

    def measure(rec: Recording, _bowl: None) -> SimpleNamespace:
        return SimpleNamespace(volume_m3=volumes[rec.path.name])

    monkeypatch.setattr(cli, "measure_dough", measure)
    return rise_main([*map(str, folders), *options])


def test_check_skips_only_the_forecast_it_cannot_make(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    assert run(tmp_path, monkeypatch, [1.3, 0.9, 1.0, 1.25], "--check") == 0
    out = capsys.readouterr().out
    assert "forecast at   0 min: skipped: the dough already seemed" in out
    assert "forecast at  30 min: at " in out
    assert "forecast at  60 min: at " in out
    assert "about 1 in 4" in out


def test_check_explains_the_misses_only_with_a_forecast(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    assert run(tmp_path, monkeypatch, [1.3, 1.0], "--check") == 0
    out = capsys.readouterr().out
    assert "forecast at   0 min: skipped" in out
    assert "1 in 4" not in out


def test_counts_a_recording_given_twice_once(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    again = str(tmp_path / "scan0" / ".." / "scan1")
    assert run(tmp_path, monkeypatch, [1.0, 1.2], again) == 0
    assert capsys.readouterr().out.count("30 min  1.20 L") == 1


def test_check_needs_an_earlier_scan(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    assert run(tmp_path, monkeypatch, [1.0], "--check") == 0
    assert "no earlier scan" in capsys.readouterr().out


@pytest.mark.parametrize(
    ("hours", "message"),
    [
        ((1, 1.5, 2), "at 90 min (likely 60 to 120 min)"),
        ((1, 1.5, math.inf), "at 90 min (likely not before 60 min; may never get there)"),
        ((1, math.inf, math.inf), "may never get there; likely not before 60 min"),
        ((math.inf, math.inf, math.inf), "probably never (less than a 1 in 10 chance)"),
    ],
)
def test_says_when_in_words(hours: tuple[float, float, float], message: str) -> None:
    assert cli._when(hours) == message


@pytest.mark.parametrize("target", ["0", "-50", "nan", "inf", "double"])
def test_rejects_a_target_that_is_no_rise(target: str, capsys: pytest.CaptureFixture[str]) -> None:
    with pytest.raises(SystemExit) as stopped:
        rise_main(["somewhere", "--target", target])
    assert stopped.value.code == 2
    assert f"must be a number above 0, got {target}" in capsys.readouterr().err


@pytest.mark.parametrize(
    ("meta", "reason"),
    [
        ({"started_at": "2026-12-29T20:00:00Z"}, "within 96 hours of the first scan"),
        ({"dough_temp_c": 77}, "implausible temperature: 77 °C"),
        ({"dough_temp_c": "warm"}, "dough_temp_c is not a number: 'warm'"),
    ],
)
def test_names_the_recording_with_a_bad_value(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
    capsys: pytest.CaptureFixture[str],
    meta: dict[str, object],
    reason: str,
) -> None:
    assert run(tmp_path, monkeypatch, [1.0, 1.2], **meta) == 1
    last = capsys.readouterr().out.splitlines()[-1]
    assert last.startswith("scan1: ")
    assert reason in last


def test_names_the_ready_mark_with_a_bad_value(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    ready = tmp_path / "ready"
    ready.mkdir()
    mark = {"ready_at": "2026-12-24T20:40:00Z", "bowl_temp_c": 77}
    (ready / "ready.json").write_text(json.dumps(mark), encoding="utf-8")
    assert run(tmp_path, monkeypatch, [1.0, 1.2], str(ready)) == 1
    assert "ready: implausible temperature: 77 °C" in capsys.readouterr().out


def test_skips_a_recording_with_damaged_metadata(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    empty = recorded(tmp_path / "empty", "20:10:00")
    (empty / "meta.json").write_text("[]", encoding="utf-8")
    options = (str(empty),)
    assert run(tmp_path, monkeypatch, [1.0, 1.2], *options, depth_width=None) == 0
    out = capsys.readouterr().out
    assert "empty: skipped: the metadata is not a JSON object" in out
    assert "scan1: skipped: meta.json has no usable depth image size" in out


def test_skips_a_recording_without_a_usable_time(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    assert run(tmp_path, monkeypatch, [1.0, 1.2], started_at="2026-12-24T20:30:00") == 0
    assert "scan1: skipped: the start time in meta.json has no time zone" in capsys.readouterr().out
