"""Command-line tools.

``proofreader-ply REC_DIR OUT.ply`` merges a recording into a point cloud;
``proofreader-volume REC_DIR...`` measures the dough in one or more recordings;
``proofreader-rise REC_DIR...`` predicts when the dough of one bake is ready.
"""

from __future__ import annotations

import argparse
import math
from dataclasses import replace
from pathlib import Path
from typing import TYPE_CHECKING, Any

import numpy as np
import proofreader_core

from proofreader_analysis.bowl import load_bowl
from proofreader_analysis.dough import measure_dough
from proofreader_analysis.ply import write_ply
from proofreader_analysis.recording import load_recording, recording_points
from proofreader_analysis.rise import Bake, load_ready, started

if TYPE_CHECKING:
    from datetime import datetime

    from proofreader_core import Bowl, BowlVolume, DoughVolume

    from proofreader_analysis.recording import Recording


_NOT_THE_DOUGH = {"empty_bowl", "other"}
"""Scan types left out of a rise. *Other* is also used for test objects and half scans."""

_GRAMS = (50, 20_000)
"""Weights the app accepts."""


def ply_main(argv: list[str] | None = None) -> int:
    """Entry point for ``proofreader-ply``."""
    parser = argparse.ArgumentParser(
        prog="proofreader-ply",
        description="Merge a Proofreader depth recording into one world-frame point cloud.",
    )
    parser.add_argument("recording", type=Path, help="recording folder (contains meta.json)")
    parser.add_argument("output", type=Path, help="output .ply file")
    parser.add_argument("--every", type=int, default=5, help="use every Nth frame (default 5)")
    parser.add_argument(
        "--min-confidence", type=int, default=128, help="drop pixels below this (0-255)"
    )
    parser.add_argument("--max-depth", type=float, default=1.5, help="drop points beyond (m)")
    args = parser.parse_args(argv)

    try:
        rec = load_recording(args.recording)
    except (OSError, ValueError) as e:
        print(f"{args.recording.name}: {e}")
        return 1
    points = recording_points(
        rec, every=args.every, min_confidence=args.min_confidence, max_depth_m=args.max_depth
    )
    write_ply(args.output, points)
    print(f"{len(rec)} frames ({rec.width}x{rec.height}), {len(points):,} points -> {args.output}")
    return 0


def volume_main(argv: list[str] | None = None) -> int:
    """Entry point for ``proofreader-volume``."""
    parser = argparse.ArgumentParser(
        prog="proofreader-volume",
        description="Measure the dough in recordings: its volume above the counter.",
    )
    parser.add_argument("recordings", type=Path, nargs="+", help="recording folders")
    parser.add_argument("--ply", type=Path, help="folder to save the dough's points in (mm, z up)")
    parser.add_argument(
        "--bowl",
        type=Path,
        help="file with the bowl's sizes, to leave out the space under the dough",
    )
    _add_weight_option(parser)
    args = parser.parse_args(argv)

    try:
        bowl = None if args.bowl is None else load_bowl(args.bowl)
    except (OSError, ValueError) as e:
        print(f"{args.bowl}: {e}")
        return 1
    failed = False
    for folder in args.recordings:
        try:
            rec = load_recording(folder)
            dough = measure_dough(rec, bowl)
        except (OSError, ValueError) as e:
            print(f"{folder.name}: {e}")
            failed = True
            continue
        first, second = (v * 1000 for v in dough.half_volumes_m3)
        print(
            f"{folder.name}: {dough.volume_m3 * 1000:.2f} L (halves {first:.2f}/{second:.2f}), "
            f"{dough.height_m * 100:.1f} cm high, {dough.filled:.0%} filled in"
        )
        if abs(first - second) > 0.25 * dough.volume_m3 * 1000:
            print("  warning: the two halves of the sweep disagree, so don't trust this volume")
        inside = None
        if bowl is not None:
            try:
                inside = bowl.dough_volume(dough)
            except ValueError as e:
                print(f"  in the bowl: {e}")
                failed = True
            else:
                low, high = (v * 1000 for v in inside.range_m3)
                print(
                    f"  in the bowl: {inside.volume_m3 * 1000:.2f} L ({low:.2f} to {high:.2f}, "
                    f"as the air under its edge is hidden), "
                    f"{inside.touching:.0%} of the edge at the wall"
                )
                if inside.touching == 0:
                    print(
                        "  hint: 0% is normal for freshly shaped dough. If this dough does reach "
                        "the wall, check the counter and base_height_mm: 2 cm off changes the "
                        "volume by up to 45%"
                    )
        if bowl is None or inside is not None:
            _print_weight(rec, _weight(rec, args.weight), dough, inside, expected=True)
        if args.ply is not None:
            args.ply.mkdir(parents=True, exist_ok=True)
            x, height, z = np.frombuffer(dough.points, dtype="<f4").reshape(-1, 3).T
            write_ply(args.ply / f"{folder.name}.ply", np.column_stack([x, -z, height]) * 1000)
    return int(failed)


def rise_main(argv: list[str] | None = None) -> int:
    """Entry point for ``proofreader-rise``."""
    parser = argparse.ArgumentParser(
        prog="proofreader-rise",
        description="Fit a growth curve to the recordings of one rise and predict when it is done.",
    )
    parser.add_argument(
        "recordings",
        type=Path,
        nargs="+",
        help="recordings (and ready marks) of the same dough; "
        "scan types empty bowl and other are left out",
    )
    parser.add_argument(
        "--target", type=_percent, default=100, help="target rise, %% (default 100)"
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="also hide the last recording and forecast when its volume is reached",
    )
    parser.add_argument(
        "--bowl",
        type=Path,
        help="file with the bowl's sizes, as for proofreader-volume; "
        "start, rising and done scans must then all be in that bowl",
    )
    _add_weight_option(parser)
    args = parser.parse_args(argv)

    try:
        bowl = None if args.bowl is None else load_bowl(args.bowl)
    except (OSError, ValueError) as e:
        print(f"{args.bowl}: {e}")
        return 1
    target = args.target / 100
    recs, marks = _load_bake(args.recordings)
    try:
        bake, ranges = _measure_bake(recs, bowl, target, args.weight)
    except ValueError as e:
        print(e)
        return 1
    if bake is None:
        print("no recording could be measured")
        return 1

    judged = []
    for name, mark in marks:
        try:
            when = bake.add_ready(mark)
            if when is None:
                print(f"{name}: skipped: not from this bake")
                continue
            bake.estimate(target, when)
        except ValueError as e:
            print(f"{name}: {e}")
            return 1
        judged.append(when)
    now = bake.volumes[-1][0]
    est = bake.estimate(target, now)
    print(f"\nrise at {now * 60:.0f} min: {_rise(est.rise)}")
    print(f"target {args.target:g}%: {_when(est.target_time_h)}")
    if ranges:
        rise, target_time = _with_hidden_air(bake, ranges, target)
        if (_rise(rise), _when(target_time)) == (_rise(est.rise), _when(est.target_time_h)):
            print("hidden air under the dough makes no difference")
        else:
            print("counting the hidden air under the dough:")
            print(f"  rise at {now * 60:.0f} min: {_rise(rise)}")
            print(f"  target {args.target:g}%: {_when(target_time)}")
            print("the rest uses only the likely volumes:")
    print(f"chance of ever reaching it: {est.target_chance:.0%}")
    for hours in judged:
        print(f"judged ready at {hours * 60:.0f} min: {_rise(bake.estimate(target, hours).rise)}")
    if args.check:
        _check(bake)
    return 0


def _measure_bake(
    recs: list[Recording], bowl: Bowl | None, target: float, weight: float | None
) -> tuple[Bake | None, list[tuple[float, float]]]:
    """Measure the recordings that can be used, and print each result.

    With a bowl, also return the least and most volume of each, as the air under it is hidden.
    Raises ValueError, naming the recording, if one has an impossible value.
    """
    bake: Bake | None = None
    ranges: list[tuple[float, float]] = []
    for rec in recs:
        name = rec.path.name
        if rec.scan_type in _NOT_THE_DOUGH:
            where = "" if bowl is None else ", so not taken to be dough in the bowl"
            print(f"{name}: skipped: type {rec.scan_type}{where}")
            continue
        if bowl is not None and rec.scan_type is None:
            print(f"{name}: skipped: it has no scan type, so it may not be in the bowl")
            continue
        note = ""
        inside = None
        try:
            dough = measure_dough(rec, bowl)
            volume = dough.volume_m3
            if bowl is not None:
                inside = bowl.dough_volume(dough)
                volume, (low, high) = inside.volume_m3, inside.range_m3
                if low <= 0:
                    print(f"{name}: skipped: nearly all of it could be hidden air")
                    continue
                ranges.append((low, high))
                note = (
                    f" ({low * 1000:.2f} to {high * 1000:.2f}), "
                    f"{inside.touching:.0%} of the edge at the wall"
                )
        except ValueError as e:
            print(f"{name}: skipped: {e}")
            continue
        bake = bake or Bake.starting_with(rec)
        try:
            hours = bake.add(rec, volume)
            bake.estimate(target, hours)  # names the recording with an impossible value
        except ValueError as e:
            msg = f"{name}: {e}"
            raise ValueError(msg) from e
        print(f"{name}: {hours * 60:4.0f} min  {volume * 1000:.2f} L{note}")
        before, weight = weight, _weight(rec, weight)  # the dough is the same in later scans
        if before is not None and weight is not None and weight != before:
            print(f"  the weight is now {weight:.0f} g, was {before:.0f} g: is it the same dough?")
        _print_weight(rec, weight, dough, inside)
    return bake, ranges


def _add_weight_option(parser: argparse.ArgumentParser) -> None:
    parser.add_argument(
        "--weight",
        type=_grams,
        help="the dough's weight in grams, for recordings that don't have it; "
        "not used for scan types empty bowl and other",
    )


def _weight(rec: Recording, otherwise: float | None) -> float | None:
    """Return the dough's weight; None if there is none, or the scan may not be of the dough."""
    if rec.scan_type in _NOT_THE_DOUGH:
        return None
    grams = rec.meta.get("dough_weight_g")
    if grams is None:
        return otherwise
    low, high = _GRAMS
    if isinstance(grams, int | float) and low <= grams <= high:
        return float(grams)
    print(
        f"  ignoring the recording's weight: dough_weight_g must be {low} to {high} grams, "
        f"got {grams!r:.20}"
    )
    return otherwise


def _print_weight(
    rec: Recording,
    grams: float | None,
    dough: DoughVolume,
    inside: BowlVolume | None,
    *,
    expected: bool = False,
) -> None:
    """Warn if the volume doesn't fit the dough's weight; if ``expected``, say what would."""
    if grams is None:
        return
    fresh = rec.scan_type == "start_of_rise"
    try:
        check = proofreader_core.check_weight(grams, dough.volume_m3, inside, fresh=fresh)
    except ValueError as e:
        print(f"  can't check the weight: {e}")
        return
    if expected:
        print(f"  by weight: {grams:.0f} g of fresh dough is about {check.fresh_m3 * 1000:.2f} L")
    wrong = "weight" if inside is None else "weight or the bowl file"
    causes = f"the counter may be at the wrong height, or the {wrong} is wrong"
    if check.too_small:
        print(
            f"  warning: too small for {grams:.0f} g of dough: the scan may have missed part of it "
            f"(scan again), {causes}"
        )
    if check.too_large:
        print(
            f"  warning: too large for {grams:.0f} g of fresh dough: it may have risen already, "
            f"{causes}"
        )


def _with_hidden_air(
    bake: Bake, ranges: list[tuple[float, float]], target: float
) -> tuple[tuple[float, float, float], tuple[float, float, float]]:
    """Return the rise now and the target's time, with likely ranges wide enough for hidden air.

    What is wrong about the hidden side of one scan is mostly wrong in all, so the ranges also
    cover the estimates from the least volume of every scan, and from the most.
    """
    hours = [h for h, _ in bake.volumes]
    likely = bake.estimate(target, hours[-1])
    ends = [
        replace(bake, volumes=list(zip(hours, volumes, strict=True))).estimate(target, hours[-1])
        for volumes in zip(*ranges, strict=True)
    ]

    def widen(what: str) -> tuple[float, float, float]:
        all_three = [getattr(e, what) for e in (likely, *ends)]
        return min(e[0] for e in all_three), all_three[0][1], max(e[2] for e in all_three)

    return widen("rise"), widen("target_time_h")


def _load_bake(folders: list[Path]) -> tuple[list[Recording], list[tuple[str, dict[str, Any]]]]:
    """Load recordings, oldest first, and ready marks with their names; report what can't be."""
    recs: list[tuple[datetime, Recording]] = []
    marks: list[tuple[str, dict[str, Any]]] = []
    for folder in {f.resolve(): f for f in folders}.values():  # each only once
        try:
            ready = load_ready(folder)
            if ready is not None:
                marks.append((folder.name, ready))
                continue
            rec = load_recording(folder)
            recs.append((started(rec), rec))
        except (OSError, ValueError) as e:
            print(f"{folder.name}: skipped: {e}")
    recs.sort(key=lambda r: r[0])
    return [rec for _, rec in recs], marks


def _grams(text: str) -> float:
    try:
        grams = float(text)
    except ValueError:
        grams = math.nan
    low, high = _GRAMS
    if not low <= grams <= high:
        msg = f"must be {low} to {high} grams, got {text}"
        raise argparse.ArgumentTypeError(msg)
    return grams


def _percent(text: str) -> float:
    try:
        percent = float(text)
    except ValueError:
        percent = math.nan
    if not (math.isfinite(percent) and percent > 0):
        msg = f"must be a number above 0, got {text}"
        raise argparse.ArgumentTypeError(msg)
    return percent


def _rise(rise: tuple[float, float, float]) -> str:
    low, middle, high = (100 * r for r in rise)
    return f"{middle:.0f}% (likely {low:.0f} to {high:.0f}%)"


def _when(hours: tuple[float, float, float]) -> str:
    """Say when a target is reached; an infinite time means it may never be."""
    low, middle, high = (h * 60 for h in hours)
    if math.isinf(low):
        return "probably never (less than a 1 in 10 chance)"
    if math.isinf(middle):
        return f"may never get there; likely not before {low:.0f} min"
    if math.isinf(high):
        return f"at {middle:.0f} min (likely not before {low:.0f} min; may never get there)"
    return f"at {middle:.0f} min (likely {low:.0f} to {high:.0f} min)"


def _check(bake: Bake) -> None:
    """Print forecasts of the last scan's volume, made with only the scans before it."""
    end, volume = bake.volumes[-1]
    print(f"\ncheck: the last scan, {volume * 1000:.2f} L, was at {end * 60:.0f} min")
    forecasts = bake.forecasts()
    if not forecasts:
        print("  no earlier scan to forecast it from")
        return
    for hours, forecast in forecasts:
        then = f"  forecast at {hours * 60:3.0f} min:"
        if forecast is None:
            print(f"{then} skipped: the dough already seemed at least this large at the start")
            continue
        off = ""
        if math.isfinite(forecast[1]):
            error = round((forecast[1] - end) * 60)
            off = (
                f", {abs(error)} min too {'late' if error > 0 else 'early'}" if error else ", right"
            )
        print(f"{then} {_when(forecast)}{off}")
    if any(forecast for _, forecast in forecasts):
        print(
            "  The likely times are for the dough's true size, but the last scan is itself a bit "
            "off.\n  So expect about 1 in 4 of them to miss it, not 1 in 5."
        )
