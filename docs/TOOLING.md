# Checks and tools

Every check below runs in CI on each push and pull request (`.github/workflows/`). The same
commands run locally; `.vscode/tasks.json` has them as VSCode tasks.

## Rust (`rust/`)

| Tool | What it catches | Run locally |
| --- | --- | --- |
| rustfmt | Formatting | `cargo fmt --all` |
| clippy | Likely bugs, slow patterns, unidiomatic code. Workspace lints in `rust/Cargo.toml`: `pedantic` on, and **`unwrap`/`expect`/`panic`/unchecked indexing are flagged in library code** so failures return `Result` instead of crashing the app. CI treats every warning as an error. | `cargo clippy --workspace --all-targets -- -D warnings` |
| cargo test | Unit tests, and **property tests** (proptest) that throw thousands of random inputs, including NaN and infinities, at each algorithm and check invariants | `cargo test --workspace --exclude proofreader-py` |
| rustdoc | Broken doc links; `missing_docs` lint requires docs on public items | `cargo doc --workspace --no-deps --open` |
| criterion | Benchmarks with statistics (detects regressions between runs) | `cargo bench -p proofreader-core` → `rust/target/criterion/report/index.html` |
| cargo-deny | Dependencies with RustSec security advisories, disallowed licences, unknown sources (`rust/deny.toml`) | `cargo deny check` |

Compiler settings (`rust/Cargo.toml`, `[profile.release]`): full optimisation with fat LTO and one
codegen unit; integer overflow checks kept on in release; `panic = "unwind"` so a Rust panic
becomes a Kotlin/Python exception instead of killing the app; line tables kept for profilers.
`cargo build --profile profiling` adds full debug info.

## Kotlin / Android

| Tool | What it catches | Run locally |
| --- | --- | --- |
| ktlint (via Spotless) | Formatting and style (`.editorconfig`) | `./gradlew spotlessCheck` / `spotlessApply` to fix |
| detekt | Static analysis: complexity, likely bugs, performance, plus Compose-specific rules (`config/detekt/detekt.yml`) | `./gradlew :app:detekt` |
| Android Lint | Android-specific correctness, performance, security, accessibility, API-level misuse. All checks on, warnings are errors | `./gradlew :app:lint` → `app/build/reports/lint-results-debug.html` |
| Kotlin compiler | `allWarningsAsErrors = true` in `app/build.gradle.kts` (generated bindings live in `:rustcore`, which is exempt) | any build |
| JUnit (JVM) | `:rustcore` tests call the real Rust library through the generated Kotlin bindings, on your computer | `./gradlew :rustcore:testDebugUnitTest :app:testDebugUnitTest` |
| StrictMode | Debug builds flash red and log on disk/network access from the UI thread, and log leaked resources | automatic in debug builds |
| Dokka | API documentation from KDoc comments | `./gradlew :app:dokkaGenerate` → `app/build/dokka/html` |

## Python (`analysis/`)

| Tool | What it catches | Run locally |
| --- | --- | --- |
| ruff format / ruff check | Formatting; lint rules incl. bugbear, bandit security checks, numpy deprecations, docstrings, annotations | `uv run ruff format`, `uv run ruff check --fix` |
| mypy (strict) | Type errors; the Rust module has stubs in `rust/py/proofreader_core.pyi` | `uv run mypy` |
| pytest + Hypothesis | Tests, including a property test that checks the Rust core against an independent numpy implementation | `uv run pytest` |
| pip-audit | Python dependencies with known vulnerabilities | `uv run pip-audit --skip-editable` |

## Security and supply chain

| Tool | Where | What it does |
| --- | --- | --- |
| CodeQL | `.github/workflows/codeql.yml` | Semantic security analysis of Kotlin, Rust, Python and the workflows themselves. Weekly and on every push. Results: GitHub → *Security* → *Code scanning*. |
| Android Lint SARIF | CI `android` job | Lint findings also appear under *Code scanning*. |
| Dependency review | `.github/workflows/dependency-review.yml` | Fails a pull request that adds a dependency with a known vulnerability. |
| Dependabot | `.github/dependabot.yml` | Weekly grouped PRs updating Gradle, Cargo, uv and Actions dependencies. |
| cargo-deny, pip-audit | CI | See above. |
| zizmor | CI `workflows` job | Audits the GitHub Actions workflows for injection, over-broad permissions, credential leaks. |
| Pinned actions | all workflows | Third-party actions are pinned to a commit SHA, so a re-tagged release cannot change what runs. |
| Secret scanning + push protection | GitHub repository setting | Already enabled; blocks pushes containing credentials. |

Repository settings worth enabling (Settings → Code security): **Dependabot security updates**
(automatic PRs for vulnerable dependencies; currently off) and a branch ruleset on `main` that
requires the CI checks to pass before merging.
