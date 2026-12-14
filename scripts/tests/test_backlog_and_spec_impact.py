from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from scripts.ci.check_backlog import load
from scripts.ci.check_spec_impact import warnings


def task(task_id: str, area: str = "ui", extra: str = "") -> str:
    return f"---\nid: {task_id}\ntitle: T {task_id}\narea: {area}\npriority: high\n{extra}---\n\n## Goal\n"


class BacklogTest(unittest.TestCase):
    def check(self, files: dict[str, str]) -> list[str]:
        with tempfile.TemporaryDirectory() as tmp:
            for name, text in files.items():
                (Path(tmp) / name).write_text(text, encoding="utf-8")
            return load(Path(tmp))[1]

    def test_valid_backlog_with_resolved_references(self) -> None:
        self.assertEqual(
            self.check({"a.md": task("UIX-1"), "b.md": task("UIX-2", extra="parent: UIX-1\nblocked_by: [UIX-1]\n")}),
            [],
        )

    def test_waiting_bodies_and_quoted_values(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "a.md").write_text(task("UIX-1"), encoding="utf-8")
            (root / "b.md").write_text(task("UIX-2").replace("## Goal", "Blocked: vendor release\n\n## Goal"), encoding="utf-8")
            (root / "c.md").write_text(task("UIX-3").replace("## Goal", "Pending verification: device run\n\n## Goal"), encoding="utf-8")
            (root / "d.md").write_text(task("UIX-4", extra='blocked_by: ["UIX-1"]\n').replace("area: ui", 'area: "ui"'), encoding="utf-8")
            tasks, errors = load(root)
        self.assertEqual(errors, [])
        self.assertEqual([t for t, f in sorted(tasks.items()) if f["_waiting"]], ["UIX-2", "UIX-3"])

    def test_reference_to_closed_task_fails(self) -> None:
        errors = self.check({"b.md": task("UIX-2", extra="blocked_by: [UIX-1]\n")})
        self.assertEqual(len(errors), 1)
        self.assertIn("missing task UIX-1", errors[0])

    def test_wrong_prefix_unknown_key_and_duplicate_id_fail(self) -> None:
        errors = self.check({
            "a.md": task("DGN-1"),
            "b.md": task("UIX-3", extra="status: doing\n"),
            "c.md": task("UIX-3"),
        })
        self.assertEqual(len(errors), 3)
        self.assertTrue(any("must be UIX-<digits>" in e for e in errors))
        self.assertTrue(any("unknown keys status" in e for e in errors))
        self.assertTrue(any("duplicate id UIX-3" in e for e in errors))


class SpecImpactTest(unittest.TestCase):
    CODE = "core/service/src/main/kotlin/Foo.kt"
    TEST = "core/service/src/test/kotlin/FooTest.kt"
    SPEC = "docs/specs/vpn-lifecycle.md"

    def test_code_without_spec_or_trailer_warns(self) -> None:
        self.assertEqual(len(warnings([self.CODE], "fix: x")), 1)
        for path in (
            "native/rust/crates/core/ripdpi-proxy/src/lib.rs",
            "core/data/settings/src/main/kotlin/Settings.kt",
            "core/service/src/extended/kotlin/RootHelperManager.kt",
            "app/src/github/kotlin/GithubUpdateManager.kt",
        ):
            with self.subTest(path=path):
                self.assertEqual(len(warnings([path], "fix: x")), 1)

    def test_trailer_spec_update_or_test_only_change_is_quiet(self) -> None:
        self.assertEqual(warnings([self.CODE], "fix: x\n\nSpec-Impact: none\n"), [])
        self.assertEqual(warnings([self.CODE, self.SPEC], "feat: x"), [])
        self.assertEqual(warnings([self.TEST, "native/rust/crates/dev/h/tests/a.rs"], "test: x"), [])
        quiet = [
            "app/src/main/res/values/strings_home.xml",
            "core/data/settings/src/testShared/kotlin/Fake.kt",
            "app/src/androidTestExtended/kotlin/RootTest.kt",
            "native/rust/crates/dev/ripdpi-bench/src/lib.rs",
        ]
        self.assertEqual(warnings(quiet, "chore: x"), [])

    def test_code_test_and_spec_together_flags_review(self) -> None:
        found = warnings([self.CODE, self.TEST, self.SPEC], "feat: x")
        self.assertEqual(len(found), 1)
        self.assertIn("review the docs/specs diff", found[0])


if __name__ == "__main__":
    unittest.main()
