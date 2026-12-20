#!/usr/bin/env python3
"""Check what the external Gradle consumer actually packaged."""

import argparse
from pathlib import Path
from zipfile import ZipFile

from verify_native_elfs import EXPECTED_NATIVE_LIBRARIES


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
        assets = Path(__file__).resolve().parents[2] / "native/rust/crates/dpi/ripdpi-strategy-config/assets"
        if archive.read("assets/lua/lua-manifest.json") != (assets / edition / "lua/lua-manifest.json").read_bytes():
            raise SystemExit(f"{apk}: wrong Lua manifest for {edition}")
        print(f"{apk.name}: {edition} runtime present for {abi}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("abi")
    parser.add_argument("--require-xray", action="store_true")
    args = parser.parse_args()
    for edition in ("standard", "extended"):
        (apk,) = (args.directory / edition / "debug").glob("*.apk")
        verify(apk, edition, args.abi, args.require_xray)
