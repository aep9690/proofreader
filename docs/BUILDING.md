# Building and installing Proofreader

You do not need Android Studio. Everything builds from the command line, and VSCode is the editor.
CI (GitHub Actions) builds every push, so you can also just download the APK it produces.

## How the pieces fit

```
rust/core      Algorithms (volume, later the growth-curve fit). Pure Rust, no platform code.
rust/ffi       Thin wrapper that uniffi turns into a Kotlin API.        ──► Android app
rust/py        Thin wrapper that PyO3 turns into a Python module.       ──► analysis/
rustcore/      Gradle module: cross-compiles rust/ffi for the phone and generates the Kotlin bindings.
app/           The Android app (Kotlin, Jetpack Compose).
baselineprofile/  Cold-start benchmark and baseline-profile generator (runs on the phone).
analysis/      Python package for offline experiments on recorded scans.
```

The same `rust/core` code is compiled three ways: for the phone's ARM CPU (into the APK), for
your computer as a Python extension (for `analysis/`), and for your computer as a plain library
(so Kotlin unit tests can call it without a phone). An algorithm you tune in a notebook is the one
that ships.

### What happens on `./gradlew :app:assembleDebug`

1. **Gradle** reads `settings.gradle.kts` (the list of modules) and each module's `build.gradle.kts`.
   Versions of every library and plugin live in `gradle/libs.versions.toml`.
2. `:rustcore:cargoNdkBuild` runs **cargo-ndk**, which calls `cargo build --release` for each
   Android CPU (`arm64-v8a` for the Pixel, `x86_64` for emulators) using the NDK's compilers.
   Output: `libproofreader_ffi.so` per CPU.
3. `:rustcore:uniffiBindgen` builds the same crate for your computer and runs **uniffi-bindgen**,
   which reads the exported functions from the library and writes Kotlin source
   (`rustcore/build/generated/uniffi/`). At runtime that Kotlin calls into the `.so` through **JNA**.
4. The **Kotlin compiler** (with the Compose compiler plugin) compiles `app/` and the generated code.
5. **D8** converts JVM bytecode to Android's DEX format. In release builds, **R8** first shrinks and
   optimises it (rules in `app/proguard-rules.pro` and `rustcore/consumer-rules.pro`).
6. The APK is zipped, aligned and signed: `app/build/outputs/apk/debug/app-debug.apk`.

Gradle skips any step whose inputs have not changed, so a second build takes seconds.

## One-time setup

Versions below match CI. Newer patch versions are fine.

### Bazzite (and other Fedora Atomic systems)

Bazzite's system image is read-only and has no `apt`. Rather than layering packages with
`rpm-ostree` (which needs a reboot and complicates OS updates), install every tool under your home
directory. Nothing below needs `sudo`.

```sh
# Java 21: Eclipse Temurin tarball (https://adoptium.net/temurin/releases/?version=21, Linux x64 JDK)
mkdir -p ~/.local/share/jdk
tar -xzf OpenJDK21U-jdk_x64_linux_hotspot_*.tar.gz -C ~/.local/share/jdk

# Android command-line tools: download "Command line tools only" (Linux) from
# https://developer.android.com/studio#command-line-tools-only, then:
mkdir -p ~/Android/Sdk/cmdline-tools
unzip commandlinetools-linux-*_latest.zip -d ~/Android/Sdk/cmdline-tools
mv ~/Android/Sdk/cmdline-tools/cmdline-tools ~/Android/Sdk/cmdline-tools/latest

# Rust, without letting the installer edit your shell files (you add PATH below)
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --no-modify-path

# uv (installs to ~/.local/bin, already on PATH)
curl -LsSf https://astral.sh/uv/install.sh | UV_NO_MODIFY_PATH=1 sh
```

Add to `~/.zshrc` (adjust the JDK folder name to the version you unpacked), then open a new terminal:

```sh
export JAVA_HOME=/var/home/$USER/.local/share/jdk/jdk-21.0.13.1+2
export ANDROID_HOME=/var/home/$USER/Android/Sdk
# Use the real path, not /home: on Atomic Fedora /home is a symlink to /var/home, and uniffi's
# code generator then fails with "couldn't read …askama.toml".
export CARGO_HOME=/var/home/$USER/.cargo
export PATH=$JAVA_HOME/bin:$CARGO_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH
```

Then, in the new terminal:

```sh
# `android sdk` replaced `sdkmanager` in command-line tools 24. It shows the SDK licence terms on
# first use; there is no separate --licenses step. --no-metrics turns off Google's usage metrics.
android --no-metrics sdk install platform-tools platforms/android-37.2 build-tools/37.0.0 ndk/30.0.16248370
cargo install --locked cargo-ndk cargo-deny
```

Notes:

- **`adb devices` says "no permissions":** the image has no udev rule for your phone. Use wireless
  debugging (below), which needs no USB permissions, or install `android-udev-rules` with
  `rpm-ostree install android-udev-rules` and reboot.
- **An older `adb`:** if you already have one elsewhere (for example `~/Android/platform-tools`),
  make sure the one from `$ANDROID_HOME/platform-tools` comes first on `PATH`, or remove the old
  one. Two different adb versions keep killing each other's server.
- **Alternative:** a Distrobox Ubuntu container (`distrobox create -i ubuntu:24.04`) lets you follow
  the Ubuntu steps unchanged, at the cost of a second environment to keep track of. VSCode and the
  phone connection are simpler on the host, so the home-directory install above is recommended.

### Ubuntu

```sh
# Java 21 (Gradle and the Android tools run on it)
sudo apt install openjdk-21-jdk

# Android command-line tools: download "Command line tools only" from
# https://developer.android.com/studio#command-line-tools-only and unzip so that this path exists:
#   ~/Android/Sdk/cmdline-tools/latest/bin/android
export ANDROID_HOME=~/Android/Sdk              # add to ~/.profile
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH
# `android sdk` replaced `sdkmanager` in command-line tools 24. It shows the SDK licence terms on
# first use; there is no separate --licenses step. --no-metrics turns off Google's usage metrics.
android --no-metrics sdk install platform-tools platforms/android-37.2 build-tools/37.0.0 ndk/30.0.16248370

# Rust (rust/rust-toolchain.toml pins the exact version; rustup installs it on first use)
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
cargo install --locked cargo-ndk cargo-deny

# uv (Python project manager; installs Python itself as needed)
curl -LsSf https://astral.sh/uv/install.sh | sh
```

### Windows

- Java 21: `winget install EclipseAdoptium.Temurin.21.JDK`
- Android command-line tools: unzip to `%LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest`, set
  `ANDROID_HOME` to `%LOCALAPPDATA%\Android\Sdk`, then run the same `android sdk install` command.
- Rust: `winget install Rustlang.Rustup`, then `cargo install --locked cargo-ndk cargo-deny`.
- uv: `winget install astral-sh.uv`
- Use `.\gradlew.bat` wherever this guide says `./gradlew`.

### VSCode

Open the repository folder; VSCode offers the recommended extensions (`.vscode/extensions.json`):
rust-analyzer, Kotlin, Gradle, Python/Ruff/Mypy, TOML and GitHub Actions. Common commands are under
**Terminal → Run Task** (`.vscode/tasks.json`).

The Kotlin extension gives highlighting and basic navigation; it is weaker than Android Studio's.
Compile errors from Gradle are the source of truth.

## Build and install on the phone

**Enable USB debugging (once):** Settings → About phone → tap *Build number* seven times →
Settings → System → Developer options → *USB debugging* on. Plug in and accept the prompt on the
phone. `adb devices` should list it. (Wireless debugging works too: Developer options → *Wireless
debugging* → *Pair device with pairing code*, then `adb pair` and `adb connect`.)

```sh
./gradlew :app:installDebug      # build and install the debug build
adb shell am start -n io.github.aep9690.proofreader/.MainActivity
adb logcat --pid=$(adb shell pidof io.github.aep9690.proofreader)   # app logs
```

**From CI instead:** open the run under the repository's *Actions* tab, download the
`proofreader-apk` artifact (kept for 3 days), unzip it, then `adb install -r app-release.apk` (or copy the APK to the
phone and open it, allowing "install unknown apps" for your file manager).

### Automatic updates with Obtainium

Every push to `main` that passes all CI checks is published as a GitHub Release
(`v0.1.<run number>`) with the signed APK attached. [Obtainium](https://github.com/ImranR98/Obtainium),
a free, open-source app, watches those releases and installs updates on the phone.

One-time setup on the phone:

1. Install Obtainium from its GitHub releases page (or from F-Droid), allowing your browser to
   install unknown apps when Android asks.
2. In Obtainium: **Add App** → paste `https://github.com/aep9690/proofreader` → **Add**.
3. Tap **Install**. If an earlier Proofreader build is already installed, it is replaced as long
   as it was signed with the same key; a debug build or one signed by CI's throw-away key must be
   uninstalled first.
4. In Obtainium's settings, set the background update-check interval and turn on background
   updates. From Android 12 on, Obtainium can update apps it installed without a prompt.

The releases are public (the repository is public): anyone can download the APK, but only your
signing key can produce an update the phone will accept.

Debug and release builds have the same application ID, so only one can be installed at a time.
Release builds are what you should use day to day: they are optimised by R8 and start faster.

### Reading a crash trace from a release

R8 shortens class and method names in release builds, so a crash trace shows `v9.a` instead of
`ArController.configured`. Each release has a `proofreader-<version>-mapping.txt.gz` that turns the
names back. It only works for that exact version (shown in Obtainium). `retrace` comes with the
Android command-line tools from the one-time setup, so there is nothing more to install.

```sh
version=0.1.123                       # the version that crashed
adb logcat -b crash -d > crash.txt    # or paste the trace into crash.txt
# or download the file from the release's page on GitHub
gh release download "v$version" --repo aep9690/proofreader --pattern '*-mapping.txt.gz'
gunzip "proofreader-$version-mapping.txt.gz"
retrace "proofreader-$version-mapping.txt" crash.txt
```

Releases made before this file was added can't be decoded. For a release build made on your
computer, use `app/build/outputs/mapping/release/mapping.txt`.

## Release signing key (once)

Android refuses to install an update signed with a different key. CI therefore needs your own
key as repository secrets; without them it still builds, but the release APK is unsigned and the
debug APK is signed with a throw-away key that changes every run.

```sh
keytool -genkeypair -v -keystore proofreader-release.jks -alias proofreader \
  -keyalg RSA -keysize 4096 -validity 36500
# Store the keystore file and passwords somewhere safe (a password manager). Never commit them.
base64 -w0 proofreader-release.jks | gh secret set PROOFREADER_KEYSTORE_BASE64
gh secret set PROOFREADER_KEYSTORE_PASSWORD
gh secret set PROOFREADER_KEY_ALIAS --body proofreader
gh secret set PROOFREADER_KEY_PASSWORD
```

To sign locally, set `PROOFREADER_KEYSTORE` (path), `PROOFREADER_KEYSTORE_PASSWORD`,
`PROOFREADER_KEY_ALIAS` and `PROOFREADER_KEY_PASSWORD` in your shell before running Gradle.

## Python analysis environment

```sh
cd analysis
uv sync                 # creates .venv, builds rust/py with maturin, installs numpy etc.
uv run python           # >>> import proofreader_analysis
uv run pytest
```

`uv sync` rebuilds the Rust extension whenever a file under `rust/core/src` or `rust/py/src` changes.
