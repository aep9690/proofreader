import re
import subprocess
import tempfile
from pathlib import Path

import numpy as np
import pytest
import simplejpeg

from proofreader_analysis import outline_check
from proofreader_analysis.outline_check import (
    POINTS_FILE,
    Mask,
    Photo,
    _read_masks,
    _report,
    _run_on_phone,
    _write_photos,
    differences,
    main,
    phone_problem,
    read_points,
    tapped_photos,
)
from proofreader_analysis.recording import FRAME_COLUMNS, Recording, frame_points


def block(top: int = 20, bottom: int = 60, left: int = 40, right: int = 100) -> Mask:
    mask = np.zeros((90, 160), dtype=np.bool_)
    mask[top:bottom, left:right] = True
    return mask


def as_text(mask: Mask | None) -> str:
    return "none" if mask is None else "".join("1" if m else "0" for m in mask.flat)


def report(first: list[Mask | None], second: list[Mask | None], *, exact: bool = False) -> bool:
    photos = [Photo(Path(f"rec/snap-{i}.jpg"), 0.5, 0.5) for i in range(len(first))]
    return _report(photos, "Phone", first, second, exact=exact)


def test_differences() -> None:
    a = block()
    assert differences(a, a) == (0, 0)
    one_row = a.copy()
    one_row[60, 40:100] = True
    assert differences(a, one_row) == (60, 0)
    assert differences(one_row, a) == (60, 0)
    # Two rows more: only the ends of the inner row are at the edge of both.
    assert differences(a, block(bottom=62)) == (2, 118)
    assert differences(block(bottom=62), a) == (2, 118)
    lump = a.copy()
    lump[60:70, 60:70] = True
    edge, beyond = differences(a, lump)
    assert edge + beyond == 100
    assert beyond >= 80
    hole = a.copy()
    hole[40, 70] = False
    assert differences(a, hole) == (0, 1)


@pytest.mark.parametrize(
    ("rows", "serial", "expected"),
    [
        ("", None, "No phone"),
        ("A\tdevice\n", None, None),
        ("A\tdevice\nB\tdevice\n", None, "More than one device: A, B"),
        ("A\tdevice\nB\tdevice\n", "B", None),
        ("A\tdevice\n", "B", "not connected"),
        ("A\tunauthorized\n", None, "allow USB debugging"),
        ("A\toffline\n", None, "offline"),
    ],
)
def test_phone_problem(rows: str, serial: str | None, expected: str | None) -> None:
    problem = phone_problem(f"List of devices attached\n{rows}\n", serial)
    if expected is None:
        assert problem is None
    else:
        assert problem is not None
        assert expected in problem


def test_missing_tools(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    monkeypatch.setenv("PATH", str(tmp_path))
    assert main([str(tmp_path)]) == 1
    assert "adb is not installed" in capsys.readouterr().err


def test_points_file(tmp_path: Path) -> None:
    assert len(read_points(POINTS_FILE)) >= 30
    path = tmp_path / "points.csv"
    path.write_text("recording,photo,u,v\nrec-1,7,0.5,0.25\nrec-1,8,50,25\n")
    with pytest.raises(ValueError, match="line 3: u and v are fractions"):
        read_points(path)
    path.write_text("recording,photo,u,v\nrec-1,7,0.5\n")
    with pytest.raises(ValueError, match="line 2: expected"):
        read_points(path)


def test_tap_is_found_in_the_photo(tmp_path: Path) -> None:
    frames = np.zeros(2, dtype=[(name, np.float64) for name in FRAME_COLUMNS])
    values = {"tx": 0.1, "ty": 0.5, "tz": -0.2, "qx": -0.4, "qy": 0.2, "qz": 0.1, "qw": 0.9}
    values |= {"fx": 800, "fy": 800, "cx": 640, "cy": 360, "image_width": 1280, "image_height": 720}
    values |= {"tex_fx": 800, "tex_fy": 800, "tex_cx": 640, "tex_cy": 360}
    values |= {"tex_width": 1280, "tex_height": 720, "snapshot": 1}
    for name, value in values.items():
        frames[name] = value
    depth = np.zeros((2, 90, 160), dtype=np.uint16)
    depth[:, 20, 110] = 400
    rec = Recording(tmp_path, {}, frames, depth, np.full(depth.shape, 255, dtype=np.uint8))
    [spot] = frame_points(rec, 0)
    for name, value in zip(("dough_x", "dough_y", "dough_z"), spot, strict=True):
        frames[name] = [value, np.nan]
    (tmp_path / "snap-000000.jpg").touch()

    [photo] = tapped_photos(rec)
    assert photo.path == tmp_path / "snap-000000.jpg"
    assert (photo.u, photo.v) == pytest.approx((110.5 / 160, 20.5 / 90), abs=0.001)


def test_read_masks() -> None:
    mask = block()
    read, none = _read_masks(f"{as_text(mask)}\nnone\n", 2)
    assert none is None
    assert read is not None
    np.testing.assert_array_equal(read, mask)
    for text in ("none\n", "none\n" * 3, f"none\n{as_text(mask)[1:]}\n"):
        with pytest.raises(ValueError, match="incomplete"):
            _read_masks(text, 2)


def test_report() -> None:
    a = block()
    few = a.copy()
    few[60, 50:55] = True
    assert report([a, None], [a, None])
    assert report([a], [few])
    assert not report([a], [few], exact=True)
    assert report([a], [a], exact=True)
    assert not report([a, a], [a, None])
    assert not report([a, None], [a, a])
    assert not report([a], [block(bottom=62)])
    assert not report([a], [block(19, 61, 39, 101)])  # one pixel larger all round
    assert not report([None, None], [None, None])


def test_points_are_across_then_down(tmp_path: Path) -> None:
    path = tmp_path / "snap-000000.jpg"
    path.write_bytes(simplejpeg.encode_jpeg(np.zeros((720, 1280, 3), dtype=np.uint8)))
    photo = Photo(path, 0.25, 0.75)
    assert _write_photos([photo], tmp_path) == [photo]
    assert (tmp_path / "points.txt").read_text() == "0.250000 0.750000\n"
    assert (tmp_path / "photos.rgb").stat().st_size == 1280 * 720 * 3


class FakePhone:
    """Stands in for ``_run`` and ``_output``; ``fails`` maps an adb action to its error."""

    def __init__(self, fails: dict[str, BaseException]) -> None:
        self.fails = fails
        self.commands: list[list[str]] = []

    def run(self, *command: str | Path) -> None:
        self.commands.append([str(c) for c in command])
        action = str(command[2]).split()[0] if command[1] == "shell" else str(command[1])
        if action in self.fails:
            raise self.fails[action]
        if action == "pull":
            Path(command[3]).write_text("phone masks")

    def output(self, *command: str | Path) -> str:
        self.run(*command)
        return "median 1ms\n"


FAILED = subprocess.CalledProcessError(1, "adb")


@pytest.mark.parametrize(
    ("fails", "outcome"),
    [
        ({}, "removed"),
        ({"push": FAILED}, "removed"),
        ({"chmod": FAILED}, "removed"),
        ({"pull": KeyboardInterrupt()}, "removed"),
        ({"mkdir": KeyboardInterrupt()}, "removed"),
        ({"mkdir": FAILED}, "not made"),  # not our folder
        ({"push": FAILED, "rm": FAILED}, "left behind"),
        ({"rm": KeyboardInterrupt()}, "left behind"),
    ],
)
def test_phone_folder_is_removed(
    fails: dict[str, BaseException],
    outcome: str,
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
    capsys: pytest.CaptureFixture[str],
) -> None:
    phone = FakePhone(fails)
    monkeypatch.setattr(outline_check, "_run", phone.run)
    monkeypatch.setattr(outline_check, "_output", phone.output)
    (tmp_path / "masks.txt").write_text("desktop masks")
    if fails:
        with pytest.raises(type(next(iter(fails.values())))):
            _run_on_phone("adb", Path("outline"), tmp_path)
    else:
        result = _run_on_phone("adb", Path("outline"), tmp_path)
        assert result == ("phone masks", "median 1ms")

    folder = phone.commands[0][2].removeprefix("mkdir ")
    assert re.fullmatch(r"/data/local/tmp/proofreader-outline-[0-9a-f]{8}", folder)
    removals = [c for c in phone.commands if "rm " in c[-1]]
    assert removals == ([["adb", "shell", f"rm -r {folder}"]] if outcome != "not made" else [])
    if removals:
        assert phone.commands[-1] == removals[0]
    assert (f"Later: adb shell rm -r {folder}" in capsys.readouterr().out) == (
        outcome == "left behind"
    )


@pytest.mark.parametrize(
    ("option", "changed", "code"),
    [
        (["--desktop-only"], False, 0),
        (["--desktop-only"], True, 1),
        ([], False, 0),
        ([], True, 0),  # one edge pixel is allowed on the phone, but the masks are kept
    ],
)
def test_keeps_masks_that_differ(
    option: list[str], changed: bool, code: int, tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    second = block()
    second[60, 50] = changed
    runs = iter([(as_text(block()) + "\n", "1ms"), (as_text(second) + "\n", "2ms")])
    photo = Photo(tmp_path / "snap-000000.jpg", 0.5, 0.5)
    monkeypatch.setattr(outline_check, "_tool", str)
    monkeypatch.setattr(outline_check, "_ready_adb", lambda: "adb")
    monkeypatch.setattr(outline_check, "_photos_in", lambda *_: [photo])
    monkeypatch.setattr(outline_check, "_write_photos", lambda photos, _: photos)
    monkeypatch.setattr(outline_check, "_build", lambda *_: Path("outline"))
    monkeypatch.setattr(outline_check, "_run_here", lambda *_: next(runs))
    monkeypatch.setattr(outline_check, "_run_on_phone", lambda *_: next(runs))
    monkeypatch.setattr(tempfile, "tempdir", str(tmp_path))
    assert main([*option, "rec"]) == code
    kept = {p.name: p.read_text() for p in tmp_path.glob("proofreader-outline-masks-*/*.txt")}
    expected = {"desktop.txt": as_text(block()) + "\n", "other.txt": as_text(second) + "\n"}
    assert kept == (expected if changed else {})


def test_stopping_gives_no_traceback(
    monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    def stop(*_: object, **__: object) -> int:
        raise KeyboardInterrupt

    monkeypatch.setattr(outline_check, "_check", stop)
    assert main(["rec"]) == 130
    assert "Stopped" in capsys.readouterr().err
