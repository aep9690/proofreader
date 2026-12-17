"""Command-line tools. ``proofreader-ply REC_DIR OUT.ply`` merges a recording into a point cloud."""

from __future__ import annotations

import argparse
from pathlib import Path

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
