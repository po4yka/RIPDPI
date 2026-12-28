"""Reuse native CI artifacts whose inputs did not change.

A producer job uploads a small marker artifact named after the digest of its
inputs. A pull request that has the same digest downloads the artifacts of that
earlier run and skips the build. Pushes to main always build from source.
The iOS checks have no artifacts to restore: their marker proves a passed check.
A push to main also skips an iOS check that passed on main with the same digest.
A skipped check uploads no marker, so it runs again when the marker expires.

Runs on main and on the same branch are trusted. A person with write access can
forge a marker on their own branch, but cannot make main or a release use it.

The digest reads the git index, which holds the content hash of each file and
the commit of each submodule. CATALOG_PINS lists the tools and the plugins that
run the native Gradle tasks, so an app dependency update keeps the digest.
"""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
from pathlib import Path

import tomllib

ROOT = Path(__file__).resolve().parents[2]
SHARED_PATHS = (
    ".github/actions/setup-android-rust",
    "gradle.properties",
    "scripts/ci/android-sdk-install.sh",
    "scripts/ci/native_reuse.py",
    "scripts/native",
)
RUST_PATHS = (
    *SHARED_PATHS,
    ".gitmodules",
    "build-logic",
    "build.gradle.kts",
    "core/engine-native",
    "external/android-libraries",
    "gradle/gradle-daemon-jvm.properties",
    "gradle/library-sources.json",
    "gradle/repositories.settings.gradle.kts",
    "gradle/wrapper",
    "gradlew",
    "native",
    "scripts/ci/library_sources.py",
    "scripts/ci/native_shard.py",
    "settings.gradle.kts",
)
XRAY_PATHS = (
    *SHARED_PATHS,
    ".github/actions/build-xray",
    "native/xray",
    "scripts/tests/test_libxray_artifacts.py",
)
IOS_NETWORK_PATHS = (
    ".gitmodules",
    "gradle/library-sources.json",
    "native/rust/network",
    "scripts/ci/library_sources.py",
    "scripts/ci/native_reuse.py",
)
IOS_PATHS = (
    "apple",
    "native/rust/.cargo",
    "native/rust/Cargo.lock",
    "native/rust/Cargo.toml",
    "native/rust/crates/apple",
    "native/rust/crates/tunnel",
    "native/rust/network",
    "native/rust/rust-toolchain.toml",
    "scripts/ci/cargo-guarded.sh",
    "scripts/ci/check_ios_tunnel.py",
    "scripts/ci/native_reuse.py",
    "scripts/native",
)
JOB_PATHS = {
    "rust-native-packaging": RUST_PATHS,
    "rust-native-x86_64": RUST_PATHS,
    "pluggable-transport-assets": RUST_PATHS,
    "xray-native": XRAY_PATHS,
    "rust-ios-network-check": IOS_NETWORK_PATHS,
    "rust-ios-check": IOS_PATHS,
}
MAIN_REUSE_JOBS = ("rust-ios-network-check", "rust-ios-check")
CATALOG_PINS = (
    "agp",
    "cargo-about",
    "go-licenses",
    "gomobile",
    "kotlin-compose",
    "kotlinx-serialization",
    "libxray",
    "xray-core",
)
DOWNLOAD_TIMEOUT_SECONDS = 180


def input_digest(job: str, variant: str, root: Path = ROOT) -> str:
    paths = JOB_PATHS[job]
    tracked = subprocess.check_output(["git", "ls-files", "-s", "--", *paths], cwd=root, text=True)
    listed = [line.split("\t", 1)[1] for line in tracked.splitlines()]
    for path in paths:
        if not any(name == path or name.startswith(path + "/") for name in listed):
            raise ValueError(f"Native input is not tracked: {path}")
    workflow = (root / ".github/workflows/ci.yml").read_text()
    recipe = re.search(rf"(?ms)^  {re.escape(job)}:\n.*?(?=^  [\w-]+:\n|\Z)", workflow)[0]
    versions = tomllib.loads((root / "gradle/libs.versions.toml").read_text())["versions"]
    pins = {name: versions[name] for name in CATALOG_PINS}
    payload = json.dumps([job, variant, tracked, recipe, pins])
    return hashlib.sha256(payload.encode()).hexdigest()


def trusted_run(artifacts: list[dict], branch: str) -> int | None:
    """Return the newest run on main or on this branch; a fork can choose any artifact name."""
    for artifact in sorted(artifacts, key=lambda item: item["created_at"], reverse=True):
        run = artifact["workflow_run"]
        if (
            run
            and not artifact["expired"]
            and run["head_repository_id"] == run["repository_id"]
            and run["head_branch"] in ("main", branch)
        ):
            return run["id"]
    return None


def trusted_branch(job: str) -> str | None:
    if os.environ["GITHUB_EVENT_NAME"] == "pull_request":
        return os.environ["GITHUB_HEAD_REF"]
    if (
        os.environ["GITHUB_EVENT_NAME"] == "push"
        and os.environ["GITHUB_REF"] == "refs/heads/main"
        and job in MAIN_REUSE_JOBS
    ):
        return "main"
    return None


def restore(marker: str, downloads: list[tuple[str, Path]], branch: str) -> bool:
    response = subprocess.check_output(
        ["gh", "api", f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/artifacts?name={marker}&per_page=100"],
        text=True,
        timeout=DOWNLOAD_TIMEOUT_SECONDS,
    )
    run = trusted_run(json.loads(response)["artifacts"], branch)
    if run is None:
        return False
    for name, directory in downloads:
        directory.mkdir(parents=True, exist_ok=True)
        subprocess.run(
            ["gh", "run", "download", str(run), "--name", name, "--dir", str(directory)],
            check=True,
            timeout=DOWNLOAD_TIMEOUT_SECONDS,
        )
        if not any(directory.iterdir()):
            raise ValueError(f"Empty artifact {name} in run {run}")
    print(f"Reused native artifacts from run {run}")
    return True


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("job", choices=JOB_PATHS)
    parser.add_argument("--variant", default="all")
    parser.add_argument("--download", action="append", default=[], metavar="ARTIFACT=DIRECTORY")
    args = parser.parse_args()
    downloads = [(name, Path(path)) for name, path in (item.split("=", 1) for item in args.download)]
    digest = input_digest(args.job, args.variant)
    marker = f"native-inputs-{args.job}-{args.variant}-{digest}"
    hit = False
    branch = trusted_branch(args.job)
    if branch:
        try:
            hit = restore(marker, downloads, branch)
        except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
            print(f"::warning::Cannot reuse native artifacts, building from source: {error}")
            for _, directory in downloads:
                shutil.rmtree(directory, ignore_errors=True)
    print(f"{marker}: {'reused' if hit else 'build'}")
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        output.write(f"hit={str(hit).lower()}\nmarker={marker}\n")


if __name__ == "__main__":
    main()
