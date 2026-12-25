//! Camera geometry: turning a depth image into 3D points in ARCore's world frame.
//!
//! Conventions (ARCore): the camera pose maps camera coordinates to world
//! coordinates. Camera axes follow OpenGL: +x right, +y up, -z forward (into the
//! scene). Depth images are in the sensor's native orientation and have the
//! field of view of the GPU camera texture, so scale the texture's intrinsics to them (see
//! [`Intrinsics::scaled`]). Pixel `(u, v)` has `v` pointing down and its centre at whole numbers.

use crate::CoreError;

/// Pinhole camera intrinsics in pixels.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Intrinsics {
    /// Focal length along x, pixels.
    pub fx: f32,
    /// Focal length along y, pixels.
    pub fy: f32,
    /// Principal point x, pixels.
    pub cx: f32,
    /// Principal point y, pixels.
    pub cy: f32,
}

impl Intrinsics {
    /// The same camera seen at another resolution. For ARCore depth images, start from
    /// the GPU **texture** intrinsics: depth has the texture's field of view. The CPU
    /// image may be cropped differently (a 1280×720 image with a 640×480 texture and
    /// 160×120 depth), and a crop can't be undone from its intrinsics.
    ///
    /// Pixels stay square: the image is scaled uniformly until it covers `to`, and the
    /// excess is cropped equally from both sides (a centre crop). With equal aspect
    /// ratios this is plain scaling. Pixel centres are at whole numbers, so the image's edge is
    /// at -0.5; ARCore's own values at different image sizes follow this. Checked against
    /// recordings in which the table plane comes out thinnest under this model (see docs/SPIKE.md).
    ///
    /// # Errors
    /// [`CoreError::InvalidIntrinsics`] if either size has a zero dimension.
    #[allow(clippy::cast_precision_loss)] // image sizes are far below 2^24
    pub fn scaled(&self, from: (u32, u32), to: (u32, u32)) -> Result<Self, CoreError> {
        if from.0 == 0 || from.1 == 0 || to.0 == 0 || to.1 == 0 {
            return Err(CoreError::InvalidIntrinsics);
        }
        let (fw, fh) = (from.0 as f32, from.1 as f32);
        let (tw, th) = (to.0 as f32, to.1 as f32);
        let s = (tw / fw).max(th / fh);
        let crop_x = (fw * s - tw) / 2.0;
        let crop_y = (fh * s - th) / 2.0;
        Ok(Self {
            fx: self.fx * s,
            fy: self.fy * s,
            cx: (self.cx + 0.5) * s - 0.5 - crop_x,
            cy: (self.cy + 0.5) * s - 0.5 - crop_y,
        })
    }

    fn is_valid(&self) -> bool {
        [self.fx, self.fy, self.cx, self.cy]
            .iter()
            .all(|v| v.is_finite())
            && self.fx > 0.0
            && self.fy > 0.0
    }
}

/// Rigid transform from camera to world: rotate by a unit quaternion, then translate.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Pose {
    /// Translation in metres.
    pub translation: [f32; 3],
    /// Rotation quaternion `[x, y, z, w]` (ARCore order). Normalised on use.
    pub rotation: [f32; 4],
}

impl Pose {
    /// Applies the pose to a camera-frame point.
    ///
    /// # Errors
    /// [`CoreError::InvalidPose`] if the quaternion is zero or not finite.
    pub fn transform(&self, p: [f32; 3]) -> Result<[f32; 3], CoreError> {
        Ok(self.normalized()?.apply(p))
    }

    fn normalized(&self) -> Result<UnitPose, CoreError> {
        let [x, y, z, w] = self.rotation;
        let n = (x * x + y * y + z * z + w * w).sqrt();
        let rotation_ok = n.is_finite() && n > 1e-6;
        let translation_ok = self.translation.iter().all(|t| t.is_finite());
        if !(rotation_ok && translation_ok) {
            return Err(CoreError::InvalidPose);
        }
        Ok(UnitPose {
            q: [x / n, y / n, z / n, w / n],
            t: self.translation,
        })
    }
}

struct UnitPose {
    q: [f32; 4],
    t: [f32; 3],
}

impl UnitPose {
    /// World to camera: the inverse of [`Self::apply`].
    fn apply_inverse(&self, p: [f32; 3]) -> [f32; 3] {
        let [x, y, z, w] = self.q;
        let back = Self {
            q: [-x, -y, -z, w],
            t: [0.0; 3],
        };
        back.apply([p[0] - self.t[0], p[1] - self.t[1], p[2] - self.t[2]])
    }

    /// v' = v + 2w(u×v) + 2u×(u×v), with u = (x, y, z): rotation by a unit quaternion.
    fn apply(&self, v: [f32; 3]) -> [f32; 3] {
        let [x, y, z, w] = self.q;
        let u = [x, y, z];
        let uv = cross(u, v);
        let uuv = cross(u, uv);
        [
            v[0] + 2.0 * (w * uv[0] + uuv[0]) + self.t[0],
            v[1] + 2.0 * (w * uv[1] + uuv[1]) + self.t[1],
            v[2] + 2.0 * (w * uv[2] + uuv[2]) + self.t[2],
        ]
    }
}

fn cross(a: [f32; 3], b: [f32; 3]) -> [f32; 3] {
    [
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    ]
}

/// Back-projects a depth image into world-frame points.
///
/// `depth_mm` and `confidence` are row-major images `width` pixels wide. Pixels
/// with zero depth (no measurement), confidence below `min_confidence`, or depth
/// beyond `max_depth_m` are skipped.
///
/// # Errors
/// - [`CoreError::InvalidImageShape`] if the buffers differ in length or are not
///   a whole number of `width`-pixel rows.
/// - [`CoreError::InvalidIntrinsics`], [`CoreError::InvalidPose`] for bad camera data.
#[allow(clippy::cast_precision_loss)] // pixel indices and millimetres fit in f32 exactly
pub fn depth_to_world_points(
    depth_mm: &[u16],
    confidence: &[u8],
    width: usize,
    intrinsics: &Intrinsics,
    pose: &Pose,
    min_confidence: u8,
    max_depth_m: f32,
) -> Result<Vec<[f32; 3]>, CoreError> {
    if width == 0 || !depth_mm.len().is_multiple_of(width) || confidence.len() != depth_mm.len() {
        return Err(CoreError::InvalidImageShape {
            len: depth_mm.len(),
            width,
        });
    }
    if !intrinsics.is_valid() {
        return Err(CoreError::InvalidIntrinsics);
    }
    let pose = pose.normalized()?;
    let Intrinsics { fx, fy, cx, cy } = *intrinsics;

    let mut points = Vec::new();
    let rows = depth_mm
        .chunks_exact(width)
        .zip(confidence.chunks_exact(width));
    for (v, (depth_row, conf_row)) in rows.enumerate() {
        for (u, (&d, &c)) in depth_row.iter().zip(conf_row).enumerate() {
            if d == 0 || c < min_confidence {
                continue;
            }
            let z = f32::from(d) / 1000.0;
            if z > max_depth_m {
                continue;
            }
            // Pixel ray scaled to depth z, then flipped into OpenGL camera axes.
            let x = (u as f32 - cx) * z / fx;
            let y = -(v as f32 - cy) * z / fy;
            points.push(pose.apply([x, y, -z]));
        }
    }
    Ok(points)
}

/// Median depth of the middle third of a depth image (both ways), in millimetres: how far
/// away the thing the camera points at is. `None` if no pixel there has a measurement.
///
/// # Errors
/// [`CoreError::InvalidImageShape`] if the buffer is not a whole number of `width`-pixel rows.
pub fn center_distance_mm(depth_mm: &[u16], width: usize) -> Result<Option<u16>, CoreError> {
    if width == 0 || !depth_mm.len().is_multiple_of(width) {
        return Err(CoreError::InvalidImageShape {
            len: depth_mm.len(),
            width,
        });
    }
    let height = depth_mm.len() / width;
    // Rounded outwards, so even a tiny image has a centre.
    let (top, bottom) = (height / 3, height - height / 3);
    let (left, right) = (width / 3, width - width / 3);
    let mut centre: Vec<u16> = depth_mm
        .chunks_exact(width)
        .take(bottom)
        .skip(top)
        .flat_map(|row| row.iter().take(right).skip(left))
        .copied()
        .filter(|&d| d > 0)
        .collect();
    if centre.is_empty() {
        return Ok(None);
    }
    let middle = centre.len() / 2;
    Ok(Some(*centre.select_nth_unstable(middle).1))
}

/// One view: a camera image's intrinsics and size, and the frame's pose. For depth images use
/// the GPU texture's, which share their field of view (the CPU image's may not); for a photo use
/// the photo's own.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Camera {
    /// Intrinsics, at `size`.
    pub intrinsics: Intrinsics,
    /// Image width and height, pixels.
    pub size: (u32, u32),
    /// Camera-to-world pose.
    pub pose: Pose,
}

impl Camera {
    /// Prepares to project world points into this view.
    pub(crate) fn projector(&self) -> Result<Projector, CoreError> {
        if !self.intrinsics.is_valid() || self.size.0 == 0 || self.size.1 == 0 {
            return Err(CoreError::InvalidIntrinsics);
        }
        Ok(Projector {
            camera: *self,
            pose: self.pose.normalized()?,
        })
    }
}

/// Projects world points into a photo.
pub(crate) struct Projector {
    camera: Camera,
    pose: UnitPose,
}

impl Projector {
    /// Where `p` appears, as fractions of the image's width and height, or `None` if it is
    /// behind the camera or outside the image.
    #[allow(clippy::cast_precision_loss)] // image sizes are far below 2^24
    pub(crate) fn project(&self, p: [f32; 3]) -> Option<(f32, f32)> {
        let [x, y, z] = self.pose.apply_inverse(p);
        let depth = -z;
        if depth < 0.02 {
            return None;
        }
        let k = &self.camera.intrinsics;
        let u = (k.fx * x / depth + k.cx + 0.5) / self.camera.size.0 as f32;
        let v = (-k.fy * y / depth + k.cy + 0.5) / self.camera.size.1 as f32;
        ((0.0..1.0).contains(&u) && (0.0..1.0).contains(&v)).then_some((u, v))
    }
}

/// The point the camera kept pointing at: the one closest to the optical axes of all `poses`.
/// It stands in for a tap on the dough when there is none.
///
/// # Errors
/// [`CoreError::InvalidPose`] for a bad pose, or if the axes are all parallel (or there are
/// fewer than two), so no single point is closest.
pub fn look_at_point(poses: &[Pose]) -> Result<[f32; 3], CoreError> {
    let mut m = [[0.0_f64; 3]; 3];
    let mut b = [0.0_f64; 3];
    let mut ahead = [0.0_f64; 3];
    for pose in poses {
        let unit = pose.normalized()?;
        let origin = unit.t.map(f64::from);
        let turn = UnitPose {
            q: unit.q,
            t: [0.0; 3],
        };
        let d = turn.apply([0.0, 0.0, -1.0]).map(f64::from);
        for (sum, di) in ahead.iter_mut().zip(d) {
            *sum += di;
        }
        // Sum of (I - d dᵀ), which measures the distance to each axis.
        for (i, ((row, bi), di)) in m.iter_mut().zip(&mut b).zip(d).enumerate() {
            for (j, ((cell, dj), oj)) in row.iter_mut().zip(d).zip(origin).enumerate() {
                let a = f64::from(u8::from(i == j)) - di * dj;
                *cell += a;
                *bi += a * oj;
            }
        }
    }
    #[allow(clippy::cast_precision_loss)] // a few thousand poses
    let agreement = ahead.iter().map(|a| a * a).sum::<f64>().sqrt() / poses.len() as f64;
    // 1 if all axes are parallel. Below this limit they differ by about a degree.
    if agreement.is_nan() || agreement > 0.9998 {
        return Err(CoreError::InvalidPose);
    }
    #[allow(clippy::cast_possible_truncation)] // metres; f32 is plenty
    solve3(m, b)
        .map(|p| p.map(|v| v as f32))
        .ok_or(CoreError::InvalidPose)
}

/// Solves a symmetric positive 3 x 3 system by Cramer's rule; `None` if it is close to singular.
pub(crate) fn solve3([a, b, c]: [[f64; 3]; 3], r: [f64; 3]) -> Option<[f64; 3]> {
    let cross = |a: [f64; 3], b: [f64; 3]| {
        [
            a[1] * b[2] - a[2] * b[1],
            a[2] * b[0] - a[0] * b[2],
            a[0] * b[1] - a[1] * b[0],
        ]
    };
    let dot = |a: [f64; 3], b: [f64; 3]| a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    // The matrix is symmetric, so its rows are also its columns.
    let det = dot(a, cross(b, c));
    // At most 1 for a positive matrix; tiny if the columns are nearly dependent.
    let ratio = det / (a[0] * b[1] * c[2]);
    (ratio.is_finite() && ratio > 1e-6).then(|| {
        [
            dot(r, cross(b, c)) / det,
            dot(a, cross(r, c)) / det,
            dot(a, cross(b, r)) / det,
        ]
    })
}

/// Half-width of the window [`pixel_to_world`] takes its depth from, in depth pixels.
const TAP_WINDOW: usize = 3;

/// The world point seen at `(u, v)`, given as fractions (0 to 1) of the image's width and
/// height. Its depth is the median of the valid pixels in a small window, so one bad pixel
/// doesn't matter. `None` if the point is outside the image or has no depth around it.
///
/// # Errors
/// [`CoreError::InvalidImageShape`], [`CoreError::InvalidIntrinsics`] or
/// [`CoreError::InvalidPose`] for bad input.
#[allow(
    clippy::cast_precision_loss,
    clippy::cast_possible_truncation,
    clippy::cast_sign_loss
)] // image sizes are far below 2^24, and u, v are checked to be in 0..1
pub fn pixel_to_world(
    depth_mm: &[u16],
    width: usize,
    (u, v): (f32, f32),
    camera: &Camera,
) -> Result<Option<[f32; 3]>, CoreError> {
    let bad_shape = CoreError::InvalidImageShape {
        len: depth_mm.len(),
        width,
    };
    if width == 0 || depth_mm.is_empty() || !depth_mm.len().is_multiple_of(width) {
        return Err(bad_shape);
    }
    let height = depth_mm.len() / width;
    let (Ok(w32), Ok(h32)) = (u32::try_from(width), u32::try_from(height)) else {
        return Err(bad_shape);
    };
    if !((0.0..1.0).contains(&u) && (0.0..1.0).contains(&v)) {
        return Ok(None);
    }
    let k = camera.intrinsics.scaled(camera.size, (w32, h32))?;
    if !k.is_valid() {
        return Err(CoreError::InvalidIntrinsics);
    }
    // Continuous pixel coordinates, with pixel centres at whole numbers.
    let (x, y) = (u * width as f32 - 0.5, v * height as f32 - 0.5);
    let (col, row) = ((u * width as f32) as usize, (v * height as f32) as usize);
    let mut window: Vec<u16> = depth_mm
        .chunks_exact(width)
        .take(row + TAP_WINDOW + 1)
        .skip(row.saturating_sub(TAP_WINDOW))
        .flat_map(|r| {
            r.iter()
                .take(col + TAP_WINDOW + 1)
                .skip(col.saturating_sub(TAP_WINDOW))
        })
        .copied()
        .filter(|&d| d > 0)
        .collect();
    if window.is_empty() {
        return Ok(None);
    }
    let middle = window.len() / 2;
    let z = f32::from(*window.select_nth_unstable(middle).1) / 1000.0;
    let p = [(x - k.cx) * z / k.fx, -(y - k.cy) * z / k.fy, -z];
    camera.pose.transform(p).map(Some)
}

/// Whether a camera movement of `distance_m` in `dt_s` seconds is too fast to be a slow sweep:
/// ARCore's position estimate jumped, or the phone was swung quickly. Both spoil a scan.
///
/// The limit is 5 cm plus 30 cm per second. In the 20 dough recordings of 2026-12-24 it
/// flagged the five with jumps of 10 cm to 11 m and none of the others.
#[must_use]
pub fn is_tracking_jump(distance_m: f32, dt_s: f32) -> bool {
    distance_m > 0.05 + 0.3 * dt_s.max(0.0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use approx::assert_relative_eq;

    const IDENTITY: Pose = Pose {
        translation: [0.0; 3],
        rotation: [0.0, 0.0, 0.0, 1.0],
    };
    const K: Intrinsics = Intrinsics {
        fx: 100.0,
        fy: 100.0,
        cx: 1.0,
        cy: 1.0,
    };

    #[test]
    fn principal_point_maps_straight_ahead() {
        // 3x3 image, only the centre pixel has depth 500 mm.
        let mut depth = [0_u16; 9];
        depth[4] = 500;
        let pts = depth_to_world_points(&depth, &[255; 9], 3, &K, &IDENTITY, 0, 5.0).unwrap();
        assert_eq!(pts.len(), 1);
        assert_relative_eq!(pts[0][0], 0.0);
        assert_relative_eq!(pts[0][1], 0.0);
        assert_relative_eq!(pts[0][2], -0.5);
    }

    #[test]
    fn pixel_right_and_below_centre_is_right_and_down() {
        let mut depth = [0_u16; 9];
        depth[8] = 1000; // (u=2, v=2)
        let pts = depth_to_world_points(&depth, &[255; 9], 3, &K, &IDENTITY, 0, 5.0).unwrap();
        assert_relative_eq!(pts[0][0], 0.01); // (2-1)*1/100
        assert_relative_eq!(pts[0][1], -0.01);
    }

    #[test]
    fn pose_rotates_then_translates() {
        // 90° about +y: camera forward (-z) becomes world -x.
        let h = std::f32::consts::FRAC_1_SQRT_2;
        let pose = Pose {
            translation: [1.0, 2.0, 3.0],
            rotation: [0.0, h, 0.0, h],
        };
        let p = pose.transform([0.0, 0.0, -1.0]).unwrap();
        assert_relative_eq!(p[0], 0.0, epsilon = 1e-6);
        assert_relative_eq!(p[1], 2.0, epsilon = 1e-6);
        assert_relative_eq!(p[2], 3.0, epsilon = 1e-6);
    }

    #[test]
    fn filters_confidence_range_and_missing() {
        let depth = [0, 400, 400, 9000];
        let conf = [255, 10, 255, 255];
        let pts = depth_to_world_points(&depth, &conf, 2, &K, &IDENTITY, 128, 5.0).unwrap();
        assert_eq!(pts.len(), 1);
    }

    #[test]
    fn rejects_bad_input() {
        let r = depth_to_world_points(&[1, 2, 3], &[0; 3], 2, &K, &IDENTITY, 0, 5.0);
        assert!(matches!(r, Err(CoreError::InvalidImageShape { .. })));
        let bad_k = Intrinsics { fx: 0.0, ..K };
        let r = depth_to_world_points(&[1], &[0], 1, &bad_k, &IDENTITY, 0, 5.0);
        assert_eq!(r, Err(CoreError::InvalidIntrinsics));
        let bad_pose = Pose {
            rotation: [0.0; 4],
            ..IDENTITY
        };
        let r = depth_to_world_points(&[1], &[0], 1, &K, &bad_pose, 0, 5.0);
        assert_eq!(r, Err(CoreError::InvalidPose));
    }

    #[allow(clippy::cast_precision_loss)] // small image sizes
    fn tap_camera(size: (u32, u32), fx: f32) -> Camera {
        Camera {
            intrinsics: Intrinsics {
                fx,
                fy: fx,
                cx: size.0 as f32 / 2.0 - 0.5,
                cy: size.1 as f32 / 2.0 - 0.5,
            },
            size,
            pose: IDENTITY,
        }
    }

    #[test]
    fn tap_finds_the_world_point() {
        let depth = vec![400_u16; 160 * 90];
        // f = 800 at 1280 wide: 100 depth pixels. The right edge is 80 pixels from the centre.
        let cam = tap_camera((1280, 720), 800.0);
        let p = pixel_to_world(&depth, 160, (0.5, 0.5), &cam)
            .unwrap()
            .unwrap();
        assert_relative_eq!(p[0], 0.0, epsilon = 1e-6);
        assert_relative_eq!(p[2], -0.4);
        let p = pixel_to_world(&depth, 160, (0.75, 0.25), &cam)
            .unwrap()
            .unwrap();
        assert_relative_eq!(p[0], 0.16, epsilon = 1e-6); // right of centre
        assert_relative_eq!(p[1], 0.09, epsilon = 1e-6); // above centre
    }

    #[test]
    fn tap_ignores_missing_and_odd_pixels() {
        let mut depth = vec![0_u16; 160 * 90];
        let cam = tap_camera((1280, 720), 800.0);
        assert_eq!(pixel_to_world(&depth, 160, (0.5, 0.5), &cam), Ok(None));
        for (i, mm) in [(0, 300), (1, 300), (2, 5000)] {
            depth[45 * 160 + 79 + i] = mm;
        }
        let p = pixel_to_world(&depth, 160, (0.5, 0.5), &cam)
            .unwrap()
            .unwrap();
        assert_relative_eq!(p[2], -0.3);
    }

    #[test]
    fn tap_outside_or_on_bad_input() {
        let cam = tap_camera((1280, 720), 800.0);
        let depth = vec![400_u16; 160 * 90];
        for uv in [(-0.1, 0.5), (0.5, 1.0), (f32::NAN, 0.5)] {
            assert_eq!(pixel_to_world(&depth, 160, uv, &cam), Ok(None));
        }
        // The last pixels: the window must not run off the image.
        assert!(
            pixel_to_world(&depth, 160, (0.9999, 0.9999), &cam)
                .unwrap()
                .is_some()
        );
        let r = pixel_to_world(&depth[1..], 160, (0.5, 0.5), &cam);
        assert!(matches!(r, Err(CoreError::InvalidImageShape { .. })));
        let r = pixel_to_world(&depth, 160, (0.5, 0.5), &tap_camera((1280, 720), 0.0));
        assert_eq!(r, Err(CoreError::InvalidIntrinsics));
    }

    #[test]
    fn projecting_undoes_pixel_to_world() {
        let mut cam = tap_camera((1280, 720), 800.0);
        cam.pose = Pose {
            translation: [0.1, 0.5, -0.2],
            rotation: [-0.4, 0.2, 0.1, 0.9],
        };
        let depth = vec![400_u16; 160 * 90];
        for uv in [(0.5, 0.5), (0.2, 0.7), (0.9, 0.1)] {
            let p = pixel_to_world(&depth, 160, uv, &cam).unwrap().unwrap();
            let (u, v) = cam.projector().unwrap().project(p).unwrap();
            assert_relative_eq!(u, uv.0, epsilon = 1e-5);
            assert_relative_eq!(v, uv.1, epsilon = 1e-5);
        }
        let behind = cam.pose.transform([0.0, 0.0, 1.0]).unwrap();
        assert_eq!(cam.projector().unwrap().project(behind), None);
    }

    #[test]
    fn look_at_point_is_where_the_axes_meet() {
        let h = std::f32::consts::FRAC_1_SQRT_2;
        // From above looking down, and from +z looking along -z, both at (0.1, 0.2, 0.3).
        let down = Pose {
            translation: [0.1, 0.9, 0.3],
            rotation: [-h, 0.0, 0.0, h],
        };
        let level = Pose {
            translation: [0.1, 0.2, 0.8],
            rotation: [0.0, 0.0, 0.0, 1.0],
        };
        let p = look_at_point(&[down, level]).unwrap();
        for (a, b) in p.iter().zip([0.1, 0.2, 0.3]) {
            assert_relative_eq!(*a, b, epsilon = 1e-5);
        }
        assert_eq!(look_at_point(&[down, down]), Err(CoreError::InvalidPose));
        assert_eq!(look_at_point(&[]), Err(CoreError::InvalidPose));
    }

    #[test]
    fn jumps_are_told_from_slow_sweeps() {
        // (metres, seconds) between saved frames of real recordings.
        for (d, dt) in [(0.42, 1.1), (1.06, 1.17), (0.11, 0.10), (10.66, 0.67)] {
            assert!(is_tracking_jump(d, dt), "{d} m in {dt} s");
        }
        for (d, dt) in [(0.10, 0.73), (0.08, 0.43), (0.05, 0.10), (0.0, 0.0)] {
            assert!(!is_tracking_jump(d, dt), "{d} m in {dt} s");
        }
    }

    #[test]
    fn center_distance_ignores_edges_and_missing_pixels() {
        // 6x3 image: the centre is columns 2-3 of row 1.
        let mut depth = [900_u16; 18];
        depth[8] = 0;
        depth[9] = 310;
        assert_eq!(center_distance_mm(&depth, 6), Ok(Some(310)));
        depth[9] = 0;
        assert_eq!(center_distance_mm(&depth, 6), Ok(None));
        assert_eq!(center_distance_mm(&[], 6), Ok(None));
    }

    #[test]
    fn center_distance_is_the_median() {
        // 3x9 image: the centre is column 1 of rows 3-5.
        let mut depth = [0_u16; 27];
        depth[10] = 300;
        depth[13] = 9000;
        depth[16] = 320;
        assert_eq!(center_distance_mm(&depth, 3), Ok(Some(320)));
    }

    #[test]
    fn center_distance_rejects_bad_shapes() {
        for width in [0, 2] {
            let r = center_distance_mm(&[1, 2, 3], width);
            assert!(matches!(r, Err(CoreError::InvalidImageShape { .. })));
        }
    }

    #[test]
    fn scaling_to_a_wider_depth_image_crops_top_and_bottom() {
        // Pixel 11 Pro: 640x480 camera image, 160x90 depth. Scale 1/4, then 120 -> 90 rows.
        let k = Intrinsics {
            fx: 458.0,
            fy: 457.0,
            cx: 320.0,
            cy: 240.0,
        };
        let d = k.scaled((640, 480), (160, 90)).unwrap();
        assert_relative_eq!(d.fx, 114.5);
        assert_relative_eq!(d.fy, 114.25);
        assert_relative_eq!(d.cx, 320.5 / 4.0 - 0.5);
        assert_relative_eq!(d.cy, 240.5 / 4.0 - 0.5 - 15.0);
    }

    #[test]
    fn scaling_matches_arcore_at_other_image_sizes() {
        // Recorded on a Pixel 11 Pro: one camera, as ARCore reports it at each image size.
        let k = |fx, fy, cx, cy| Intrinsics { fx, fy, cx, cy };
        let at_1920 = k(1388.5621, 1390.0209, 968.098, 549.292);
        let at_1280 = k(925.708_07, 926.6806, 645.232, 366.028);
        let at_640 = k(462.854_03, 463.3403, 322.366, 242.764); // 4:3, so taller than the others
        for (from, from_size, to, to_size) in [
            (at_1920, (1920, 1080), at_1280, (1280, 720)),
            (at_640, (640, 480), at_1280, (1280, 720)),
            (at_640, (640, 480), at_1920, (1920, 1080)),
        ] {
            let d = from.scaled(from_size, to_size).unwrap();
            assert_relative_eq!(d.fx, to.fx, epsilon = 2e-3);
            assert_relative_eq!(d.fy, to.fy, epsilon = 2e-3);
            assert_relative_eq!(d.cx, to.cx, epsilon = 2e-3);
            assert_relative_eq!(d.cy, to.cy, epsilon = 2e-3);
        }
        // ARCore's 640-wide image shows more than the 1920-wide one, so only x is comparable.
        let d = at_1920.scaled((1920, 1080), (640, 360)).unwrap();
        assert_relative_eq!(d.cx, at_640.cx, epsilon = 2e-3);
    }

    #[test]
    fn scaling_intrinsics_to_depth_resolution() {
        let k = Intrinsics {
            fx: 1000.0,
            fy: 1000.0,
            cx: 960.0,
            cy: 720.0,
        };
        let d = k.scaled((1920, 1440), (256, 192)).unwrap();
        assert_relative_eq!(d.fx, 1000.0 * 256.0 / 1920.0);
        assert_relative_eq!(d.cy, 720.5 * 192.0 / 1440.0 - 0.5);
    }
}
