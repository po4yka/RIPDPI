#!/usr/bin/env python3
"""Check what the external Gradle consumer actually packaged."""

import argparse
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from verify_native_elfs import EXPECTED_NATIVE_LIBRARIES


ROOT = Path(__file__).resolve().parents[2]


def check_archive_contract(directory: Path, abi: str) -> None:
    verifier = ROOT / "external/android-libraries/scripts/native/runtime_archive.py"
    network = json.loads((ROOT / "gradle/library-sources.json").read_text())["network"]["commit"]
    aar = directory / "engine-native-extended-debug.aar"
    record = json.loads(aar.with_suffix(".aar.json").read_text())
    if record["networkRevision"] != network:
        raise SystemExit(f"{aar}: wrong network revision")
    with TemporaryDirectory() as temporary:
        archive = Path(temporary) / aar.name
        archive.symlink_to(aar.resolve())
        sidecar = archive.with_suffix(".aar.json")
        command = [sys.executable, verifier, archive, "extended", "debug", abi]
        sidecar.write_text(json.dumps(record))
        subprocess.run(command, check=True)
        mismatches = {
            "engineVersion": "0.0.0", "jniContractSha256": "0" * 64,
            "edition": "standard", "buildType": "release", "abis": [], "sha256": "0" * 64,
        }
        for field, invalid in mismatches.items():
            sidecar.write_text(json.dumps({**record, field: invalid}))
            result = subprocess.run(command, capture_output=True, text=True)
            if result.returncode == 0 or "ValueError:" not in result.stderr:
                raise SystemExit(f"{aar}: expected a contract rejection for {field}: {result.stderr}")
        print(f"{aar.name}: rejected {len(mismatches)} incompatible manifests")


def verify(apk: Path, edition: str, abi: str, linked_xray: bool) -> None:
    with ZipFile(apk) as archive:
        names = set(archive.namelist())
        required = {f"lib/{abi}/{name}" for name in EXPECTED_NATIVE_LIBRARIES}
        required.update({"assets/lua/lua-manifest.json", "assets/notices/rust-crates.json"})
        if linked_xray:
            required.update({f"lib/{abi}/libgojni.so", "assets/notices/go-modules.json"})
        helpers = {f"assets/bin/{abi}/{name}" for name in ("nfqws2", "ripdpi-root-helper")}
        if edition == "extended":
            required.update(helpers)
        elif any(name.endswith(("/nfqws2", "/ripdpi-root-helper")) for name in names):
            raise SystemExit(f"{apk}: standard edition contains a privileged helper")
        if missing := required - names:
            raise SystemExit(f"{apk}: missing {sorted(missing)}")
        assets = ROOT / "native/rust/network/crates/dpi/ripdpi-strategy-config/assets"
        if archive.read("assets/lua/lua-manifest.json") != (assets / edition / "lua/lua-manifest.json").read_bytes():
            raise SystemExit(f"{apk}: wrong Lua manifest for {edition}")
        print(f"{apk.name}: {edition} runtime present for {abi}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("abi")
    parser.add_argument("--require-xray", action="store_true")
    parser.add_argument("--native-archives", type=Path)
    args = parser.parse_args()
    if args.native_archives:
        check_archive_contract(args.native_archives, args.abi)
    for edition in ("standard", "extended"):
        (apk,) = (args.directory / edition / "debug").glob("*.apk")
        verify(apk, edition, args.abi, args.require_xray)
