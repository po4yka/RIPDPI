#!/usr/bin/env python3
"""Pin external sources while retaining offline builds from a Git archive."""

import argparse
import json
import re
import subprocess
import tomllib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LOCK = Path("gradle/library-sources.json")
LIBRARIES = {
    "network": ("ripdpi-network", {"native/rust/network": ""}),
    "android": ("ripdpi-android-libraries", {
        path: path for path in (
            "core/engine", "core/engine-api", "core/data/catalog",
            "core/data/model", "core/data/runtime-state", "core/data/settings",
        )
    }),
}


def git(*args, data=None):
    return subprocess.run(
        ["git", *args], input=data, cwd=ROOT, stdout=subprocess.PIPE, check=True
    ).stdout


def oid(revision):
    return git("rev-parse", "--verify", revision).decode().strip()


def upstream(name, commit):
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise SystemExit("Specify the full commit SHA.")
    repo, paths = LIBRARIES[name]
    ref = f"refs/library-sources/{name}"
    git("fetch", "--quiet", "--no-tags", "--no-write-fetch-head", "--no-recurse-submodules",
        f"https://github.com/po4yka/{repo}.git", f"refs/heads/main:{ref}")
    if subprocess.run(["git", "merge-base", "--is-ancestor", commit, ref], cwd=ROOT).returncode:
        raise SystemExit(f"{name}: commit is not on upstream main")
    if oid(commit + "^{commit}") != commit:
        raise SystemExit("Pin a commit, not a tag object.")
    if name == "network":
        version = tomllib.loads(git("show", commit + ":Cargo.toml").decode())["workspace"]["package"]["version"]
    else:
        versions = re.findall(r"^version=(.+)$", git("show", commit + ":gradle.properties").decode(), re.M)
        (version,) = versions
    trees = {dest: oid(f"{commit}:{src}") for dest, src in paths.items()}
    return {"commit": commit, "version": version, "trees": trees}


def require_clean(paths):
    changes = git("ls-files", "--modified", "--deleted", "--others", "--exclude-standard", "--", *paths)
    if changes:
        raise SystemExit("Unstaged library changes:\n" + changes.decode(errors="replace"))


def verify(name, pin, index):
    paths = LIBRARIES[name][1]
    require_clean(paths)
    actual = {path: oid(f"{index}:{path}") for path in paths}
    if actual != pin["trees"]:
        raise SystemExit(f"{name}: source tree differs from the pin. Change the upstream repository first.")
    if not re.fullmatch(r"[0-9a-f]{40}", pin["commit"]) or not pin["version"]:
        raise SystemExit(f"{name}: invalid library pin")


def update(name, commit, pins):
    require_clean([LOCK])
    paths = LIBRARIES[name][1]
    if git("status", "--porcelain", "--", *paths):
        raise SystemExit("Commit or move local changes in the selected library first.")
    if name in pins:
        verify(name, pins[name], "HEAD")
    pin = upstream(name, commit)
    patch = b"".join(
        git("diff", "--binary", "--no-renames", "--no-ext-diff", "--no-textconv",
            f"--src-prefix=a/{path}/", f"--dst-prefix=b/{path}/", f"HEAD:{path}", tree)
        for path, tree in pin["trees"].items()
    )
    if patch:
        git("apply", "--index", "-", data=patch)
    verify(name, pin, oid_from_index())
    pins[name] = pin
    (ROOT / LOCK).write_text(json.dumps(pins, indent=2, sort_keys=True) + "\n")
    git("add", "--", LOCK)
    print(f"{name} {pin['version']} {commit}")


def oid_from_index():
    return git("write-tree").decode().strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    check = commands.add_parser("check")
    check.add_argument("--remote", action="store_true")
    change = commands.add_parser("update")
    change.add_argument("name", choices=LIBRARIES)
    change.add_argument("commit")
    checkout = commands.add_parser("checkout")
    checkout.add_argument("name", choices=LIBRARIES)
    checkout.add_argument("destination", type=Path)
    args = parser.parse_args()
    pins = json.loads((ROOT / LOCK).read_text()) if (ROOT / LOCK).exists() else {}
    if args.command == "update":
        update(args.name, args.commit, pins)
        return
    require_clean([LOCK])
    if pins.keys() != LIBRARIES.keys():
        raise SystemExit("Incomplete library pins")
    index = oid_from_index()
    for name, pin in pins.items():
        verify(name, pin, index)
        if args.command == "checkout" and args.name != name:
            continue
        if args.command == "checkout" or args.remote:
            if upstream(name, pin["commit"]) != pin:
                raise SystemExit(f"{name}: version or source differs from the pinned upstream commit")
        if args.command == "checkout":
            args.destination.mkdir()
            subprocess.run(["tar", "-x", "-C", args.destination], input=git("archive", pin["commit"]), check=True)
        print(f"{name} {pin['version']} {pin['commit']}")


if __name__ == "__main__":
    main()
