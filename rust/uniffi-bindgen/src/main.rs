//! uniffi's code generator, pinned to the same uniffi version as `proofreader-ffi`.
//! Gradle runs: `cargo run -p uniffi-bindgen -- generate --library <lib.so> --language kotlin --out-dir <dir>`.

fn main() {
    uniffi::uniffi_bindgen_main();
}
