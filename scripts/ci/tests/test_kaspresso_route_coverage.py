#!/usr/bin/env python3
"""Tests for kaspresso_route_coverage.py."""

from __future__ import annotations

import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import kaspresso_route_coverage as coverage  # noqa: E402 (sys.path tweak above)

ROUTES = textwrap.dedent(
    """
    sealed class Route {
        @Serializable
        data object Home : Route() {
            override val stableRoute = "home"
        }

        @Serializable
        data class RuleEditor(
            val ruleId: String? = null,
        ) : Route() {
            override val stableRoute = "rule_editor"
        }

        data class NotARoute(val value: Int)

        @Serializable
        data object HomeDetails : Route() {
            override val stableRoute = "home_details"
        }
    }
    """
)


class RouteCoverageTest(unittest.TestCase):
    def test_finds_leaf_routes_including_wrapped_data_classes(self) -> None:
        self.assertEqual(coverage.leaf_routes(ROUTES), ["Home", "RuleEditor", "HomeDetails"])

    def test_route_name_prefix_does_not_count_as_coverage(self) -> None:
        routes = ["Home", "RuleEditor", "HomeDetails"]
        covered = coverage.covered_routes(["launch(Route.HomeDetails.route)"], routes)
        self.assertEqual(covered, {"HomeDetails"})

    def test_report_lists_uncovered_routes(self) -> None:
        report = coverage.render(["Home", "RuleEditor"], {"Home"})
        self.assertIn("1 of 2 routes", report)
        self.assertIn("Execution is unverified", report)
        self.assertIn("Not referenced: `RuleEditor`", report)

    def test_outcomes_require_exactly_one_passing_test_in_each_area(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            results = Path(directory)
            for case in coverage.CRITICAL_JOURNEYS:
                area = results / case.split(".", 1)[0]
                area.mkdir(exist_ok=True)
                name, method = case.split("#")
                path = area / f"{method}.xml"
                xml = (
                    '<testsuite tests="1" failures="0" errors="0" skipped="0">'
                    f'<testcase classname="com.poyka.ripdpi.ui.journeys.{name}" name="{method}"/>'
                    '</testsuite>'
                )
                path.write_text(xml)
            self.assertIn(method, coverage.verify_journeys(results))
            for invalid in [
                xml.replace(method, "anotherTest"),
                xml.replace('skipped="0"', 'skipped="1"').replace('/>', '><skipped/></testcase>'),
                xml.replace('failures="0"', 'failures="1"').replace('/>', '><failure/></testcase>'),
            ]:
                path.write_text(invalid)
                with self.assertRaises(ValueError):
                    coverage.verify_journeys(results)
            path.write_text(xml)
            (area / "duplicate.xml").write_text(xml)
            with self.assertRaises(ValueError):
                coverage.verify_journeys(results)

    def test_repository_routes_parse(self) -> None:
        routes = [
            route
            for path in coverage.ROUTE_FILES
            for route in coverage.leaf_routes(path.read_text(encoding="utf-8"))
        ]
        self.assertIn("Status", routes)
        self.assertIn("RootModeStrategies", routes)
        self.assertEqual(len(routes), len(set(routes)))


if __name__ == "__main__":
    unittest.main()
