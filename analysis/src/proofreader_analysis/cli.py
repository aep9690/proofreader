"""Command-line tools.

``proofreader-ply REC_DIR OUT.ply`` merges a recording into a point cloud;
``proofreader-volume REC_DIR...`` measures the dough in one or more recordings;
``proofreader-rise REC_DIR...`` predicts when the dough of one bake is ready.
"""

from __future__ import annotations

import argparse
import math
from datetime import datetime
from pathlib import Path

import numpy as np

from proofreader_analysis.bowl import load_bowl
from proofreader_analysis.dough import measure_dough
from proofreader_analysis.ply import write_ply
from proofreader_analysis.recording import load_recording, recording_points
from proofreader_analysis.rise import Bake, load_ready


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

    rec = load_recording(args.recording)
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
    args = parser.parse_args(argv)

    try:
        bowl = None if args.bowl is None else load_bowl(args.bowl)
    except (OSError, ValueError) as e:
        print(f"{args.bowl}: {e}")
        return 1
    failed = False
    for folder in args.recordings:
        try:
            dough = measure_dough(load_recording(folder), bowl)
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
                        "volume by 10 to 35%"
                    )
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
    parser.add_argument("--target", type=float, default=100, help="target rise, %% (default 100)")
    parser.add_argument(
        "--check",
        action="store_true",
        help="also hide the last recording and forecast when its volume is reached",
    )
    args = parser.parse_args(argv)

    recs, marks = [], []
    for folder in args.recordings:
        try:
            ready = load_ready(folder)
            if ready is not None:
                marks.append((folder.name, ready))
                continue
            rec = load_recording(folder)
            recs.append((datetime.fromisoformat(str(rec.meta["started_at"])), rec))
        except (OSError, ValueError, KeyError) as e:
            print(f"{folder.name}: skipped: {e}")
    recs.sort(key=lambda r: r[0])
    bake: Bake | None = None
    for _, rec in recs:
        if rec.scan_type in {"empty_bowl", "other"}:
            print(f"{rec.path.name}: skipped: type {rec.scan_type}")
            continue
        try:
            volume = measure_dough(rec).volume_m3
        except ValueError as e:
            print(f"{rec.path.name}: skipped: {e}")
            continue
        bake = bake or Bake.starting_with(rec)
        hours = bake.add(rec, volume)
        print(f"{rec.path.name}: {hours * 60:4.0f} min  {volume * 1000:.2f} L")
    if bake is None:
        print("no recording could be measured")
        return 1

    ready_at = []
    for name, mark in marks:
        when = bake.add_ready(mark)
        if when is None:
            print(f"{name}: skipped: not from this bake")
        else:
            ready_at.append(when)
    now = bake.volumes[-1][0]
    est = bake.estimate(args.target / 100, now)
    low, middle, high = (100 * r for r in est.rise)
    print(f"\nrise at {now * 60:.0f} min: {middle:.0f}% (likely {low:.0f} to {high:.0f}%)")
    print(f"target {args.target:.0f}%: {_when(est.target_time_h)}")
    print(f"chance of ever reaching it: {est.target_chance:.0%}")
    for hours in ready_at:
        rise = bake.estimate(args.target / 100, hours).rise
        low, middle, high = (100 * r for r in rise)
        print(
            f"judged ready at {hours * 60:.0f} min: {middle:.0f}% (likely {low:.0f} to {high:.0f}%)"
        )
    if args.check:
        _check(bake)
    return 0


def _when(hours: tuple[float, float, float]) -> str:
    low, middle, high = (f"{h * 60:.0f}" if math.isfinite(h) else "never" for h in hours)
    return f"at {middle} min (likely {low} to {high})"


def _check(bake: Bake) -> None:
    """Print forecasts of the last scan's volume, made with only the scans before it."""
    end, volume = bake.volumes[-1]
    print(f"\ncheck: the last scan, {volume * 1000:.2f} L, was at {end * 60:.0f} min")
    for hours, _ in bake.volumes[:-1]:
        known = bake.until(hours)
        target = volume / known.estimate(1, hours).start_volume_m3 - 1
        if target <= 0:
            print("  the last scan is no larger than the first, so there is nothing to forecast")
            return
        forecast = known.estimate(target, hours).target_time_h
        error = (forecast[1] - end) * 60
        off = f", off by {error:+.0f}" if math.isfinite(error) else ""
        print(f"  forecast at {hours * 60:3.0f} min: {_when(forecast)}{off}")
