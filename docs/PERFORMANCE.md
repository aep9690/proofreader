# Performance and robustness

Requirements: cold-starts quickly, stays responsive, is stable and robust.

## Cold start

A *cold start* is launching the app when its process is not running: Android forks a process,
loads the APK, creates `ProofreaderApp`, then `MainActivity`, then draws the first frame. What we do:

- **Nothing heavy before the first frame.** `ProofreaderApp.onCreate` only enables StrictMode in
  debug builds. No dependency-injection framework, no eager initialisers.
- **Rust loads lazily, off the UI thread.** The generated bindings load `libproofreader_ffi.so` on
  first use; `loadCore()` makes that first use happen on `Dispatchers.Default` after the first frame.
- **Black window from the first frame** (`Theme.Proofreader`), so there is no white flash.
- **R8** shrinks and optimises release builds: less code to load and verify.
- **Baseline profile.** Android normally interprets/JIT-compiles code the first times it runs. A
  baseline profile lists the code used at startup, and `profileinstaller` has it compiled ahead of
  time when the app is installed. Google reports about 30 % faster code execution from the first launch.
- **`reportFullyDrawn`** (`ReportDrawnWhen` in `MainActivity`) marks when the screen is actually
  usable, so we measure *time to full display* (TTFD), not just the first frame (TTID).

### Measuring it

Quick check on the phone (release build installed):

```sh
adb shell am force-stop io.github.aep9690.proofreader
adb shell am start -W -n io.github.aep9690.proofreader/.MainActivity   # prints TotalTime in ms
```

Proper benchmark (10 cold starts, with and without the baseline profile, phone connected):

```sh
./gradlew :baselineprofile:connectedCheck
# results: baselineprofile/build/outputs/connected_android_test_additional_output/
```

Each iteration also saves a Perfetto trace you can open at <https://ui.perfetto.dev>.

### Generating the baseline profile

With the phone connected:

```sh
./gradlew :app:generateReleaseBaselineProfile
git add app/src/release/generated/baselineProfiles/
```

Regenerate after significant UI changes. It is not done in CI because it needs a real device for
representative results.

## Responsiveness

- The UI thread only draws. Scans, fusion and model fits run on `Dispatchers.Default` (Kotlin
  coroutines), calling Rust.
- StrictMode (debug builds) flashes the screen red and logs on disk or network access from the UI
  thread, so such mistakes show up during development. (It does not crash the app: ARCore and the
  GPU driver do some I/O on the main thread themselves.)
- Compose recomposition: build with `./gradlew :app:assembleRelease -PcomposeReports` and read
  `app/build/compose-reports/` to see which composables cannot skip recomposition.

## Profiling

| What | Tool | How |
| --- | --- | --- |
| Whole system timeline: frames, threads, CPU, our trace sections | **Perfetto** | Developer options → *System Tracing*, or `adb shell perfetto …`; open at ui.perfetto.dev. Code marked with `trace("Name") { … }` (androidx.tracing) appears as named slices. |
| Native (Rust) CPU hot spots on the phone | **simpleperf** (in the NDK) | `$ANDROID_HOME/ndk/<version>/simpleperf/app_profiler.py -p io.github.aep9690.proofreader`, then `report_html.py`. The manifest's `<profileable android:shell="true"/>` allows this on release builds; Rust keeps line tables for symbols. |
| Rust algorithm speed on the computer | **criterion** | `cargo bench -p proofreader-core`; compares against the previous run and reports regressions. |
| Rust CPU profile on the computer | **perf** + flamegraph | `cargo build --profile profiling`, then `perf record`/`cargo flamegraph`. |
| Python analysis | **py-spy** | `uvx py-spy record -o profile.svg -- uv run python script.py` |
| Startup | Macrobenchmark | see above |

## Robustness

- **Rust core never panics on bad input.** Every fallible function returns a `Result`; clippy
  flags `unwrap`, `expect`, `panic!` and unchecked indexing in library code.
- **Property tests** (proptest in Rust, Hypothesis in Python) feed random grids, including NaN,
  infinities and mismatched sizes, and check invariants such as "volume is never negative" and
  "raising the surface never lowers the volume".
- **Panics do not crash the app.** The release profile keeps `panic = "unwind"`; uniffi turns a
  Rust panic into a Kotlin exception, and `loadCore()` turns any load failure into an on-screen
  error state instead of a crash.
- **Overflow checks stay on in release Rust builds.**
- **"Garbage in, garbage out"**: algorithms report coverage and refuse to estimate when too little
  data is valid (`CoreError::NoValidCells`), so the app can tell the user what to fix instead of
  guessing.
