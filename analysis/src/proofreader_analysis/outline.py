"""Finds the dough in a photo; the algorithm is ``rust/core/src/outline.rs``."""

import numpy as np
import numpy.typing as npt
import proofreader_core


def dough_mask(
    rgb: npt.NDArray[np.uint8], seed: tuple[float, float]
) -> npt.NDArray[np.bool_] | None:
    """Mark the dough in an H x W x 3 photo, given a point on it.

    ``seed`` is (across, down) as fractions of the photo's size. The mask is at most
    160 pixels on its longer side. Returns None if the seed is outside the photo or the dough
    can't be told from its background.
    """
    if rgb.ndim != 3 or rgb.shape[2] != 3:
        raise ValueError(f"expected an H x W x 3 image, got shape {rgb.shape}")
    found = proofreader_core.dough_mask(np.ascontiguousarray(rgb).reshape(-1), rgb.shape[1], seed)
    if found is None:
        return None
    width, height, mask = found
    return np.frombuffer(mask, dtype=np.uint8).reshape(height, width).astype(np.bool_)
