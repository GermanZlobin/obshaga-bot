"""Predict a horizontal crossing from timestamped observations."""

from collections import deque
from dataclasses import dataclass

import numpy as np


@dataclass(frozen=True)
class Crossing:
    seconds: float
    speed: float


class Motion:
    def __init__(self):
        self.points = deque()

    def reset(self):
        self.points.clear()

    def update(self, time, offset, width):
        """offset is the signed centre difference, width is one room in pixels."""
        p = self.points
        if p and (not 0 < time - p[-1][0] < 0.09 or abs(offset - p[-1][1]) > 0.45 * width):
            p.clear()
        p.append((time, offset))
        while p[0][0] < time - 0.125:
            p.popleft()
        if len(p) < 4 or time - p[0][0] < 0.055:
            return None

        # Fit relative motion, so sideways sway of the stack cancels out.
        t, x = np.asarray(p).T
        t = t - time
        dt = t - t.mean()
        speed = float(dt @ x / (dt @ dt))
        now = float(x.mean() - speed * t.mean())
        if abs(speed) < 0.22 * width or abs(speed) > 8 * width:
            return None
        if np.max(np.abs(x - (now + speed * t))) > max(2.5, width * 0.021):
            return None
        return Crossing(-now / speed, speed)
