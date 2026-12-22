use std::fs;

use repo_test_support::repo_root;
use serde_json::Value;

use ripdpi_diagnostics_contracts::{CLIENT_FIELD_REPORT_CONTRACT_VERSION, FieldFailureStage};

const CONTRACT_DIR: &str = "core/data/src/test/resources/contract";

fn contract(name: &str) -> Value {
    let path = repo_root().join(CONTRACT_DIR).join(name);
    serde_json::from_str(&fs::read_to_string(&path).expect("vendored contract")).expect("contract json")
}

fn bucket_stage_is_valid(bucket: &Value) -> bool {
    match (bucket["outcome"].as_str(), bucket.get("failure_stage")) {
        (Some("failure"), Some(stage)) => serde_json::from_value::<FieldFailureStage>(stage.clone()).is_ok(),
        (Some("success"), None) => true,
        _ => false,
    }
}

fn buckets(report: &Value) -> &Vec<Value> {
    report["buckets"].as_array().expect("buckets")
}

#[test]
fn contract_version_matches_vendored_schema() {
    let schema = contract("client-field-report.schema.json");
    assert_eq!(schema["x-contract-version"].as_u64(), Some(u64::from(CLIENT_FIELD_REPORT_CONTRACT_VERSION)));
    assert_eq!(
        schema["properties"]["schema_version"]["const"].as_u64(),
        Some(u64::from(CLIENT_FIELD_REPORT_CONTRACT_VERSION))
    );
}

#[test]
fn enum_values_equal_vendored_schema_enum() {
    let schema = contract("client-field-report.schema.json");
    let schema_values: Vec<&str> = schema["$defs"]["bucket"]["properties"]["failure_stage"]["enum"]
        .as_array()
        .expect("failure_stage enum")
        .iter()
        .map(|value| value.as_str().expect("string"))
        .collect();
    let ours: Vec<&str> = FieldFailureStage::ALL.iter().map(|stage| stage.as_str()).collect();
    assert_eq!(ours, schema_values);
    for stage in FieldFailureStage::ALL {
        assert_eq!(serde_json::to_value(stage).expect("serialize"), Value::from(stage.as_str()));
    }
}

#[test]
fn golden_report_stages_decode() {
    let golden = contract("client-field-report.golden.json");
    let stages: Vec<FieldFailureStage> = buckets(&golden)
        .iter()
        .inspect(|bucket| assert!(bucket_stage_is_valid(bucket), "invalid bucket {bucket}"))
        .filter_map(|bucket| bucket.get("failure_stage"))
        .map(|stage| serde_json::from_value(stage.clone()).expect("stage"))
        .collect();
    assert_eq!(
        stages,
        vec![FieldFailureStage::TlsHandshake, FieldFailureStage::QuicHandshake, FieldFailureStage::PostHandshakeStall]
    );
}

#[test]
fn negative_stage_fixtures_are_rejected() {
    for name in
        ["report-unknown-failure-stage.json", "report-failure-without-stage.json", "report-success-with-stage.json"]
    {
        let report = contract(&format!("negative/{name}"));
        assert!(buckets(&report).iter().any(|bucket| !bucket_stage_is_valid(bucket)), "{name} must be rejected");
    }
}
