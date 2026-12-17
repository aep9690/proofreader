//! Volume between two height fields, and percent rise.
//!
//! A height field is a regular grid of surface heights (metres) seen from
//! above. The dough's volume is the space between the dough surface and a
//! reference surface: the empty-container scan, or the counter plane for
//! free-form dough.

use crate::CoreError;

/// Result of [`volume_between`].
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct VolumeEstimate {
    /// Volume between the surfaces, in cubic metres.
    pub volume_m3: f64,
    /// Cells where both grids had valid (finite) heights.
    pub valid_cells: u64,
    /// All cells in the grid.
    pub total_cells: u64,
}

impl VolumeEstimate {
    /// Fraction of the grid that contributed to the estimate, from 0 to 1.
    /// A low coverage means the scan missed much of the dough.
    #[must_use]
    #[allow(clippy::cast_precision_loss)] // cell counts are far below 2^52
    pub fn coverage(&self) -> f64 {
        if self.total_cells == 0 {
            0.0
        } else {
            self.valid_cells as f64 / self.total_cells as f64
        }
    }
}

/// Volume between a `surface` height field and a `reference` height field.
///
/// Both grids are row-major with the same shape; each cell covers
/// `cell_area_m2` square metres. Cells where either height is not finite (NaN
/// marks missing depth) are skipped and counted out of `valid_cells`. Where the
/// surface is below the reference the cell contributes zero, since dough cannot
/// have negative thickness.
///
/// # Errors
///
/// - [`CoreError::LengthMismatch`] if the grids differ in size.
/// - [`CoreError::InvalidCellArea`] if `cell_area_m2` is not finite and positive.
/// - [`CoreError::NoValidCells`] if no cell is valid in both grids.
pub fn volume_between(
    surface: &[f32],
    reference: &[f32],
    cell_area_m2: f64,
) -> Result<VolumeEstimate, CoreError> {
    if surface.len() != reference.len() {
        return Err(CoreError::LengthMismatch {
            surface: surface.len(),
            reference: reference.len(),
        });
    }
    if !(cell_area_m2.is_finite() && cell_area_m2 > 0.0) {
        return Err(CoreError::InvalidCellArea(cell_area_m2));
    }

    let mut thickness_sum = 0.0_f64;
    let mut valid_cells = 0_u64;
    for (&s, &r) in surface.iter().zip(reference) {
        if s.is_finite() && r.is_finite() {
            // Subtract in f64: in f32, two large finite heights can overflow to infinity.
            thickness_sum += (f64::from(s) - f64::from(r)).max(0.0);
            valid_cells += 1;
        }
    }
    if valid_cells == 0 {
        return Err(CoreError::NoValidCells);
    }

    Ok(VolumeEstimate {
        volume_m3: thickness_sum * cell_area_m2,
        valid_cells,
        total_cells: surface.len() as u64,
    })
}

/// Percent rise of `volume` over the starting volume `initial`: ΔV / V₀ × 100.
///
/// # Errors
///
/// [`CoreError::InvalidVolume`] if either volume is not finite and positive.
pub fn percent_rise(initial: f64, volume: f64) -> Result<f64, CoreError> {
    for v in [initial, volume] {
        if !(v.is_finite() && v > 0.0) {
            return Err(CoreError::InvalidVolume(v));
        }
    }
    Ok((volume - initial) / initial * 100.0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use approx::assert_relative_eq;

    #[test]
    fn flat_slab_volume() {
        // 10 × 10 grid of 1 cm² cells, dough 2 cm thick everywhere: 100 cm² × 2 cm = 200 cm³.
        let reference = vec![0.0_f32; 100];
        let surface = vec![0.02_f32; 100];
        let est = volume_between(&surface, &reference, 1e-4).unwrap();
        assert_relative_eq!(est.volume_m3, 200e-6, max_relative = 1e-6);
        assert_eq!(est.valid_cells, 100);
        assert_relative_eq!(est.coverage(), 1.0);
    }

    #[test]
    fn missing_depth_is_skipped_not_guessed() {
        let reference = [0.0, 0.0, f32::NAN, 0.0];
        let surface = [0.01, f32::NAN, 0.01, 0.01];
        let est = volume_between(&surface, &reference, 1.0).unwrap();
        assert_eq!(est.valid_cells, 2);
        assert_relative_eq!(est.coverage(), 0.5);
        assert_relative_eq!(est.volume_m3, 0.02, max_relative = 1e-6);
    }

    #[test]
    fn surface_below_reference_counts_as_zero() {
        let est = volume_between(&[-1.0], &[0.0], 1.0).unwrap();
        assert_relative_eq!(est.volume_m3, 0.0);
    }

    #[test]
    fn rejects_bad_input() {
        assert_eq!(
            volume_between(&[0.0], &[0.0, 0.0], 1.0),
            Err(CoreError::LengthMismatch {
                surface: 1,
                reference: 2
            })
        );
        assert!(matches!(
            volume_between(&[0.0], &[0.0], 0.0),
            Err(CoreError::InvalidCellArea(_))
        ));
        assert!(matches!(
            volume_between(&[0.0], &[0.0], f64::NAN),
            Err(CoreError::InvalidCellArea(_))
        ));
        assert_eq!(
            volume_between(&[f32::NAN], &[0.0], 1.0),
            Err(CoreError::NoValidCells)
        );
        assert_eq!(volume_between(&[], &[], 1.0), Err(CoreError::NoValidCells));
    }

    #[test]
    fn percent_rise_doubling_is_100() {
        assert_relative_eq!(percent_rise(1.5e-3, 3.0e-3).unwrap(), 100.0);
        assert!(percent_rise(0.0, 1.0).is_err());
        assert!(percent_rise(1.0, f64::INFINITY).is_err());
    }
}
