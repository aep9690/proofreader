# Feasibility spike: can the Pixel's depth measure volume?

The riskiest assumption in the design is that ARCore depth on the Pixel is accurate enough to
measure dough volume. The spike answers that before any real UI is built: the app records raw
depth while you sweep around an object, and the analysis tools turn recordings into 3D point clouds
we can measure.

Plan: a **rigid object of known volume first** (separates camera error from dough effects), then
real dough.

## The To do screen

The app lists the tests to run under *Settings* (the icon at the top right) > *To do*. Tap a test for
its goal, requirements and steps to tick off (`app/.../ui/Experiment.kt`). *Start* goes back to the
scan page and picks the scan type. Until you tap *End test*, recordings and ready marks are saved
with the test's id, and *see steps* on the scan page opens the test. The sections below have more
detail.

Where it can tell reliably, the phone ticks a step itself (`ui/Check.kt`): for example after a
recording that was long enough, never went more than 5 seconds without depth, had the dough marked
in at least half of its frames (an empty bowl needs no mark), and has the weight or temperatures
the step asks for. If a recording doesn't count, the step says why. If its scan type or notes fit
no step at all, the test says that at the current step. A test opens at the step in progress.

Tap a step to tick it whatever the phone found; tap again to go back to the phone's count. Tapping
a step the phone ticked starts that step over. *Start over* clears the whole test and needs a
second tap.

Optional, from a computer: check that a recording survives the app being killed. During a
recording, run `adb shell am force-stop io.github.aep9690.proofreader`, then open the app again.
The recording should be in the list, complete up to about a second before, with `meta-start.json`
but no `meta.json`. (Leaving the app
normally stops and saves the recording, so this can't be tested on the phone alone.)

## Recording a test object

1. **Pick an object.** A matte, textured box about the size of a dough bowl: a cereal box or
   shoebox. Avoid shiny, transparent or plain-white surfaces; depth-from-motion needs texture.
   Measure its length, width and height with a ruler (millimetres) and note them.
2. **Set it on a table** with some textured surroundings (a placemat or newspaper underneath
   helps tracking). Good, even light.
3. **Open Proofreader.** Allow the camera. Point at the box from about 25–40 cm away and move the
   phone slowly sideways until the status says *Tracking* and the depth overlay appears:
   orange = near, white = middle, blue = far (1.5 m and beyond); no tint = no depth.
4. **Pick the scan type** (Record stays off until you do) and **tap the object** on the camera
   image. A ring stays on that spot; if it drifts off, tracking went wrong and the sweep should be
   redone. Weight, temperature and notes are optional and can be edited until you tap Stop.
5. **Tap Record**, then walk the phone slowly once around the box at about 45° above the table,
   keeping the box in view: about 30 seconds. You can hold the phone sideways for a better angle; the
   screen stays upright. **Tap Stop.**
6. Repeat a few times: different distances, speeds, and with and without the placemat.

What to watch while recording: large untinted holes on the box (no depth), the status line
dropping to *Not tracking*, and *dropped* frames (the phone could not save fast enough).

### Capture setup

There are no settings to choose: the app always records raw depth with autofocus, a 1280×720
camera image and a 1280×720 GPU texture (if the phone lacks that, ARCore's default; `meta.json`
says which ran). This comes from 11 recordings of the same unkneaded dough ball (2026-12-24, glass
bowl, one or two recordings per setup, so small differences are not significant):

- Every camera configuration used the same physical camera, without stereo or a depth sensor.
- 1280×720 for both had the most high-confidence depth: 43 %. This is the share of pixels with a
  confidence of at least 64 in the middle third of the image (in both directions), over the frames
  whose median distance there was 25–30 cm.
- A 640×480 texture had 9–26 % in its three recordings, and the other setups 11–42 %. This is weak
  evidence: two recordings of one setup gave 21 and 42 %.
- ARCore's smoothed depth gave volumes 5–39 % below raw depth from the same recordings.
- Fixed focus was not tested; it is sharp only far away, and dough is scanned at 25–40 cm.

## Recording a bake

Use an opaque, matte bowl if possible: depth often sees through clear glass to the counter.

1. **Empty bowl**: two recordings, before the dough goes in.
2. **Start of rise**: two recordings as soon as the dough is in the bowl. Weigh the dough.
3. **During the rise**: two recordings every 20–30 minutes, and two at the end.

Two recordings back to back show how repeatable the measurement is. Each is **one slow circle,
about 30 seconds**, with the cover off, some counter in view, and your shadow off the dough.
The overlay shows the distance (25–40 cm is good) and the seconds recorded, and warns if tracking
jumped; redo that sweep. For each recording:

- Pick the scan type: *Empty bowl*, *Start*, *Rising*, *Done* or *Other*. It stays selected for the
  next recording, so change it as the rise goes on. The time is saved automatically.
- Tap the middle of the dough before each recording, so the analysis knows where it is. Stop clears
  the mark.
- Enter the dough weight (kept for the next recording) and any temperatures you measured, in °F
  (saved as °C, cleared after each recording or ready mark): the air near the bowl, the bowl's outside, and the
  middle of the dough. All are optional. The dough's says the most.

When you judge the dough **ready** (for example, a poke springs back slowly), tap *Dough is ready*
twice. That saves the time, with the notes and temperatures on screen, whether or not you scan. It
is what the estimate should learn to predict, so do it for every bake.

## Getting recordings off the phone

Recordings are saved in the phone's `Download/Proofreader/` folder (also visible in the Files
app). With the phone connected over USB or wireless debugging:

```sh
adb pull /sdcard/Download/Proofreader ~/   # creates or updates ~/Proofreader/
```

A recording is about 45 kB per depth frame (160×90 on the Pixel 11 Pro) plus a ~170 kB
camera snapshot each second: roughly 0.5 MB per second of recording.

## Looking at a recording

```sh
cd analysis
uv run proofreader-ply ~/Proofreader/rec-20261217-101500 box.ply
```

This merges every 5th frame into one world-frame point cloud (`--every`, `--min-confidence` and
`--max-depth` adjust it). Open `box.ply` in MeshLab or CloudCompare (both on Flathub). In
CloudCompare you can pick points to measure the box's edges.

### Dough volume

```sh
uv run proofreader-volume ~/Proofreader/rec-* --ply clouds
```

This finds the dough in each recording and prints its volume, height, and the volume from each half
of the sweep. If the halves differ much, don't trust the scan. (Each half
is measured on its own, apart from the photos and the starting point. A sweep that
didn't go all the way round can still agree, so agreement isn't proof.) `--ply` also saves the
dough's points.
How it works (`rust/core/src/scan.rs`): fit a plane to the counter near the dough; raise or lower
each depth image by a few millimetres to match the others, which needs the counter's points too; fit
the plane again and drop what is close to it; keep points inside the dough's outline in at least
60 % of the photos that show them; keep the connected cluster at the dough; then add up the
median height in 5 mm squares.

Everything between the dough's top and the counter counts as dough, including the gap under its
rounded sides and the base of a bowl, unless you give the bowl's shape (below). Volumes have not been checked against a known object yet.
Don't use it on an empty bowl: there is no dough to find.

Two ideas for the dough's lowest edge were tested and not adopted:

- **Dropping only points closer than 3, 5 or 7 mm to the counter, not 1 cm.** In simulated scans on a
  bare counter (ball, slumped dough, flat dough with a thin edge) the average volume changed by less than
  1 %, while the flat dough varies by 9 % between scans, probably mostly from the counter being found
  about 1.5 mm too high or low. The real scans
  of 2026-12-24 changed by at most 0.7 %, and repeated scans agreed no better. In the scan of the empty
  bowl, where the outlines are unreliable, the area taken for dough grew from 163 to 491–756 cm².
- **An extra pass at 10–20° above the counter.** The volume comes from the height of the dough's top, so
  seeing the underside doesn't help. In simulations a low circle made a ball 2 % larger, when it was
  already too large, and slumped dough 1 %. With perfect depth it took off 0.4 % at most. This
  was only simulated; real depth from that low may be better or worse. It could become
  useful if the underside is ever measured on a bare counter: that gap is about 11 % of a tight ball's
  volume, but 2 % of slumped dough's.

### Dough in a bowl

```sh
uv run proofreader-volume --bowl steel.toml ~/Proofreader/rec-*
```

This also prints the volume without the space under the dough. It works for round bowls standing on
the counter. The file holds the bowl's inside, measured once. The numbers here are made up:

```toml
rim_width_mm = 260      # inside the rim, straight across
base_height_mm = 4      # inside bottom above the counter
depth_mm = 110          # inside, from the rim's height down to the bottom; optional with water
water_g_mm = [          # all the water so far, and its depth in the middle
  [250, 20],
  [500, 36],
  [750, 49],
  [1000, 60],
  [1500, 79],
  [2000, 92],
]
```

Write down plain ruler readings. If the ruler's 0 is not at its very end, add the missing part once to
every water depth and once to `depth_mm`. Don't add it to `rim_width_mm`, which is measured from the 0
mark. `base_height_mm` is the plain reading of the rim's height above the counter minus the plain
reading of the inside depth, with nothing added: the missing part cancels out.

At least three steps are needed; use as many as fit. If the rim flares outwards and a step is refused,
leave out `depth_mm`. Without `water_g_mm`, `depth_mm` and `base_width_mm` (the flat part of
the inside bottom, 0 if there is none) are needed, and the wall's curve is a guess.

How it works (`rust/core/src/bowl.rs`): the area of the bowl's cross-section is fitted as a quadratic
function of height, which covers cones, spheres and most shapes between. The bowl is taken to be
centred on the dough. Where the dough's edge is at the wall, its underside is the bowl. Where it
isn't, the underside is hidden: the estimate is a quarter circle from the dough's widest point down to
the bowl, and the range printed runs from a curve twice as wide to no air at all.

It also says how much of the dough's edge is at the wall. 0 % is normal for freshly shaped dough. If
the dough does reach the wall, 0 % means the counter was found at the wrong height or
`base_height_mm` is wrong (or, now and then, just a noisy scan). This matters: a counter found 2 cm
too low makes a ball 10 to 26 % too large, and 2 cm too high 20 to 33 % too small. For dough filled to
the wall it can be up to 45 % either way. A counter that is
too high can also show as an edge at the wall, so don't rely on this hint alone. Only when
most of the edge seems more than 10 cm above the bowl is the scan rejected; for a ball widest
3.5 cm up, that takes a counter 6 to 10 cm too low, and for a tight, tall one up to 4 cm. A stricter limit
would reject good scans of tall dough.

What to expect, from simulations of six made-up bowls, one of them like a deep, steep-walled steel
one (`BOWL_TRIALS=200 cargo test --release -p proofreader-core bowl -- --nocapture`). The numbers are
errors of the volume. They hold for these shapes only, and no real bowl has been measured yet.

| | Spread of one scan | Largest average error of a bowl | Scans rejected |
| --- | --- | --- | --- |
| Dough at the wall: water steps read to about 1 mm, perfect scan | 1.0–2.3 % | 3 % | 0 of 3600 |
| The same, bowl's centre 5 mm off, no reading errors | 0.1 % | 5 % | 0 of 36 |
| The same, with reading errors and a noisy scan | 2.4–4.2 % | 5 % | 0 of 3600 |
| Ball widest 3.5 cm up, with reading errors and a noisy scan | 4.6–5.6 % | 3 % | 0 of 1200 |
| Ball widest 4 to 5 cm up, the same errors | 4.6–6.3 % | 4 % | 0 of 3600 |
| Tight ball, 13 cm wide and tall, the same errors | 5.5–6.1 % | 6 % | 1 of 1200 |

The noisy scan has 4 mm per point, 1.5 mm in the counter's height and 2 mm in the dough's outline.
Real scans repeat to only about 8 %, so expect worse. On top of that:

- Steep walls are the hardest: small errors in the outline or centre meet a high wall, and the fitted
  curve can't follow a round corner under an upright wall. The steel-like bowl was 3 to 5 % too small
  once filled 6 to 8 cm deep, and one with a more upright wall (82°) about 9 %.
- The hidden side of a ball: −8 to +7 %, depending on how round it is underneath.
- Dough leaning on one side of the bowl: up to 8 % too much in these bowls, and more is possible in
  other wide, shallow ones, because the bowl's centre isn't known. A scan can't show it: the rim gave
  too few points in the glass bowl, and steel is untested.
- 1 mm in `base_height_mm` changes the volume by about 25–40 mL, in every scan of that bowl.
- With ruler sizes only: 5 % for a cone, but up to 26 % too little for a bowl with round or steep walls.

Without the bowl, the same simulated scans were on average 14 to 51 % too large, depending on the
bowl. They also fail once the dough's whole edge is more than 5 cm above the counter; with `--bowl`
they don't.

#### The rise of dough in a bowl

```sh
uv run proofreader-rise --bowl steel.toml ~/Proofreader/rec-*
```

The file is the same. Every scan of type *Start*, *Rising* or *Done* must be of dough in that bowl.
*Empty bowl* and *Other* are left out, so scan dough on the bare counter as *Other*. Recordings without
a scan type (before format version 4) are left out too, because they may be from the counter. A counter
scan with the wrong type can't be recognised, unless the dough doesn't fit in the bowl.

The forecast uses the likely volumes. The hidden air under the dough is then counted by also
forecasting from the least volume of every scan, and from the most, and printing a likely range that
covers all three. If the dough is at the wall in every scan, that usually changes little or nothing.
The chance of reaching the target, the rise at a ready mark and `--check` use only the likely volumes.

Simulated with dough that grows in the same six made-up bowls, with perfect scans
(`cargo test --release -p proofreader-core in_a_bowl -- --include-ignored --nocapture`, about a minute).
Each entry runs from the lowest to the highest over all bowls and three undersides (round to flat).
These are made-up shapes and made-up growth, not a check against real dough.

| | Rise measured when doubled (100 %): with the bowl | Without | Predicted time after 1 h, off by: with the bowl | Without, if no scan were refused | Without, as it is |
| --- | --- | --- | --- | --- | --- |
| At the wall from the start | 99 to 103 % | 94 to 123 % | −2 to +1 min | −12 to +7 min | +18 to +24 min |
| Ball that stays round | 93 to 120 % | 97 to 133 % | −14 to +5 min | −18 to +1 min | +13 to +23 min |
| Ball that spreads to the wall | 91 to 121 % | 96 to 146 % | −19 to +6 min | −30 to +4 min | −22 to +34 min |
| Tight ball, 13 cm wide and tall, that stays round | 101 % | 97 to 98 % | 0 min | +1 min | no forecast |
| Tight ball that spreads to the wall | 112 to 149 % | 95 to 163 % | −35 to +16 min | −36 to +28 min | +73 min in 5 of 18, else no forecast |

The predicted time is the middle one, from scans at 0, 0.5 and 1 h of a dough that doubles in 1.5 h,
compared with the forecast from the true volumes. What this says:

- Without the bowl, the rise doesn't always look too small. The space under the dough grows
  with the dough, so in many of these bowls it looks too large.
- The largest gain is that scans of risen dough aren't refused. Without the bowl, every scan of the doubled dough was,
  so the forecast rested on the early ones.
- Once the dough is at the wall, the correction is nearly exact.
- While a ball stays clear of the wall, the correction hardly matters: the volume is off by about the same
  share in every scan, so the rise is right with or without it. The 93 to 120 % for the ball that stays
  round comes from bowls where the growing ball reaches the wall.
- **A tight ball that sinks out to the wall gets a rise that is further off once doubled with the
  correction than without, in four of the six bowls (all but the sphere and the cone).** The first volume comes out too small, which makes the rise too large.
  Without the bowl, the space counted under the dough makes the rise smaller, and the two errors partly
  cancel; the correction removes only the second. The main gain there is that the scans aren't refused.

Balls that spread to the wall, per bowl: the rise measured when doubled (100 %), for a round / normal / flat
underside. "Without" is as if no scan were refused.

| Bowl | Tight ball: with the bowl | Without | Ball: with the bowl | Without |
| --- | --- | --- | --- | --- |
| Steel-like | 112 / 125 / 145 % | 96 / 108 / 123 % | 91 / 102 / 117 % | 96 / 105 / 119 % |
| Steep | 115 / 129 / 149 % | 95 / 108 / 129 % | 94 / 105 / 121 % | 96 / 108 / 126 % |
| Round corner | 115 / 128 / 149 % | 97 / 111 / 133 % | 94 / 105 / 121 % | 98 / 111 / 130 % |
| Round wall | 114 / 128 / 147 % | 105 / 119 / 136 % | 94 / 104 / 120 % | 105 / 116 / 133 % |
| Sphere | 116 / 129 / 149 % | 120 / 134 / 156 % | 95 / 106 / 117 % | 120 / 133 / 146 % |
| Cone | 115 / 128 / 148 % | 122 / 138 / 163 % | 92 / 99 / 105 % | 122 / 132 / 141 % |

The share of doughs that doubled later than the likely range said, with scans 8 % off:

| | True volumes | With the bowl | With the hidden air counted |
| --- | --- | --- | --- |
| Ball that spreads to the wall | 5 % | 8 % | 3 % |
| Tight ball that spreads to the wall | 5 % | 20 % | 3 % |
| The other three | 5 % | 5 % | 4 % |

So the model's first guess and scan error don't need to change for a bowl, but trust the second range
while the first scan is of a ball. Doughs that doubled earlier than the range said were 19 to 23 % in every
row, also with true volumes. That comes from the simulation: it always stops just before the dough has risen by 60 %, which
the forecast can't know. The dough's weight could give a better first volume, but isn't used for it
([below](#the-doughs-weight)).

### The dough's weight

Both `proofreader-volume` and `proofreader-rise` compare the volume with the dough's weight, if the
recording has one, and warn if they can't both be right. `--weight 1090` gives the weight in grams for
recordings without one. `proofreader-rise` uses the last known weight for later scans too.
A stored weight outside 50 to 20000 g is ignored, with a note. Scans of type *Empty bowl* and *Other* aren't
checked: *Other* is also for test objects, half scans and dough on the counter, and the app keeps the weight between scans.

Dough just mixed, before its first rise, is about 1.06 kg/L ([why](RISE_RESEARCH.md#density-of-fresh-dough)). The warning
(`rust/core/src/weight.rs`) comes when the volume is over 27 % larger, or 21 % smaller, than that gives: twice
the errors of the density (8 %), the scan (8 %) and the bowl (4 %) together.

- **Too small** is checked in every one of the rest, because dough only grows. In a bowl it counts all the hidden air
  as dough, since a tight ball often reads too small.
- **Too large** is checked only in *Start* scans with `--bowl`. Without the bowl's shape, the space under the dough
  is in the volume.
- **Before a second rise** the dough still holds gas, and is only about 0.86 kg/L. A correct *Start* scan of it is
  then often called too large (see the table), so don't trust that warning there.

How often it warns, in simulations of the six made-up bowls with noisy scans of about a litre of dough
(`BOWL_TRIALS=40 cargo test --release -p proofreader-core weight_warns -- --nocapture`):

| | Ball | Tight ball | At the wall |
| --- | --- | --- | --- |
| Nothing wrong (false warnings) | 4 % | 1 % | 4 % |
| Risen by 10 % more than the density allows for | 14 % | 3 % | 11 % |
| Risen by 20 % more | 34 % | 10 % | 28 % |
| Second rise: correct scan, dough of 0.86 kg/L | 41 % | 14 % | 36 % |
| Counter 2 cm too high | 64 % | 6 % | 96 % |
| Counter 2 cm too low | 34 % | 4 %, and 61 % refused | 56 % |
| Counter 2 cm too high, no bowl file | 15 % | 2 % | 28 % |
| Counter 2 cm too high, later scan of dough risen by 50 % | 1 % | 0 % | 21 % |

Before a first rise a warning means something, but no warning doesn't mean the scan is right. Without a bowl file there were no false
warnings, and most mistakes are missed.

**Not used as the starting volume.** Tried in the same simulations, in place of the first scan and combined
with it (the average of the two, as their errors are equal). Typical error (root mean square) of the rise measured
when the dough has truly doubled, in percentage points; even with a perfect bowl correction, scans 8 % off give 23:

| | Scan only (now) | Combined | Weight only | Combined, risen 10 % before | Combined, risen 20 % before |
| --- | --- | --- | --- | --- | --- |
| At the wall from the start | 23 | 19 | 22 | 23 | 30 |
| Ball that stays round | 25 | 20 | 23 | 25 | 32 |
| Ball that spreads to the wall | 27 | 20 | 22 | 25 | 31 |
| Tight ball that stays round | 23 | 22 | 33 | 20 | 22 |
| Tight ball that spreads to the wall | 44 | 26 | 22 | 34 | 43 |
| Any of these, no bowl file | 23–39 | 29–53 | 51–78 | | |
| Bare counter | 23 | 25–27 | 40–45 | | 41–44 |

Per bowl, scan only → combined, for fresh dough:

| Bowl | At the wall | Ball, round | Ball, spreads | Tight, round | Tight, spreads |
| --- | --- | --- | --- | --- | --- |
| Steel-like | 23 → 19 | 23 → 20 | 26 → 20 | 23 → 22 | 41 → 25 |
| Steep | 23 → 19 | 27 → 21 | 28 → 21 | 23 → 22 | 44 → 27 |
| Round corner | 24 → 19 | 28 → 23 | 28 → 21 | 23 → 22 | 44 → 27 |
| Round wall | 23 → 19 | 24 → 20 | 27 → 20 | 23 → 22 | 43 → 26 |
| Sphere | 24 → 19 | 25 → 20 | 26 → 20 | 23 → 22 | 45 → 27 |
| Cone | 23 → 19 | 23 → 19 | 23 → 19 | 23 → 22 | 44 → 27 |
| Steel-like, no bowl file | 23 → 30 | 23 → 29 | 27 → 37 | 23 → 29 | 29 → 39 |
| Steep, no file | 29 → 43 | 24 → 33 | 29 → 40 | 23 → 29 | 31 → 40 |
| Round corner, no file | 32 → 46 | 29 → 42 | 31 → 43 | 23 → 29 | 33 → 43 |
| Round wall, no file | 25 → 43 | 23 → 31 | 34 → 49 | 23 → 29 | 36 → 49 |
| Sphere, no file | 27 → 53 | 29 → 43 | 45 → 65 | 23 → 29 | 49 → 67 |
| Cone, no file | 36 → 56 | 40 → 63 | 43 → 66 | 23 → 29 | 54 → 72 |

The predicted time gains less. After scans at 0, 0.5 and 1 h of varied doughs, its middle was off by 36 to 43 min
(median), and by 33 to 39 min with the weight combined. For a tight ball that spreads, 18 % of the doughs doubled
later than the likely range said, and 10 % with the weight. All with the bowl's shape and fresh dough
(`cargo test --release -p proofreader-core starting_volume -- --ignored --nocapture`, about a minute).

Without a bowl file the median error of the predicted time also falls with the weight combined, but more doughs double
later than the likely range says:

| No bowl file, fresh dough | Median error: scan only → combined | Doubled later than the range |
| --- | --- | --- |
| At the wall from the start | 36 → 32 min | 7 → 21 % |
| Ball that stays round | 40 → 30 min | 8 → 14 % |
| Ball that spreads to the wall | 40 → 36 min | 12 → 22 % |
| Tight ball that stays round | 38 → 30 min | 6 → 12 % |
| Tight ball that spreads to the wall | 42 → 36 min | 14 → 21 % |
| Bare counter | 41–42 → 26–27 min | 9 → 11–14 % |

Why it is left out:

- Without a bowl file, and on the bare counter, it makes the rise worse everywhere. Every scan counts
  space under the dough, which cancels out in the rise; a true starting volume removes it from one side only.
  The smaller time error there is no reason to use it. Part of it is only that a second measurement averages out noise:
  with true volumes it also falls, from 38 to 32 min. The rest probably comes from a rise that is measured too large, which moves
  every forecast earlier. The dough is then called ready too soon more often: on the counter, 20 to 22 % double later than the range if they
  had risen by 20 % before the first scan.
- With the bowl's shape it helps while the weight and the scans agree to about 10 %. At 20 % it makes the rise worse for
  three of the five shapes. Dough that rose by 20 % before the first scan does that, and so do scans that all read too
  large, which would otherwise cancel out.
- Neither is known yet: no scan has been checked against a known volume, and the density is from the literature. The dough of
  2026-12-24 (about 1090 g, so about 1.03 L) read 0.95 and 0.79 L in its first two scans, although those include
  the space under it. One bake proves nothing, but it doesn't show agreement within 10 %.

Try again once a scan has been checked against a known volume and the dough's density has been measured. The gain
to expect is mostly for tight balls that sink out to the wall.

### Dough outline

`dough_mask` (`rust/core/src/outline.rs`) finds the dough in one photo, from a point on it. A mask
doesn't prove that there is dough. It is refused if the two sides of its outline hardly differ in
colour and texture. Masks from the photos of 2026-12-24 and from made-up photos without dough:

| Photos | Without this check | With it |
| --- | --- | --- |
| Dough, recordings from 15:06 on (used to choose the limit) | 327 of 334 | 327 of 334 |
| Dough, earlier recordings | 280 of 281 | 280 of 281 |
| Empty bowl on granite | 31 of 31 | 31 of 31 |
| Smooth tan gradients | 30 of 32 | 0 of 32 |
| Grey noise, 640×360 | 55 of 200 | 1 of 200 |
| Grey noise, 160×90 | 90 of 200 | 89 of 200 |
| Coloured noise, 640×360 | 91 of 200 | 91 of 200 |

The noise has independent, uniform values from 0 to 255 in each pixel (and channel, if coloured), from
NumPy's `default_rng` with seeds 0 to 199. Shrinking to the mask's 160×90 averages much of it away, so
grey noise is only refused if it is finer than a mask pixel. The gradients (640×360) go across, down,
diagonally or outwards, both ways, from RGB (225, 190, 140) to 30, 50, 70 or 85 % of it.

These recordings have no tap, so some starting points miss the dough. Of the 8 dough photos without a
mask, 7 have it outside the photo and one on the bowl's glass.

What the check can't do:

- Catch an empty bowl: its edges score from 3.7, and an outline mostly on dough can score 6.9. The
  limit is 2.
- Keep every correct outline: it can refuse dough that differs from its background only in brightness,
  by less than about 8 L\* with a sharp edge, or 12 to 15 L\* with one blurred over 1.5 mask pixels.

Size and shape don't separate the rest either. Asking for 2 % of the photo refuses no empty bowl, and
would refuse dough seen from further away. Asking for 90 % of the convex hull refuses 21 of the 31
empty-bowl masks, but also 44 of the 607 dough masks (some of them wrong outlines). So agreement
between photos has to decide, as in the volume measurement.

A lump of the same colour is cut off if the bridge to it is at most about 4 mask pixels wide (1/40 of
the photo's longer side); a wider one joins it to the dough.

**Still to do: compare phone and desktop.** Plug in the phone with USB debugging on, then in
`analysis/`:

```sh
uv run proofreader-outline-check ~/Proofreader/rec-20261224-*
```

It needs what building the app needs (`docs/BUILDING.md`): `adb`, `cargo-ndk` and the NDK. It runs
`rust/core/examples/outline.rs` on both sides, 20 times on each of 30 photos, and removes its files
from the phone again. With `--desktop-only` it needs no phone and compares two runs on the desktop,
which must be equal. Only 1280×720 photos are used, the size the app takes.

The starting points are the recorded taps. For recordings without one they come from
`analysis/outline-points.csv`: the photo's number, and how far across and down the dough is, as
fractions of the photo. It has 36 points for the photos of 2026-12-24, chosen by eye; add lines for
other recordings.

It counts photos where only one side gives a mask, photos where the masks differ by more than a few
edge pixels, and differing edge pixels in the others. An edge pixel has both dough and background
among the 3×3 pixels around it, in both masks. A few of those are possible, because `exp`, `ln`,
`cbrt` and `powf` come from each system's own maths library. More than 10 % of the outline's length
is too many: rounding flips single pixels, while an outline that moved or grew by one pixel differs
along much of it.

The command fails (exit code 1) if there are photos of the first two kinds, which need a closer look,
or if no photo gave a mask. If any pixel differs, it keeps the masks and says where.

This times the algorithm alone. The time inside the app can differ, because Android may run its
background threads on slower cores.

### When is it ready?

```sh
uv run proofreader-rise --target 100 --check ~/Proofreader/rec-20261224-15*
```

Give it the recordings of one rise, and add its `ready-…` folder if there is one. A ready mark
from before the first scan, or more than 12 hours after the last, is left out. So are recordings of
type *Empty bowl* and *Other*, such as the dough on the bare counter. For dough in a bowl, add
`--bowl` ([above](#the-rise-of-dough-in-a-bowl)). It measures each, fits a growth curve
(`rust/core/src/rise.rs`), and prints the rise now and when it reaches the target, with a likely
range (8 in 10). "May never get there" means that at least 1 in 10 likely curves level off before the target;
"probably never" that more than 9 in 10 do. "Never" is anything beyond 96 hours. An impossible target, time or
temperature stops it, with the reason.

`--check` hides the last scan and forecasts it from the ones before, to show how far off the forecasts
are. The likely times are for the dough's true volume, and the hidden scan has its own error, so
expect about 1 in 4 to miss it, not 1 in 5 (`docs/RISE_RESEARCH.md`).

Temperatures come from the recordings and set the speed (`rust/core/src/warmth.rs`): twice as fast
per 10 °C. Without any, the dough is taken to be at 25 °C. The first guess of the curve and
the effect of temperature are checked against published studies (`docs/RISE_RESEARCH.md`); the
heat-exchange rates are rough estimates.

What a good result looks like: one sharp box (not several offset copies), flat faces, right
angles, and edge lengths close to the ruler measurements. Smearing or doubling means the pose or
intrinsics are being applied wrongly; a box that is the right shape but the wrong size points to
scale error; fuzzy faces show the depth noise we will have to average out.

In Python, for anything more:

```python
from proofreader_analysis.recording import load_recording, frame_points
rec = load_recording("~/Proofreader/rec-20261217-101500")
rec.depth_mm.shape        # (frames, 90, 160) uint16 millimetres, memory-mapped
rec.smooth_mm             # ARCore's smoothed depth, in recordings from app 0.1.23 and older (else None)
rec.frames["tz"]          # camera position over time
rec.notes, rec.meta["depth_mode"], rec.meta["camera"]
rec.frames["pressure_hpa"]  # air pressure, hPa (NaN without a barometer)
rec.snapshot_path(0)      # camera image for frame 0, if one was taken then
pts = frame_points(rec, 0)  # (N, 3) world points from frame 0, via the Rust core
```

## Recording format (version 6)

A folder `rec-<date>-<time>` per recording:

| File | Contents |
| --- | --- |
| `meta.json` | `format_version`, `app_version`, `device`, `started_at` (UTC), `scan_type` (`empty_bowl`, `start_of_rise`, `rising`, `end_of_rise`, `other`), `experiment` (id of the test on the To do screen, `null` if none), `notes`, `dough_weight_g`, `ambient_temp_c`, `bowl_temp_c` and `dough_temp_c` (`null` if not given), `depth_mode` (`automatic` / `raw_depth_only`), `focus_mode` (`auto` / `fixed`), `camera` (`image_width`, `image_height`, `texture_width`, `texture_height`, `fps_min`, `fps_max`, `depth_sensor`, `stereo`, `camera_id`), `smooth_depth`, `snapshot_interval_ms`, `barometer` (sensor name, `null` if none), `depth_width`, `depth_height`, `frame_count`, `dropped_frames`. Written at Stop |
| `meta-start.json` | The same, as known when the recording started: `frame_count` and `dropped_frames` are `null`, and later edits to the notes and measurements are missing. The loader uses it when `meta.json` is missing or cut short, because the app was killed or storage ran out; the frames saved up to about a second before that still load. Older app builds don't write it: they wrote `meta.json` at the start and again at Stop |
| `frames.csv` | One row per saved frame: `index`, `frame_timestamp_ns`, `depth_timestamp_ns`, `smooth_timestamp_ns` (0 = none; always 0 since smoothed depth was dropped), camera-to-world pose `tx, ty, tz` (metres) and `qx, qy, qz, qw`, CPU-image intrinsics `fx, fy, cx, cy` with the `image_width, image_height` they refer to, GPU-texture intrinsics `tex_fx, tex_fy, tex_cx, tex_cy, tex_width, tex_height`, `snapshot` (1 if `snap-<index>.jpg` exists), and `pressure_hpa` (latest barometer reading in hPa; empty if none), `dough_x, dough_y, dough_z` (the tapped spot on the dough in the world frame, metres; empty if not marked or lost) |
| `depth.u16` | Raw depth images back to back, `depth_height` × `depth_width` each, little-endian uint16 **millimetres**, 0 = no measurement |
| `confidence.u8` | Matching confidence images, uint8, 0 (none) to 255 (high) |
| `depth_smooth.u16` | Only if `smooth_depth` (older app builds): ARCore's smoothed depth, same layout; all zeros for a frame without it |
| `snap-NNNNNN.jpg` | Camera (CPU) image taken with frame NNNNNN, about once per second, in the sensor's landscape orientation |

A folder `ready-<date>-<time>` holds only `ready.json`, the moment the user judged the dough ready:
`format_version`, `app_version`, `ready_at` (UTC), `experiment`, `dough_weight_g`, the three temperatures and
`notes`.

If the app was killed or storage ran out, `frames.csv` and the image files can end anywhere, even in
the middle of a number or a pixel, and each at a different frame. The loader keeps the frames that are
complete in all of them, and refuses the recording only if there are none. A last CSV line without
its line break is not complete.

`meta-start.json` did not need a new version: a finished recording's `meta.json` is the same as before.

Versions 1 to 5 (earlier app builds) lack the later fields and files; the Python loader reads all
six.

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
  CPU image's (as before 2026-12-24) is wrong when the image is 16:9 and the texture 4:3. To check,
  we projected each depth image into the one 10 frames later and compared the depths. The median
  difference fell from 7.0 to 1.1 mm in `rec-20261224-141627` and from 9.2 to 1.9 mm in
  `rec-20261224-141703` (all pixels with a confidence of at least 1, in the longest part without a
  tracking jump). Version 1 recordings
  have no texture intrinsics; for their 640×480 image, the centre crop in `Intrinsics::scaled`
  gives the same result.
- The depth overlay uses the camera texture's coordinates; if the tint looks shifted or rotated
  relative to the image, only the on-screen overlay is affected, not the recorded data.
