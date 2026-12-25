# Proofreader

An Android app that tells you when bread dough is done rising. You scan the dough with the phone's
depth camera, and the app measures percent rise against the start, fits a growth model and alerts
you when the dough should be ready. It learns what "ready" means from your own bakes.
Personal project, sideloaded onto a Pixel; not on the Play Store.

| Path | What it is |
| --- | --- |
| `design/` | Design spec, screen flow, mockups and icon. Start with `design/DESIGN.md`. |
| `rust/` | Measurement and model algorithms in Rust, shared by the app and the analysis tools |
| `app/`, `rustcore/` | The Android app (Kotlin, Jetpack Compose) and its Rust bindings |
| `baselineprofile/` | Cold-start benchmark and baseline-profile generator |
| `analysis/` | Python package for offline experiments, calling the same Rust code |
| `docs/` | How to build and install, the checks CI runs, performance and profiling |

- [Building and installing](docs/BUILDING.md)
- [Checks and tools](docs/TOOLING.md)
- [Performance and robustness](docs/PERFORMANCE.md)
- [Feasibility spike: recording and analysing depth](docs/SPIKE.md)

Status: feasibility spike. The app records raw depth for offline analysis
([docs/SPIKE.md](docs/SPIKE.md)).
