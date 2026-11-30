from __future__ import annotations

import contextlib
import io
import json
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci"))

import check_structure as sut
from check_structure import Edge

CRATE = "native/rust/crates/demo"
GRADLE = "core/demo"
RUST_PAIR = ["crate::a", "crate::b"]
KOTLIN_PAIR = ["com.x.a", "com.x.b"]
MANIFEST = '[package]\nname = "demo"\nversion = "0.1.0"\nedition = "2024"\n'

A_USES_B = "use crate::b::B;\n\npub struct A(pub B);\n"
B_ALONE = "pub struct B;\n"
B_USES_A = "pub struct B;\n\npub fn make() -> super::a::A {\n    super::a::A(B)\n}\n"

KT_A_IMPORTS_B = "package com.x.a\n\nimport com.x.b.B\n\nclass A(val b: B)\n"
KT_B_ALONE = "package com.x.b\n\nclass B\n"
KT_B_IMPORTS_A = "package com.x.b\n\nimport com.x.a.A\n\nclass B {\n    fun owner(): A? = null\n}\n"


def crate(sources: dict[str, str], at: str = CRATE) -> dict[str, str]:
    return {f"{at}/Cargo.toml": MANIFEST, **{f"{at}/src/{name}": body for name, body in sources.items()}}


def gradle(sources: dict[str, str], at: str = GRADLE, source_set: str = "main") -> dict[str, str]:
    files = {f"{at}/src/{source_set}/kotlin/{name}": body for name, body in sources.items()}
    return {f"{at}/build.gradle.kts": "", **files}


def sources(directory: str, count: int, suffix: str = ".rs") -> dict[str, str]:
    return {f"{directory}/f{index:02}{suffix}": "" for index in range(count)}


class StructureCase(unittest.TestCase):
    def repo(self, tree: dict[str, str]) -> Path:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for name, body in tree.items():
            path = root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(body, encoding="utf-8")
        subprocess.run(["git", "init", "-q", str(root)], check=True)
        return root

    def scan(self, tree: dict[str, str]) -> list[sut.Violation]:
        root = self.repo(tree)
        files = sut.list_files(root)
        return sut.wide_directories(files) + sut.rust_cycles(root, files) + sut.kotlin_cycles(root, files)

    def run_gate(self, root: Path, *argv: str) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = sut.main(list(argv), root=root)
        return code, out.getvalue(), err.getvalue()

    def assert_cycle(self, tree: dict[str, str], path: str, members: list[str], edges: list[Edge]) -> None:
        violations = self.scan(tree)
        self.assertEqual([(v.check, v.path, v.members) for v in violations], [("module-cycle", path, members)])
        self.assertEqual(violations[0].edges, edges)


class WideDirectoryTests(StructureCase):
    def test_fifteen_members_pass_and_only_source_members_count(self) -> None:
        tree = {
            f"{CRATE}/Cargo.toml": MANIFEST,
            **sources(f"{CRATE}/src", 14),
            f"{CRATE}/src/sub/one.rs": "",
            f"{CRATE}/src/sub/two.rs": "",
            f"{CRATE}/src/README.md": "",
            f"{CRATE}/src/data/sample.json": "",
            **sources("app/src/main/res/values", 20, ".xml"),
        }
        self.assertEqual(self.scan(tree), [])

    def test_sixteen_members_fail_with_the_directory_and_the_count(self) -> None:
        violations = self.scan(sources(f"{CRATE}/src", 16))
        self.assertEqual(
            [(v.check, v.path, len(v.members)) for v in violations], [("wide-directory", f"{CRATE}/src", 16)]
        )
        self.assertIn(f"{CRATE}/src: wide-directory, 16 members, limit 15", violations[0].message())

    def test_move_into_a_subdirectory_that_is_over_the_limit_still_fails(self) -> None:
        tree = {**sources(f"{CRATE}/src", 4), **sources(f"{CRATE}/src/more", 16)}
        self.assertEqual([(v.path, len(v.members)) for v in self.scan(tree)], [(f"{CRATE}/src/more", 16)])

    def test_test_code_counts(self) -> None:
        violations = self.scan(sources("app/src/test/kotlin/com/x", 16, ".kt"))
        self.assertEqual([v.path for v in violations], ["app/src/test/kotlin/com/x"])

    def test_build_output_that_git_ignores_does_not_count(self) -> None:
        tree = {
            ".gitignore": "build/\ntarget/\n",
            **sources("app/build/generated/ksp", 16, ".kt"),
            **sources(f"{CRATE}/target/debug", 16),
        }
        self.assertEqual(self.scan(tree), [])

    def test_no_directory_name_hides_tracked_sources(self) -> None:
        for name in ("build", "target", "vendor", "fixtures", "res"):
            with self.subTest(name=name):
                violations = self.scan(sources(f"{CRATE}/src/{name}", 16))
                self.assertEqual([v.path for v in violations], [f"{CRATE}/src/{name}"])

    def test_scan_roots_count_and_directories_outside_them_do_not(self) -> None:
        tree: dict[str, str] = {}
        for index in range(16):
            tree.update(crate({"lib.rs": ""}, at=f"native/rust/crates/c{index:02}"))
        tree.update(sources("tools/src", 16))
        self.assertEqual([(v.path, len(v.members)) for v in self.scan(tree)], [("native/rust/crates", 16)])


class RustModuleCycleTests(StructureCase):
    def test_one_way_use_is_clean(self) -> None:
        tree = crate({"lib.rs": "mod a;\nmod b;\n\npub use a::A;\n", "a.rs": A_USES_B, "b.rs": B_ALONE})
        self.assertEqual(self.scan(tree), [])

    def test_two_modules_that_use_each_other_fail_with_one_location_for_each_direction(self) -> None:
        tree = crate({"lib.rs": "mod a;\nmod b;\n", "a.rs": A_USES_B, "b.rs": B_USES_A})
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 1, "crate::b::B"),
            Edge("b", "a", f"{CRATE}/src/b.rs", 3, "super::a::A"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)
        message = self.scan(tree)[0].message()
        self.assertIn(f"{CRATE}: module-cycle, 2 modules of `crate` use each other in a circle: a, b", message)
        self.assertIn(f"a -> b  {CRATE}/src/a.rs:1  crate::b::B", message)
        self.assertIn(f"b -> a  {CRATE}/src/b.rs:3  super::a::A", message)

    def test_cycle_through_a_reexport_in_the_parent_still_fails(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod a;\nmod b;\n\npub use a::A;\npub use b::B;\n",
                "a.rs": "use crate::B;\n\npub struct A(pub B);\n",
                "b.rs": "use super::A;\n\npub struct B;\n\npub fn peek(a: &A) -> &B {\n    &a.0\n}\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 1, "crate::B"),
            Edge("b", "a", f"{CRATE}/src/b.rs", 1, "super::A"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_cycle_after_one_module_moves_into_a_subdirectory_still_fails(self) -> None:
        inner = "pub fn make() -> crate::a::A {\n    crate::a::A(super::B)\n}\n"
        for owner in ("b/mod.rs", "b.rs"):
            with self.subTest(owner=owner):
                tree = crate(
                    {
                        "lib.rs": "mod a;\nmod b;\n",
                        "a.rs": A_USES_B,
                        owner: "mod inner;\n\npub struct B;\n",
                        "b/inner.rs": inner,
                    }
                )
                edges = [
                    Edge("a", "b", f"{CRATE}/src/a.rs", 1, "crate::b::B"),
                    Edge("b", "a", f"{CRATE}/src/b/inner.rs", 1, "crate::a::A"),
                ]
                self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_cycle_through_a_glob_import_still_fails(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod a;\nmod b;\n\npub use b::B;\n",
                "a.rs": "use super::*;\n\npub struct A(pub B);\n\npub fn helper() {}\n",
                "b.rs": "pub struct B;\n\npub fn run() {\n    crate::a::helper();\n}\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 3, "B"),
            Edge("b", "a", f"{CRATE}/src/b.rs", 4, "crate::a::helper"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_cycle_between_inline_modules_fails(self) -> None:
        lib = (
            "mod a {\n"
            "    pub struct A(pub crate::b::B);\n"
            "}\n"
            "\n"
            "mod b {\n"
            "    pub struct B;\n"
            "\n"
            "    pub fn f(_: &super::a::A) {}\n"
            "}\n"
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/lib.rs", 2, "crate::b::B"),
            Edge("b", "a", f"{CRATE}/src/lib.rs", 8, "super::a::A"),
        ]
        self.assert_cycle(crate({"lib.rs": lib}), CRATE, RUST_PAIR, edges)

    def test_module_file_named_by_a_path_attribute_is_read(self) -> None:
        tree = crate(
            {
                "main.rs": '#[path = "impl_b.rs"]\nmod b;\nmod a;\n\nfn main() {}\n',
                "a.rs": A_USES_B,
                "impl_b.rs": "pub struct B;\n\npub fn f(_: &crate::a::A) {}\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 1, "crate::b::B"),
            Edge("b", "a", f"{CRATE}/src/impl_b.rs", 3, "crate::a::A"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_reexport_of_an_external_item_has_its_home_in_the_reexporting_module(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod a;\nmod b;\n",
                "a.rs": "use crate::b::Lock;\n\npub struct A(pub Lock<u8>);\n",
                "b.rs": "pub use std::sync::Mutex as Lock;\n\npub fn f(_: &crate::a::A) {}\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 1, "crate::b::Lock"),
            Edge("b", "a", f"{CRATE}/src/b.rs", 3, "crate::a::A"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_use_through_a_sibling_reexport_counts_at_the_home_of_the_item(self) -> None:
        files = {
            "lib.rs": "mod a;\nmod b;\nmod c;\n",
            "a.rs": "use crate::b::Thing;\n\npub struct A(pub Thing);\n",
            "b.rs": "pub use crate::c::Thing;\n\npub fn f(_: &crate::a::A) {}\n",
            "c.rs": "pub struct Thing;\n",
        }
        self.assertEqual(self.scan(crate(files)), [])
        files["c.rs"] = "pub struct Thing;\n\npub fn g() {\n    crate::b::f;\n}\n"
        edges = [
            Edge("a", "c", f"{CRATE}/src/a.rs", 1, "crate::b::Thing"),
            Edge("b", "a", f"{CRATE}/src/b.rs", 3, "crate::a::A"),
            Edge("b", "c", f"{CRATE}/src/b.rs", 1, "crate::c::Thing"),
            Edge("c", "b", f"{CRATE}/src/c.rs", 4, "crate::b::f"),
        ]
        self.assert_cycle(crate(files), CRATE, ["crate::a", "crate::b", "crate::c"], edges)

    def test_ring_of_three_nested_modules_names_the_parent(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod net;\n",
                "net.rs": "mod x;\nmod y;\nmod z;\n",
                "net/x.rs": "use super::y::Y;\n\npub struct X(pub Y);\n",
                "net/y.rs": "use super::z::Z;\n\npub struct Y(pub Z);\n",
                "net/z.rs": "pub struct Z;\n\npub fn f(_: &crate::net::x::X) {}\n",
            }
        )
        edges = [
            Edge("x", "y", f"{CRATE}/src/net/x.rs", 1, "super::y::Y"),
            Edge("y", "z", f"{CRATE}/src/net/y.rs", 1, "super::z::Z"),
            Edge("z", "x", f"{CRATE}/src/net/z.rs", 3, "crate::net::x::X"),
        ]
        self.assert_cycle(tree, CRATE, ["crate::net::x", "crate::net::y", "crate::net::z"], edges)
        self.assertIn("3 modules of `crate::net`", self.scan(tree)[0].title)

    def test_parent_and_child_that_use_each_other_are_not_siblings(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod a;\n",
                "a.rs": "mod inner;\n\npub struct Y;\n\npub fn f() -> inner::X {\n    inner::X(Y)\n}\n",
                "a/inner.rs": "pub struct X(pub super::Y);\n",
            }
        )
        self.assertEqual(self.scan(tree), [])

    def test_test_only_code_has_no_edge(self) -> None:
        b = (
            "pub struct B;\n"
            "\n"
            "#[cfg(test)]\n"
            "use crate::a::A;\n"
            "\n"
            "#[cfg(test)]\n"
            "mod tests {\n"
            "    use crate::a::A;\n"
            "\n"
            "    #[test]\n"
            "    fn builds() {\n"
            "        let _ = A(super::B);\n"
            "    }\n"
            "}\n"
            "\n"
            '#[cfg(all(test, not(feature = "loom")))]\n'
            "mod more_tests;\n"
            "\n"
            "#[cfg(test)]\n"
            '#[path = "b_tests.rs"]\n'
            "mod b_tests;\n"
            "\n"
            "mod whole_file_tests;\n"
        )
        tree = crate(
            {
                "lib.rs": "mod a;\nmod b;\n",
                "a.rs": A_USES_B,
                "b.rs": b,
                "b/more_tests.rs": "use crate::a::A;\n",
                "b_tests.rs": "use crate::a::A;\n",
                "b/whole_file_tests.rs": "#![cfg(test)]\n\nuse crate::a::A;\n",
            }
        )
        self.assertEqual(self.scan(tree), [])

    def test_code_that_also_builds_without_tests_keeps_its_edge(self) -> None:
        for condition in ('any(test, feature = "support")', "not(test)", 'feature = "test-support"'):
            with self.subTest(condition=condition):
                b = f"pub struct B;\n\n#[cfg({condition})]\nuse crate::a::A;\n"
                tree = crate({"lib.rs": "mod a;\nmod b;\n", "a.rs": A_USES_B, "b.rs": b})
                self.assertEqual([v.members for v in self.scan(tree)], [RUST_PAIR])

    def test_comments_and_strings_have_no_edge(self) -> None:
        b = 'pub struct B;\n\n// use crate::a::A;\n/* super::a::A */\npub const NOTE: &str = "crate::a::A";\n'
        tree = crate({"lib.rs": "mod a;\nmod b;\n", "a.rs": A_USES_B, "b.rs": b})
        self.assertEqual(self.scan(tree), [])

    def test_cycle_through_glob_reexports_in_the_parent_still_fails(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod a;\nmod b;\n\npub use a::*;\npub use b::*;\n",
                "a.rs": "use crate::B;\n\npub struct A(pub B);\n",
                "b.rs": "use crate::A;\n\npub struct B;\n\npub fn f(_: &A) {}\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 1, "crate::B"),
            Edge("b", "a", f"{CRATE}/src/b.rs", 1, "crate::A"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_glob_import_does_not_bring_a_private_name_of_a_sibling(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod a;\nmod b;\n\npub use b::*;\n",
                "a.rs": "use super::*;\n\npub struct A;\n\npub fn run() -> Result<A, ()> {\n    helper();\n    Ok(A)\n}\n\nfn helper() {}\n",
                "b.rs": "type Result<T> = core::result::Result<T, crate::a::A>;\n\nconst fn helper() {}\n\npub struct B;\n",
            }
        )
        self.assertEqual(self.scan(tree), [])

    def test_const_fn_behind_a_glob_reexport_counts(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod a;\nmod b;\n\npub use b::*;\n",
                "a.rs": "use super::*;\n\npub struct A;\n\npub fn run() {\n    helper();\n}\n",
                "b.rs": "pub const fn helper() {}\n\npub fn f(_: &crate::a::A) {}\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 6, "helper"),
            Edge("b", "a", f"{CRATE}/src/b.rs", 3, "crate::a::A"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_use_tree_with_groups_and_self_paths_counts(self) -> None:
        tree = crate(
            {
                "lib.rs": "mod a;\nmod b;\nmod c;\n",
                "a.rs": "use crate::{\n    b::{self, B},\n    c::C as Third,\n};\n\npub struct A(pub B, pub Third);\n",
                "b.rs": "mod inner;\n\npub struct B;\n\npub fn f(_: &self::inner::Inner) {}\n",
                "b/inner.rs": "pub struct Inner(pub super::super::c::C);\n",
                "c.rs": "pub struct C;\n\npub fn g(_: &crate::a::A) {}\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 2, "crate::b"),
            Edge("a", "c", f"{CRATE}/src/a.rs", 3, "crate::c::C"),
            Edge("b", "c", f"{CRATE}/src/b/inner.rs", 1, "super::super::c::C"),
            Edge("c", "a", f"{CRATE}/src/c.rs", 3, "crate::a::A"),
        ]
        self.assert_cycle(tree, CRATE, ["crate::a", "crate::b", "crate::c"], edges)

    def test_module_declared_twice_keeps_the_location_of_each_file(self) -> None:
        lib = 'mod a;\n#[cfg(unix)]\n#[path = "unix.rs"]\nmod b;\n#[cfg(windows)]\n#[path = "windows.rs"]\nmod b;\n'
        tree = crate(
            {
                "lib.rs": lib,
                "a.rs": A_USES_B,
                "unix.rs": "pub struct B;\n\n\n\npub fn f(_: &crate::a::A) {}\n",
                "windows.rs": "pub struct B;\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 1, "crate::b::B"),
            Edge("b", "a", f"{CRATE}/src/unix.rs", 5, "crate::a::A"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_child_of_a_path_attribute_file_is_read_from_the_directory_of_that_file(self) -> None:
        tree = crate(
            {
                "lib.rs": 'mod a;\n#[path = "sys/unix.rs"]\nmod b;\n',
                "a.rs": A_USES_B,
                "sys/unix.rs": "mod fd;\n\npub struct B;\n",
                "sys/fd.rs": "pub fn f(_: &crate::a::A) {}\n",
            }
        )
        edges = [
            Edge("a", "b", f"{CRATE}/src/a.rs", 1, "crate::b::B"),
            Edge("b", "a", f"{CRATE}/src/sys/fd.rs", 1, "crate::a::A"),
        ]
        self.assert_cycle(tree, CRATE, RUST_PAIR, edges)

    def test_binary_in_its_own_directory_is_an_entry_point(self) -> None:
        tree = crate(
            {
                "lib.rs": "",
                "bin/helper/main.rs": "mod a;\nmod b;\n\nfn main() {}\n",
                "bin/helper/a.rs": A_USES_B,
                "bin/helper/b.rs": B_USES_A,
            }
        )
        self.assertEqual([v.members for v in self.scan(tree)], [RUST_PAIR])

    def test_inner_test_attribute_of_an_inline_module_keeps_the_rest_of_the_file(self) -> None:
        b = "pub struct B;\n\npub fn f(_: &crate::a::A) {}\n\nmod tests {\n    #![cfg(test)]\n    use crate::c::C;\n}\n"
        files = {"lib.rs": "mod a;\nmod b;\nmod c;\n", "a.rs": A_USES_B, "b.rs": b, "c.rs": "use crate::b::B;\n"}
        self.assertEqual([v.members for v in self.scan(crate(files))], [RUST_PAIR])

    def test_test_only_items_with_generics_and_bracket_attributes_have_no_edge(self) -> None:
        b = (
            "pub struct B;\n"
            "\n"
            "#[cfg(test)]\n"
            "const PAIR: Result<u8, crate::a::A> = Ok(0);\n"
            "\n"
            "#[cfg(test)]\n"
            "#[case([1, 2])]\n"
            "fn checks<T, U>() {\n"
            "    let _ = crate::a::A(B);\n"
            "}\n"
        )
        tree = crate({"lib.rs": "mod a;\nmod b;\n", "a.rs": A_USES_B, "b.rs": b})
        self.assertEqual(self.scan(tree), [])

    def test_crate_is_found_by_its_manifest_at_any_depth(self) -> None:
        at = "native/rust/crates/net/relay/demo"
        tree = {
            "native/rust/crates/net/Cargo.toml": "[workspace]\n",
            **crate({"lib.rs": "mod a;\nmod b;\n", "a.rs": A_USES_B, "b.rs": B_USES_A}, at=at),
        }
        self.assertEqual([(v.path, v.members) for v in self.scan(tree)], [(at, RUST_PAIR)])


class KotlinModuleCycleTests(StructureCase):
    def test_one_way_import_is_clean(self) -> None:
        self.assertEqual(self.scan(gradle({"com/x/a/A.kt": KT_A_IMPORTS_B, "com/x/b/B.kt": KT_B_ALONE})), [])

    def test_two_packages_that_import_each_other_fail_with_one_location_for_each_direction(self) -> None:
        tree = gradle({"com/x/a/A.kt": KT_A_IMPORTS_B, "com/x/b/B.kt": KT_B_IMPORTS_A})
        base = f"{GRADLE}/src/main/kotlin/com/x"
        edges = [
            Edge("a", "b", f"{base}/a/A.kt", 3, "import com.x.b.B"),
            Edge("b", "a", f"{base}/b/B.kt", 3, "import com.x.a.A"),
        ]
        self.assert_cycle(tree, GRADLE, KOTLIN_PAIR, edges)
        message = self.scan(tree)[0].message()
        self.assertIn(f"{GRADLE}: module-cycle, 2 packages of `com.x` use each other in a circle: a, b", message)
        self.assertIn(f"b -> a  {base}/b/B.kt:3  import com.x.a.A", message)

    def test_cycle_after_the_import_moves_into_a_subpackage_still_fails(self) -> None:
        owner = "package com.x.b.inner\n\nimport com.x.a.A\nimport com.x.b.B\n\nfun owner(b: B): A? = null\n"
        tree = gradle({"com/x/a/A.kt": KT_A_IMPORTS_B, "com/x/b/B.kt": KT_B_ALONE, "com/x/b/inner/Owner.kt": owner})
        base = f"{GRADLE}/src/main/kotlin/com/x"
        edges = [
            Edge("a", "b", f"{base}/a/A.kt", 3, "import com.x.b.B"),
            Edge("b", "a", f"{base}/b/inner/Owner.kt", 3, "import com.x.a.A"),
        ]
        self.assert_cycle(tree, GRADLE, KOTLIN_PAIR, edges)

    def test_wildcard_and_nested_class_imports_count(self) -> None:
        a = "package com.x.a\n\nimport com.x.b.*\n\nclass A(val b: B) {\n    companion object\n}\n"
        b = "package com.x.b\n\nimport com.x.a.A.Companion\n\nclass B(val c: Companion)\n"
        self.assertEqual([v.members for v in self.scan(gradle({"com/x/a/A.kt": a, "com/x/b/B.kt": b}))], [KOTLIN_PAIR])

    def test_test_source_sets_have_no_edge(self) -> None:
        for source_set in ("test", "androidTest", "testFixtures", "githubUnitTest"):
            with self.subTest(source_set=source_set):
                tree = {
                    **gradle({"com/x/a/A.kt": KT_A_IMPORTS_B, "com/x/b/B.kt": KT_B_ALONE}),
                    **gradle({"com/x/b/BTest.kt": KT_B_IMPORTS_A}, source_set=source_set),
                }
                self.assertEqual(self.scan(tree), [])

    def test_flavor_source_set_counts(self) -> None:
        tree = {
            **gradle({"com/x/a/A.kt": KT_A_IMPORTS_B, "com/x/b/B.kt": KT_B_ALONE}),
            **gradle({"com/x/b/Flavor.kt": KT_B_IMPORTS_A}, source_set="github"),
        }
        self.assertEqual([v.members for v in self.scan(tree)], [KOTLIN_PAIR])

    def test_import_of_a_class_that_another_gradle_module_declares_in_the_same_package_has_no_edge(self) -> None:
        a = "package com.x.a\n\nimport com.x.b.Remote\n\nclass A(val remote: Remote)\n"
        tree = {
            **gradle({"com/x/a/A.kt": a, "com/x/b/B.kt": KT_B_IMPORTS_A}),
            **gradle({"com/x/b/Remote.kt": "package com.x.b\n\nclass Remote\n"}, at="core/other"),
        }
        self.assertEqual(self.scan(tree), [])

    def test_import_of_a_function_or_property_of_the_package_counts(self) -> None:
        a = "package com.x.a\n\nimport com.x.b.describe\n\nclass A {\n    fun text() = describe()\n}\n"
        b = "package com.x.b\n\nimport com.x.a.A\n\nfun <T : Comparable<T>> List<T>.describe(): String = size.toString()\n\nfun A.describe() = text()\n"
        self.assertEqual([v.members for v in self.scan(gradle({"com/x/a/A.kt": a, "com/x/b/B.kt": b}))], [KOTLIN_PAIR])

    def test_import_text_in_a_comment_or_string_has_no_edge(self) -> None:
        b = 'package com.x.b\n\n/*\nimport com.x.a.A\n*/\nclass B {\n    val sample = """\nimport com.x.a.A\n"""\n}\n'
        self.assertEqual(self.scan(gradle({"com/x/a/A.kt": KT_A_IMPORTS_B, "com/x/b/B.kt": b})), [])

    def test_source_set_with_test_inside_a_longer_word_counts(self) -> None:
        for source_set in ("latest", "attestationDebug"):
            with self.subTest(source_set=source_set):
                tree = {
                    **gradle({"com/x/a/A.kt": KT_A_IMPORTS_B, "com/x/b/B.kt": KT_B_ALONE}),
                    **gradle({"com/x/b/Variant.kt": KT_B_IMPORTS_A}, source_set=source_set),
                }
                self.assertEqual([v.members for v in self.scan(tree)], [KOTLIN_PAIR])

    def test_imports_between_gradle_modules_have_no_edge(self) -> None:
        for one, two in (("core/one", "core/two"), ("core/data", "core/data/model")):
            with self.subTest(one=one, two=two):
                tree = {
                    **gradle({"com/x/a/A.kt": KT_A_IMPORTS_B}, at=one),
                    **gradle({"com/x/b/B.kt": KT_B_IMPORTS_A}, at=two),
                }
                self.assertEqual(self.scan(tree), [])


class ModeAndScopeTests(StructureCase):
    cycle_crate = "native/rust/crates/dns/demo"
    wide = f"{GRADLE}/src/main/kotlin/com/x"

    def tree(self, scopes: str | None = "") -> dict[str, str]:
        tree = {
            **crate({"lib.rs": "mod a;\nmod b;\n", "a.rs": A_USES_B, "b.rs": B_USES_A}, at=self.cycle_crate),
            **gradle({}),
            **sources(self.wide, 16, ".kt"),
        }
        if scopes is not None:
            tree[sut.SCOPES_FILE] = scopes
        return tree

    def test_report_mode_writes_the_counts_and_exits_zero(self) -> None:
        root = self.repo(self.tree())
        code, out, _ = self.run_gate(root)
        self.assertEqual(code, 0)
        report = json.loads((root / sut.REPORT_DIR / "structure.json").read_text())
        self.assertEqual(report["totals"], {"wide-directory": 1, "module-cycle": 1})
        self.assertEqual(
            report["areas"],
            {
                "core": {"wide-directory": 1, "module-cycle": 0},
                "native/rust/crates": {"wide-directory": 0, "module-cycle": 1},
            },
        )
        self.assertEqual(
            report["scopes"],
            {
                GRADLE: {"wide-directory": 1, "module-cycle": 0},
                self.cycle_crate: {"wide-directory": 0, "module-cycle": 1},
            },
        )
        self.assertEqual([v["enforced"] for v in report["violations"]], [False, False])
        self.assertIn(f"{self.cycle_crate}/src/a.rs:1", (root / sut.REPORT_DIR / "structure.md").read_text())
        self.assertRegex(out, rf"(?m)^{re.escape(self.cycle_crate)}\s+0\s+1$")

    def test_check_passes_when_no_scope_is_enforced(self) -> None:
        self.assertEqual(self.run_gate(self.repo(self.tree()), "--check")[0], 0)

    def test_check_fails_only_for_a_violation_in_an_enforced_scope(self) -> None:
        root = self.repo(self.tree("native/rust/crates/dns\n"))
        code, _, err = self.run_gate(root, "--check")
        self.assertEqual(code, 1)
        self.assertIn(f"{self.cycle_crate}: module-cycle, 2 modules of `crate`", err)
        self.assertIn(f"{self.cycle_crate}/src/b.rs:3", err)
        self.assertNotIn("wide-directory", err)
        report = json.loads((root / sut.REPORT_DIR / "structure.json").read_text())
        self.assertEqual(
            {v["check"]: v["enforced"] for v in report["violations"]}, {"wide-directory": False, "module-cycle": True}
        )
        self.assertEqual(self.run_gate(root)[0], 0)

    def test_every_violation_in_an_enforced_scope_fails(self) -> None:
        tree = {**self.tree("core/demo\n"), **sources(f"{GRADLE}/src/test/kotlin/com/x", 17, ".kt")}
        code, _, err = self.run_gate(self.repo(tree), "--check")
        self.assertEqual(code, 1)
        self.assertIn(f"{self.wide}: wide-directory, 16 members", err)
        self.assertIn(f"{GRADLE}/src/test/kotlin/com/x: wide-directory, 17 members", err)
        self.assertIn("2 violation(s) in enforced scopes", err)

    def test_scope_matches_whole_path_components(self) -> None:
        tree = {
            **crate({"lib.rs": ""}, at="native/rust/crates/dns/clean"),
            **crate(
                {"lib.rs": "mod a;\nmod b;\n", "a.rs": A_USES_B, "b.rs": B_USES_A},
                at="native/rust/crates/dns-extra/demo",
            ),
            sut.SCOPES_FILE: "native/rust/crates/dns\n",
        }
        self.assertEqual(self.run_gate(self.repo(tree), "--check")[0], 0)

    def test_scope_line_that_is_not_a_source_directory_fails_the_check(self) -> None:
        lines = (
            f"{self.wide}/f00.kt",
            f"module-cycle:{self.cycle_crate}",
            f"{self.cycle_crate}:crate::a",
            "core/missing",
            "core/demo/",
            "scripts",
            "# core/demo",
        )
        for line in lines:
            with self.subTest(line=line):
                root = self.repo(self.tree(f"\n{line}\n"))
                code, _, err = self.run_gate(root, "--check")
                self.assertEqual(code, 1)
                self.assertIn(f"{sut.SCOPES_FILE}:2: `{line}` is not a directory under", err)
                self.assertEqual(self.run_gate(root)[0], 0)

    def test_scope_inside_a_crate_or_gradle_module_fails_the_check(self) -> None:
        cases = ((f"{self.cycle_crate}/src", self.cycle_crate), (f"{GRADLE}/src/main", GRADLE))
        for line, unit in cases:
            with self.subTest(line=line):
                code, _, err = self.run_gate(self.repo(self.tree(f"{line}\n")), "--check")
                self.assertEqual(code, 1)
                self.assertIn(f"{sut.SCOPES_FILE}:1: `{line}` is a part of `{unit}`; list `{unit}`", err)

    def test_nested_gradle_module_is_a_scope_of_its_own(self) -> None:
        tree = {
            **gradle({"com/x/a/A.kt": KT_A_IMPORTS_B, "com/x/b/B.kt": KT_B_IMPORTS_A}, at="core/data"),
            **gradle({"com/x/c/C.kt": "package com.x.c\n\nclass C\n"}, at="core/data/model"),
            sut.SCOPES_FILE: "core/data/model\n",
        }
        root = self.repo(tree)
        self.assertEqual(self.run_gate(root, "--check")[0], 0)
        (root / sut.SCOPES_FILE).write_text("core/data\n", encoding="utf-8")
        self.assertEqual(self.run_gate(root, "--check")[0], 1)

    def test_missing_scope_file_fails_the_check(self) -> None:
        root = self.repo(self.tree(scopes=None))
        code, _, err = self.run_gate(root, "--check")
        self.assertEqual(code, 1)
        self.assertIn(f"{sut.SCOPES_FILE}: the file is missing", err)


class NoExceptionsTests(unittest.TestCase):
    """REQ-STRUCT-NO-EXCEPTIONS: the gate has no baseline, no allowlist, and no option that exempts a violation."""

    def test_check_is_the_only_option(self) -> None:
        options = {name for action in sut.build_parser()._actions for name in action.option_strings}
        self.assertEqual(options, {"-h", "--help", "--check"})

    def test_scope_file_is_the_only_configuration_input(self) -> None:
        source = Path(sut.__file__).read_text(encoding="utf-8")
        self.assertEqual(re.findall(r'"((?:config|ci)/[^"]*)"', source), [sut.SCOPES_FILE])
        for word in ("baseline", "allowlist", "allow_list", "allow-list", "whitelist", "waiver", "exempt", "suppress"):
            with self.subTest(word=word):
                self.assertNotIn(word, source.lower())

    def test_repository_scope_file_holds_only_source_directories(self) -> None:
        scopes, errors = sut.load_scopes(sut.ROOT, sut.list_files(sut.ROOT))
        self.assertEqual(errors, [])
        self.assertEqual(scopes, sorted(set(scopes)))


if __name__ == "__main__":
    unittest.main()
