"""Bind prebuilt Rust libraries to the source checkout that built each ABI."""

import argparse
import hashlib
import json
from pathlib import Path
import sys

import library_sources

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "external/android-libraries/scripts/native"))
from runtime_archive import LIBRARIES, MACHINES, binding_digest


def provenance() -> dict[str, str]:
    pins = json.loads((ROOT / library_sources.LOCK).read_text())
    for name in ("network", "android"):
        library_sources.verify(name, pins[name])
    return {"networkRevision": pins["network"]["commit"], "jniContractSha256": binding_digest()}


def shard(directory: Path, abi: str, edition: str, source: dict[str, str], *, seal: bool) -> None:
    digests = {}
    for library in LIBRARIES:
        path = directory / f"lib{library}.so"
        with path.open("rb") as stream:
            digests[path.name] = hashlib.file_digest(stream, "sha256").hexdigest()
    privileged = b"additionalHookMarkers" in (directory / "libripdpi.so").read_bytes()
    if privileged != (edition == "extended"):
        raise ValueError(f"Unexpected privileged diagnostics in {edition} JNI shard for {abi}")
    expected = {**source, "abi": abi, "edition": edition, "libraries": digests}
    manifest = directory / "native-shard.json"
    if seal:
        manifest.write_text(json.dumps(expected, indent=2) + "\n")
    else:
        actual = json.loads(manifest.read_text())
        if actual != expected:
            fields = [key for key in expected if actual.get(key) != expected[key]]
            raise ValueError(f"Incompatible prebuilt JNI libraries in {directory}: {fields}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    seal = commands.add_parser("seal")
    seal.add_argument("directory", type=Path)
    seal.add_argument("abi", choices=MACHINES)
    verify = commands.add_parser("verify")
    verify.add_argument("directory", type=Path)
    verify.add_argument("edition", choices=("standard", "extended"))
    verify.add_argument("abis", nargs="+", choices=MACHINES)
    args = parser.parse_args()
    source = provenance()
    if args.command == "seal":
        for prefix, edition in (("jniLibs", "extended"), ("playJniLibs", "standard")):
            shard(args.directory / f"{prefix}-{args.abi}", args.abi, edition, source, seal=True)
    else:
        for abi in args.abis:
            shard(args.directory / abi, abi, args.edition, source, seal=False)
