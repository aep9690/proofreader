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

__all__ = ["Bake", "load_ready"]


def load_ready(folder: Path) -> dict[str, Any] | None:
    """Load the moment the user judged the dough ready; None if ``folder`` is a recording."""
    path = folder / "ready.json"
    if not path.exists():
        return None
    ready: dict[str, Any] = json.loads(path.read_text(encoding="utf-8"))
    datetime.fromisoformat(ready["ready_at"])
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
        hours = self._add_temperatures(_started(rec), rec.meta)
        self.volumes.append((hours, volume_m3))
        return hours

    def add_ready(self, ready: dict[str, Any]) -> float:
        """Add the temperatures taken when the dough was ready; return that time in hours."""
        return self._add_temperatures(datetime.fromisoformat(ready["ready_at"]), ready)

    def _add_temperatures(self, when: datetime, meta: dict[str, Any]) -> float:
        hours = (when - self.start).total_seconds() / 3600
        for what, readings in self.temperatures.items():
            celsius = meta.get(f"{what}_temp_c")
            if celsius is not None:
                readings.append((hours, float(celsius)))
        return hours

    @classmethod
    def starting_with(cls, rec: Recording) -> Bake:
        """Return an empty bake that starts when ``rec`` was recorded."""
        return cls(_started(rec))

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


def _started(rec: Recording) -> datetime:
    return datetime.fromisoformat(str(rec.meta["started_at"]))
