#!/usr/bin/env python3

from __future__ import annotations

import re
import subprocess
import sys
import tomllib
from dataclasses import dataclass
from pathlib import Path

from check_native_hotspot_budgets import production_source


sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common import ANDROID_CORE, NETWORK_WORKSPACE as NETWORK_ROOT, REPO_ROOT
sys.path.insert(0, str(REPO_ROOT / NETWORK_ROOT))
from check_ios_crates import is_android_jni_dependency

WORKSPACE_MANIFEST = Path("native/rust/Cargo.toml")
CRATES_ROOT = Path("native/rust/crates")
NETWORK_MANIFEST = NETWORK_ROOT / "Cargo.toml"
FUZZ_MANIFEST = Path("native/rust/fuzz/Cargo.toml")
CRATES_ROOTS = (CRATES_ROOT, NETWORK_ROOT / "crates")
MIRRORED_FILES = ("rust-toolchain.toml", "clippy.toml", "rustfmt.toml", "deny.toml", "mutants.toml", ".config/nextest.toml")
NETWORK_COPIES = {
    **{name: WORKSPACE_MANIFEST.parent / name for name in MIRRORED_FILES},
    "LICENSE": Path("LICENSE"),
    "crates/protocols/ripdpi-snell/LICENSE": Path("LICENSES/sing-snell-GPL-3.0-or-later.txt"),
}
MIRRORED_TABLES = ("package", "lints")
ANDROID_GROUP = "android"
DEV_GROUP = "dev"
ADAPTER_FILES = (
    Path("native/rust/crates/android/ripdpi-android-proxy-adapter/src/lib.rs"),
    Path("native/rust/crates/android/ripdpi-android-diagnostics-adapter/src/lib.rs"),
    Path("native/rust/crates/android/ripdpi-tunnel-android/src/session.rs"),
)
CONFIG_ROOT = Path("native/rust/network/crates/dpi/ripdpi-config/src")
CONFIG_PARSE_ROOT = CONFIG_ROOT / "parse"
CONFIG_MODEL_PATH = CONFIG_ROOT / "model" / "mod.rs"
RUNTIME_DECISION_PORTS_PATH = Path("native/rust/network/crates/runtime/ripdpi-runtime-decision-ports/src/lib.rs")
RUNTIME_DECISION_PORTS_CARGO_PATH = Path("native/rust/network/crates/runtime/ripdpi-runtime-decision-ports/Cargo.toml")
MONITOR_ENGINE_CARGO_PATH = Path("native/rust/network/crates/diagnostics/ripdpi-monitor-engine/Cargo.toml")
DIAGNOSTICS_RUNNER_ADAPTER_FILES = (
    Path("native/rust/network/crates/diagnostics/ripdpi-diagnostics-runner/src/connectivity/adapters.rs"),
    Path("native/rust/network/crates/diagnostics/ripdpi-diagnostics-runner/src/strategy/adapters.rs"),
)
PARSE_OWNED_FN_PREFIXES = ("parse_", "normalize_")
PARSE_OWNED_FN_NAMES = {"data_from_str", "file_or_inline_bytes"}

TOP_LEVEL_FN_RE = re.compile(
    r"^\s*(?:pub(?:\([^)]*\))?\s+)?(?:async\s+)?fn\s+([A-Za-z_][A-Za-z0-9_]*)\b",
    re.MULTILINE,
)
TOP_LEVEL_FORBIDDEN_ITEM_PATTERNS = {
    "static": re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?static\b", re.MULTILINE),
    "const": re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?const\b", re.MULTILINE),
    "struct": re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?struct\b", re.MULTILINE),
    "enum": re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?enum\b", re.MULTILINE),
    "trait": re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?trait\b", re.MULTILINE),
    "type": re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?type\b", re.MULTILINE),
    "impl": re.compile(r"^\s*impl\b", re.MULTILINE),
    "extern": re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?(?:unsafe\s+)?extern\b", re.MULTILINE),
    "macro_rules": re.compile(r"^\s*macro_rules!\b", re.MULTILINE),
}
STARTUP_ENV_STRUCT_RE = re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?struct\s+StartupEnv\b", re.MULTILINE)
STARTUP_ENV_IMPL_RE = re.compile(r"^\s*impl\s+StartupEnv\b", re.MULTILINE)
RUNTIME_DECISION_PORTS_FORBIDDEN_PATTERNS = {
    "broad module `adaptive`": re.compile(r"^\s*pub\s+mod\s+adaptive\b", re.MULTILINE),
    "broad module `direct_path_learning`": re.compile(r"^\s*pub\s+mod\s+direct_path_learning\b", re.MULTILINE),
    "broad module `policy`": re.compile(r"^\s*pub\s+mod\s+policy\b", re.MULTILINE),
    "adaptive morph-policy module re-export": re.compile(
        r"^\s*pub\s+use\s+ripdpi_runtime_adaptive::morph_policy(?=\s*;|::\*)",
        re.MULTILINE,
    ),
    "adaptive strategy-context module re-export": re.compile(
        r"^\s*pub\s+use\s+ripdpi_runtime_adaptive::strategy_context(?=\s*;|::\*)",
        re.MULTILINE,
    ),
    "policy engine module re-export": re.compile(
        r"^\s*pub\s+use\s+ripdpi_runtime_policy::runtime_policy(?=\s*;|::\*)",
        re.MULTILINE,
    ),
    "direct-path learning module re-export": re.compile(
        r"^\s*pub\s+use\s+ripdpi_runtime_policy::direct_path_learning(?=\s*;|::\*)",
        re.MULTILINE,
    ),
    "runtime policy engine type export": re.compile(r"\bRuntimePolicy\b"),
    "direct-path learning state export": re.compile(r"\bDirectPathLearningState\b"),
    "policy/adaptive helper export": re.compile(
        r"\b(?:"
        r"apply_udp_morph_policy_to_hints|apply_tcp_morph_policy_to_group|"
        r"tcp_morph_hint_family|udp_morph_hint_family|"
        r"direct_path_capability_for_route|merge_udp_hints_with_capability|network_scope_key|"
        r"classify_response_failure|response_requires_dns_tampering_evidence|"
        r"extract_host|extract_host_info|group_requires_payload|"
        r"is_tls_client_hello_payload|route_matches_payload"
        r")\b",
        re.MULTILINE,
    ),
}
RUNTIME_DECISION_PORTS_FORBIDDEN_DEP_RE = re.compile(
    r"^\s*(ripdpi-runtime-(?:adaptive|policy))\s*=",
    re.MULTILINE,
)
DIAGNOSTICS_LANE_BROAD_REEXPORT_RE = re.compile(
    r"^\s*pub\s+use\s+ripdpi_diagnostics_[A-Za-z0-9_]+::[A-Za-z0-9_:]+::\*\s*;",
    re.MULTILINE,
)
DIAGNOSTICS_LANE_BROAD_IMPORT_RE = re.compile(
    r"^\s*use\s+crate::(?:connectivity|strategy)::adapters::[A-Za-z0-9_]+::\*\s*;",
    re.MULTILINE,
)
MONITOR_ENGINE_CONCRETE_LANE_DEP_RE = re.compile(
    r"^\s*ripdpi-diagnostics-(?!contracts\b)[A-Za-z0-9-]+\s*=",
    re.MULTILINE,
)
ENTRYPOINT_CRATES = frozenset(
    {
        "ripdpi-amneziawg-android",
        "ripdpi-android",
        "ripdpi-bench",
        "ripdpi-cli",
        "ripdpi-relay-android",
        "ripdpi-root-helper",
        "ripdpi-tunnel-android",
        "ripdpi-warp-android",
    }
)
RUNTIME_BOUNDARY_CRATES = frozenset({"ripdpi-runtime-api", "ripdpi-runtime-decision-ports"})
RUNTIME_BOUNDARY_FORBIDDEN_DEPENDENCIES = frozenset(
    {
        "ripdpi-proxy-runtime",
        "ripdpi-proxy-runtime-adapter",
        "ripdpi-proxy-runtime-desync-adapter",
        "ripdpi-runtime-adaptive",
        "ripdpi-runtime-platform",
        "ripdpi-runtime-policy",
        "ripdpi-runtime-services",
        "ripdpi-runtime-strategy",
    }
)
PROXY_RUNTIME_FORBIDDEN_DEPENDENCIES = frozenset(
    {
        "ripdpi-config",
        "ripdpi-desync",
        "ripdpi-desync-runtime",
        "ripdpi-dns-resolver",
        "ripdpi-failure-classifier",
        "ripdpi-packets",
        "ripdpi-proxy-config",
        "ripdpi-runtime-adaptive",
        "ripdpi-runtime-decision-ports",
        "ripdpi-runtime-platform",
        "ripdpi-runtime-policy",
        "ripdpi-runtime-services",
        "ripdpi-runtime-strategy",
        "ripdpi-session",
        "ripdpi-ws-bootstrap",
    }
)
MONITOR_ENGINE_FORBIDDEN_DEPENDENCIES = frozenset(
    {
        "ripdpi-diagnostics-candidates",
        "ripdpi-diagnostics-classification",
        "ripdpi-diagnostics-dns",
        "ripdpi-diagnostics-fat-header",
        "ripdpi-diagnostics-http",
        "ripdpi-diagnostics-runner",
        "ripdpi-diagnostics-telegram",
        "ripdpi-diagnostics-tls",
        "ripdpi-diagnostics-transport",
        "ripdpi-monitor-proxy-runtime",
        "ripdpi-proxy-runtime",
    }
)
DIAGNOSTICS_BOUNDARY_CRATES = frozenset({"ripdpi-diagnostics-contracts", "ripdpi-diagnostics-transport"})
DIAGNOSTICS_UPWARD_DEPENDENCIES = frozenset(
    {
        "ripdpi-diagnostics-runner",
        "ripdpi-monitor-engine",
        "ripdpi-monitor-lane-adapter",
        "ripdpi-monitor-proxy-runtime",
    }
)
WS_TRANSPORT_PORT_CRATE = "ripdpi-ws-transport-port"
WS_TRANSPORT_PORT_CONSUMERS = frozenset(
    {
        "ripdpi-diagnostics-telegram",
        "ripdpi-ws-bootstrap",
        "ripdpi-ws-tunnel",
    }
)


@dataclass(frozen=True)
class Violation:
    path: str
    message: str


def read_production_source(path: Path) -> str:
    return production_source(path.read_text(encoding="utf-8"))


def read_toml(path: Path) -> dict:
    return tomllib.loads(path.read_text(encoding="utf-8"))


def crate_name(manifest: Path) -> str:
    package = read_toml(manifest).get("package", {})
    if isinstance(package, dict) and isinstance(package.get("name"), str):
        return str(package["name"])
    return manifest.parent.name


def dependency_package(name: str, spec: object, workspace_dependencies: dict) -> str:
    if isinstance(spec, dict) and spec.get("workspace") is True:
        spec = workspace_dependencies.get(name)
    return str(spec["package"]) if isinstance(spec, dict) and "package" in spec else name


def manifest_production_dependencies(manifest: Path, workspace_dependencies: dict) -> set[str]:
    """Package names of the normal and build dependencies of one crate. Optional
    and target-specific dependencies are included, and a renamed dependency
    counts under its package name."""
    data = read_toml(manifest)
    tables = [data, *(target for target in data.get("target", {}).values() if isinstance(target, dict))]
    return {
        dependency_package(name, spec, workspace_dependencies)
        for table in tables
        for key in ("dependencies", "build-dependencies")
        if isinstance(table.get(key), dict)
        for name, spec in table[key].items()
    }


def crate_manifests(repo_root: Path) -> list[Path]:
    return sorted(
        manifest.relative_to(repo_root)
        for crates_root in (repo_root / root for root in CRATES_ROOTS)
        for manifest in crates_root.rglob("Cargo.toml")
        if "target" not in manifest.relative_to(crates_root).parts[2:-1]
    )


def production_dependency_graph(
    repo_root: Path,
    workspace_dependencies: dict,
) -> tuple[dict[str, set[str]], dict[str, set[str]], dict[str, Path]]:
    """Return the workspace edges, every production dependency name, and the manifest path of each crate."""
    manifest_paths = {crate_name(repo_root / manifest): manifest for manifest in crate_manifests(repo_root)}
    dependencies = {
        crate: manifest_production_dependencies(repo_root / relative_path, workspace_dependencies)
        for crate, relative_path in manifest_paths.items()
    }
    graph = {crate: names & set(manifest_paths) for crate, names in dependencies.items()}
    return graph, dependencies, manifest_paths


def group_of(manifest: Path) -> str | None:
    """The group of a crate is its directory: `<crates root>/<group>/<crate>`, in either workspace."""
    crates_root = next(root for root in CRATES_ROOTS if manifest.is_relative_to(root))
    parts = manifest.relative_to(crates_root).parts
    return parts[0] if len(parts) == 3 else None


def is_android_surface(crate: str) -> bool:
    return crate == "ripdpi-android" or crate.startswith("ripdpi-android-")


def is_runtime_crate(crate: str) -> bool:
    return crate.startswith("ripdpi-runtime-")


def is_diagnostics_crate(crate: str) -> bool:
    return crate.startswith("ripdpi-diagnostics-")


def is_diagnostics_implementation_dependency(crate: str) -> bool:
    return is_diagnostics_crate(crate) and crate not in DIAGNOSTICS_BOUNDARY_CRATES


def is_upward_runtime_dependency(crate: str) -> bool:
    return crate.startswith("ripdpi-proxy-runtime")


def dependency_violation(
    manifest_paths: dict[str, Path],
    source: str,
    dependency: str,
    message: str,
) -> Violation:
    path = manifest_paths.get(source, CRATES_ROOT / source / "Cargo.toml")
    return Violation(
        path=path.as_posix(),
        message=f"{source} must not depend on {dependency}: {message}",
    )


def dependency_direction_violations(
    graph: dict[str, set[str]],
    manifest_paths: dict[str, Path],
) -> list[Violation]:
    violations: list[Violation] = []
    for source, dependencies in sorted(graph.items()):
        for dependency in sorted(dependencies):
            if dependency in ENTRYPOINT_CRATES:
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "entrypoint crates are dependency graph leaves",
                    )
                )
            if (
                dependency not in ENTRYPOINT_CRATES
                and is_android_surface(dependency)
                and not is_android_surface(source)
            ):
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "Android adapter/support crates must not leak into native core crates",
                    )
                )
            if is_android_surface(source) and dependency == "ripdpi-android":
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "Android adapters must point toward reusable crates, not the JNI root",
                    )
                )
            if source in RUNTIME_BOUNDARY_CRATES and dependency in RUNTIME_BOUNDARY_FORBIDDEN_DEPENDENCIES:
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "runtime boundary crates may expose ports but not depend on runtime implementations",
                    )
                )
            if source == "ripdpi-proxy-runtime" and dependency in PROXY_RUNTIME_FORBIDDEN_DEPENDENCIES:
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "proxy runtime must depend through its adapter and runtime API boundary",
                    )
                )
            if source == "ripdpi-monitor-engine" and dependency in MONITOR_ENGINE_FORBIDDEN_DEPENDENCIES:
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "monitor engine must depend through monitor adapters instead of concrete lanes",
                    )
                )
            if source in DIAGNOSTICS_BOUNDARY_CRATES and is_diagnostics_implementation_dependency(dependency):
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "diagnostics boundary crates must not depend on diagnostics implementation lanes",
                    )
                )
            if is_diagnostics_crate(source) and dependency in DIAGNOSTICS_UPWARD_DEPENDENCIES:
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "diagnostics crates must not point upward into monitor or Android adapters",
                    )
                )
            if is_runtime_crate(source) and is_upward_runtime_dependency(dependency):
                violations.append(
                    dependency_violation(
                        manifest_paths,
                        source,
                        dependency,
                        "runtime crates must not point upward into the proxy runtime composition crates",
                    )
                )

    return violations


def group_edge_violations(
    graph: dict[str, set[str]],
    manifest_paths: dict[str, Path],
    allowed: dict[str, list[str]],
    members: list[str],
) -> list[Violation]:
    """Enforce `[workspace.metadata.ripdpi.group-dependencies]`: a production
    dependency from a crate in group X to a crate in group Y needs Y in the row
    of X. No row can hold `dev`, so a `dev` crate is a dev-dependency only."""
    violations: list[Violation] = []
    placement = f"{CRATES_ROOT.as_posix()}/<group>/<crate>, where <group> is one of: {', '.join(allowed)}"
    for group, row in sorted(allowed.items()):
        for entry in row:
            if entry not in allowed or (entry == DEV_GROUP and group != DEV_GROUP):
                violations.append(
                    Violation(
                        path=WORKSPACE_MANIFEST.as_posix(),
                        message=f"group-dependencies row `{group}` must not hold `{entry}`: it is not a group "
                        "that production code can depend on",
                    )
                )
    for member in members:
        if not member.startswith(("crates/", "vendor/")):
            violations.append(
                Violation(
                    path=WORKSPACE_MANIFEST.as_posix(),
                    message=f"workspace member `{member}` must be at {placement}",
                )
            )
    for source, path in sorted(manifest_paths.items()):
        group = group_of(path)
        if group not in allowed:
            violations.append(Violation(path=path.as_posix(), message=f"{source} must be at {placement}"))
            continue
        for dependency in sorted(graph[source]):
            dependency_group = group_of(manifest_paths[dependency])
            if dependency_group == group or dependency_group not in allowed:
                continue
            if dependency_group not in allowed[group]:
                rule = (
                    "a `dev` crate can be a dev-dependency only"
                    if dependency_group == DEV_GROUP
                    else f"`{group}` can depend only on: {', '.join(allowed[group]) or 'no other group'}"
                )
                violations.append(
                    Violation(
                        path=path.as_posix(),
                        message=f"{source} (group `{group}`) must not depend on {dependency} "
                        f"(group `{dependency_group}`): {rule}",
                    )
                )
    return violations


def ws_transport_layer_violations(
    graph: dict[str, set[str]],
    manifest_paths: dict[str, Path],
) -> list[Violation]:
    """Keep the Telegram WS contract below its consumers."""
    violations: list[Violation] = []
    port_dependencies = graph.get(WS_TRANSPORT_PORT_CRATE, set())
    for dependency in sorted(port_dependencies):
        violations.append(
            dependency_violation(
                manifest_paths,
                WS_TRANSPORT_PORT_CRATE,
                dependency,
                "the WS transport port must remain a dependency-free contract boundary",
            )
        )

    for consumer in sorted(WS_TRANSPORT_PORT_CONSUMERS):
        if consumer not in graph:
            continue
        dependencies = graph.get(consumer, set())
        if WS_TRANSPORT_PORT_CRATE not in dependencies:
            violations.append(
                dependency_violation(
                    manifest_paths,
                    consumer,
                    WS_TRANSPORT_PORT_CRATE,
                    "WS bootstrap, diagnostics, and the concrete tunnel must share the port contract",
                )
            )
    return violations


def jni_containment_violations(
    dependencies: dict[str, set[str]],
    manifest_paths: dict[str, Path],
) -> list[Violation]:
    """NATIVE_RUST.md, JNI containment: only a crate in the `android` group may
    carry a production dependency on `jni`, `android-support`, `android_logger`,
    or an `ndk-*` crate. The group table covers workspace edges only, so this
    guards the external Android/JNI crates that another crate could pull in."""
    violations: list[Violation] = []
    for crate, relative_path in sorted(manifest_paths.items()):
        if group_of(relative_path) == ANDROID_GROUP:
            continue
        for dependency in sorted(dependencies[crate]):
            if is_android_jni_dependency(dependency):
                violations.append(
                    Violation(
                        path=relative_path.as_posix(),
                        message=(
                            f"{crate} must not depend on `{dependency}`: only a crate in the "
                            f"`{ANDROID_GROUP}` group may pull jni / android-support / android_logger / "
                            "ndk-* (NATIVE_RUST.md, JNI containment)"
                        ),
                    )
                )
    return violations


def adapter_contract_violations(relative_path: Path, source_text: str) -> list[Violation]:
    violations: list[Violation] = []

    for item_name, pattern in TOP_LEVEL_FORBIDDEN_ITEM_PATTERNS.items():
        if pattern.search(source_text):
            violations.append(
                Violation(
                    path=relative_path.as_posix(),
                    message=f"adapter file defines forbidden top-level {item_name} item",
                )
            )

    for fn_name in TOP_LEVEL_FN_RE.findall(source_text):
        if not fn_name.endswith("_entry"):
            violations.append(
                Violation(
                    path=relative_path.as_posix(),
                    message=f"adapter file defines non-entry function `{fn_name}`",
                )
            )

    return violations


def is_parse_owned_symbol(fn_name: str) -> bool:
    return fn_name.startswith(PARSE_OWNED_FN_PREFIXES) or fn_name in PARSE_OWNED_FN_NAMES


def config_ownership_violations(relative_path: Path, source_text: str) -> list[Violation]:
    violations: list[Violation] = []
    in_parse = relative_path.is_relative_to(CONFIG_PARSE_ROOT)

    for fn_name in TOP_LEVEL_FN_RE.findall(source_text):
        if is_parse_owned_symbol(fn_name) and not in_parse:
            violations.append(
                Violation(
                    path=relative_path.as_posix(),
                    message=f"parse-owned function `{fn_name}` must live under {CONFIG_PARSE_ROOT.as_posix()}",
                )
            )

    if (STARTUP_ENV_STRUCT_RE.search(source_text) or STARTUP_ENV_IMPL_RE.search(source_text)) and not in_parse:
        violations.append(
            Violation(
                path=relative_path.as_posix(),
                message=f"`StartupEnv` must live under {CONFIG_PARSE_ROOT.as_posix()}",
            )
        )

    return violations


def runtime_decision_ports_violations(relative_path: Path, source_text: str) -> list[Violation]:
    violations: list[Violation] = []

    for description, pattern in RUNTIME_DECISION_PORTS_FORBIDDEN_PATTERNS.items():
        if pattern.search(source_text):
            violations.append(
                Violation(
                    path=relative_path.as_posix(),
                    message=f"runtime decision ports must not expose {description}",
                )
            )

    return violations


def runtime_decision_ports_dependency_violations(relative_path: Path, source_text: str) -> list[Violation]:
    violations: list[Violation] = []

    for match in RUNTIME_DECISION_PORTS_FORBIDDEN_DEP_RE.finditer(source_text):
        dependency = match.group(1)
        violations.append(
            Violation(
                path=relative_path.as_posix(),
                message=f"runtime decision ports must not depend on concrete engine crate `{dependency}`",
            )
        )

    return violations


def diagnostics_lane_adapter_violations(relative_path: Path, source_text: str) -> list[Violation]:
    violations: list[Violation] = []

    if DIAGNOSTICS_LANE_BROAD_REEXPORT_RE.search(source_text):
        violations.append(
            Violation(
                path=relative_path.as_posix(),
                message="diagnostics lane adapters must re-export explicit symbols, not concrete crate globs",
            )
        )
    if DIAGNOSTICS_LANE_BROAD_IMPORT_RE.search(source_text):
        violations.append(
            Violation(
                path=relative_path.as_posix(),
                message="diagnostics runner callers must not depend on broad lane adapter globs",
            )
        )

    return violations


def monitor_engine_dependency_violations(relative_path: Path, source_text: str) -> list[Violation]:
    violations: list[Violation] = []
    for match in MONITOR_ENGINE_CONCRETE_LANE_DEP_RE.finditer(source_text):
        dependency = match.group(0).split("=", maxsplit=1)[0].strip()
        violations.append(
            Violation(
                path=relative_path.as_posix(),
                message=f"monitor-engine must not depend on concrete diagnostics lane crate `{dependency}`",
            )
        )
    return violations


def inside_network(manifest_directory: Path, path: str) -> Path | None:
    """Return a manifest path value relative to the network root, or None when it leaves the root."""
    parts: list[str] = []
    for part in (manifest_directory / path).parts:
        if part == "..":
            if not parts:
                return None
            parts.pop()
        elif part != ".":
            parts.append(part)
    resolved = Path(*parts)
    return resolved.relative_to(NETWORK_ROOT) if resolved.is_relative_to(NETWORK_ROOT) else None


def manifest_path_values(table: object) -> list[str]:
    if not isinstance(table, dict):
        return []
    own = [table["path"]] if isinstance(table.get("path"), str) else []
    return own + [value for child in table.values() for value in manifest_path_values(child)]


def network_containment_violations(manifests: dict[Path, dict]) -> list[Violation]:
    """No dependency or patch path of a network manifest can leave `native/rust/network`."""
    return [
        Violation(path=manifest.as_posix(), message=f"path `{path}` leaves {NETWORK_ROOT}; the network workspace must stay self-contained")
        for manifest, data in sorted(manifests.items())
        for key in ("workspace", "patch", "dependencies", "dev-dependencies", "build-dependencies", "target")
        for path in manifest_path_values(data.get(key))
        if inside_network(manifest.parent, path) is None
    ]


NETWORK_PARENT_PATH_RE = re.compile(r'(include(?:_str|_bytes)?!\(\s*|#\[path\s*=\s*)?"(/?(?:\.\./)*\.\.(?:/[^"\n]*)?)"')
NETWORK_REPO_ROOT_RE = re.compile(r"\brepo_root\(\)")


def network_source_path_violations(relative_path: Path, manifest_directory: Path, source_text: str) -> list[Violation]:
    """No Rust source of a network crate can name a path that leaves `native/rust/network`.

    An `include*!("..")` or `#[path = ".."]` literal is relative to its source file. Any other
    literal that climbs with `..` (joined to `CARGO_MANIFEST_DIR`) is relative to the crate manifest.
    """
    violations = [
        Violation(path=relative_path.as_posix(), message=f"path `{path}` leaves {NETWORK_ROOT}; a network crate must read only files of the network workspace")
        for from_file, path in NETWORK_PARENT_PATH_RE.findall(source_text)
        if inside_network(relative_path.parent if from_file else manifest_directory, path.lstrip("/")) is None
    ]
    if NETWORK_REPO_ROOT_RE.search(source_text):
        violations.append(Violation(path=relative_path.as_posix(), message=f"`repo_root()` reaches the repository root, which is out of {NETWORK_ROOT}"))
    return violations


def network_source_violations(repo_root: Path) -> list[Violation]:
    violations = []
    for manifest in crate_manifests(repo_root):
        if not manifest.is_relative_to(NETWORK_ROOT):
            continue
        for source_path in sorted((repo_root / manifest.parent).rglob("*.rs")):
            relative_path = source_path.relative_to(repo_root)
            violations += network_source_path_violations(relative_path, manifest.parent, source_path.read_text(encoding="utf-8"))
    return violations


def locked_versions(lock: dict) -> dict[str, set[str]]:
    versions: dict[str, set[str]] = {}
    for package in lock.get("package", []):
        versions.setdefault(package["name"], set()).add(package["version"])
    return versions


def consumer_patch_violations(manifest: Path, consumer: dict, consumer_lock: dict, network: dict) -> list[Violation]:
    """Cargo ignores the `[patch]` table of a dependency's workspace. A workspace that
    consumes network crates must repeat each network entry that its lock file reaches."""
    network_patch = network.get("patch", {}).get("crates-io", {})
    consumer_patch = consumer.get("patch", {}).get("crates-io", {})
    reached = locked_versions(consumer_lock)
    violations = []
    for name, spec in sorted(consumer_patch.items()):
        target = inside_network(manifest.parent, spec.get("path", "")) if isinstance(spec, dict) else None
        expected = network_patch.get(name, {}).get("path")
        if target is not None and target.as_posix() != expected:
            violations.append(
                Violation(path=manifest.as_posix(), message=f"[patch.crates-io] `{name}` must point to the fork that {NETWORK_MANIFEST} patches: `{expected}`")
            )
    for name in sorted(set(network_patch) & set(reached) - set(consumer_patch)):
        violations.append(
            Violation(path=manifest.as_posix(), message=f"[patch.crates-io] lacks `{name}`, which {NETWORK_MANIFEST} patches and this lock file holds; without it this workspace builds the unpatched crate")
        )
    return violations


def normalized_dependency(spec: object, manifest_directory: Path) -> object:
    if isinstance(spec, dict) and "path" in spec:
        inside = inside_network(manifest_directory, spec["path"])
        return {**spec, "path": inside.as_posix() if inside is not None else spec["path"]}
    return spec


def workspace_mirror_violations(application: dict, network: dict, application_lock: dict, network_lock: dict) -> list[Violation]:
    """The application and network release separately but share build and dependency policy."""
    violations = []
    for table in MIRRORED_TABLES:
        expected, actual = application.get(table), network.get(table)
        if table == "package" and expected and actual and "version" in expected and "version" in actual:
            expected = {**expected, "version": actual["version"]}
        if expected != actual:
            exception = " except for version" if table == "package" else ""
            violations.append(Violation(
                path=NETWORK_MANIFEST.as_posix(),
                message=f"[workspace.{table}] must equal the table in {WORKSPACE_MANIFEST}{exception}",
            ))
    application_dependencies = application.get("dependencies", {})
    for name, spec in sorted(network.get("dependencies", {}).items()):
        if name in application_dependencies and normalized_dependency(spec, NETWORK_ROOT) != normalized_dependency(
            application_dependencies[name], WORKSPACE_MANIFEST.parent
        ):
            violations.append(Violation(path=NETWORK_MANIFEST.as_posix(), message=f"[workspace.dependencies] `{name}` must equal the entry in {WORKSPACE_MANIFEST}"))
    application_versions = locked_versions(application_lock)
    for name, versions in sorted(locked_versions(network_lock).items()):
        if name in application_versions and not versions & application_versions[name]:
            violations.append(
                Violation(path=(NETWORK_ROOT / "Cargo.lock").as_posix(), message=f"`{name}` is locked at {sorted(versions)} here and at {sorted(application_versions[name])} in native/rust/Cargo.lock; a crate that both lock files hold must share a version")
            )
    groups = network.get("metadata", {}).get("ripdpi", {}).get("group-dependencies", {})
    for group, row in sorted(groups.items()):
        if group in application.get("metadata", {}).get("ripdpi", {}).get("group-dependencies", {}):
            violations.append(Violation(path=NETWORK_MANIFEST.as_posix(), message=f"group `{group}` has a group-dependencies row in both workspaces"))
        for entry in row:
            if entry not in groups:
                violations.append(Violation(path=NETWORK_MANIFEST.as_posix(), message=f"network group `{group}` must not depend on `{entry}`, which is not a network group"))
    return violations


def network_link_violations(repo_root: Path) -> list[Violation]:
    listed = subprocess.check_output(
        ["git", "ls-files", "--cached", "--recurse-submodules", "-z", "--", NETWORK_ROOT], cwd=repo_root, text=True
    )
    paths = {Path(name) for name in listed.split("\0") if name}
    violations = []
    for path in sorted(paths):
        link = repo_root / path
        if not link.is_symlink():
            continue
        target = path.parent.relative_to(NETWORK_ROOT)
        for part in link.readlink().parts:
            if part == ".." and target == Path("."):
                break
            target = target.parent if part == ".." else target / part
        else:
            if NETWORK_ROOT / target in paths and link.is_file():
                continue
        violations.append(Violation(path=path.as_posix(), message="link must be relative and resolve to an exported network file"))
    return violations


def workspace_split_violations(repo_root: Path) -> list[Violation]:
    application = read_toml(repo_root / WORKSPACE_MANIFEST)
    network = read_toml(repo_root / NETWORK_MANIFEST)
    fuzz = read_toml(repo_root / FUZZ_MANIFEST)
    lock = {manifest: read_toml((repo_root / manifest).with_name("Cargo.lock")) for manifest in (WORKSPACE_MANIFEST, NETWORK_MANIFEST, FUZZ_MANIFEST)}
    network_manifests = {
        manifest: read_toml(repo_root / manifest) for manifest in crate_manifests(repo_root) if manifest.is_relative_to(NETWORK_ROOT)
    }
    violations = network_containment_violations({NETWORK_MANIFEST: network, **network_manifests})
    violations += consumer_patch_violations(WORKSPACE_MANIFEST, application, lock[WORKSPACE_MANIFEST], network)
    violations += consumer_patch_violations(FUZZ_MANIFEST, fuzz, lock[FUZZ_MANIFEST], network)
    violations += workspace_mirror_violations(application["workspace"], network["workspace"], lock[WORKSPACE_MANIFEST], lock[NETWORK_MANIFEST])
    for name, source in NETWORK_COPIES.items():
        copy = repo_root / NETWORK_ROOT / name
        if copy.is_symlink() or not copy.is_file() or copy.read_bytes() != (repo_root / source).read_bytes():
            violations.append(Violation(path=(NETWORK_ROOT / name).as_posix(), message=f"must be a regular copy of {source}"))
    violations += network_link_violations(repo_root)
    return violations


TOOLCHAIN_PATH = Path("native/rust/rust-toolchain.toml")
CLIPPY_CONFIG_PATH = Path("native/rust/clippy.toml")
PROTECT_SCAN_ROOTS = tuple(root.as_posix() for root in CRATES_ROOTS) + ("core", "app", ANDROID_CORE)
PROTECT_SCAN_SUFFIXES = {".rs", ".kt", ".java", ".c", ".cc", ".cpp", ".h"}


def toolchain_msrv_violations(toolchain_text: str, clippy_text: str) -> list[Violation]:
    channel = tomllib.loads(toolchain_text)["toolchain"]["channel"]
    msrv = tomllib.loads(clippy_text).get("msrv")
    if msrv == channel:
        return []
    return [
        Violation(
            path=CLIPPY_CONFIG_PATH.as_posix(),
            message=f"msrv `{msrv}` must equal the pinned toolchain channel `{channel}` in {TOOLCHAIN_PATH}",
        )
    ]


def protect_from_vpn_violations(relative_path: Path, source_text: str) -> list[Violation]:
    if "protectFromVpn" not in source_text:
        return []
    return [
        Violation(
            path=relative_path.as_posix(),
            message="`protectFromVpn` is not NDK ABI; use the JNI protect callback or VpnProtectSocketServer",
        )
    ]


def merged_workspaces(repo_root: Path) -> tuple[dict[str, object], dict[str, list[str]], list[str]]:
    """Return the dependency table, the group table and the member list of both workspaces as one."""
    workspace = read_toml(repo_root / WORKSPACE_MANIFEST)["workspace"]
    network = read_toml(repo_root / NETWORK_MANIFEST)["workspace"]
    return (
        {**network.get("dependencies", {}), **workspace.get("dependencies", {})},
        {**network["metadata"]["ripdpi"]["group-dependencies"], **workspace["metadata"]["ripdpi"]["group-dependencies"]},
        workspace["members"] + network["members"],
    )


def collect_violations(repo_root: Path) -> list[Violation]:
    violations: list[Violation] = []

    violations.extend(
        toolchain_msrv_violations(
            (repo_root / TOOLCHAIN_PATH).read_text(encoding="utf-8"),
            (repo_root / CLIPPY_CONFIG_PATH).read_text(encoding="utf-8"),
        )
    )
    for root in PROTECT_SCAN_ROOTS:
        for source_path in sorted((repo_root / root).rglob("*")):
            if source_path.suffix in PROTECT_SCAN_SUFFIXES and "/build/" not in source_path.as_posix():
                text = source_path.read_text(encoding="utf-8", errors="ignore")
                violations.extend(protect_from_vpn_violations(source_path.relative_to(repo_root), text))

    violations.extend(workspace_split_violations(repo_root))
    violations.extend(network_source_violations(repo_root))
    workspace_dependencies, group_table, members = merged_workspaces(repo_root)
    graph, dependencies, manifest_paths = production_dependency_graph(repo_root, workspace_dependencies)
    violations.extend(group_edge_violations(graph, manifest_paths, group_table, members))
    violations.extend(dependency_direction_violations(graph, manifest_paths))
    violations.extend(ws_transport_layer_violations(graph, manifest_paths))
    violations.extend(jni_containment_violations(dependencies, manifest_paths))

    for relative_path in ADAPTER_FILES:
        source_path = repo_root / relative_path
        violations.extend(adapter_contract_violations(relative_path, read_production_source(source_path)))

    for source_path in sorted((repo_root / CONFIG_ROOT).rglob("*.rs")):
        relative_path = source_path.relative_to(repo_root)
        violations.extend(config_ownership_violations(relative_path, read_production_source(source_path)))

    runtime_ports_path = repo_root / RUNTIME_DECISION_PORTS_PATH
    violations.extend(
        runtime_decision_ports_violations(RUNTIME_DECISION_PORTS_PATH, read_production_source(runtime_ports_path))
    )
    runtime_ports_cargo = repo_root / RUNTIME_DECISION_PORTS_CARGO_PATH
    violations.extend(
        runtime_decision_ports_dependency_violations(
            RUNTIME_DECISION_PORTS_CARGO_PATH,
            runtime_ports_cargo.read_text(encoding="utf-8"),
        )
    )

    for relative_path in DIAGNOSTICS_RUNNER_ADAPTER_FILES:
        source_path = repo_root / relative_path
        violations.extend(diagnostics_lane_adapter_violations(relative_path, read_production_source(source_path)))

    monitor_engine_cargo = repo_root / MONITOR_ENGINE_CARGO_PATH
    violations.extend(
        monitor_engine_dependency_violations(
            MONITOR_ENGINE_CARGO_PATH,
            monitor_engine_cargo.read_text(encoding="utf-8"),
        )
    )

    return violations


def format_summary(violations: list[Violation]) -> str:
    lines = ["Native architecture contracts", f"Violations: {len(violations)}"]
    for violation in violations:
        lines.append(f"  - {violation.path}: {violation.message}")
    return "\n".join(lines)


def main() -> int:
    violations = collect_violations(REPO_ROOT)
    print(format_summary(violations))
    return 1 if violations else 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:  # noqa: BLE001
        print(f"Native architecture contract verification failed: {exc}", file=sys.stderr)
        raise
