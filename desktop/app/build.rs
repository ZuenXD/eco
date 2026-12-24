fn main() {
    // The project's address is written once, for both apps, in gradle.properties.
    let file = "../../gradle.properties";
    println!("cargo:rerun-if-changed={file}");
    let text = std::fs::read_to_string(file).expect("gradle.properties");
    let repo = text.lines().find_map(|l| l.strip_prefix("eco.repo=")).expect("eco.repo");
    println!("cargo:rustc-env=ECO_REPO={}", repo.trim());
    tauri_build::build()
}
