"""Offline analysis of Proofreader scans.

Algorithms live in Rust (``rust/core``) and are called through the
``proofreader_core`` extension module, so results here match the phone exactly.
This package adds numpy conveniences, plotting and experiment scripts.
"""

from proofreader_analysis.volume import VolumeEstimate, core_version, percent_rise, volume_between

__all__ = ["VolumeEstimate", "core_version", "percent_rise", "volume_between"]
