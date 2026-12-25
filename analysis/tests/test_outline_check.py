from pathlib import Path

import numpy as np
import pytest

from proofreader_analysis.outline_check import (
    POINTS_FILE,
    differences,
    main,
    phone_problem,
    read_points,
    tapped_photos,
)
from proofreader_analysis.recording import FRAME_COLUMNS, Recording, frame_points


def test_differences() -> None:
    a = np.zeros((90, 160), dtype=np.bool_)
    a[20:60, 40:100] = True
    assert differences(a, a) == (0, 0)
    one_row = a.copy()
    one_row[60, 40:100] = True
    assert differences(a, one_row) == (60, 0)
    assert differences(one_row, a) == (60, 0)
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
