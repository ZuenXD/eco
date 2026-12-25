fn main() {
    // The project's address and its key are written once, in gradle.properties.
    let file = "../../gradle.properties";
    println!("cargo:rerun-if-changed={file}");
    let text = std::fs::read_to_string(file).expect("gradle.properties");
    let value = |name: &str| text.lines().find_map(|l| l.strip_prefix(name)?.strip_prefix('=')).expect(name).trim().to_string();
    // The Windows check builds a copy of its own, that updates from the same computer and with a key made on the spot.
    let test = |name: &str, usual: String| {
        println!("cargo:rerun-if-env-changed={name}");
        std::env::var(name).unwrap_or(usual)
    };
    println!("cargo:rustc-env=ECO_REPO={}", value("eco.repo"));
    println!("cargo:rustc-env=ECO_KEY={}", test("ECO_TEST_KEY", value("eco.windowsKey")));
    println!("cargo:rustc-env=ECO_SITE={}", test("ECO_TEST_SITE", "https://api.github.com".into()));
    tauri_build::build()
}
