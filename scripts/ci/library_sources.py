#!/usr/bin/env python3
"""Manage the two library submodules by release version."""

import argparse
import json
import os
import re
import subprocess
import tomllib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LOCK = Path("gradle/library-sources.json")
LIBRARIES = {
    "network": ("native/rust/network", "ripdpi-network"),
    "android": ("external/android-libraries", "ripdpi-android-libraries"),
}


def git(*args, directory=None):
    env = os.environ.copy()
    if directory:
        for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_PREFIX",
                    "GIT_COMMON_DIR", "GIT_OBJECT_DIRECTORY", "GIT_ALTERNATE_OBJECT_DIRECTORIES"):
            env.pop(key, None)
    return subprocess.check_output(["git", *args], cwd=ROOT / (directory or "."), env=env)


def manifest_version(name, commit):
    path, _ = LIBRARIES[name]
    if name == "network":
        manifest = git("show", commit + ":Cargo.toml", directory=path).decode()
        return tomllib.loads(manifest)["workspace"]["package"]["version"]
    properties = git("show", commit + ":gradle.properties", directory=path).decode()
    (version,) = re.findall(r"^version=(.+)$", properties, re.M)
    return version


def release(name, version):
    path, repo = LIBRARIES[name]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise SystemExit("Specify a release version such as 0.1.0.")
    tag = f"refs/tags/v{version}"
    main = "refs/library-sources/main"
    options = ["--unshallow"] if git("rev-parse", "--is-shallow-repository", directory=path).strip() == b"true" else []
    git("fetch", "--quiet", "--no-tags", "--no-recurse-submodules", "--no-write-fetch-head",
        *options, f"https://github.com/po4yka/{repo}.git", f"{tag}:{tag}", f"refs/heads/main:{main}", directory=path)
    commit = git("rev-parse", tag + "^{commit}", directory=path).decode().strip()
    try:
        git("merge-base", "--is-ancestor", commit, main, directory=path)
    except subprocess.CalledProcessError:
        raise SystemExit(f"{name}: commit is not on upstream main") from None
    if manifest_version(name, commit) != version:
        raise SystemExit(f"{name}: manifest version differs from v{version}")
    return {"commit": commit, "version": version}


def verify(name, pin):
    path, repo = LIBRARIES[name]
    for field, value in (("path", path), ("url", f"https://github.com/po4yka/{repo}.git")):
        if git("config", "--file", ".gitmodules", f"submodule.{name}.{field}").decode().strip() != value:
            raise SystemExit(f"{name}: unexpected submodule {field}")
    if not (ROOT / path / ".git").exists():
        raise SystemExit(f"{name}: missing dependency. Run just setup.")
    if not git("ls-files", "--stage", "--", path).startswith(f"160000 {pin['commit']} 0\t".encode()):
        raise SystemExit(f"{name}: Git index differs from the library pin")
    if git("rev-parse", "HEAD", directory=path).decode().strip() != pin["commit"]:
        raise SystemExit(f"{name}: checkout differs from the library pin. Run just setup.")
    if git("status", "--porcelain", "--untracked-files=all", directory=path):
        raise SystemExit(f"{name}: local changes in {path}")
    if manifest_version(name, pin["commit"]) != pin["version"]:
        raise SystemExit(f"{name}: pinned version differs from the manifest")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    check = commands.add_parser("check")
    check.add_argument("--remote", action="store_true")
    change = commands.add_parser("update")
    change.add_argument("name", choices=LIBRARIES)
    change.add_argument("version")
    checkout = commands.add_parser("checkout")
    checkout.add_argument("name", choices=LIBRARIES)
    checkout.add_argument("destination", type=Path)
    args = parser.parse_args()
    if git("ls-files", "--modified", "--deleted", "--others", "--", LOCK, ".gitmodules"):
        raise SystemExit("Unstaged changes to library pins or .gitmodules")
    pins = json.loads((ROOT / LOCK).read_text())
    if pins.keys() != LIBRARIES.keys():
        raise SystemExit("Incomplete library pins")
    for name, pin in pins.items():
        if args.command != "check" and args.name != name:
            continue
        path, _ = LIBRARIES[name]
        verify(name, pin)
        if args.command == "update":
            pin = pins[name] = release(name, args.version)
            git("checkout", "--quiet", "--detach", "--no-overwrite-ignore", pin["commit"], directory=path)
            (ROOT / LOCK).write_text(json.dumps(pins, indent=2, sort_keys=True) + "\n")
            git("add", "--", LOCK, path)
            verify(name, pin)
        elif args.command == "checkout":
            args.destination.mkdir()
            subprocess.run(["tar", "-x", "-C", args.destination],
                           input=git("archive", pin["commit"], directory=path), check=True)
        elif args.remote and release(name, pin["version"]) != pin:
            raise SystemExit(f"{name}: commit differs from the upstream release")
        print(f"{name} {pin['version']} {pin['commit']}")


if __name__ == "__main__":
    main()
