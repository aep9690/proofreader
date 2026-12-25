"""Compares the dough outline on the phone with this computer (``proofreader-outline-check``).

Both run ``rust/core/examples/outline.rs`` on the same raw photos, so any difference comes from the
processor or its maths library. See "Dough outline" in ``docs/SPIKE.md``.
"""

from __future__ import annotations

import argparse
import csv
import os
import secrets
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import TYPE_CHECKING, NamedTuple

import numpy as np
import simplejpeg

from proofreader_analysis.recording import load_recording

if TYPE_CHECKING:
    import numpy.typing as npt

    from proofreader_analysis.recording import Recording

type Mask = npt.NDArray[np.bool_]
type Points = dict[tuple[str, int], tuple[float, float]]

REPO = Path(__file__).resolve().parents[3]
POINTS_FILE = REPO / "analysis" / "outline-points.csv"
PHOTO_SHAPE = (720, 1280)
MASK_SHAPE = (90, 160)
# Rounding flips single pixels here and there; an outline that moved or grew by one pixel differs
# along much of its length. A share works for small and large doughs alike.
MAX_EDGE_SHARE = 0.1


class Photo(NamedTuple):
    """A photo and a point on its dough, as fractions of the width and height."""

    path: Path
    u: float
    v: float

    @property
    def name(self) -> str:
        """Recording and file name."""
        return f"{self.path.parent.name}/{self.path.name}"


def main(argv: list[str] | None = None) -> int:
    """Entry point for ``proofreader-outline-check``."""
    parser = argparse.ArgumentParser(
        prog="proofreader-outline-check",
        description="Compare the dough outline, and its speed, on the phone and this computer.",
    )
    parser.add_argument("recordings", type=Path, nargs="+", help="recording folders")
    parser.add_argument("--photos", type=int, default=30, help="photos to use (default 30)")
    parser.add_argument(
        "--points",
        type=Path,
        default=POINTS_FILE,
        help="points on the dough, for recordings without a tap (default outline-points.csv)",
    )
    parser.add_argument(
        "--desktop-only",
        action="store_true",
        help="run twice on this computer instead, to test without a phone",
    )
    args = parser.parse_args(argv)
    if args.photos < 1:
        parser.error("--photos must be at least 1")
    try:
        return _check(args.recordings, args.photos, args.points, desktop_only=args.desktop_only)
    except subprocess.CalledProcessError as e:
        print(f"This command failed, see above: {subprocess.list2cmdline(e.cmd)}", file=sys.stderr)
    except (OSError, ValueError) as e:
        print(e, file=sys.stderr)
    except KeyboardInterrupt:
        print("Stopped.", file=sys.stderr)
        return 130
    return 1


def _check(folders: list[Path], count: int, points_file: Path, *, desktop_only: bool) -> int:
    adb = "" if desktop_only else _ready_adb()
    cargo = _tool("cargo")
    points = read_points(points_file)
    found = [photo for folder in folders for photo in _photos_in(folder, points)]
    count = min(count, len(found))
    picked = [found[i * len(found) // count] for i in range(count)]
    with tempfile.TemporaryDirectory(prefix="proofreader-outline-") as temporary:
        work = Path(temporary)
        used = _write_photos(picked, work)
        if not used:
            msg = "No usable photos."
            raise ValueError(msg)

        desktop = _build(cargo, None)
        phone = None if desktop_only else _build(cargo, "aarch64-linux-android")
        print(f"\n{len(used)} photos, 20 runs on each")
        other = "Desktop again" if phone is None else "Phone"
        first, first_time = _run_here(desktop, work)
        print(f"Desktop: {first_time}")
        second, second_time = (
            _run_here(desktop, work) if phone is None else _run_on_phone(adb, phone, work)
        )
        print(f"{other}: {second_time}")
    masks = _read_masks(first, len(used)), _read_masks(second, len(used))
    good = _report(used, other, *masks, exact=desktop_only)
    if first != second:
        kept = Path(tempfile.mkdtemp(prefix="proofreader-outline-masks-"))
        (kept / "desktop.txt").write_text(first, encoding="ascii")
        (kept / "other.txt").write_text(second, encoding="ascii")
        print(f"The masks, one line per photo, are in {kept}")
    return 0 if good else 1


# Choosing photos


def read_points(path: Path) -> Points:
    """Read the points on the dough, by recording name and photo number."""
    points: Points = {}
    with path.open(encoding="utf-8", newline="") as file:
        rows = csv.DictReader(file)
        for row in rows:
            try:
                u, v = float(row["u"]), float(row["v"])
                key = row["recording"], int(row["photo"])
            except (KeyError, TypeError, ValueError):
                msg = f"{path}, line {rows.line_num}: expected recording,photo,u,v"
                raise ValueError(msg) from None
            if not (0 <= u < 1 and 0 <= v < 1):
                msg = f"{path}, line {rows.line_num}: u and v are fractions, from 0 to below 1"
                raise ValueError(msg)
            points[key] = u, v
    return points


def _photos_in(folder: Path, points: Points) -> list[Photo]:
    folder = folder.expanduser().resolve()
    try:
        rec = load_recording(folder)
    except (OSError, ValueError) as e:
        print(f"{folder.name}: skipped: {e}")
        return []
    if rec.scan_type == "empty_bowl":
        print(f"{folder.name}: skipped: empty bowl")
        return []
    tapped = tapped_photos(rec)
    if tapped:
        return tapped
    listed = [
        Photo(folder / f"snap-{number:06d}.jpg", u, v)
        for (name, number), (u, v) in points.items()
        if name == folder.name
    ]
    if not listed:
        print(f"{folder.name}: skipped: no tap on the dough, and not in the points file")
    return listed


def tapped_photos(rec: Recording) -> list[Photo]:
    """Return the photos that show the tapped spot, and where it is in each."""
    spots = rec.dough_points()
    if spots is None:
        return []
    photos = []
    for i, spot in enumerate(spots):
        path = rec.snapshot_path(i)
        if path is None or not np.isfinite(spot).all():
            continue
        f = rec.frames[i]
        # Same as Projector::project in rust/core/src/geometry.rs, which isn't public.
        q = np.array([f["qx"], f["qy"], f["qz"], f["qw"]], dtype=np.float64)
        q /= np.linalg.norm(q)
        p = spot - np.array([f["tx"], f["ty"], f["tz"]])
        turn = 2 * np.cross(-q[:3], p)
        x, y, z = p + q[3] * turn + np.cross(-q[:3], turn)
        if -z < 0.02:
            continue
        u = float((f["fx"] * x / -z + f["cx"] + 0.5) / f["image_width"])
        v = float((f["fy"] * y / z + f["cy"] + 0.5) / f["image_height"])
        if 0 <= u < 1 and 0 <= v < 1:
            photos.append(Photo(path, u, v))
    return photos


def _write_photos(photos: list[Photo], work: Path) -> list[Photo]:
    """Write the program's input files. Returns the photos that could be used."""
    used = []
    with (work / "photos.rgb").open("wb") as file:
        for photo in photos:
            try:
                rgb = simplejpeg.decode_jpeg(photo.path.read_bytes(), "RGB")
            except (OSError, ValueError) as e:
                print(f"{photo.name}: skipped: {e}")
                continue
            if rgb.shape[:2] != PHOTO_SHAPE:
                print(f"{photo.name}: skipped: not 1280 x 720")
                continue
            file.write(rgb.tobytes())
            used.append(photo)
    text = "".join(f"{photo.u:.6f} {photo.v:.6f}\n" for photo in used)
    (work / "points.txt").write_text(text, encoding="ascii", newline="\n")
    return used


# Building and running


def _tool(name: str) -> str:
    path = shutil.which(name)
    if path is None:
        msg = f"{name} is not installed or not on the PATH. See docs/BUILDING.md."
        raise ValueError(msg)
    return path


def _run(*command: str | Path) -> None:
    subprocess.run([str(c) for c in command], check=True)  # noqa: S603


def _output(*command: str | Path) -> str:
    return subprocess.run(  # noqa: S603
        [str(c) for c in command], check=True, stdout=subprocess.PIPE, text=True
    ).stdout


def _build(cargo: str, android_target: str | None) -> Path:
    rust = REPO / "rust"
    target = rust / "target"
    # The same Android version as in rustcore/build.gradle.kts.
    ndk = "" if android_target is None else "ndk --platform 35 -t arm64-v8a"
    options = "build --release --locked -p proofreader-core --example outline --target-dir"
    subprocess.run(  # noqa: S603
        [cargo, *ndk.split(), *options.split(), str(target)],
        check=True,
        cwd=rust,
    )
    if android_target is not None:
        return target / android_target / "release/examples/outline"
    return target / "release/examples" / ("outline.exe" if os.name == "nt" else "outline")


def _run_here(program: Path, work: Path) -> tuple[str, str]:
    """Return the masks file and the printed times."""
    times = _output(program, work).strip()
    return (work / "masks.txt").read_text(encoding="ascii"), times


def _run_on_phone(adb: str, program: Path, work: Path) -> tuple[str, str]:
    folder = f"/data/local/tmp/proofreader-outline-{secrets.token_hex(4)}"
    try:
        _run(adb, "shell", f"mkdir {folder}")
    except KeyboardInterrupt:  # it may have been made already
        _remove_from_phone(adb, folder)
        raise
    try:
        _run(adb, "push", program, work / "photos.rgb", work / "points.txt", f"{folder}/")
        times = _output(
            adb, "shell", f"chmod 700 {folder}/outline && {folder}/outline {folder}"
        ).strip()
        _run(adb, "pull", f"{folder}/masks.txt", work / "phone.txt")
    finally:
        _remove_from_phone(adb, folder)
    return (work / "phone.txt").read_text(encoding="ascii"), times


def _remove_from_phone(adb: str, folder: str) -> None:
    removed = False
    try:
        _run(adb, "shell", f"rm -r {folder}")
        removed = True
    except subprocess.CalledProcessError:
        pass  # keep the error that led here, if any
    finally:
        if not removed:
            print(f"{folder} may still be on the phone. Later: adb shell rm -r {folder}")


def _ready_adb() -> str:
    adb = _tool("adb")
    _tool("cargo-ndk")
    problem = phone_problem(_output(adb, "devices"), os.environ.get("ANDROID_SERIAL"))
    if problem is not None:
        raise ValueError(problem)
    return adb


def phone_problem(listing: str, serial: str | None) -> str | None:
    """Say what is wrong with the phones in the output of ``adb devices``, if anything."""
    rows = [line.split("\t", 1) for line in listing.splitlines() if "\t" in line]
    devices = {row[0]: row[1].strip() for row in rows}
    if serial:
        devices = {name: state for name, state in devices.items() if name == serial}
        if not devices:
            return f"The phone in ANDROID_SERIAL ({serial}) is not connected."
    if not devices:
        return (
            "No phone found. Plug it in and turn on USB debugging, or use --desktop-only "
            "to test without one."
        )
    if len(devices) > 1:
        return (
            f"More than one device: {', '.join(devices)}. Unplug the others, or set "
            "ANDROID_SERIAL to the one to use."
        )
    state = next(iter(devices.values()))
    if state == "unauthorized":
        return "The phone doesn't trust this computer yet. Unlock it and allow USB debugging."
    if state != "device":
        return f"The phone is not ready (adb says: {state}). Unlock it or plug it in again."
    return None


# Comparing


def _read_masks(text: str, count: int) -> list[Mask | None]:
    lines = text.splitlines()
    size = MASK_SHAPE[0] * MASK_SHAPE[1]
    if len(lines) != count or any(line != "none" and len(line) != size for line in lines):
        msg = "The masks file is incomplete."
        raise ValueError(msg)
    return [
        None
        if line == "none"
        else (np.frombuffer(line.encode("ascii"), dtype=np.uint8) == ord("1")).reshape(MASK_SHAPE)
        for line in lines
    ]


def _at_edge(mask: Mask) -> Mask:
    """Mark the pixels with both dough and background in the 3 x 3 pixels around them."""
    around = np.lib.stride_tricks.sliding_window_view(np.pad(mask, 1, mode="edge"), (3, 3))
    edge: Mask = around.any(axis=(2, 3)) & ~around.all(axis=(2, 3))
    return edge


def differences(a: Mask, b: Mask) -> tuple[int, int]:
    """Count the differing pixels at the edge of both masks, and the other differing ones."""
    differ = a != b
    edge = differ & _at_edge(a) & _at_edge(b)
    return int(edge.sum()), int((differ & ~edge).sum())


def _report(
    photos: list[Photo],
    other: str,
    first: list[Mask | None],
    second: list[Mask | None],
    *,
    exact: bool,
) -> bool:
    """Print how the masks compare. Returns whether they agree.

    They may differ in a few edge pixels, unless ``exact``. Without any photo that has a mask on
    both sides, nothing was compared, so that doesn't count as agreeing.
    """
    one_sided, too_different, edge_counts = [], [], []
    neither = 0
    for number, (photo, a, b) in enumerate(zip(photos, first, second, strict=True), 1):
        label = f"  {photo.name} (line {number})"
        if a is None and b is None:
            neither += 1
        elif a is None or b is None:
            one_sided.append(f"{label}: only {other if a is None else 'Desktop'}")
        else:
            edge, beyond = differences(a, b)
            outline = int((a & _at_edge(a)).sum())
            if beyond or edge > MAX_EDGE_SHARE * outline:
                too_different.append(
                    f"{label}: {edge} pixels at the edge (outline: {outline}), {beyond} elsewhere"
                )
            else:
                edge_counts.append(edge)
    print(f"No mask on either side: {neither}")
    print("\n".join([f"Only one side gives a mask: {len(one_sided)}", *one_sided]))
    heading = f"Masks differ by more than a few edge pixels: {len(too_different)}"
    print("\n".join([heading, *too_different]))
    print(
        f"The other {len(edge_counts)}: {sum(edge_counts)} differing edge pixels, "
        f"in {sum(e > 0 for e in edge_counts)} photos, at most {max(edge_counts, default=0)} in one"
    )
    if neither == len(photos):
        print("No photo gave a mask, so nothing was compared.")
        return False
    if one_sided or too_different:
        print("These photos need a closer look.")
        return False
    if exact and any(edge_counts):
        print("Two runs on the same computer must be equal, so something is wrong.")
        return False
    return True
