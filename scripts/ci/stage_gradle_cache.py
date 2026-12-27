"""Stage a bounded set of Gradle task outputs for actions/cache on the same runner."""

import os
import re
from pathlib import Path

MAX_BYTES = 128 * 1024 * 1024


def stage_cache(temp: Path, budget: int = MAX_BYTES) -> int:
    source = temp / "gradle-build-cache"
    seed = temp / "gradle-build-seed"
    seed.mkdir()
    if not source.is_dir() or source.is_symlink():
        return 0
    entries = []
    for path in source.iterdir():
        if re.fullmatch("[0-9a-f]{32}", path.name) and not path.is_symlink() and path.is_file():
            info = path.stat()
            entries.append((info.st_mtime_ns, info.st_size, path))

    used = 0
    for _, size, path in sorted(entries, reverse=True):
        if used + size <= budget:
            (seed / path.name).hardlink_to(path)
            used += size
    return used


if __name__ == "__main__":
    print(f"Staged {stage_cache(Path(os.environ['RUNNER_TEMP']))} bytes of Gradle task outputs")
