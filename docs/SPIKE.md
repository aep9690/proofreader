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
4. **Tap Record**, then walk the phone slowly once around the box at about 45° above the table,
   keeping the box in view: about 20–30 seconds. **Tap Stop.**
5. Repeat a few times: different distances, speeds, and with and without the placemat. Note what
   you did for each recording name (`rec-YYYYMMDD-HHMMSS`).

What to watch while recording: large untinted holes on the box (no depth), the status line
dropping to *Not tracking*, and *dropped* frames (the phone could not save fast enough).

## Getting recordings off the phone

Recordings are saved in the phone's `Download/Proofreader/` folder (also visible in the Files
app). With the phone connected over USB or wireless debugging:

```sh
adb pull /sdcard/Download/Proofreader ~/   # creates or updates ~/Proofreader/
```

A recording is about 150 kB per depth frame: roughly 3–5 MB per second of recording.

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
rec.depth_mm.shape        # (frames, 192, 256) uint16 millimetres, memory-mapped
rec.frames["tz"]          # camera position over time
pts = frame_points(rec, 0)  # (N, 3) world points from frame 0, via the Rust core
```

## Recording format (version 1)

A folder per recording:

| File | Contents |
| --- | --- |
| `meta.json` | `format_version`, `app_version`, `device`, `started_at` (UTC), `depth_width`, `depth_height`, `frame_count`, `dropped_frames` (the last two are `null` if the app stopped before finishing) |
| `frames.csv` | One row per saved frame: `index`, `frame_timestamp_ns`, `depth_timestamp_ns`, camera-to-world pose `tx, ty, tz` (metres) and `qx, qy, qz, qw`, camera intrinsics `fx, fy, cx, cy` and the `image_width, image_height` they refer to |
| `depth.u16` | Depth images back to back, `depth_height` × `depth_width` each, little-endian uint16 **millimetres**, 0 = no measurement (ARCore raw depth) |
| `confidence.u8` | Matching confidence images, uint8, 0 (none) to 255 (high) |

Conventions (ARCore's): the pose is the physical camera's, in the sensor's native (landscape)
orientation, with OpenGL axes (+x right, +y up, −z forward). Intrinsics describe the CPU camera
image; scale them to the depth image size before use (`proofreader_core.scale_intrinsics`). Only
frames with a new depth image, taken while tracking, are saved.

The app writes this in `app/.../recording/RecordingFormat.kt`; the Python reader is
`analysis/src/proofreader_analysis/recording.py`. Change both together and bump
`format_version`.

## Assumptions to confirm with the first recordings

- The camera pose and depth image share the same (sensor-native) orientation. Confirmed by the
  first recordings: the table comes out level (normal along world +y).
- On the Pixel 11 Pro the depth image is **160×90** (16:9) while the intrinsics describe a
  640×480 (4:3) camera image. We treat depth as a centre crop of the uniformly scaled camera
  image (`Intrinsics::scaled` in `rust/core`). Of the candidate mappings this gave the thinnest
  table plane (~12 mm RMS); the box's known dimensions are the next check.
- The depth overlay uses the camera texture's coordinates; if the tint looks shifted or rotated
  relative to the image, only the on-screen overlay is affected, not the recorded data.
