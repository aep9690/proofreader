"""Estimates the rise of one bake from its recordings; the model is ``rust/core/src/rise.rs``."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import TYPE_CHECKING, Any

import proofreader_core

if TYPE_CHECKING:
    from proofreader_core import RiseEstimate

    from proofreader_analysis.recording import Recording

__all__ = ["Bake", "load_ready", "started"]

LATEST_READY_H = 12
"""A ready mark this long after the last scan is taken to be from another bake."""


def load_ready(folder: Path) -> dict[str, Any] | None:
    """Load the moment the user judged the dough ready; None if ``folder`` is a recording."""
    path = folder / "ready.json"
    if not path.exists():
        return None
    ready = json.loads(path.read_text(encoding="utf-8"))
    if not (isinstance(ready, dict) and isinstance(ready.get("ready_at"), str)):
        msg = "ready.json has no time"
        raise ValueError(msg)
    if datetime.fromisoformat(ready["ready_at"]).tzinfo is None:
        msg = "the time in ready.json has no time zone"
        raise ValueError(msg)
    return ready


@dataclass
class Bake:
    """The measurements of one rise. Times are hours since the first one added."""

    start: datetime
    volumes: list[tuple[float, float]] = field(default_factory=list)
    temperatures: dict[str, list[tuple[float, float]]] = field(
        default_factory=lambda: {"ambient": [], "bowl": [], "dough": []}
    )

    def add(self, rec: Recording, volume_m3: float) -> float:
        """Add a recording's volume and temperatures; return its time in hours."""
        hours = self._add_temperatures(started(rec), rec.meta)
        self.volumes.append((hours, volume_m3))
        return hours

    def add_ready(self, ready: dict[str, Any]) -> float | None:
        """Add the temperatures taken when the dough was ready; return that time in hours.

        A mark from before the first scan or long after the last belongs to another bake: it is
        left out, and None returned.
        """
        when = datetime.fromisoformat(ready["ready_at"])
        hours = (when - self.start).total_seconds() / 3600
        if not 0 <= hours <= max(h for h, _ in self.volumes) + LATEST_READY_H:
            return None
        return self._add_temperatures(when, ready)

    def _add_temperatures(self, when: datetime, meta: dict[str, Any]) -> float:
        hours = (when - self.start).total_seconds() / 3600
        for what, readings in self.temperatures.items():
            celsius = meta.get(f"{what}_temp_c")
            if celsius is not None:
                if not isinstance(celsius, int | float):
                    msg = f"{what}_temp_c is not a number: {celsius!r}"
                    raise ValueError(msg)
                readings.append((hours, float(celsius)))
        return hours

    @classmethod
    def starting_with(cls, rec: Recording) -> Bake:
        """Return an empty bake that starts when ``rec`` was recorded."""
        return cls(started(rec))

    def until(self, hours: float) -> Bake:
        """Return only what was known at ``hours``."""
        return Bake(
            self.start,
            [v for v in self.volumes if v[0] <= hours],
            {k: [r for r in s if r[0] <= hours] for k, s in self.temperatures.items()},
        )

    def estimate(self, target: float, hours: float) -> RiseEstimate:
        """Estimate the rise at ``hours``, and when it reaches ``target`` (1 = doubled)."""
        t = self.temperatures
        return proofreader_core.estimate_rise(
            self.volumes, t["ambient"], t["bowl"], t["dough"], target, hours
        )

    def forecasts(self) -> list[tuple[float, tuple[float, float, float] | None]]:
        """Forecast when the last scan's volume is reached, from only the scans before it.

        Returns, for the time of each earlier scan, what was forecast then in hours (low, middle,
        high). None if the dough seemed to start larger than the last scan.
        """
        end, volume = self.volumes[-1]
        result: list[tuple[float, tuple[float, float, float] | None]] = []
        for hours in sorted({h for h, _ in self.volumes if h < end}):
            known = self.until(hours)
            target = volume / known.estimate(1, hours).start_volume_m3 - 1
            forecast = known.estimate(target, hours).target_time_h if target > 0 else None
            result.append((hours, forecast))
        return result


def started(rec: Recording) -> datetime:
    """Return when ``rec`` was recorded. Raises ValueError without a usable time."""
    when = datetime.fromisoformat(str(rec.meta.get("started_at")))
    if when.tzinfo is None:
        msg = "the start time in meta.json has no time zone"
        raise ValueError(msg)
    return when
