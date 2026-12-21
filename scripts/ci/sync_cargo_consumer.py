"""Update Cargo consumers from a checked-out network release."""

import argparse
import json
import os
import re
import subprocess
import tomllib
from contextlib import contextmanager
from pathlib import Path


def read(path):
    return tomllib.loads(path.read_text())


def relocated(spec, network, root):
    if not isinstance(spec, dict) or "path" not in spec:
        return spec
    path = (network / spec["path"]).resolve()
    if not path.is_relative_to(network):
        raise SystemExit(f"Dependency outside the network workspace: {spec['path']}")
    return {**spec, "path": os.path.relpath(path, root)}


def declaration(name, spec):
    if not re.fullmatch(r"[A-Za-z0-9_-]+", name):
        raise SystemExit(f"Unsupported Cargo key: {name}")
    if isinstance(spec, dict):
        fields = ", ".join(f"{key} = {json.dumps(value)}" for key, value in spec.items())
        return f"{name} = {{ {fields} }}\n"
    return f"{name} = {json.dumps(spec)}\n"


def replace_entries(text, section, updates):
    if not updates:
        return text
    lines = text.splitlines(keepends=True)
    header = f"[{section}]"
    start = next((i + 1 for i, line in enumerate(lines) if line.strip() == header), None)
    if start is None:
        lines += ["\n", header + "\n"]
        start = len(lines)
    for index in range(start, len(lines)):
        if lines[index].lstrip().startswith("["):
            break
        name = lines[index].partition("=")[0].strip()
        if name in updates:
            value = updates.pop(name)
            lines[index] = declaration(name, value) if value is not None else ""
    lines[start:start] = [declaration(name, value) for name, value in updates.items() if value is not None]
    return "".join(lines)


def sync_manifest(root, network, source, patches, text, mirror_workspace):
    def network_path(spec):
        return (isinstance(spec, dict) and "path" in spec
                and (root / spec["path"]).resolve().is_relative_to(network))

    manifest = root / "Cargo.toml"
    expected = tomllib.loads(text)
    deps = expected.get("workspace", {}).get("dependencies", {})
    changed = {}
    for name, spec in source["workspace"].get("dependencies", {}).items():
        if name not in deps:
            continue
        if mirror_workspace:
            value = relocated(spec, network, root)
        elif network_path(deps[name]) and isinstance(spec, dict) and "path" in spec:
            value = {**deps[name], "path": relocated(spec, network, root)["path"]}
        else:
            continue
        if deps[name] != value:
            changed[name] = deps[name] = value
    text = replace_entries(text, "workspace.dependencies", changed)
    existing = expected.get("patch", {}).get("crates-io", {})
    owned = {name for name, spec in existing.items() if network_path(spec)}
    conflicts = existing.keys() & patches.keys() - owned
    if conflicts:
        raise SystemExit(f"{manifest}: conflicting Cargo patches {sorted(conflicts)}")
    changes = {name: None for name in owned - patches.keys()}
    changes.update({name: spec for name, spec in patches.items() if existing.get(name) != spec})
    if changes:
        expected.setdefault("patch", {})["crates-io"] = {**{k: v for k, v in existing.items() if k not in owned}, **patches}
        text = replace_entries(text, "patch.crates-io", changes)
    if tomllib.loads(text) != expected:
        raise SystemExit(f"Cannot safely update {manifest}")
    if text != manifest.read_text():
        manifest.write_text(text)


def sync(root, network, *, mirror_workspace=False):
    manifest = subprocess.check_output(
        ["cargo", "locate-project", "--workspace", "--message-format", "plain"], cwd=root, text=True,
    ).strip()
    if Path(manifest).resolve().parent != root:
        raise SystemExit(f"{root}: expected the Cargo workspace root")
    original = (root / "Cargo.toml").read_text()
    source = read(network / "Cargo.toml")
    patches = {key: relocated(spec, network, root) for key, spec in source.get("patch", {}).get("crates-io", {}).items()}
    sync_manifest(root, network, source, patches, original, mirror_workspace)
    subprocess.run(["cargo", "update", "--offline", "--workspace"], cwd=root, check=True)
    reached = {pkg["name"] for pkg in read(root / "Cargo.lock")["package"]}
    if patches.keys() - reached:
        patches = {name: spec for name, spec in patches.items() if name in reached}
        sync_manifest(root, network, source, patches, original, mirror_workspace)
        subprocess.run(["cargo", "update", "--offline", "--workspace"], cwd=root, check=True)
    graph = json.loads(subprocess.check_output(
        ["cargo", "metadata", "--locked", "--offline", "--format-version", "1"], cwd=root,
    ))
    manifests = {Path(package["manifest_path"]).resolve() for package in graph["packages"]}
    for name, spec in patches.items():
        if (root / spec["path"] / "Cargo.toml").resolve() not in manifests:
            raise SystemExit(f"{root}: Cargo did not use the network patch for {name}")


@contextmanager
def preserve_files(files):
    if any(path.is_symlink() for path in files):
        raise SystemExit("Cannot update a symbolic link")
    original = {path: path.read_bytes() if path.exists() else None for path in files}
    try:
        yield
    except BaseException:
        for path, content in original.items():
            if content is None:
                path.unlink(missing_ok=True)
            elif not path.exists() or path.read_bytes() != content:
                path.write_bytes(content)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("network", type=Path)
    parser.add_argument("consumer", type=Path)
    args = parser.parse_args()
    root = args.consumer.resolve()
    network = args.network.resolve()
    if root.is_relative_to(network):
        raise SystemExit("Use a separate consumer root")
    if subprocess.check_output(["git", "status", "--porcelain", "--", "Cargo.toml", "Cargo.lock"], cwd=root):
        raise SystemExit(f"{root}: local changes to Cargo files")
    with preserve_files([root / "Cargo.toml", root / "Cargo.lock"]):
        sync(root, network)


if __name__ == "__main__":
    main()
