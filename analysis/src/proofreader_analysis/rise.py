"""Estimates the rise of one bake from its recordings; the model is ``rust/core/src/rise.rs``."""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
from typing import TYPE_CHECKING

import proofreader_core

if TYPE_CHECKING:
    from proofreader_core import RiseEstimate

    from proofreader_analysis.recording import Recording

__all__ = ["Bake"]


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
        hours = (_started(rec) - self.start).total_seconds() / 3600
        self.volumes.append((hours, volume_m3))
        for what, readings in self.temperatures.items():
            celsius = rec.meta.get(f"{what}_temp_c")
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
