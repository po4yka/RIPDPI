#!/usr/bin/env python3
"""Boundary checks of the Rust groups: platform-port and jni-thin.

- platform-port: a crate in the `dpi`, `runtime`, `tunnel`, or `diagnostics`
  group lists `libc` or `nix` in `[dependencies]` or in a target-specific
  `dependencies` table, under any name. A dev-dependency or a build-dependency
  is not a finding. The engine groups reach the OS through the platform port.
- jni-thin: a production module of a crate in the `android` group that names
  no item of the `jni` or `jni-sys` crate and holds code other than `mod` and
  `use` declarations, types, constants, `impl` blocks of a trait from a crate
  outside the `android` group, and `impl From` or `impl TryFrom`. Such code
  belongs in a crate that does not depend on `jni`. Rule 5 of the native
  architecture contracts already keeps `jni` out of every other group.

The default mode writes build/reports/structure/boundary.{json,md}, prints the
counts, and exits 0. --check exits 1 for a finding in a scope that
config/static/boundary-enforced-scopes.txt lists.

Limits. A module is read as check_structure.py reads it: test-only code is not
read, and macros are not expanded. A module that names a `jni` item passes
whatever else it holds. A trait name that a glob import brings in is taken as a
trait of the crate itself, except the names of the standard prelude.
"""

from __future__ import annotations

import argparse
import posixpath
import re
import tomllib
from pathlib import Path

from check_structure import (
    ROOT,
    RUST_ROOTS,
    Module,
    Violation,
    crate_entries,
    emit,
    list_files,
    rust_root_of,
    read_file,
    top_level,
    under,
)

CHECKS = ("platform-port", "jni-thin")
PORT_GROUPS = ("dpi", "runtime", "tunnel", "diagnostics")
OS_CRATES = ("libc", "nix")
JNI_GROUP = "android"
JNI_CRATES = ("jni", "jni_sys")
LOCAL_ROOTS = ("crate", "self", "super")
PRELUDE_TRAITS = {
    "AsMut", "AsRef", "Clone", "Copy", "Default", "Drop", "Eq", "Extend", "Fn", "FnMut", "FnOnce", "From",
    "FromIterator", "Into", "IntoIterator", "Iterator", "Ord", "PartialEq", "PartialOrd", "Send", "Sized",
    "Sync", "ToOwned", "ToString", "TryFrom", "TryInto", "Unpin",
}  # fmt: skip
ATTRIBUTE = re.compile(r"#!?\[")
QUALIFIERS = re.compile(
    r"(?:pub(?:\s*\([^)]*\))?|unsafe|async|default|safe|const(?=\s+(?:unsafe|async|fn)\b)|extern(?=\s+fn\b))\s+"
)
ITEM = re.compile(
    r"(fn\b|trait\b|static\b|macro_rules!|impl\b|extern\b)\s*(?:mut\s+)?(\w*)"
)
GENERICS = re.compile(r"<[^<>]*>")


def group_of(path: str) -> str:
    return path[len(rust_root_of(path)) + 1 :].split("/")[0]


def area_of(path: str) -> str:
    return f"{rust_root_of(path)}/{group_of(path)}"


def manifests(root: Path, files: list[str]) -> dict[str, dict]:
    """Return the parsed manifest of each workspace crate, keyed by the crate directory."""
    return {
        posixpath.dirname(path): tomllib.loads(
            (root / path).read_text(encoding="utf-8")
        )
        for path in files
        if posixpath.basename(path) == "Cargo.toml"
        and under(path, RUST_ROOTS)
        and path.count("/") > rust_root_of(path).count("/") + 2
    }


def workspace_packages(root: Path) -> dict[str, str]:
    """Return the package name of each `[workspace.dependencies]` key."""
    table = {}
    for crates in RUST_ROOTS:
        manifest = root / posixpath.dirname(crates) / "Cargo.toml"
        if manifest.is_file():
            table |= tomllib.loads(manifest.read_text(encoding="utf-8")).get("workspace", {}).get("dependencies", {})
    return {
        key: (value.get("package", key) if isinstance(value, dict) else key)
        for key, value in table.items()
    }


def production_dependencies(manifest: dict, renames: dict[str, str]) -> dict[str, str]:
    """Return the package name of each normal dependency key, target-specific tables included."""
    tables = [manifest.get("dependencies", {})]
    tables += [
        target.get("dependencies", {}) for target in manifest.get("target", {}).values()
    ]
    packages = {}
    for table in tables:
        for key, value in table.items():
            spec = value if isinstance(value, dict) else {}
            packages[key] = spec.get("package") or (
                renames.get(key, key) if spec.get("workspace") else key
            )
    return packages


def platform_port(crates: dict[str, dict], renames: dict[str, str]) -> list[Violation]:
    violations = []
    for crate, manifest in sorted(crates.items()):
        if group_of(crate) not in PORT_GROUPS:
            continue
        for key, package in sorted(production_dependencies(manifest, renames).items()):
            if package in OS_CRATES:
                violations.append(
                    Violation(
                        check="platform-port",
                        path=f"{crate}/Cargo.toml",
                        title=f"{crate}/Cargo.toml: `{key}` is `{package}`; use the port of the platform group",
                        members=[package],
                    )
                )
    return violations


def impl_trait(header: str) -> list[str] | None:
    """Return the path of the trait of an `impl` header, or None for an inherent `impl` block."""
    text = header.strip()
    if text.startswith("<"):
        depth = 0
        for index, char in enumerate(text):
            depth += {"<": 1, ">": -1}.get(char, 0)
            if depth == 0:
                text = text[index + 1 :]
                break
    while GENERICS.search(text):
        text = GENERICS.sub("", text)
    parts = re.split(r"\s+for\s+", text, maxsplit=1)
    if len(parts) < 2:
        return None
    return [
        segment
        for segment in re.split(r"\s*::\s*", parts[0].strip().lstrip("!").strip())
        if segment
    ]


def trait_is_foreign(module: Module, path: list[str], jni_crates: set[str]) -> bool:
    """A trait from a crate outside the `android` group, or From and TryFrom."""
    if len(path) == 1:
        name = path[0]
        if name in ("From", "TryFrom"):
            return True
        if name in module.uses:
            path = module.uses[name]
        elif name in module.definitions:
            return False
        else:
            return name in PRELUDE_TRAITS
    first = path[0].lstrip(":")
    return first not in LOCAL_ROOTS and first not in jni_crates


def names_jni(module: Module) -> bool:
    return any(
        segments and segments[0] in JNI_CRATES for segments, _, _ in module.references
    )


def item_heads(text: str) -> list[str]:
    """Return each top-level item of a module body without its attributes, visibility, and block."""
    heads = []
    for item in re.split(
        r"[;{]", top_level(text.replace("{", ";{"), 0, len(text) + text.count("{"))
    ):
        item = item.strip()
        while ATTRIBUTE.match(item):
            depth, index = 0, 0
            for index, char in enumerate(item):
                depth += {"[": 1, "]": -1}.get(char, 0)
                if char == "]" and depth == 0:
                    break
            item = item[index + 1 :].strip()
        while match := QUALIFIERS.match(item):
            item = item[match.end() :]
        if item:
            heads.append(" ".join(item.split()))
    return heads


def module_findings(module: Module, jni_crates: set[str]) -> list[str]:
    found = []
    for _, text in module.bodies:
        for head in item_heads(text):
            match = ITEM.match(head)
            if not match:
                continue
            kind, name = match.groups()
            if kind == "extern" and name == "crate":
                continue
            if kind == "impl":
                trait = impl_trait(head[match.end(1) :])
                if trait is not None and trait_is_foreign(module, trait, jni_crates):
                    continue
                found.append(head)
            else:
                found.append(f"{kind.rstrip('!')} {name}".strip())
    return found


def jni_thin(root: Path, crates: dict[str, dict]) -> list[Violation]:
    android = {crate for crate in crates if group_of(crate) == JNI_GROUP}
    jni_crates = {
        crates[crate].get("package", {}).get("name", "").replace("-", "_")
        for crate in android
    }
    found: dict[str, Violation] = {}
    for crate in sorted(android):
        for entry in crate_entries(root, crate):
            top = Module((), None)
            read_file(root, top, entry, True)
            for module in top.walk():
                if not module.bodies or names_jni(module):
                    continue
                items = module_findings(module, jni_crates)
                if not items:
                    continue
                path = module.bodies[0][0].file
                label = "::".join(("crate", *module.path))
                found.setdefault(
                    f"{path}:{label}",
                    Violation(
                        check="jni-thin",
                        path=path,
                        title=f"{path}: `{label}` names no `jni` item and holds code: {', '.join(items)}",
                        members=items,
                    ),
                )
    return list(found.values())


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument(
        "--check",
        action="store_true",
        help="exit 1 when an enforced scope has a finding",
    )
    return parser


def main(argv: list[str] | None = None, root: Path = ROOT) -> int:
    args = build_parser().parse_args(argv)
    files = list_files(root)
    crates = manifests(root, files)
    violations = platform_port(crates, workspace_packages(root)) + jni_thin(
        root, crates
    )
    return emit(
        root,
        "boundary",
        "Boundary report",
        files,
        violations,
        CHECKS,
        area_of,
        args.check,
    )


if __name__ == "__main__":
    raise SystemExit(main())
