//! Windows: the icon and version information of lfly.exe (tools/lfly.rc).
//!
//! macOS: ONNX Runtime's CoreML code (the beat model, through `ort`) checks the macOS
//! version with `@available`, which needs `___isPlatformVersionAtLeast` from clang's runtime
//! library. rustc links with `-nodefaultlibs`, so that library is added here by hand.

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    match std::env::var("CARGO_CFG_TARGET_OS").as_deref() {
        Ok("windows") => windows_resources(),
        Ok("macos") => macos_runtime(),
        _ => {}
    }
}

fn windows_resources() {
    println!("cargo:rerun-if-changed=tools/lfly.rc");
    println!("cargo:rerun-if-changed=../app/src-tauri/icons/icon.ico");
    // Set only by the local `cargo check` from Linux, which has no resource compiler.
    println!("cargo:rerun-if-env-changed=LFLY_CHECK_NO_RC");
    if std::env::var_os("LFLY_CHECK_NO_RC").is_some() {
        return;
    }
    let var = |name: &str| std::env::var(name).unwrap();
    let (major, minor, patch) = (var("CARGO_PKG_VERSION_MAJOR"), var("CARGO_PKG_VERSION_MINOR"), var("CARGO_PKG_VERSION_PATCH"));
    // embed-resource looks for includes in OUT_DIR too.
    std::fs::write(
        std::path::Path::new(&var("OUT_DIR")).join("lfly_version.h"),
        format!("#define LFLY_VERSION_NUMBERS {major},{minor},{patch},0\n#define LFLY_VERSION \"{}\"\n", var("CARGO_PKG_VERSION")),
    )
    .unwrap();
    embed_resource::compile("tools/lfly.rc", embed_resource::ParamsIncludeDirs(["../app/src-tauri/icons"]))
        .manifest_optional()
        .unwrap();
}

fn macos_runtime() {
    let dir = std::process::Command::new("clang")
        .arg("--print-runtime-dir")
        .output()
        .ok()
        .filter(|o| o.status.success())
        .map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string());
    match dir {
        Some(dir) if !dir.is_empty() => {
            println!("cargo:rustc-link-search=native={dir}");
            println!("cargo:rustc-link-lib=static=clang_rt.osx");
        }
        _ => println!("cargo:warning=clang --print-runtime-dir failed: ___isPlatformVersionAtLeast may be missing"),
    }
}
