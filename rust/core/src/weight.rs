//! Checks a scanned volume against the dough's weight.

use crate::CoreError;
use crate::bowl::BowlVolume;

/// Density of dough that has just been mixed, before its first rise, kg/m³, and its spread as a
/// factor: 8 in 10 doughs from 960 to 1170, mostly because of the gas already in it. Before a second
/// rise it is less, about 860 (`docs/RISE_RESEARCH.md`).
const DENSITY: f64 = 1060.0;
const DENSITY_SPREAD: f64 = 0.08;
/// Error of one scan, and of the volume taken off for the bowl and the air under the dough.
const SCAN_ERROR: f64 = 0.08;
const BOWL_ERROR: f64 = 0.04;
/// A volume this many spreads off is reported.
const LIMIT: f64 = 2.0;

/// Whether a volume is possible for the weight.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WeightFit {
    /// Nothing wrong found. That doesn't prove the volume right.
    Fits,
    /// Smaller than even fresh dough of this weight.
    TooSmall,
    /// Larger than fresh dough of this weight.
    TooLarge,
}

/// What a dough's weight says about a scan, from [`check_weight`].
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WeightCheck {
    /// Volume of this much dough when fresh, m³.
    pub fresh_m3: f64,
    /// Whether the scan fits it.
    pub fit: WeightFit,
}

/// Compares a scan of `grams` of dough with the volume that much fresh dough has. `volume_m3` is
/// down to the counter, and `in_bowl` is what is left of it in a bowl of known shape.
///
/// Any scan can be too small, since dough only grows. Too large is only possible for dough that is
/// `fresh`, and only told with `in_bowl`: without it the space under the dough is in the volume.
///
/// # Errors
/// [`CoreError::InvalidWeight`] or [`CoreError::InvalidVolume`] unless finite and positive.
pub fn check_weight(
    grams: f64,
    volume_m3: f64,
    in_bowl: Option<&BowlVolume>,
    fresh: bool,
) -> Result<WeightCheck, CoreError> {
    let positive = |x: f64| x.is_finite() && x > 0.0;
    if !positive(grams) {
        return Err(CoreError::InvalidWeight(grams));
    }
    let likely = in_bowl.map_or(volume_m3, |b| b.volume_m3);
    // Part of what is taken for hidden air may be dough: a tight ball often reads too small.
    let most = in_bowl.map_or(volume_m3, |b| b.range_m3[1]);
    if let Some(bad) = [volume_m3, likely, most]
        .into_iter()
        .find(|v| !positive(*v))
    {
        return Err(CoreError::InvalidVolume(bad));
    }
    let fresh_m3 = grams / 1000.0 / DENSITY;
    let limit = (LIMIT * DENSITY_SPREAD.hypot(SCAN_ERROR).hypot(BOWL_ERROR)).exp();
    let fit = if most < fresh_m3 / limit {
        WeightFit::TooSmall
    } else if fresh && in_bowl.is_some() && likely > fresh_m3 * limit {
        WeightFit::TooLarge
    } else {
        WeightFit::Fits
    };
    Ok(WeightCheck { fresh_m3, fit })
}

#[cfg(test)]
mod tests {
    use super::*;
    use approx::assert_relative_eq;

    fn in_bowl(volume_m3: f64, most: f64) -> BowlVolume {
        BowlVolume {
            volume_m3,
            range_m3: [0.9 * volume_m3, most],
            centre: [0.0; 2],
            touching: 0.0,
        }
    }

    fn fit(volume: f64, bowl: Option<BowlVolume>, fresh: bool) -> WeightFit {
        let check = check_weight(1060.0, volume, bowl.as_ref(), fresh).unwrap();
        assert_relative_eq!(check.fresh_m3, 1e-3, max_relative = 1e-12);
        check.fit
    }

    #[test]
    fn only_impossible_volumes_are_reported() {
        use WeightFit::{Fits, TooLarge, TooSmall};
        for fresh in [true, false] {
            assert_eq!(fit(0.7e-3, None, fresh), TooSmall);
            assert_eq!(fit(1e-3, None, fresh), Fits);
            // The space under it may be in there.
            assert_eq!(fit(1.6e-3, None, fresh), Fits);
            assert_eq!(fit(1.2e-3, Some(in_bowl(0.7e-3, 0.75e-3)), fresh), TooSmall);
            // It may be hidden air that is really dough.
            assert_eq!(fit(1.2e-3, Some(in_bowl(0.7e-3, 0.9e-3)), fresh), Fits);
        }
        let large = Some(in_bowl(1.4e-3, 1.4e-3));
        assert_eq!(fit(1.6e-3, large, true), TooLarge);
        assert_eq!(fit(1.6e-3, large, false), Fits);
    }

    #[test]
    fn rejects_impossible_numbers() {
        for bad in [0.0, -1.0, f64::NAN, f64::INFINITY] {
            assert!(matches!(
                check_weight(bad, 1e-3, None, true),
                Err(CoreError::InvalidWeight(_))
            ));
            for (volume, bowl) in [(bad, None), (1e-3, Some(in_bowl(bad, 1e-3)))] {
                assert!(matches!(
                    check_weight(1000.0, volume, bowl.as_ref(), true),
                    Err(CoreError::InvalidVolume(_))
                ));
            }
        }
    }
}
