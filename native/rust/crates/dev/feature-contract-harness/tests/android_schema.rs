use repo_test_support::repo_root;
use ripdpi_diagnostics_contracts::DIAGNOSTICS_ENGINE_SCHEMA_VERSION;

#[test]
fn engine_schema_version_matches_kotlin_contract_constant() {
    let kotlin_engine_contract = std::fs::read_to_string(
        repo_root()
            .join("core/diagnostics/src/main/kotlin/com/poyka/ripdpi/diagnostics/contract/engine/EngineContract.kt"),
    )
    .expect("Kotlin engine contract");
    let kotlin_version = kotlin_engine_contract
        .lines()
        .find_map(|line| {
            line.split('=').nth(1).map(str::trim).filter(|_| line.contains("DiagnosticsEngineSchemaVersion"))
        })
        .expect("kotlin schema version")
        .parse::<u32>()
        .expect("schema version");

    assert_eq!(kotlin_version, DIAGNOSTICS_ENGINE_SCHEMA_VERSION);
}
