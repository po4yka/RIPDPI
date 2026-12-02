use std::env;
use std::fmt::Write as _;
use std::fs;
use std::path::PathBuf;

fn main() -> std::io::Result<()> {
    let root = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../../..");
    let mut catalog = String::new();
    // The shipped scripts declare their global functions at the start of a line.
    // Only names enter the binary. Local helpers and script bodies stay in the assets.
    for (edition, directory) in
        [("STANDARD", "app/src/play/assets/lua"), ("EXTENDED", "core/engine/src/main/assets/lua")]
    {
        for (kind, file) in [("LIB", "zapret-lib.lua"), ("ANTIDPI", "zapret-antidpi.lua")] {
            let path = root.join(directory).join(file);
            println!("cargo:rerun-if-changed={}", path.display());
            let source = fs::read_to_string(path)?;
            let mut names: Vec<_> = source
                .lines()
                .filter_map(|line| line.strip_prefix("function ")?.split_once('(').map(|(name, _)| name.trim()))
                .collect();
            names.sort_unstable();
            let feature = if edition == "STANDARD" {
                r#"not(feature = "privileged-packets")"#
            } else {
                r#"feature = "privileged-packets""#
            };
            writeln!(catalog, "#[cfg(any(test, {feature}))]").expect("writing to a String");
            writeln!(catalog, "const {edition}_{kind}: &[&str] = &{names:?};").expect("writing to a String");
        }
    }
    let out = PathBuf::from(env::var_os("OUT_DIR").expect("Cargo build directory"));
    fs::write(out.join("stock_functions.rs"), catalog)
}
