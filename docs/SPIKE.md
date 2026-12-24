# Feasibility spike: can the Pixel's depth measure volume?

The riskiest assumption in the design is that ARCore depth on the Pixel is accurate enough to
measure dough volume. The spike answers that before any real UI is built: the app records raw
depth while you sweep around an object, and the analysis tools turn recordings into 3D point clouds
we can measure.

Plan: a **rigid object of known volume first** (separates camera error from dough effects), then
real dough.

## Recording a test object

1. **Pick an object.** A matte, textured box about the size of a dough bowl: a cereal box or
   shoebox. Avoid shiny, transparent or plain-white surfaces; depth-from-motion needs texture.
   Measure its length, width and height with a ruler (millimetres) and note them.
2. **Set it on a table** with some textured surroundings (a placemat or newspaper underneath
   helps tracking). Good, even light.
3. **Open Proofreader.** Allow the camera. Point at the box from about 30–50 cm away and move the
   phone slowly sideways until the status says *Tracking* and the depth overlay appears:
   orange = near, white = middle, blue = far (1.5 m and beyond); no tint = no depth.
4. **Type notes** (object, distance, motion, anything unusual). They are saved with the recording
   and can be edited until you tap Stop.
5. **Tap Record**, then walk the phone slowly once around the box at about 45° above the table,
   keeping the box in view: about 20–30 seconds. **Tap Stop.**
6. Repeat a few times: different distances, speeds, and with and without the placemat.

What to watch while recording: large untinted holes on the box (no depth), the status line
dropping to *Not tracking*, and *dropped* frames (the phone could not save fast enough).

### Capture settings

Below Record, three switches change how ARCore captures; each recording stores the settings it
used. They are locked while recording, and the camera restarts (about a second) when you change
one.

| Switch | Options | Why compare |
| --- | --- | --- |
| Depth | *automatic* (default) / *raw only* | Automatic also produces ARCore's smoothed depth, which is saved alongside raw depth (`depth_smooth.u16`); raw only may run faster |
| Focus | *auto* (default) / *fixed* | Autofocus changes the lens slightly, which may disturb depth-from-motion; fixed focus is sharp only far away |
| Camera | each configuration the phone offers ARCore | CPU image size, GPU texture size, frame rate (30/60 fps), and whether ARCore uses a depth sensor or a second (stereo) camera |

## Experiments

Use one box **in the open** (at least 50 cm from walls or other objects), on the floor or a table
with a textured surface, about **40 cm** away, slow orbit at about 45°, unless the experiment
says otherwise. Measure the box. Put the experiment name in the notes.

1. **Repeatability** (most important): 5 identical recordings. Their spread is our precision.
2. **Simulated rise**: 3 with the box alone, then 3 with a measured book on top.
3. **Distance**: 2 each at 30, 45 and 60 cm.
4. **Motion**: hold still 5 s then orbit; one fast orbit and one slow.
5. **Angle**: about 30°, 60°, and nearly straight down (the view a bowl gets).
6. **Settings**: repeat experiment 1 (3 recordings is enough) with depth *raw only*, with focus
   *fixed*, and with each camera configuration that differs in frame rate or image size.

## Getting recordings off the phone

Recordings are saved in the phone's `Download/Proofreader/` folder (also visible in the Files
app). With the phone connected over USB or wireless debugging:

```sh
adb pull /sdcard/Download/Proofreader ~/   # creates or updates ~/Proofreader/
```

A recording is about 45 kB per depth frame (160×90 on the Pixel 11 Pro) plus a ~50 kB camera
snapshot each second: roughly 0.5 MB per second of recording.

## Looking at a recording

```sh
cd analysis
uv run proofreader-ply ~/Proofreader/rec-20261217-101500 box.ply
```

This merges every 5th frame into one world-frame point cloud (`--every`, `--min-confidence` and
`--max-depth` adjust it). Open `box.ply` in MeshLab or CloudCompare (both on Flathub). In
CloudCompare you can pick points to measure the box's edges.

What a good result looks like: one sharp box (not several offset copies), flat faces, right
angles, and edge lengths close to the ruler measurements. Smearing or doubling means the pose or
intrinsics are being applied wrongly; a box that is the right shape but the wrong size points to
scale error; fuzzy faces show the depth noise we will have to average out.

In Python, for anything more:

```python
from proofreader_analysis.recording import load_recording, frame_points
rec = load_recording("~/Proofreader/rec-20261217-101500")
rec.depth_mm.shape        # (frames, 90, 160) uint16 millimetres, memory-mapped
rec.smooth_mm             # same shape, ARCore's smoothed depth (None if not recorded)
rec.frames["tz"]          # camera position over time
rec.notes, rec.meta["depth_mode"], rec.meta["camera"]
rec.frames["pressure_hpa"]  # air pressure, hPa (NaN without a barometer)
rec.snapshot_path(0)      # camera image for frame 0, if one was taken then
pts = frame_points(rec, 0)  # (N, 3) world points from frame 0, via the Rust core
```

## Recording format (version 3)

A folder per recording:

| File | Contents |
| --- | --- |
| `meta.json` | `format_version`, `app_version`, `device`, `started_at` (UTC), `notes`, `depth_mode` (`automatic` / `raw_depth_only`), `focus_mode` (`auto` / `fixed`), `camera` (`image_width`, `image_height`, `texture_width`, `texture_height`, `fps_min`, `fps_max`, `depth_sensor`, `stereo`, `camera_id`), `smooth_depth`, `snapshot_interval_ms`, `barometer` (sensor name, `null` if none), `depth_width`, `depth_height`, `frame_count`, `dropped_frames` (the last two are `null` if the app stopped before finishing) |
| `frames.csv` | One row per saved frame: `index`, `frame_timestamp_ns`, `depth_timestamp_ns`, `smooth_timestamp_ns` (0 = none), camera-to-world pose `tx, ty, tz` (metres) and `qx, qy, qz, qw`, CPU-image intrinsics `fx, fy, cx, cy` with the `image_width, image_height` they refer to, GPU-texture intrinsics `tex_fx, tex_fy, tex_cx, tex_cy, tex_width, tex_height`, `snapshot` (1 if `snap-<index>.jpg` exists), and `pressure_hpa` (latest barometer reading in hPa; empty if none) |
| `depth.u16` | Raw depth images back to back, `depth_height` × `depth_width` each, little-endian uint16 **millimetres**, 0 = no measurement |
| `confidence.u8` | Matching confidence images, uint8, 0 (none) to 255 (high) |
| `depth_smooth.u16` | Only if `smooth_depth`: ARCore's smoothed depth, same layout; all zeros for a frame without it |
| `snap-NNNNNN.jpg` | Camera (CPU) image taken with frame NNNNNN, about once per second, in the sensor's landscape orientation |

Versions 1 and 2 (earlier app builds) lack the later fields and files; the Python loader reads all three.

Conventions (ARCore's): the pose is the physical camera's, in the sensor's native (landscape)
orientation, with OpenGL axes (+x right, +y up, −z forward). Scale the texture intrinsics
(`tex_*`) to the depth image size before use (`proofreader_core.scale_intrinsics`). Only
frames with a new depth image, taken while tracking, are saved.

The app writes this in `app/.../recording/RecordingFormat.kt`; the Python reader is
`analysis/src/proofreader_analysis/recording.py`. Change both together and bump
`format_version`.

## Assumptions to confirm with the first recordings

- The camera pose and depth image share the same (sensor-native) orientation. Confirmed by the
  first recordings: the table comes out level (normal along world +y).
- The depth image has the shape and field of view of the GPU camera texture: 160×90 for a 16:9
  texture, 160×120 for 4:3. So we scale the **texture** intrinsics to the depth size. Scaling the
  CPU image's (as before 2026-12-24) is wrong when the image is 16:9 and the texture 4:3: in
  `rec-20261224-141627` it tilted the level counter by 12° instead of 1°. Version 1 recordings
  have no texture intrinsics; for their 640×480 image, the centre crop in `Intrinsics::scaled`
  gives the same result.
- The depth overlay uses the camera texture's coordinates; if the tint looks shifted or rotated
  relative to the image, only the on-screen overlay is affected, not the recorded data.
