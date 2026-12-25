# Proofreader

Personal Android app (Kotlin) that measures bread dough rise with the phone's depth camera and predicts when the dough is ready. It learns what "ready" means from the owner's bakes. Not for distribution.

## Read first

- `design/DESIGN.md`: decisions, measurement approach, model, and what was decided against.
- `design/flow/screen-flow.md`: every screen and transition (Mermaid).
- `design/screens/png/`: screenshots of each mockup, numbered in first-run order. `design/screens/html/` has the same screens as plain HTML (open `index.html`); `design/screens/source/` has the original design-canvas files.
- `design/icon/proofreader-icon.svg`: the app icon.

## Working with the owner

- Ask clarifying questions before giving answers or making significant choices.
- Technical depth is welcome: he is an electrical engineer focused on control theory (master's, 10+ years in industry). He is not an Android developer, so teach how things work and how to build and install them.
- He develops on Bazzite (Fedora Atomic: read-only OS image, no apt; install tools under home, not with rpm-ostree), and also on Windows and Ubuntu, in VSCode, without Android Studio. Builds run on GitHub Actions; he sideloads the APK onto a Pixel 11 Pro.
- Requirements beyond the design: fast cold start, responsive UI, stable and robust.

## Repository layout

- `rust/core`: all measurement and model algorithms. Pure Rust, `#![forbid(unsafe_code)]`, no panics on bad input (return `CoreError`). New algorithms go here, never in Kotlin or Python, so the phone and offline analysis run identical code.
- `rust/ffi` (uniffi → Kotlin) and `rust/py` (PyO3 → Python `proofreader_core`): thin wrappers only. Update `rust/py/proofreader_core.pyi` when the Python API changes.
- `rustcore/`: Gradle module that cross-compiles `rust/ffi` with cargo-ndk and generates the Kotlin bindings. Keep generated code out of `app/` (the app compiles with warnings as errors).
- `app/`: Kotlin + Jetpack Compose. Nothing heavy in `ProofreaderApp.onCreate` or on the main thread (cold start and responsiveness are requirements).
- `baselineprofile/`: startup benchmark and baseline-profile generator (needs a phone).
- `analysis/`: uv project for offline experiments; wraps `proofreader_core` for numpy.
- `docs/`: BUILDING.md, TOOLING.md, PERFORMANCE.md, SPIKE.md, RISE_RESEARCH.md.

## Commands

- Rust (in `rust/`): `cargo fmt --all`, `cargo clippy --workspace --all-targets -- -D warnings`, `cargo test --workspace --exclude proofreader-py`, `cargo deny check`.
- Python (in `analysis/`): `uv sync`, `uv run ruff format`, `uv run ruff check`, `uv run mypy`, `uv run pytest`.
- Android: `./gradlew spotlessApply :app:detekt :app:lint :rustcore:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug`; `./gradlew :app:installDebug` to install on a connected phone.
- CI (`.github/workflows/ci.yml`) runs all of the above; keep it green. Pin new GitHub Actions to a commit SHA.
- Versions: `gradle/libs.versions.toml`, `rust/Cargo.toml`, `rust/rust-toolchain.toml`, `analysis/pyproject.toml`.
- On this Bazzite (Silverblue) machine, export `CARGO_HOME=/var/home/andrew/.cargo` or uniffi-bindgen fails to build.

## Current step

Feasibility spike (end of `design/DESIGN.md`), before any styled UI. The app records raw depth, confidence, pose and intrinsics (`docs/SPIKE.md`, format v6: v2 added notes, capture-setting switches, smoothed depth and camera snapshots; v3 barometer pressure and stereo/camera id; v4 adds scan type, dough weight and temperature, and the tapped spot on the dough; v5 adds air and bowl temperatures, and a "ready" mark in its own folder; v6 adds the experiment id); the capture setup is now fixed, chosen from the first dough recordings; `analysis/` loads recordings and makes point clouds. Owner chose: rigid object of known volume first, then real dough; recordings come off the phone with `adb pull`. `DoughScan` in `rust/core` measures the dough above the counter (`uv run proofreader-volume`); `Bowl` takes off the space under it, given the bowl's measured shape (`--bowl`, not yet tried on a real bowl). `estimate_rise` predicts when the dough is ready (`uv run proofreader-rise`). The tests for the owner to run are on the app's To do screen, under Settings (`ui/Experiment.kt`). Next: check the volume against a known one, and measure the owner's bowl.
