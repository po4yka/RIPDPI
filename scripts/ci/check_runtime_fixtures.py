"""Verify that the standalone runtime tests use the same inputs as the application."""

from pathlib import Path

from _common import ANDROID_LIBRARIES, NETWORK_CONTRACT_FIXTURES, REPO_ROOT


def sources():
    paths = {
        Path("contract-fixtures"): (
            "diagnostics_progress_fields.json",
            "diagnostics_scan_report_fields.json",
            "diagnostics_schema_version.json",
            "native_failure_stage_mapping.tsv",
            "owned_stack_tls_fingerprint_snapshot.json",
            "tunnel_event_fields.json",
        ),
        ANDROID_LIBRARIES / "core/data/model/src/main/proto": ("geosite.proto.pb",),
        ANDROID_LIBRARIES / "contract-fixtures": (
            "handle_contract.json",
            "network_snapshot_fields.json",
            "proxy_event_fields.json",
            "proxy_snapshot_fields.json",
            "relay_event_fields.json",
            "relay_snapshot_fields.json",
            "tunnel_config_fields.json",
            "tunnel_snapshot_fields.json",
            "tunnel_stats_layout.json",
        ),
        ANDROID_LIBRARIES / "core/engine/src/test/resources/fixtures": ("destination-routing-mixed.json",),
        Path("diagnostics-contract-fixtures"): (
            "engine_progress_current.json",
            "engine_report_current.json",
            "engine_request_current.json",
            "outcome_taxonomy_current.json",
            "profile_catalog_current.json",
        ),
        Path("native/zapret2/upstream/files/fake"): (
            "dtls_clienthello_w3_org.bin",
            "dtls_serverhello.bin",
            "stun.bin",
        ),
        Path("native/zapret2/upstream/docs"): ("LICENSE.txt",),
    }
    return {name: REPO_ROOT / directory / name for directory, files in paths.items() for name in files}


def check(directory: Path) -> None:
    expected = sources()
    actual = {path.name for path in directory.iterdir() if path.is_file()}
    mismatches = actual ^ expected.keys()
    for name in actual & expected.keys():
        if expected[name].read_bytes() != (directory / name).read_bytes():
            mismatches.add(name)
    if mismatches:
        raise SystemExit("Runtime fixture drift: " + ", ".join(sorted(mismatches)))
    print(f"{len(expected)} runtime fixtures match their sources.")


if __name__ == "__main__":
    check(REPO_ROOT / NETWORK_CONTRACT_FIXTURES / "runtime")
