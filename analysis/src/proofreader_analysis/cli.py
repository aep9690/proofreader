"""Command-line tools.

``proofreader-ply REC_DIR OUT.ply`` merges a recording into a point cloud;
``proofreader-volume REC_DIR...`` measures the dough in one or more recordings.
"""

from __future__ import annotations

import argparse
from pathlib import Path

import numpy as np

from proofreader_analysis.dough import measure_dough
from proofreader_analysis.ply import write_ply
from proofreader_analysis.recording import load_recording, recording_points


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
    args = parser.parse_args(argv)

    failed = False
    for folder in args.recordings:
        try:
            dough = measure_dough(load_recording(folder))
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
        if args.ply is not None:
            args.ply.mkdir(parents=True, exist_ok=True)
            x, height, z = np.frombuffer(dough.points, dtype="<f4").reshape(-1, 3).T
            write_ply(args.ply / f"{folder.name}.ply", np.column_stack([x, -z, height]) * 1000)
    return int(failed)
