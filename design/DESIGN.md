# Proofreader: design spec

A personal Android app that tells you when bread dough is done rising. You scan the dough with the phone's depth camera, and the app measures percent rise against the start, fits a growth model and alerts you when the dough should be ready. It learns what "ready" means from your own bakes.

This document records the current decisions: the design phase (December 2026), updated after the first tests on real dough (2026-12-24). Those showed roughly how repeatable a scan is. Volumes have not been checked against a known one yet, and neither has the forecast. The screens in `screens/` are mockups with illustrative numbers; later decisions overtake some of them (see [Mockups](#mockups)).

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
- Headings are never smaller than the text below them: titles 28, section headings 20, body 16. (The mockups use 13 for section headings; this wins.)
- Follows the phone's light/dark setting (see `mono-light`).
- Always upright: the screen doesn't turn when the phone is held sideways to scan.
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
4. **New Recipe**: name, target rise (default 100%, used until the app has learned from bakes), container, ingredients. A saved recipe shows a history icon → past bakes.
5. **+ menu** (fans out): add ingredient, container, scan dough, save.
6. **Ingredients**: **flour, water, salt, leaven, sugar, fat, milk and eggs**. Leaven opens a second menu: instant, active dry, fresh, sourdough starter. Then a weight keypad (grams).
7. **Container**: list of saved containers, Free-form, and + to measure a new one: weigh water into it, type its sizes, or scan it empty (see [Measurement](#measurement)). It can also be skipped. A new container is named once and reused until deleted.
8. **Scan dough**: tap the dough, so the app knows which object it is. Then a live 3D mesh builds up like fingerprint enrollment, with "Slower"/"Faster" hints. It finishes by itself when it has seen enough of the way round, however long that takes; no stop button. If you can't reach the back, it pauses, asks you to turn the bowl, and continues. A bake starts with **two scans**. Unusable scans are blocked ("garbage in, garbage out"). A persistent problem shows what to fix (e.g. surface detail low → dust with flour).
9. **Dough weight** (first scan of a bake only): optional.
10. **Dough temperature**: asked after every scan, but only once for the two at the start; optional (Skip). Values filled automatically show their source (e.g. "Kitchen Temperature" from Home Assistant). Manually typed values show no source.
11. **Mixing time** (first scan of a bake only): when the dough was mixed, so the model knows the head start. Sourdough also asks when the starter was fed.
12. **Estimate and graph**: current rise %, uncertainty band, peak and target lines, time until ready as a range or "not sure yet", elapsed time, dough and kitchen temperatures, and a "Check in" countdown. Home and settings icons at the top. + menu: Timer, Measure (scan again), Dough is ready, Finish.
13. **Check timer**: reminds you to scan again; the app can suggest the best time.
14. **Dough is ready**: marks the moment you judge the dough ready. The app learns from it.
15. **Finish**: saves the bake to the recipe's history, with Undo.
16. **Rate the bake**: once it is baked, rate it **under / right / over** proofed. Until then the recipe keeps asking; you can also rate it from past bakes.

## Measurement

- ARCore Depth / Raw Depth API. Record depth, confidence, camera pose and intrinsics over a sweep around the vessel, then fuse into a mesh.
- Percent rise = ΔV / V₀. The camera only sees the top of the dough. In a bowl, the hidden underside comes from the bowl's shape, measured once and saved. Ways to get it:
  - **Weigh water** into the bowl in steps and measure the depth each time (1 g = 1 mL). The most trustworthy.
  - **Type its sizes** from a ruler: rim width, depth, base width.
  - **Scan it empty.** May fail on shiny steel or glass.
  - **Pick a saved bowl.**
  Dough that doesn't reach the wall yet has hidden air under its edge. That is estimated, and shown as a range.
- Without a bowl's shape, and for **free-form dough**, the counter around it is the reference surface. In a bowl that counts the gap under the dough as dough.
- **Two scans at the start**, because every later rise is relative to the starting volume. One scan is off by about 8 % on average (estimated from only two pairs of scans, 2026-12-24).
- **Dough weight** is a cross-check on the starting volume: fresh dough holds little gas, so weight divided by its density (about 1.06 kg/L, from published studies) gives the volume. The analysis tools warn if a scan doesn't fit it. It doesn't replace the scanned starting volume: in simulations that only helps with a known bowl, and if scans and density are right to about 10 %, which is still to be measured ([docs/SPIKE.md](../docs/SPIKE.md#the-doughs-weight)).
- A scan is complete when enough of the way round has been seen, not after a set time. The bowl must stand still while recording, so it may only be turned while the scan is paused. Joining the halves is still to be tested (issue #34).
- The user's tap on the dough tells the app which object to measure.
- The app must say when it cannot measure reliably rather than guess.

## Model

- Rise curve: start with a **Gompertz** growth curve (the mockups drew a logistic).
- Temperature: time-warp the curve with **Q10 = 2** (twice as fast per 10 °C, no faster above 38 °C). Published values for yeast outside dough are 2.0–2.4; to be learned from bakes. Dough, bowl and air exchange heat, each at a rate proportional to their difference (an approximation).
- Fit: weigh a grid of curves by how well each fits the scans and how plausible it was beforehand (more reliable than least squares with only a few scans). The spread of the likely curves gives the uncertainty band and the time range.
- First guess: from **published research** ([docs/RISE_RESEARCH.md](../docs/RISE_RESEARCH.md)), then from **past bakes of the same recipe** (same ingredients and amounts).
- **What "ready" means** is learned: the rise at each "Dough is ready" mark, corrected by the under / right / over rating. The target rise (default 100 %) is the starting point until there are such bakes.
- Show a **range**, or **"not sure yet"** when the range is too wide to be useful. Never a single exact time.
- Show both **peak** and **target** rise.
- "Suggest the best time" for the next scan: the time whose measurement would most reduce uncertainty in the time to target.
- Alert when the dough should be ready.

What feeds the estimate, strongest first: scans and timestamps; dough and kitchen temperature; mixing time / starter feed time; the bowl's shape and dough weight (starting volume); past bakes of the same recipe, with ready marks and ratings; ingredients (first guess). Name and timers are convenience.

### Ingredients (planned)

The estimate doesn't use ingredients yet (issue #37). The plan:

1. Save each bake's ingredients as amounts, and express them as a percentage of the flour.
2. Start from past bakes of the same recipe, if there are any.
3. Otherwise scale the published rate: faster with more yeast, slightly slower with more salt, slower with much sugar (above about 6 %; below that, studies disagree). Keep the range wide: yeast alone doesn't explain the differences between studies. Sourdough needs its own first guess.
4. Fat, milk and eggs: only record them until there is evidence for a number.

## Decided against

- Makes (loaves per batch) field.
- Ending a scan after a fixed time.
- A "Stop and check" button on the capture screen.
- Using the phone's thermometer (the Pixel 11 Pro has none).

## Open risks

1. **Can the Pixel's depth data measure dough volume well enough?** This is still the riskiest assumption. Repeatability is roughly known (about 8 % per scan); correctness isn't (issue #15).
2. The hidden underside of dough in a bowl (issue #28), and whether shiny steel can be scanned at all.
3. Joining two halves of a scan after turning the bowl (issue #34).
4. The first guess and Q10 come from lab doughs and liquid yeast cultures, not home baking. The heat-exchange rates are rough estimates.
5. How many marked and rated bakes it takes to learn "ready".
6. Free-form accuracy against the counter plane.

## Mockups

The mockups are not redrawn. Where they differ, this document wins:

- **06, 14, 27, 29** (New Recipe), **08** (ingredients): no sugar, fat, milk or eggs.
- **11, 12, 13** (container): scanning is the only way to measure one.
- **15, 16, 21, 24** (scan dough): no tap on the dough, no pause to turn the bowl, no second scan at the start.
- **16, 17, 28** (after the first scan): no dough weight.
- **23, 25, 26, 34** (estimate, home): one exact time instead of a range. No screen shows "not sure yet".
- **20** (graph menu): no "Dough is ready".
- **33, 35** (bake finished, past bakes): no rating.

## To do screen

Development screens in the app, for the tests the owner runs. They are not part of the design above.

- **Settings > To do** lists the tests, each with how far it is: the running one first, finished ones last. Tapping one opens its own screen, at the step in progress.
- A test's screen has the sections **Goal**, **Requirements** and **Instructions**, and a **Start** button that goes to the scan page.
- Steps are ticked one by one. The phone ticks a step itself where it can tell reliably; the user can always override it.

## Plan

1. **Feasibility spike** (first): a bare Kotlin app that sweeps around a bowl, records raw depth, confidence, pose and intrinsics, estimates fill volume, and exports the raw data. Compare the scanned volume against a known volume (e.g. water by weight in the bowl).
   The app is also used to run the tests on real dough, from Settings > To do.
2. Volume pipeline (container + dough).
3. Curve fit and alerts.
4. Styled UI from these mockups.
