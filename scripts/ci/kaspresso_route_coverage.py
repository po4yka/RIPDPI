#!/usr/bin/env python3
"""List static route references and verify critical journey outcomes from JUnit XML."""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common import REPO_ROOT as ROOT
from validate_android_junit_results import validate

CRITICAL_JOURNEYS = (
    "settings.BackupRestoreKaspressoTest#exportedBackupHoldsTheRuleAndImportPreviewsIt",
    "diagnostics.DiagnosticsScanProgressKaspressoTest#cancellingAScanLeavesTheProgressState",
    "imports.SubscriptionImportKaspressoTest#linkThatIsNotASubscriptionIsRejectedAndSavesNothing",
)


def verify_journeys(results: Path) -> str:
    lines = ["## Verified Kaspresso journeys", ""]
    for journey in CRITICAL_JOURNEYS:
        validate(
            results / journey.split(".", 1)[0],
            f"com.poyka.ripdpi.ui.journeys.{journey}",
            expected_count=1,
            expected_total_count=None,
            minimum_total_count=None,
            forbid_skips=True,
        )
        lines.append(f"- Passed `{journey}`")
    return "\n".join(lines) + "\n"


NAVIGATION_PATH = "kotlin/com/poyka/ripdpi/ui/navigation"
ROUTE_FILES = (
    ROOT / "app/src/main" / NAVIGATION_PATH / "Route.kt",
    ROOT / "app/src/extended" / NAVIGATION_PATH / "DistributionSettings.kt",
)
JOURNEYS_DIR = ROOT / "app/src/androidTest/kotlin/com/poyka/ripdpi/ui/journeys"
LEAF_ROUTE = re.compile(r"^\s*(?:internal )?data (?:object|class) (\w+)\b.*:\s*Route\(\)", re.MULTILINE | re.DOTALL)


def leaf_routes(route_source: str) -> list[str]:
    # A data class header can wrap across lines before `: Route()`, so match each declaration up to its brace.
    names = []
    for declaration in re.split(r"(?=^\s*(?:internal )?data (?:object|class) )", route_source, flags=re.MULTILINE):
        match = LEAF_ROUTE.match(declaration.split("{", 1)[0])
        if match:
            names.append(match.group(1))
    return names


def covered_routes(journey_sources: list[str], routes: list[str]) -> set[str]:
    text = "\n".join(journey_sources)
    return {route for route in routes if re.search(rf"\bRoute\.{route}\b", text)}


def render(routes: list[str], covered: set[str]) -> str:
    missing = [route for route in routes if route not in covered]
    lines = [
        "## Static Kaspresso route references",
        "",
        f"{len(covered)} of {len(routes)} routes appear in journey source. Execution is unverified.",
        "",
        "Not referenced: " + (", ".join(f"`{route}`" for route in missing) if missing else "none"),
    ]
    return "\n".join(lines) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--summary", type=Path, help="Append the Markdown report to this file (GITHUB_STEP_SUMMARY).")
    parser.add_argument("--results", type=Path, help="Verify required outcomes in the per-area results directories.")
    args = parser.parse_args()

    routes = [route for file in ROUTE_FILES for route in leaf_routes(file.read_text(encoding="utf-8"))]
    sources = [path.read_text(encoding="utf-8") for path in sorted(JOURNEYS_DIR.rglob("*.kt"))]
    report = render(routes, covered_routes(sources, routes))
    if args.results is not None:
        try:
            report += "\n" + verify_journeys(args.results)
        except ValueError as error:
            print(error, file=sys.stderr)
            return 1
    print(report, end="")
    if args.summary:
        with args.summary.open("a", encoding="utf-8") as summary:
            summary.write(report)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
