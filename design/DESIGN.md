# Proofreader: design spec

A personal Android app that tells you when bread dough is done rising. You scan the dough with the phone's depth camera, and the app measures percent rise against the first scan, fits a growth model and alerts you at your target rise.

This document records the decisions made during the design phase (December 2026). The screens in `screens/` are mockups with illustrative numbers; nothing has been validated on real dough yet.

## Constraints

- Personal use only. Not for sale or the Play Store. Sideloaded.
- Target device: Pixel 11 Pro (supports the ARCore Depth API; has **no** ambient thermometer).
- Built by GitHub Actions (release APK as a short-lived build artifact and, from main, a GitHub Release), signed with a consistent key stored as a repo secret so updates install over each other.
- Owner's computers: Windows and Ubuntu.
- Owner wants to learn: explain how things work and how to build them, not just produce code.

## Visual design

- Stark monochrome: black background, white text, grey `#3a3a3a` dividers, secondary text `#a3a3a3`.
- One accent: orange **`#ff5a1f`**, for primary actions, live values and highlights.
- Font: Space Grotesk (400/500/700). The screenshots in `screens/png` fell back to a system sans because fonts could not be fetched while rendering; `screens/source` and `screens/html` reference the real font.
- Follows the phone's light/dark setting (see `mono-light`).
- Screen transitions: forward slides in from the right; back slides out to the right.
- Pop-up (+) menus fan circles out with an underdamped spring: second-order step response, ζ = 0.6, ωn = 18 rad/s, 35 ms stagger between circles.
- Phone frame in mockups: 390 × 844 pt, 40/24/24 padding. Primary button 60 px tall; keypad keys 48 px.
- Keypads: built-in numeric keypad for weights, temperatures and times (no system keyboard), except for naming things.

## Icon and name

- Name: **Proofreader**.
- Icon: scored dough inside a large magnifying lens (`icon/proofreader-icon.svg`). Turn it into an Android adaptive icon (foreground/background layers) plus a monochrome layer for themed icons.

## Main flow

See `flow/screen-flow.md` for the full diagram. Numbered screens in `screens/png` follow the first-run path.

1. **Recipes (home)**: in-progress bake pinned at top in an orange-bordered card; saved recipes below with last-bake summary. Swipe to delete, with Undo.
2. **Settings**: °F/°C, temperature sources (Home Assistant, weather), reminder to add temperature, check-timer options.
3. **Home Assistant setup**: discover via zeroconf, sign in with HA's OAuth2/IndieAuth flow, then pick a temperature sensor.
4. **New Recipe**: name, target rise (default 100%), container, ingredients. A saved recipe shows a history icon → past bakes.
5. **+ menu** (fans out): add ingredient, container, scan dough, save.
6. **Ingredients**: only **flour, water, salt and leaven**. Leaven opens a second menu: instant, active dry, fresh, sourdough starter. Then a weight keypad (grams).
7. **Container**: list of saved containers (with scan date), Free-form, and + to scan a new one. A new scan is named once and reused until deleted.
8. **Scan dough**: live 3D mesh builds up like fingerprint enrollment, with "Slower"/"Faster" hints. Finishes by itself when it has enough data; no stop button. Unusable scans are blocked ("garbage in, garbage out"). A persistent problem shows what to fix (e.g. surface detail low → dust with flour).
9. **Dough temperature**: asked right after every scan; optional (Skip). Values filled automatically show their source (e.g. "Kitchen Temperature" from Home Assistant). Manually typed values show no source.
10. **Mixing time** (first scan of a bake only): when the dough was mixed, so the model knows the head start. Sourdough also asks when the starter was fed.
11. **Estimate and graph**: current rise %, uncertainty band, peak and target lines, time to target as a range, elapsed time, dough and kitchen temperatures, and a "Check in" countdown. Home and settings icons at the top. + menu: Timer, Measure (scan again), Finish.
12. **Check timer**: reminds you to scan again; the app can suggest the best time.
13. **Finish**: saves the bake to the recipe's history, with Undo. No under/over-proofed rating.

## Measurement

- ARCore Depth / Raw Depth API. Record depth, confidence, camera pose and intrinsics over a sweep around the vessel, then fuse into a mesh.
- Percent rise = ΔV / V₀. The camera only sees the top surface, so the dough's volume comes from the gap between the dough surface and the **empty-container scan**, which is required. Containers are scanned once and saved.
- **Free-form dough** skips the container scan; the counter plane around the dough is the reference surface.
- The app must say when it cannot measure reliably rather than guess.

## Model

- Rise curve: start with a **Gompertz** growth curve (the mockups drew a logistic).
- Temperature: time-warp the curve with a **Q10 ≈ 2** factor (unverified for dough; treat as a parameter to learn). Dough temperature follows kitchen temperature through a first-order lag (an approximation).
- Fit: weigh a grid of curves by how well each fits the scans and how plausible it was beforehand (more reliable than least squares with only a few scans). The spread of the likely curves gives the uncertainty band and the target-time range. The first guess comes from **past bakes of the same recipe** (same ingredients and amounts); until there are any, from a vague general one.
- Show both **peak** and **target** rise.
- "Suggest the best time" for the next scan: the time whose measurement would most reduce uncertainty in the time to target.
- Alert when the estimate reaches the target rise.

What feeds the estimate, strongest first: scans and timestamps; dough and kitchen temperature; mixing time / starter feed time; container scan (starting volume); leaven type and amount (first guess); past bakes of the same recipe (better first guess). Name, timers and history are convenience.

## Decided against

- Container type and dimensions entry (replaced by the required container scan).
- Makes (loaves per batch) and dough mass fields.
- Ingredients beyond flour, water, salt and leaven (sugar, fat, milk, eggs). Known limitation: enriched doughs rise more slowly, which the same-recipe history can partly learn.
- Under / just right / over rating when finishing a bake.
- A "Stop and check" button on the capture screen.
- Using the phone's thermometer (the Pixel 11 Pro has none).

## Open risks

1. **Can the Pixel's depth data measure dough volume well enough?** This is the riskiest assumption and is untested.
2. Q10 and thermal-lag values for dough.
3. Free-form accuracy against the counter plane.

## Plan

1. **Feasibility spike** (first): a bare Kotlin app that sweeps around a bowl, records raw depth, confidence, pose and intrinsics, estimates fill volume, and exports the raw data. Compare the scanned volume against a known volume (e.g. water by weight in the bowl).
2. Volume pipeline (container + dough).
3. Curve fit and alerts.
4. Styled UI from these mockups.
