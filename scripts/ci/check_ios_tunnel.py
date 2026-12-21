"""Check the packet runtime and its production dependencies on both iOS targets."""

from pathlib import Path
import subprocess
import sys

WORKSPACE = Path(__file__).resolve().parents[2] / "native/rust"
sys.path.insert(0, str(WORKSPACE / "network"))
from check_ios_crates import IOS_TARGETS, dependencies, forbidden_links, workspace_metadata


def main() -> None:
    excluded = set(workspace_metadata()["metadata"]["ripdpi"]["protocol-profiles"]["android-only"])
    excluded.add("ripdpi-protect-registry")
    for target in IOS_TARGETS:
        args = [
            "--locked", "--manifest-path", str(WORKSPACE / "Cargo.toml"),
            "--target", target, "-p", "ripdpi-tunnel-core", "-p", "ripdpi-ios", "--no-default-features",
        ]
        forbidden = forbidden_links(dependencies(args), excluded)
        if forbidden:
            raise SystemExit(f"Unsupported dependencies on {target}: {sorted(forbidden)}")
        subprocess.run(["cargo", "check", *args], cwd=WORKSPACE, check=True)


if __name__ == "__main__":
    main()
