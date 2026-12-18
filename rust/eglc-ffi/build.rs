// Reads the EGLC crate version from the vendored manifest so nativeVersion()
// always tracks vendor/EGLC instead of a copied constant.
use std::fs;
use std::path::Path;

fn main() {
    let manifest = Path::new(env!("CARGO_MANIFEST_DIR")).join("../vendor/EGLC/Cargo.toml");
    println!("cargo:rerun-if-changed={}", manifest.display());

    let version = fs::read_to_string(&manifest)
        .ok()
        .and_then(|text| {
            text.lines()
                .find(|line| line.trim_start().starts_with("version"))
                .and_then(|line| line.split('"').nth(1).map(str::to_string))
        })
        .unwrap_or_else(|| "0.10.0".to_string());

    println!("cargo:rustc-env=EGLC_CRATE_VERSION={version}");
}
