import numpy as np
import pytest

from proofreader_analysis.outline import dough_mask


def photo() -> tuple[np.ndarray, np.ndarray]:
    """Return a tan ellipse on grey speckle, and which pixels it covers."""
    y, x = np.mgrid[:360, :640]
    dough = ((x - 400) / 120) ** 2 + ((y - 150) / 80) ** 2 < 1
    speckle = np.random.default_rng(1).integers(70, 180, (360, 640, 1))
    rgb = np.where(dough[..., None], np.array([220, 185, 135]), speckle)
    return rgb.astype(np.uint8), dough


def test_finds_the_dough() -> None:
    rgb, dough = photo()
    mask = dough_mask(rgb, (400 / 640, 150 / 360))
    assert mask is not None
    assert mask.shape == (90, 160)
    truth = dough[2::4, 2::4]
    assert (mask & truth).sum() / (mask | truth).sum() > 0.93


def test_bad_input() -> None:
    rgb, _ = photo()
    assert dough_mask(rgb, (1.5, 0.5)) is None
    with pytest.raises(ValueError, match="H x W x 3"):
        dough_mask(rgb[..., 0], (0.5, 0.5))
