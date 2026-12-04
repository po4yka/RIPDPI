"""Tests of the semantic structure checks on a fixture workspace.

The fixture is a Cargo workspace of small crates, written to a temporary git
repository and indexed one time with `rust-analyzer scip`. The module fails,
and does not skip, when the pinned rust-analyzer is not installed.
"""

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

import check_structure as structure
import check_structure_semantic as sut
from check_structure import Edge

CRATES = "native/rust/crates/demo"
STATE: dict = {}
WIDE = ["`Wide` shows 8 functions: f1, f2, f3, f4, f5, f6, f7, f8"]
SHALLOW = "`crate::m` shows 8 of its 9 functions to code outside it"

A_KNOWS_B = """\
use crate::b::B;

pub struct A {
    n: usize,
}

impl A {
    pub fn join(&self, other: &B) -> usize {
        self.n + other.weight()
    }

    pub fn base(&self) -> usize {
        self.n + 1
    }
}
"""

B_KNOWS_A = """\
use crate::a::A;

pub struct B {
    w: usize,
}

impl B {
    pub fn weight(&self) -> usize {
        self.w * 2
    }

    pub fn lift(&self, a: &A) -> usize {
        a.base() + self.w
    }
}
"""

B_ALONE = """\
pub struct B {
    w: usize,
}

impl B {
    pub fn weight(&self) -> usize {
        self.w * 2
    }
}
"""

B_KNOWS_A_IN_TESTS = """\
pub struct B {
    w: usize,
}

impl B {
    pub fn weight(&self) -> usize {
        self.w * 2
    }

    #[cfg(test)]
    pub fn lift(&self, a: &crate::a::A) -> usize {
        a.base() + self.w
    }
}

#[cfg(test)]
mod checks;
"""

TEST_FILE_KNOWS_A = """\
use crate::a::A;

impl super::B {
    pub fn lift_in_a_test_file(&self, a: &A) -> usize {
        a.base() + self.w
    }
}
"""

BOTH_IN_ONE_MODULE = """\
pub struct A {
    n: usize,
}

impl A {
    pub fn join(&self, other: &B) -> usize {
        self.n + other.weight()
    }

    pub fn base(&self) -> usize {
        self.n + 1
    }
}

pub struct B {
    pub(crate) w: usize,
}

impl B {
    pub fn weight(&self) -> usize {
        self.w * 2
    }
}
"""

LIFT_IN_THE_SAME_MODULE = """
impl B {
    pub fn lift(&self, a: &A) -> usize {
        a.base() + self.w
    }
}
"""

LIFT_IN_ANOTHER_MODULE = """\
use crate::a::{A, B};

impl B {
    pub fn lift(&self, a: &A) -> usize {
        a.base() + self.w
    }
}
"""

A_ABOVE_B = """\
pub mod b;

use b::B;

pub struct A {
    n: usize,
}

impl A {
    pub fn join(&self, other: &B) -> usize {
        self.n + other.weight()
    }

    pub fn base(&self) -> usize {
        self.n + 1
    }
}
"""

A_CALLS_FREE_FUNCTION = """\
pub struct A {
    n: usize,
}

impl A {
    pub fn total(&self) -> usize {
        crate::b::scaled(self) + 1
    }

    pub fn base(&self) -> usize {
        self.n + 1
    }
}
"""

FREE_FUNCTION_KNOWS_A = """\
use crate::a::A;

pub fn scaled(a: &A) -> usize {
    a.base() * 2
}
"""

HELPER = "pub fn helper(x: usize) -> usize {\n    x + 1\n}\n"

COUNTER_CLEAN = """\
pub struct Counter {
    count: u32,
    label: String,
    items: Vec<u32>,
}

impl Counter {
    pub fn bump(&mut self) {
        self.count += 1;
        self.items.push(self.count);
    }

    pub fn count(&self) -> u32 {
        self.count
    }

    pub fn label(&self) -> &str {
        &self.label
    }
}

pub fn report(c: &Counter) -> String {
    format!("{} {}", c.count(), c.label().len())
}
"""

COUNTER_DIRECT = """\
pub struct Counter {
    count: u32,
    items: Vec<u32>,
    kept: u32,
}

impl Counter {
    pub fn bump(&mut self) {
        self.kept += self.count;
    }
}

pub fn poke(c: &mut Counter) -> u32 {
    c.count = 2;
    c.items.push(1);
    let first = c.items[0];
    let all = &mut c.items;
    all.clear();
    let seen = c.count;
    first + seen
}
"""

COUNTER_ACCESSORS = """\
pub struct Entry {
    pub id: u32,
}

pub struct Counter {
    count: u32,
    items: Vec<Entry>,
    kept: u32,
}

impl Counter {
    pub fn bump(&mut self) {
        self.kept += self.count;
    }

    pub fn items(&self) -> &Vec<Entry> {
        &self.items
    }

    pub fn items_mut(&mut self) -> &mut Vec<Entry> {
        &mut self.items
    }

    pub fn set_count(&mut self, count: u32) {
        self.count = count;
    }

    pub fn count(&self) -> u32 {
        self.count
    }
}

pub fn poke(c: &mut Counter) -> usize {
    c.set_count(2);
    c.items_mut().clear();
    let n = c.items().len();
    n + c.count() as usize
}
"""

COUNTER_FOR_MOVED_IMPL = """\
pub struct Counter {
    pub(crate) count: u32,
    kept: u32,
}

impl Counter {
    pub fn bump(&mut self) {
        self.kept += self.count;
    }
}
"""

MOVED_IMPL_AND_OUTSIDER = """\
use crate::a::Counter;

impl Counter {
    pub fn reset(&mut self) {
        self.count = 0;
    }
}

pub fn poke(c: &mut Counter) {
    c.count = 5;
}
"""

COUNTER_IN_A_CIRCLE = """\
pub struct Counter {
    count: u32,
    kept: u32,
}

impl Counter {
    pub fn bump(&mut self, pair: &Pair) {
        self.kept += self.count + pair.step();
    }
}

pub struct Pair {
    step: u32,
}

impl Pair {
    pub fn step(&self) -> u32 {
        self.step * 2
    }

    pub fn push(&self, c: &mut Counter) {
        c.count = self.step;
    }
}
"""

NOT_GUARDING = """\
pub struct Config {
    pub retries: u32,
    pub names: Vec<String>,
}

impl Config {
    pub fn total(&self) -> usize {
        self.names.len() + self.retries as usize
    }
}

pub struct Bag {
    items: Vec<u32>,
    n: u32,
}

pub fn fill(config: &mut Config, bag: &mut Bag) {
    config.names.push(String::new());
    bag.items.push(1);
}
"""

COUNTER_WITH_GETTER = """\
pub struct Counter {
    items: Vec<u32>,
    kept: u32,
}

impl Counter {
    pub fn bump(&mut self) {
        self.kept += self.items.len() as u32;
    }

    pub fn items_mut(&mut self) -> &mut Vec<u32> {
        &mut self.items
    }
}
"""

OUTSIDER_THROUGH_REEXPORT = """\
pub fn poke(c: &mut crate::Counter) {
    c.items_mut().push(1);
}
"""

SAME_NAME_AS_A_FOREIGN_TYPE = """\
pub struct Error {
    kind: u32,
    kept: u32,
}

impl Error {
    pub fn code(e: &std::io::Error) -> u32 {
        e.kind() as u32
    }

    pub fn kind(&self) -> u32 {
        self.kind + self.kept
    }
}

pub fn poke(e: &mut Error) {
    e.kind = 3;
}
"""

FIELD_NAME_STARTS_WITH_PUB = """\
pub struct Peer {
    publish_count: u32,
    pub total: u32,
}

impl Peer {
    pub fn mix(&self) -> u32 {
        self.publish_count + self.total
    }
}

pub fn poke(p: &mut Peer) {
    p.total = 7;
}
"""

COMPOUND_WRITE_AND_REACH = """\
pub struct Inner {
    pub depth: u32,
}

pub struct Holder {
    inner: Inner,
    total: u32,
    kept: u32,
}

impl Holder {
    pub fn sum(&self) -> u32 {
        self.total + self.kept + self.inner.depth
    }
}

pub fn poke(h: &mut Holder) -> u32 {
    h.total += 1;
    h.inner.depth
}
"""

COUNTER_LITERAL = """\
pub struct Counter {
    count: u32,
    kept: u32,
}

impl Counter {
    pub fn bump(&mut self) {
        self.kept += self.count;
    }
}

pub fn tweak(c: Counter) -> Counter {
    Counter { count: 9, ..c }
}

pub fn peek(c: &Counter) -> u32 {
    let Counter { count, .. } = c;
    *count
}
"""


def numbered(template: str, count: int) -> str:
    return "".join(template.replace("{i}", str(index)) for index in range(1, count + 1))


def ring(count: int) -> str:
    return "".join(
        f"pub struct S{index} {{ pub next: Option<Box<S{index % count + 1}>> }}\n" for index in range(1, count + 1)
    )


def wide_type(hidden: int) -> dict[str, str]:
    methods = numbered("    pub fn f{i}(&self) -> usize {\n        self.n + {i}\n    }\n", 8)
    calls = " + ".join(f"w.f{index}()" for index in range(1, 9))
    return {
        "lib.rs": "pub mod m;\npub mod user;\n",
        "m.rs": f"pub mod inner;\n\npub struct Wide {{\n    n: usize,\n}}\n\nimpl Wide {{\n{methods}}}\n",
        "m/inner.rs": numbered("pub fn h{i}(x: usize) -> usize {\n    x + {i}\n}\n", hidden),
        "user.rs": f"use crate::m::Wide;\n\npub fn run(w: &Wide) -> usize {{\n    {calls}\n}}\n",
    }


def trait_impls() -> dict[str, str]:
    files = wide_type(hidden=1)
    declared = numbered("    fn e{i}(&self) -> usize;\n", 9)
    written = numbered("    fn e{i}(&self) -> usize {\n        self.n * {i}\n    }\n", 9)
    files["user.rs"] += f"\npub trait Extra {{\n{declared}}}\n"
    files["m.rs"] += f"\nimpl crate::user::Extra for Wide {{\n{written}}}\n"
    return files


def two_types() -> dict[str, str]:
    left = numbered("    pub fn l{i}(&self) -> usize {\n        self.n + {i}\n    }\n", 4)
    right = numbered("    pub fn r{i}(&self) -> usize {\n        self.n * {i}\n    }\n", 4)
    calls = " + ".join([*(f"a.l{i}()" for i in range(1, 5)), *(f"b.r{i}()" for i in range(1, 5))])
    return {
        "lib.rs": "pub mod m;\npub mod user;\n",
        "m.rs": (
            "pub mod inner;\n\npub struct Left {\n    n: usize,\n}\n\npub struct Right {\n    n: usize,\n}\n\n"
            f"impl Left {{\n{left}}}\n\nimpl Right {{\n{right}}}\n"
        ),
        "m/inner.rs": HELPER,
        "user.rs": (
            f"use crate::m::{{Left, Right}};\n\npub fn run(a: &Left, b: &Right) -> usize {{\n    {calls}\n}}\n"
        ),
    }


def free_functions() -> dict[str, str]:
    functions = numbered("\npub fn f{i}(w: &Wide) -> usize {\n    w.n + {i}\n}\n", 8)
    calls = " + ".join(f"m::f{index}(w)" for index in range(1, 9))
    return {
        "lib.rs": "pub mod m;\npub mod user;\n",
        "m.rs": f"pub mod inner;\n\npub struct Wide {{\n    pub n: usize,\n}}\n{functions}",
        "m/inner.rs": HELPER,
        "user.rs": f"use crate::m::{{self, Wide}};\n\npub fn run(w: &Wide) -> usize {{\n    {calls}\n}}\n",
    }


def forwarders() -> dict[str, str]:
    files = wide_type(hidden=1)
    passes = numbered("    pub fn f{i}(&self) -> usize {\n        self.wide.f{i}()\n    }\n", 8)
    calls = " + ".join(f"fa.f{index}()" for index in range(1, 9))
    files["m.rs"] += f"\npub struct Facade {{\n    wide: Wide,\n}}\n\nimpl Facade {{\n{passes}}}\n"
    files["user.rs"] = f"use crate::m::Facade;\n\npub fn run(fa: &Facade) -> usize {{\n    {calls}\n}}\n"
    return files


FIXTURES: dict[str, dict[str, str]] = {
    "t-clean": {
        "lib.rs": 'pub mod a;\npub mod b;\n#[cfg(target_os = "none")]\nmod absent;\n',
        "a.rs": A_KNOWS_B,
        "b.rs": B_ALONE,
        "absent.rs": "pub fn nothing() {}\n",
    },
    "t-test-only": {
        "lib.rs": "pub mod a;\npub mod b;\n",
        "a.rs": A_KNOWS_B,
        "b.rs": B_KNOWS_A_IN_TESTS,
        "b/checks.rs": TEST_FILE_KNOWS_A,
    },
    "t-two-modules": {"lib.rs": "pub mod a;\npub mod b;\n", "a.rs": A_KNOWS_B, "b.rs": B_KNOWS_A},
    "t-one-module": {"lib.rs": "pub mod a;\n", "a.rs": BOTH_IN_ONE_MODULE + LIFT_IN_THE_SAME_MODULE},
    "t-moved-impl": {"lib.rs": "pub mod a;\npub mod b;\n", "a.rs": BOTH_IN_ONE_MODULE, "b.rs": LIFT_IN_ANOTHER_MODULE},
    "t-nested": {"lib.rs": "pub mod a;\n", "a.rs": A_ABOVE_B, "a/b.rs": B_KNOWS_A.replace("crate::a::A", "super::A")},
    "t-free-function": {
        "lib.rs": "pub mod a;\npub mod b;\n",
        "a.rs": A_CALLS_FREE_FUNCTION,
        "b.rs": FREE_FUNCTION_KNOWS_A,
    },
    "t-ring-seven": {"lib.rs": ring(7)},
    "t-ring-eight": {"lib.rs": ring(8)},
    "s-shallow": wide_type(hidden=1),
    "s-deep": wide_type(hidden=9),
    "s-trait-impls": trait_impls(),
    "s-two-types": two_types(),
    "s-free-functions": free_functions(),
    "s-forwarders": forwarders(),
    "f-clean": {"lib.rs": COUNTER_CLEAN},
    "f-direct": {"lib.rs": COUNTER_DIRECT},
    "f-accessors": {"lib.rs": COUNTER_ACCESSORS},
    "f-moved-impl": {
        "lib.rs": "pub mod a;\npub mod b;\n",
        "a.rs": COUNTER_FOR_MOVED_IMPL,
        "b.rs": MOVED_IMPL_AND_OUTSIDER,
    },
    "f-circle": {"lib.rs": COUNTER_IN_A_CIRCLE},
    "f-not-guarding": {"lib.rs": NOT_GUARDING},
    "f-reexport": {
        "lib.rs": "pub mod a;\npub mod b;\n\npub use a::Counter;\n",
        "a.rs": COUNTER_WITH_GETTER,
        "b.rs": OUTSIDER_THROUGH_REEXPORT,
    },
    "f-literal": {"lib.rs": COUNTER_LITERAL},
    "f-same-name": {"lib.rs": SAME_NAME_AS_A_FOREIGN_TYPE},
    "f-public-name": {"lib.rs": FIELD_NAME_STARTS_WITH_PUB},
    "f-more": {"lib.rs": COMPOUND_WRITE_AND_REACH},
}


def write_workspace(root: Path) -> None:
    files = {"native/rust/Cargo.toml": '[workspace]\nmembers = ["crates/demo/*"]\nresolver = "3"\n'}
    for name, sources in FIXTURES.items():
        files[f"{CRATES}/{name}/Cargo.toml"] = f'[package]\nname = "{name}"\nversion = "0.1.0"\nedition = "2024"\n'
        files.update({f"{CRATES}/{name}/src/{path}": body for path, body in sources.items()})
    for name, body in files.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(body, encoding="utf-8")
    subprocess.run(["git", "init", "-q", str(root)], check=True)


def setUpModule() -> None:
    directory = tempfile.TemporaryDirectory()
    unittest.addModuleCleanup(directory.cleanup)
    root = Path(directory.name) / "repository"
    write_workspace(root)
    files = structure.list_files(root)
    index = sut.build_index(root / "native/rust", Path(directory.name) / "work", locked=False)
    model = sut.load_model(root, files, index)
    STATE.update(root=root, index=index, model=model, violations=sut.analyze(model))


class SemanticCase(unittest.TestCase):
    def found(self, crate: str) -> list[structure.Violation]:
        return [violation for violation in STATE["violations"] if violation.path == f"{CRATES}/{crate}"]

    def assert_one(self, crate: str, check: str, title: str, edges: list[Edge], notes: list[str]) -> None:
        found = self.found(crate)
        self.assertEqual([(v.check, v.title) for v in found], [(check, f"{CRATES}/{crate}: {check}, {title}")])
        self.assertEqual(found[0].edges, edges)
        self.assertEqual(found[0].notes, notes)

    def edge(self, crate: str, source: str, target: str, file: str, line: int, text: str) -> Edge:
        return Edge(source, target, f"{CRATES}/{crate}/src/{file}", line, text)


class TangleTests(SemanticCase):
    def test_one_way_knowledge_is_clean(self) -> None:
        self.assertEqual(self.found("t-clean"), [])

    def test_two_things_in_two_modules_that_know_each_other_fail(self) -> None:
        crate = "t-two-modules"
        edges = [
            self.edge(crate, "a::A", "b::B", "a.rs", 8, "b::B"),
            self.edge(crate, "b::B", "a::A", "b.rs", 12, "a::A"),
        ]
        title = "2 things know each other in a circle, across 2 modules: a::A, b::B"
        self.assert_one(crate, "tangle", title, edges, ["written in: crate::a, crate::b"])

    def test_circle_that_exists_only_in_test_code_passes(self) -> None:
        self.assertEqual(self.found("t-test-only"), [])

    def test_small_circle_in_one_module_passes(self) -> None:
        self.assertEqual(self.found("t-one-module"), [])

    def test_circle_with_an_impl_block_moved_to_another_module_still_fails(self) -> None:
        crate = "t-moved-impl"
        edges = [
            self.edge(crate, "a::A", "a::B", "a.rs", 6, "a::B"),
            self.edge(crate, "a::B", "a::A", "b.rs", 4, "a::A"),
        ]
        title = "2 things know each other in a circle, across 2 modules: a::A, a::B"
        self.assert_one(crate, "tangle", title, edges, ["written in: crate::a, crate::b"])

    def test_circle_after_one_module_moves_under_its_sibling_still_fails(self) -> None:
        crate = "t-nested"
        edges = [
            self.edge(crate, "a::A", "a::b::B", "a.rs", 10, "a::b::B"),
            self.edge(crate, "a::b::B", "a::A", "a/b.rs", 12, "a::A"),
        ]
        title = "2 things know each other in a circle, across 2 modules: a::A, a::b::B"
        self.assert_one(crate, "tangle", title, edges, ["written in: crate::a, crate::a::b"])
        self.assertEqual(structure.rust_cycles(STATE["root"], [f"{CRATES}/{crate}/Cargo.toml"]), [])

    def test_circle_through_a_method_changed_into_a_free_function_still_fails(self) -> None:
        crate = "t-free-function"
        edges = [
            self.edge(crate, "a::A", "b::scaled", "a.rs", 7, "b::scaled"),
            self.edge(crate, "b::scaled", "a::A", "b.rs", 3, "a::A"),
        ]
        title = "2 things know each other in a circle, across 2 modules: a::A, b::scaled"
        self.assert_one(crate, "tangle", title, edges, ["written in: crate::a, crate::b"])

    def test_circle_of_seven_things_in_one_module_passes(self) -> None:
        self.assertEqual(self.found("t-ring-seven"), [])

    def test_circle_of_eight_things_in_one_module_fails(self) -> None:
        crate = "t-ring-eight"
        edges = [
            self.edge(crate, f"S{index}", f"S{index % 8 + 1}", "lib.rs", index, f"S{index % 8 + 1}")
            for index in range(1, 9)
        ]
        names = ", ".join(f"S{index}" for index in range(1, 9))
        title = f"8 things know each other in a circle, all in `crate`: {names}"
        self.assert_one(crate, "tangle", title, edges, ["written in: crate"])


class ShallowModuleTests(SemanticCase):
    def test_module_that_shows_eight_functions_of_one_type_and_hides_one_fails(self) -> None:
        self.assert_one("s-shallow", "shallow-module", SHALLOW, [], WIDE)
        self.assertEqual(self.found("s-shallow")[0].members, [f"m::Wide::f{index}" for index in range(1, 9)])

    def test_module_that_hides_more_functions_than_it_shows_passes(self) -> None:
        self.assertEqual(self.found("s-deep"), [])

    def test_functions_of_trait_impl_blocks_do_not_count_as_hidden(self) -> None:
        self.assert_one("s-trait-impls", "shallow-module", SHALLOW, [], WIDE)

    def test_eight_functions_on_two_short_lists_pass(self) -> None:
        self.assertEqual(self.found("s-two-types"), [])

    def test_wide_type_split_into_free_functions_still_fails(self) -> None:
        self.assert_one("s-free-functions", "shallow-module", SHALLOW, [], WIDE)
        self.assertEqual(self.found("s-free-functions")[0].members, [f"m::f{index}" for index in range(1, 9)])

    def test_wide_type_behind_forwarding_methods_still_fails(self) -> None:
        self.assert_one("s-forwarders", "shallow-module", SHALLOW, [], WIDE)
        self.assertEqual(self.found("s-forwarders")[0].members, [f"m::Wide::f{index}" for index in range(1, 9)])


class FieldLeakTests(SemanticCase):
    def leak(self, crate: str, name: str, uses: str, owner: str = "Counter") -> str:
        owner = "a::Counter" if crate in ("f-moved-impl", "f-reexport") else owner
        return f"{CRATES}/{crate}: field-leak, code outside `{owner}` works on its field `{name}`: {uses}"

    def test_reads_of_values_through_getters_are_clean(self) -> None:
        self.assertEqual(self.found("f-clean"), [])

    def test_write_index_borrow_and_method_call_from_outside_fail(self) -> None:
        crate = "f-direct"
        found = self.found(crate)
        self.assertEqual(
            [v.title for v in found],
            [
                self.leak(crate, "count", "1 uses (write)"),
                self.leak(crate, "items", "3 uses (borrow, index, method call)"),
            ],
        )
        self.assertEqual(found[0].edges, [self.edge(crate, "poke", "Counter::count", "lib.rs", 14, "write")])
        self.assertEqual(
            found[1].edges,
            [
                self.edge(crate, "poke", "Counter::items", "lib.rs", 15, "method call"),
                self.edge(crate, "poke", "Counter::items", "lib.rs", 16, "index"),
                self.edge(crate, "poke", "Counter::items", "lib.rs", 17, "borrow"),
            ],
        )

    def test_same_uses_through_a_getter_and_a_setter_still_fail(self) -> None:
        crate = "f-accessors"
        found = self.found(crate)
        self.assertEqual(
            [v.title for v in found],
            [
                self.leak(crate, "count", "1 uses (write through `set_count`)"),
                self.leak(crate, "items", "2 uses (borrow through `items_mut`, method call through `items`)"),
            ],
        )
        self.assertEqual(
            found[0].edges, [self.edge(crate, "poke", "Counter::count", "lib.rs", 34, "write through `set_count`")]
        )
        self.assertEqual(
            found[1].edges,
            [
                self.edge(crate, "poke", "Counter::items", "lib.rs", 35, "borrow through `items_mut`"),
                self.edge(crate, "poke", "Counter::items", "lib.rs", 36, "method call through `items`"),
            ],
        )

    def test_moved_impl_block_is_inside_and_a_function_next_to_it_is_outside(self) -> None:
        crate = "f-moved-impl"
        found = self.found(crate)
        self.assertEqual([v.title for v in found], [self.leak(crate, "count", "1 uses (write)")])
        self.assertEqual(found[0].edges, [self.edge(crate, "b::poke", "a::Counter::count", "b.rs", 10, "write")])

    def test_thing_in_a_circle_with_the_struct_is_inside(self) -> None:
        self.assertEqual(self.found("f-circle"), [])

    def test_struct_that_keeps_no_field_or_has_no_working_method_is_not_checked(self) -> None:
        self.assertEqual(self.found("f-not-guarding"), [])

    def test_leak_through_a_reexported_path_still_fails(self) -> None:
        crate = "f-reexport"
        found = self.found(crate)
        self.assertEqual([v.title for v in found], [self.leak(crate, "items", "1 uses (borrow through `items_mut`)")])
        self.assertEqual(
            found[0].edges,
            [self.edge(crate, "b::poke", "a::Counter::items", "b.rs", 2, "borrow through `items_mut`")],
        )

    def test_struct_literal_writes_and_pattern_reads(self) -> None:
        crate = "f-literal"
        found = self.found(crate)
        self.assertEqual([v.title for v in found], [self.leak(crate, "count", "1 uses (write)")])
        self.assertEqual(found[0].edges, [self.edge(crate, "tweak", "Counter::count", "lib.rs", 13, "write")])

    def test_method_below_a_use_of_a_foreign_type_of_the_same_name_stays_inside(self) -> None:
        crate = "f-same-name"
        found = self.found(crate)
        self.assertEqual([v.title for v in found], [self.leak(crate, "kind", "1 uses (write)", "Error")])
        self.assertEqual(found[0].edges, [self.edge(crate, "poke", "Error::kind", "lib.rs", 17, "write")])

    def test_private_field_with_a_name_that_starts_with_pub_is_kept(self) -> None:
        crate = "f-public-name"
        found = self.found(crate)
        self.assertEqual([v.title for v in found], [self.leak(crate, "total", "1 uses (write)", "Peer")])
        self.assertEqual(found[0].edges, [self.edge(crate, "poke", "Peer::total", "lib.rs", 13, "write")])

    def test_compound_assignment_writes_and_a_nested_field_reaches(self) -> None:
        crate = "f-more"
        found = self.found(crate)
        self.assertEqual(
            [v.title for v in found],
            [
                self.leak(crate, "inner", "1 uses (reach)", "Holder"),
                self.leak(crate, "total", "1 uses (write)", "Holder"),
            ],
        )
        self.assertEqual(found[0].edges, [self.edge(crate, "poke", "Holder::inner", "lib.rs", 19, "reach")])
        self.assertEqual(found[1].edges, [self.edge(crate, "poke", "Holder::total", "lib.rs", 18, "write")])


class SourceTextTests(unittest.TestCase):
    def use(self, code: str, name: str, plain: bool) -> str | None:
        start = code.index(name)
        return sut.use_of_place(code, start, start + len(name), plain)

    def test_use_of_a_field_is_read_from_the_tokens_around_it(self) -> None:
        cases = (
            ("c.total = 1;", "total", True, "write"),
            ("c.total += 1;", "total", True, "write"),
            ("if c.total == 1 {}", "total", True, None),
            ("let x = c.total;", "total", False, None),
            ("let x = c.items[0];", "items", True, "index"),
            ("let n = c.items.len();", "items", True, None),
            ("let n = c.items.len();", "items", False, "method call"),
            ("c.items.reverse();", "items", True, "method call"),
            ("c.items.sort_by(|a, b| a.cmp(b));", "items", True, "method call"),
            ("c.items.swap_remove(0);", "items", True, "method call"),
            ("let x = c\n    .items\n    .push(1);", "items", True, "method call"),
            ("let t = c.name.replace(x, y);", "name", True, None),
            ("takes(&c.entry.clone());", "entry", False, None),
            ("let v = &c.cell.get();", "cell", False, None),
            ("let a = c.inner.depth;", "inner", False, "reach"),
            ("let a = c.pair.0;", "pair", True, None),
            ("foo(&c.items);", "items", False, "borrow"),
            ("return &c.items;", "items", False, "borrow"),
            ("let r = &c.inner?.items;", "items", False, "borrow"),
            ("let r = &c.label;", "label", True, None),
            ("let r = &mut c.count;", "count", True, "borrow"),
            ("let r = &mut *c.boxed;", "boxed", False, "borrow"),
            ("let m = mask & c.flags;", "flags", False, None),
        )
        for code, name, plain, expected in cases:
            with self.subTest(code=code, plain=plain):
                self.assertEqual(self.use(code, name, plain), expected)

    def test_struct_literal_writes_and_each_pattern_form_reads(self) -> None:
        cases = (
            ("let c = Counter { count: 9, ..c };", "write"),
            ("let t = (Counter { count: 1 }, 2);", "write"),
            ("if check(Counter { count: 1 }) { x = 2; }", "write"),
            ("let Counter { count, .. } = c;", None),
            ("let (Counter { count, .. }, rest) = p;", None),
            ("match v { (Foo { count, .. }, Bar { y, .. }) => count, }", None),
            ("let Outer { inner: Inner { count, .. }, other } = o;", None),
            ("let ok = matches!(v, Foo { count: 3, .. }) && other;", None),
            ("for Entry { count, .. } in list {}", None),
            ("let f = |Entry { count, .. }| count + 1;", None),
            ("if let Some(Foo { count, .. }) = x {}", None),
            ("fn f(Foo { count, .. }: Foo) {}", None),
            ("match v {\n    Foo { count, .. } if count > 1 => 1,\n    _ => 0,\n}", None),
            ("match v {\n    A => Foo { count: 1 },\n    B => other,\n}", "write"),
            ("let o = Outer { inner: Inner { count: 1 }, other: 2 };", "write"),
            ("let x = foo(Foo { count: 1 }) == y;", "write"),
            (
                "fn a() -> Foo {\n    Foo { count: 9 }\n}\n\nfn b(c: &Foo) {\n    let Foo { kept, .. } = c;\n}\n",
                "write",
            ),
        )
        for code, expected in cases:
            with self.subTest(code=code):
                self.assertEqual(self.use(code, "count", False), expected)

    def test_parameters_are_read_after_the_function_name(self) -> None:
        self.assertLessEqual({"self", "x"}, sut.parameters("pub(crate) fn go(&self, x: u32) -> u32"))
        self.assertNotIn("crate", sut.parameters("pub(crate) fn go(&self, x: u32) -> u32"))
        names = sut.parameters("pub fn go<F: Fn(u32) -> u32>(&self, g: F, mut x: u32)")
        self.assertLessEqual({"self", "g", "x"}, names)
        self.assertNotIn("u32", names)

    def test_plain_data_is_known_by_its_type(self) -> None:
        plain = (
            "u32",
            "String",
            "&'static str",
            "Vec<u32, Global>",
            "Option<Vec<String>>",
            "[u8; 32]",
            "(u32, String)",
        )
        other = ("Vec<Entry>", "HashMap<String, u32>", "Entry", "Arc<String>", "(u32, Entry)")
        self.assertEqual([sut.is_plain(text) for text in plain], [True] * len(plain))
        self.assertEqual([sut.is_plain(text) for text in other], [False] * len(other))
        self.assertEqual(sut.type_of_field("pub(in crate::a) port: u16"), "u16")


class ModeAndScopeTests(SemanticCase):
    def run_gate(self, scopes: str, check: bool, index: Path | None = None) -> tuple[int, str, str]:
        path = STATE["root"] / structure.scopes_file("semantic")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(scopes, encoding="utf-8")
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = sut.run(STATE["root"], index or STATE["index"], check)
        return code, out.getvalue(), err.getvalue()

    def test_report_mode_counts_each_check_and_exits_zero(self) -> None:
        code, out, _ = self.run_gate(f"{CRATES}/f-direct\n", check=False)
        self.assertEqual(code, 0)
        report = json.loads((STATE["root"] / structure.REPORT_DIR / "semantic.json").read_text())
        totals = {"tangle": 5, "shallow-module": 4, "field-leak": 11}
        self.assertEqual(report["totals"], totals)
        self.assertEqual(report["scopes"][f"{CRATES}/f-direct"], {"tangle": 0, "shallow-module": 0, "field-leak": 2})
        self.assertEqual(report["areas"], {CRATES: totals})
        self.assertEqual(report["notes"], [f"not in the index, not read: {CRATES}/t-clean/src/absent.rs"])
        self.assertIn("1 not in the index", out)

    def test_check_fails_only_for_a_finding_in_an_enforced_scope(self) -> None:
        code, _, err = self.run_gate(f"{CRATES}/f-direct\n", check=True)
        self.assertEqual(code, 1)
        self.assertIn(f"{CRATES}/f-direct/src/lib.rs:14  write", err)
        self.assertIn("semantic: 2 violation(s) in enforced scopes", err)
        self.assertNotIn("tangle", err)
        self.assertEqual(self.run_gate(f"{CRATES}/f-clean\n", check=True)[0], 0)

    def test_check_fails_when_the_index_has_no_file_of_an_enforced_scope(self) -> None:
        empty = STATE["root"].parent / "empty.scip"
        empty.write_bytes(b"")
        code, _, err = self.run_gate(f"{CRATES}/f-clean\n", check=True, index=empty)
        self.assertEqual(code, 1)
        self.assertIn(f"{CRATES}/f-clean: the index has no file of this scope", err)
        self.assertEqual(self.run_gate(f"{CRATES}/f-clean\n", check=False, index=empty)[0], 0)

    def test_production_file_that_the_index_does_not_hold_is_listed(self) -> None:
        self.assertEqual(STATE["model"].unread, [f"{CRATES}/t-clean/src/absent.rs"])


class NoExceptionsTests(unittest.TestCase):
    """REQ-STRUCT-NO-EXCEPTIONS: no baseline, no allowlist, and no option that exempts one finding."""

    def test_check_and_index_are_the_only_options(self) -> None:
        options = {name for action in sut.build_parser()._actions for name in action.option_strings}
        self.assertEqual(options, {"-h", "--help", "--check", "--index"})

    def test_check_does_not_read_an_index_from_an_earlier_run(self) -> None:
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as raised:
            sut.build_parser().parse_args(["--check", "--index", "old.scip"])
        self.assertEqual(raised.exception.code, 2)

    def test_scope_file_of_the_structure_gate_is_the_only_configuration_input(self) -> None:
        source = Path(sut.__file__).read_text(encoding="utf-8")
        self.assertEqual(set(re.findall(r"\b(?:config|ci)/[\w./-]+", source)), {structure.scopes_file("semantic")})
        for word in ("baseline", "allowlist", "allow_list", "allow-list", "whitelist", "waiver", "exempt", "suppress"):
            with self.subTest(word=word):
                self.assertNotIn(word, source.lower())


if __name__ == "__main__":
    unittest.main()
