"""Reads a bowl's measurements from a TOML file; ``docs/SPIKE.md`` describes the format."""

from __future__ import annotations

import tomllib
from typing import TYPE_CHECKING

from proofreader_core import Bowl

if TYPE_CHECKING:
    from pathlib import Path

__all__ = ["load_bowl"]

_SIZES = {"rim_width_mm", "base_height_mm", "depth_mm", "base_width_mm"}


def _number(value: object, name: str) -> float:
    if isinstance(value, bool) or not isinstance(value, int | float):
        msg = f"{name} must be a number, got {value!r}"
        raise ValueError(msg)
    return float(value)


def load_bowl(path: Path) -> Bowl:
    """Load a bowl: from its water steps if it has any, otherwise from its ruler sizes.

    Raises ``ValueError`` if something is missing, misspelled or impossible.
    """
    with path.open("rb") as f:
        data = tomllib.load(f)
    water = data.pop("water_g_mm", None)
    unknown = data.keys() - _SIZES
    if unknown:
        msg = f"unknown: {', '.join(sorted(unknown))}"
        raise ValueError(msg)
    metres = {name: _number(value, name) / 1000 for name, value in data.items()}
    needed = {"rim_width_mm", "base_height_mm"}
    if water is None:
        needed |= {"depth_mm", "base_width_mm"}
    missing = needed - metres.keys()
    if missing:
        msg = f"missing: {', '.join(sorted(missing))}"
        raise ValueError(msg)
    rim, base_height = metres["rim_width_mm"], metres["base_height_mm"]
    if water is None:
        return Bowl.from_ruler(rim, metres["base_width_mm"], metres["depth_mm"], base_height)
    if not isinstance(water, list) or not all(isinstance(s, list) and len(s) == 2 for s in water):
        msg = "water_g_mm must be a list of [grams, millimetres]"
        raise ValueError(msg)
    steps = [
        (_number(g, "a weight in water_g_mm"), _number(mm, "a depth in water_g_mm") / 1000)
        for g, mm in water
    ]
    return Bowl.from_water(steps, rim, base_height, metres.get("depth_mm"))
