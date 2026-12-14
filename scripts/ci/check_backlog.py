#!/usr/bin/env python3
"""Validate the task backlog in docs/tasks/issues, list ready tasks, or allocate an ID.

    check_backlog.py            validate every task file
    check_backlog.py --ready    print tasks without blockers
    check_backlog.py --new-id AREA
"""

from __future__ import annotations

import random
import re
import sys
import time
from pathlib import Path

ISSUES = Path(__file__).resolve().parents[2] / "docs/tasks/issues"
AREAS = {
    "engine": "ENG", "rust-native": "RST", "diagnostics": "DGN", "transport": "TRN",
    "outbound": "OUT", "dns": "DNS", "routing": "RTE", "vpn": "VPN", "proxy": "PRX",
    "relay": "RLY", "android": "AND", "ui": "UIX", "data": "DAT", "service": "SVC",
    "testing": "TST", "ci": "CIC", "epic": "EPC",
}
PRIORITIES = ("critical", "high", "medium", "low")
REQUIRED = ("id", "title", "area", "priority")
OPTIONAL = ("parent", "blocked_by")
FRONTMATTER = re.compile(r"\A---\n(.*?)\n---\n", re.DOTALL)


def parse(path: Path) -> dict[str, str]:
    match = FRONTMATTER.match(path.read_text(encoding="utf-8"))
    if not match:
        raise ValueError("missing frontmatter")
    fields: dict[str, str] = {}
    for line in match.group(1).splitlines():
        key, sep, value = line.partition(":")
        if not sep:
            raise ValueError(f"bad frontmatter line: {line!r}")
        fields[key.strip()] = value.strip()
    return fields


def refs(value: str) -> list[str]:
    return [item.strip() for item in value.strip("[]").split(",") if item.strip()]


def load(issues: Path) -> tuple[dict[str, dict[str, str]], list[str]]:
    tasks: dict[str, dict[str, str]] = {}
    errors: list[str] = []
    for path in sorted(issues.glob("*.md")):
        try:
            fields = parse(path)
        except ValueError as error:
            errors.append(f"{path.name}: {error}")
            continue
        fields["_file"] = path.name
        missing = [key for key in REQUIRED if not fields.get(key)]
        unknown = sorted(set(fields) - set(REQUIRED) - set(OPTIONAL) - {"_file"})
        if missing:
            errors.append(f"{path.name}: missing {', '.join(missing)}")
            continue
        if unknown:
            errors.append(f"{path.name}: unknown keys {', '.join(unknown)}")
        prefix = AREAS.get(fields["area"])
        if prefix is None:
            errors.append(f"{path.name}: unknown area {fields['area']!r}")
        elif not re.fullmatch(rf"{prefix}-\d+", fields["id"]):
            errors.append(f"{path.name}: id {fields['id']!r} must be {prefix}-<digits>")
        if fields["priority"] not in PRIORITIES:
            errors.append(f"{path.name}: unknown priority {fields['priority']!r}")
        if fields["id"] in tasks:
            errors.append(f"{path.name}: duplicate id {fields['id']} (also {tasks[fields['id']]['_file']})")
        tasks[fields["id"]] = fields
    for fields in tasks.values():
        for target in refs(fields.get("parent", "")) + refs(fields.get("blocked_by", "")):
            if target not in tasks:
                errors.append(f"{fields['_file']}: reference to missing task {target}; drop it when that task is done")
    return tasks, errors


def main(argv: list[str]) -> int:
    if argv[:1] == ["--new-id"] and len(argv) == 2:
        prefix = AREAS.get(argv[1])
        if prefix is None:
            print(f"unknown area {argv[1]!r}; use one of: {', '.join(AREAS)}", file=sys.stderr)
            return 2
        print(f"{prefix}-{time.time_ns() // 1_000_000}{random.randrange(1000):03d}")
        return 0
    tasks, errors = load(ISSUES)
    for error in errors:
        print(f"error: {error}", file=sys.stderr)
    if errors:
        return 1
    if argv == ["--ready"]:
        for fields in sorted(tasks.values(), key=lambda f: (PRIORITIES.index(f["priority"]), f["id"])):
            if not refs(fields.get("blocked_by", "")):
                print(f"{fields['id']}  {fields['priority']:<8}  {fields['title']}")
    elif argv:
        print(__doc__, file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
