#!/usr/bin/env python3
"""Structure gate for deep modules: wide directories and sibling module cycles.

Checks, as the deep-modules epic defines them:

- wide-directory: a directory under native/rust/crates, native/rust/network/crates, app, or core with more
  than 15 members. A member is a .rs or .kt file, or a subdirectory that holds
  such files at any depth. Test code counts.
- module-cycle (Rust): sibling modules of one crate that use each other in a
  circle. Code inside a module counts for that module. A use through a
  re-export counts at the home module of the item. Test-only code has no edge.
- module-cycle (Kotlin): sibling packages of one Gradle module that import each
  other in a circle, in the source sets that are not test source sets. An
  import counts only when this Gradle module declares the imported name: a
  package can have a part in another Gradle module.

The default mode writes build/reports/structure/structure.{json,md}, prints the
counts, and exits 0. --check exits 1 when a violation is in a scope that
config/static/structure-enforced-scopes.txt lists. Each report of the structure
gates has its own file, config/static/<report>-enforced-scopes.txt, because its
checks reach zero in a scope at a different time. A file holds directory
prefixes only, one per line: the directory of a crate or of a Gradle module, or
a directory above them. It is the only input that changes the result: a scope
is enforced or it is reported, and one violation cannot be set apart.

The file list comes from git (tracked files and new files that git does not
ignore), so build output never counts and no directory name hides a file.

Limits of the Rust analysis. It reads syntax, not types: it follows `mod`
declarations, `use` trees, and `crate::`, `super::`, `self::` paths. It does
not expand macros, it does not see a method call on a value of a sibling type,
and it treats a `use` in a function body as a `use` of the module. A glob
import gives the public names of its target, and the private names too when
the importing module is the target or below it. A name that comes only from a
glob import counts when it starts with an upper-case letter or when a `(` or
`!` follows it. If one crate has two entry points with a cycle between modules
of the same names, the report keeps the edges of the first. Replace the reader
with the semantic index when the semantic gates land.
"""

from __future__ import annotations

import argparse
import bisect
import json
import posixpath
import re
import subprocess
import sys
import tomllib
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from pathlib import Path

from check_comment_ratchet import scan_c_like

ROOT = Path(__file__).resolve().parents[2]
RUST_ROOTS = ("native/rust/crates", "native/rust/network/crates")
KOTLIN_ROOTS = ("app", "core")
ROOTS = (*RUST_ROOTS, *KOTLIN_ROOTS)
MAX_MEMBERS = 15
SCOPES_DIR = "config/static"
REPORT_DIR = "build/reports/structure"
CHECKS = ("wide-directory", "module-cycle")
GRADLE_BUILD_FILES = ("build.gradle.kts", "build.gradle")
MAX_RESOLVE_DEPTH = 12

BRACES = re.compile(r"[{}]")
BRACKETS = re.compile(r"[(){}\[\];,]")
CFG = re.compile(r"#(!?)\[cfg\(")
ATTRIBUTE = re.compile(r"\s*#\[")
VISIBILITY = r"(\bpub\b(?:\s*\([^)]*\))?\s*)?"
QUALIFIERS = r"(?:(?:async|unsafe|const|default|extern)\s+)*"
ITEM_START = re.compile(
    r"\s*(?:pub\b(?:\s*\([^)]*\))?\s*)?"
    rf"(?:{QUALIFIERS}(fn|struct|enum|union|trait|impl|mod|use|static|const|type|macro_rules|extern)\b)?"
)
BRACE_VALUE_KEYWORDS = {"use", "static", "const", "type"}
MOD = re.compile(rf"((?:#\[[^\]]*\]\s*)*){VISIBILITY}\bmod\s+(\w+)\s*([;{{])")
PATH_ATTR = re.compile(r'\bpath\s*=\s*"([^"]+)"')
DEFINITION = re.compile(
    rf"(?<!'){VISIBILITY}{QUALIFIERS}\b(?:fn|struct|enum|union|trait|type|const|static|macro_rules!)\s+(?:mut\s+)?(\w+)"
)
USE = re.compile(rf"{VISIBILITY}\buse\b(?!\s*<)([^;]*);")
USE_TOKEN = re.compile(r"\w+|::|[{},*]")
PATH = re.compile(r"(?<![\w.])(?<!::)[A-Za-z_]\w*(?:\s*::\s*[A-Za-z_]\w*)+")
NAME = re.compile(
    r"(?<![\w.])(?<!::)((?:fn|let|struct|enum|union|trait|type|const|static|mod|mut)\s+)?"
    r"([A-Za-z_]\w*)\b(?!\s*::)(\s*[(!])?"
)
KOTLIN_PACKAGE = re.compile(r"^package\s+([\w.]+)", re.MULTILINE)
KOTLIN_IMPORT = re.compile(r"^import\s+([\w.]+\*?)", re.MULTILINE)
KOTLIN_TEST_SOURCE_SET = re.compile(r"(?:test|androidTest)(?:[A-Z]\w*)?|\w*Test")
KOTLIN_DECLARATION = re.compile(
    r"\b(class|interface|object|typealias|fun|val|var)\b\s*(?:<(?:[^<>\n]|<[^<>\n]*>)*>)?([^\n({=:]*)"
)
KOTLIN_TYPE_KEYWORDS = {"class", "interface", "object", "typealias"}
GENERIC_ARGUMENTS = re.compile(r"<[^<>]*>")


@dataclass(frozen=True)
class Edge:
    source: str
    target: str
    path: str
    line: int
    text: str


@dataclass
class Violation:
    check: str
    path: str
    title: str
    members: list[str]
    edges: list[Edge] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)

    def message(self) -> str:
        lines = [self.title, *(f"  {note}" for note in self.notes)]
        lines += [f"  {e.source} -> {e.target}  {e.path}:{e.line}  {e.text}" for e in self.edges]
        return "\n".join(lines)


@dataclass
class Source:
    file: str
    text: str
    code: str
    line_starts: list[int]

    def line(self, offset: int) -> int:
        return bisect.bisect_right(self.line_starts, offset)


@dataclass(eq=False)
class Module:
    path: tuple[str, ...]
    parent: Module | None
    bodies: list[tuple[Source, str]] = field(default_factory=list)
    children: dict[str, Module] = field(default_factory=dict)
    uses: dict[str, list[str]] = field(default_factory=dict)
    globs: list[tuple[list[str], bool]] = field(default_factory=list)
    definitions: set[str] = field(default_factory=set)
    public: set[str] = field(default_factory=set)
    references: list[tuple[list[str], str, int]] = field(default_factory=list)
    glob_targets: list[tuple[Module, bool]] | None = None

    def top(self) -> Module:
        return self if self.parent is None else self.parent.top()

    def contains(self, other: Module) -> bool:
        return other.path[: len(self.path)] == self.path

    def walk(self):
        yield self
        for name in sorted(self.children):
            yield from self.children[name].walk()


def under(path: str, prefixes) -> bool:
    return any(path == prefix or path.startswith(prefix + "/") for prefix in prefixes)


def list_files(root: Path) -> list[str]:
    out = subprocess.run(
        ["git", "ls-files", "-co", "--exclude-standard", "-z", "--", *ROOTS],
        cwd=root,
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    return sorted(path for path in set(out.split("\0")) if path and (root / path).is_file())


def wide_directories(files: list[str]) -> list[Violation]:
    members: dict[str, set[str]] = defaultdict(set)
    for path in files:
        if not path.endswith((".rs", ".kt")):
            continue
        parts = path.split("/")
        for depth in range(1, len(parts)):
            members["/".join(parts[:depth])].add(parts[depth])
    return [
        Violation(
            "wide-directory",
            directory,
            f"{directory}: wide-directory, {len(names)} members, limit {MAX_MEMBERS}",
            sorted(names),
        )
        for directory, names in sorted(members.items())
        if len(names) > MAX_MEMBERS and under(directory, ROOTS)
    ]


def strongly_connected(edges) -> list[list[str]]:
    """Return the groups of two or more nodes that reach each other."""
    graph: dict[str, set[str]] = defaultdict(set)
    for source, target in edges:
        graph[source].add(target)
        graph.setdefault(target, set())
    index: dict[str, int] = {}
    low: dict[str, int] = {}
    stack: list[str] = []
    stacked: set[str] = set()
    groups: list[list[str]] = []

    def enter(node: str) -> tuple:
        index[node] = low[node] = len(index)
        stack.append(node)
        stacked.add(node)
        return node, iter(sorted(graph[node]))

    for start in sorted(graph):
        if start in index:
            continue
        path = [enter(start)]
        while path:
            node, following = path[-1]
            deeper = next((found for found in following if found not in index or found in stacked), None)
            if deeper is not None and deeper not in index:
                path.append(enter(deeper))
                continue
            if deeper is not None:
                low[node] = min(low[node], index[deeper])
                continue
            path.pop()
            if path:
                low[path[-1][0]] = min(low[path[-1][0]], low[node])
            if low[node] == index[node]:
                cut = stack.index(node)
                group = stack[cut:]
                del stack[cut:]
                stacked.difference_update(group)
                if len(group) > 1:
                    groups.append(sorted(group))
    return sorted(groups)


def sibling_edge(source: tuple[str, ...], target: tuple[str, ...]) -> tuple[tuple[str, ...], str, str] | None:
    """Return (parent, source child, target child) when the two paths part below a common parent."""
    shared = 0
    while shared < len(source) and shared < len(target) and source[shared] == target[shared]:
        shared += 1
    if shared < len(source) and shared < len(target):
        return source[:shared], source[shared], target[shared]
    return None


def cycle_violations(path: str, kind: str, edges_by_parent, label) -> list[Violation]:
    out = []
    for parent, edges in sorted(edges_by_parent.items()):
        for group in strongly_connected(edges):
            inside = [Edge(a, b, *edges[a, b]) for a, b in sorted(edges) if a in group and b in group]
            title = (
                f"{path}: module-cycle, {len(group)} {kind} of `{label(parent)}` "
                f"use each other in a circle: {', '.join(group)}"
            )
            out.append(Violation("module-cycle", path, title, [label((*parent, name)) for name in group], inside))
    return out


def blank(text: str, spans) -> str:
    chars = list(text)
    for begin, end in spans:
        for i in range(begin, end):
            if chars[i] != "\n":
                chars[i] = " "
    return "".join(chars)


def closing(code: str, opening: int, pair: str = "{}") -> int:
    """Return the offset after the bracket that closes the one at `opening`."""
    depth = 0
    for i in range(opening, len(code)):
        if code[i] == pair[0]:
            depth += 1
        elif code[i] == pair[1]:
            depth -= 1
            if depth == 0:
                return i + 1
    return len(code)


def closing_brace(code: str, opening: int) -> int:
    depth = 0
    for match in BRACES.finditer(code, opening):
        depth += 1 if match.group() == "{" else -1
        if depth == 0:
            return match.end()
    return len(code)


def split_arguments(text: str) -> list[str]:
    parts, depth, start = [], 0, 0
    for i, ch in enumerate(text):
        depth += (ch == "(") - (ch == ")")
        if ch == "," and depth == 0:
            parts.append(text[start:i])
            start = i + 1
    return [part.strip() for part in [*parts, text[start:]]]


def is_test_only(predicate: str) -> bool:
    predicate = predicate.strip()
    if predicate.startswith("all(") and predicate.endswith(")"):
        return any(is_test_only(part) for part in split_arguments(predicate[4:-1]))
    return predicate == "test"


def item_end(code: str, start: int) -> int:
    """Return the end of the item, field, arm, or statement that begins at `start`."""
    while attribute := ATTRIBUTE.match(code, start):
        start = closing(code, attribute.end() - 1, "[]")
    head = ITEM_START.match(code, start)
    keyword = head.group(1)
    depth = 0
    for match in BRACKETS.finditer(code, head.end()):
        ch = match.group()
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
            if depth < 0:
                return match.start()
            if depth == 0 and ch == "}" and keyword not in BRACE_VALUE_KEYWORDS:
                return match.end()
        elif depth == 0 and (ch == ";" or keyword is None):
            return match.end()
    return len(code)


def enclosing_block_end(code: str, offset: int) -> int | None:
    """Return the offset of the brace that closes the block around `offset`; None at file level."""
    depth = 0
    for match in BRACES.finditer(code, offset):
        if match.group() == "{":
            depth += 1
        elif depth == 0:
            return match.start()
        else:
            depth -= 1
    return None


def production_code(text: str) -> str | None:
    """Return the Rust code with comments, strings, and test-only items blanked; None for a test-only file."""
    comments, strings = scan_c_like(text, rust=True)
    code = blank(text, comments + strings)
    spans = []
    for match in CFG.finditer(code):
        end = closing(code, match.end() - 1, "()")
        if not is_test_only(code[match.end() : end - 1]):
            continue
        if not match.group(1):
            spans.append((match.start(), item_end(code, code.find("]", end) + 1)))
            continue
        block_end = enclosing_block_end(code, match.start())
        if block_end is None:
            return None
        spans.append((match.start(), block_end))
    return blank(code, spans)


def top_level(code: str, start: int, end: int) -> str:
    """Return code[start:end] without the content of brace blocks."""
    pieces, depth, cursor = [], 0, start
    for match in BRACES.finditer(code, start, end):
        if match.group() == "{":
            if depth == 0:
                pieces.append(code[cursor : match.start()])
            depth += 1
        elif depth > 0:
            depth -= 1
            if depth == 0:
                cursor = match.end()
    if depth == 0:
        pieces.append(code[cursor:end])
    return " ".join(pieces)


def use_leaves(tokens: list[tuple[str, int]], pos: int, prefix: list[str], out: list) -> int:
    """Append (segments, name, offset) for each leaf of the use tree at tokens[pos]; name `*` is a glob."""
    segments = list(prefix)
    offset = tokens[pos][1] if pos < len(tokens) else 0
    while pos < len(tokens):
        token, offset = tokens[pos]
        if token == "{":
            pos += 1
            while tokens[pos][0] != "}":
                pos = use_leaves(tokens, pos, segments, out)
                if tokens[pos][0] == ",":
                    pos += 1
            return pos + 1
        if token == "*":
            out.append((segments, "*", offset))
            return pos + 1
        if token == "as":
            out.append((segments, tokens[pos + 1][0], offset))
            return pos + 2
        if token in ",}":
            break
        if token != "::":
            segments.append(token)
        pos += 1
    if len(segments) > 1 and segments[-1] == "self":
        segments.pop()
    if segments:
        out.append((segments, segments[-1], offset))
    return pos


def read_module(root: Path, module: Module, source: Source, start: int, end: int, child_dir: str) -> None:
    """Fill `module` from source.code[start:end] and load its child modules."""
    code = source.code
    holes = []
    cursor = start
    for match in MOD.finditer(code, start, end):
        if match.start() < cursor:
            continue
        name = match.group(3)
        child = module.children.setdefault(name, Module((*module.path, name), module))
        if match.group(2):
            module.public.add(name)
        if match.group(4) == "{":
            cursor = closing_brace(code, match.end() - 1)
            read_module(root, child, source, match.end(), cursor - 1, f"{child_dir}/{name}")
            holes.append((match.end(), cursor - 1))
            continue
        attribute = PATH_ATTR.search(source.text[slice(*match.span(1))])
        if attribute:
            own_dir = posixpath.dirname(source.file) if start == 0 else child_dir
            candidates = [(posixpath.normpath(posixpath.join(own_dir, attribute.group(1))), True)]
        else:
            candidates = [(f"{child_dir}/{name}.rs", False), (f"{child_dir}/{name}/mod.rs", True)]
        for candidate, owns_directory in candidates:
            if (root / candidate).is_file():
                read_file(root, child, candidate, owns_directory)
                break

    own = blank(code, [(0, start), *holes, (end, len(code))])
    for match in DEFINITION.finditer(top_level(own, start, end)):
        module.definitions.add(match.group(2))
        if match.group(1):
            module.public.add(match.group(2))
    use_spans = []
    for match in USE.finditer(own):
        use_spans.append(match.span())
        if match.group(2).lstrip().startswith("::"):
            continue
        tokens = [(t.group(), t.start()) for t in USE_TOKEN.finditer(own, *match.span(2))]
        leaves: list[tuple[list[str], str, int]] = []
        try:
            use_leaves(tokens, 0, [], leaves)
        except IndexError:
            continue
        for segments, name, offset in leaves:
            module.references.append((segments, source.file, source.line(offset)))
            if name == "*":
                module.globs.append((segments, bool(match.group(1))))
            elif name != "_":
                module.uses[name] = segments
                if match.group(1):
                    module.public.add(name)
    text = blank(own, use_spans)
    module.bodies.append((source, text))
    for match in PATH.finditer(text):
        segments = re.split(r"\s*::\s*", match.group())
        module.references.append((segments, source.file, source.line(match.start())))


def read_file(root: Path, module: Module, file: str, owns_directory: bool) -> None:
    """Read `file` as the body of `module`. A crate root, a mod.rs file, and a file that a path
    attribute names own their directory: their child modules are files in that directory."""
    text = (root / file).read_text(encoding="utf-8")
    code = production_code(text)
    if code is None:
        return
    source = Source(file, text, code, [0, *(m.end() for m in re.finditer("\n", text))])
    child_dir = posixpath.dirname(file) if owns_directory else file[: -len(".rs")]
    read_module(root, module, source, 0, len(code), child_dir)


def glob_targets(module: Module) -> list[tuple[Module, bool]]:
    """Return (target, is public) for each glob import of `module` that names a module of the crate."""
    if module.glob_targets is None:
        module.glob_targets = []
        for segments, public in module.globs:
            target, rest = resolve(module, segments)
            if target is not None and target is not module and rest == 0:
                module.glob_targets.append((target, public))
    return module.glob_targets


def declares(module: Module, name: str) -> bool:
    return name in module.children or name in module.definitions or name in module.uses


def owner(module: Module, name: str, viewer: Module | None = None, seen: set[int] | None = None) -> Module | None:
    """Return the module that declares `name` in the scope of `module`: `module` itself, or a module
    that it reaches through glob imports. `viewer` is the module whose glob import looks into
    `module`; it gets a private name only when it is `module` or a module below it."""
    sees_private = viewer is None or module.contains(viewer)
    if declares(module, name) and (sees_private or name in module.public):
        return module
    seen = set() if seen is None else seen
    seen.add(id(module))
    for target, public in glob_targets(module):
        if id(target) in seen or not (public or sees_private):
            continue
        found = owner(target, name, module, seen)
        if found is not None:
            return found
    return None


def resolve(module: Module, segments: list[str], depth: int = 0) -> tuple[Module | None, int]:
    """Return the home module of the item that `segments` names from `module`, and the count of
    segments below that module. The module is None for a path that leaves the crate. An item that
    a module re-exports from outside the crate has its home in that module."""
    if depth > MAX_RESOLVE_DEPTH or not segments:
        return None, 0
    current, i = module, 0
    if segments[0] == "crate":
        current, i = module.top(), 1
    elif segments[0] == "self":
        i = 1
    elif segments[0] == "super":
        while i < len(segments) and segments[i] == "super":
            if current.parent is None:
                return None, 0
            current, i = current.parent, i + 1
    elif owner(module, segments[0]) is None:
        return None, 0
    while i < len(segments):
        name = segments[i]
        current = owner(current, name) or current
        if name in current.children:
            current, i = current.children[name], i + 1
            continue
        if name in current.uses:
            home, rest = resolve(current, current.uses[name] + segments[i + 1 :], depth + 1)
            if home is not None:
                return home, rest
        return current, len(segments) - i
    return current, 0


def module_edges(top: Module) -> dict[tuple[str, ...], dict[tuple[str, str], tuple[str, int, str]]]:
    edges: dict[tuple[str, ...], dict[tuple[str, str], tuple[str, int, str]]] = defaultdict(dict)

    def add(module: Module, segments: list[str], file: str, line: int) -> None:
        home, _ = resolve(module, segments)
        found = home and sibling_edge(module.path, home.path)
        if found:
            parent, source, target = found
            edges[parent].setdefault((source, target), (file, line, "::".join(segments)))

    for module in top.walk():
        for segments, file, line in module.references:
            add(module, segments, file, line)
        if not glob_targets(module):
            continue
        for source, text in module.bodies:
            for match in NAME.finditer(text):
                declared, name, call = match.groups()
                if not declared and (name[0].isupper() or call) and not declares(module, name):
                    add(module, [name], source.file, source.line(match.start(2)))
    return edges


def rust_label(parent: tuple[str, ...]) -> str:
    return "::".join(("crate", *parent))


def crate_entries(root: Path, crate: str) -> list[str]:
    manifest = tomllib.loads((root / crate / "Cargo.toml").read_text(encoding="utf-8"))
    if "package" not in manifest:
        return []
    declared = [manifest.get("lib", {}).get("path", "src/lib.rs"), "src/main.rs"]
    declared += [target["path"] for target in manifest.get("bin", []) if "path" in target]
    binaries = root / crate / "src" / "bin"
    if binaries.is_dir():
        found = sorted([*binaries.glob("*.rs"), *binaries.glob("*/main.rs")])
        declared += [path.relative_to(root / crate).as_posix() for path in found]
    entries = dict.fromkeys(posixpath.normpath(f"{crate}/{path}") for path in declared)
    return [entry for entry in entries if (root / entry).is_file()]


def rust_cycles(root: Path, files: list[str]) -> list[Violation]:
    found: dict[tuple[str, str], Violation] = {}
    for manifest in files:
        if posixpath.basename(manifest) != "Cargo.toml" or not under(manifest, RUST_ROOTS):
            continue
        crate = posixpath.dirname(manifest)
        for entry in crate_entries(root, crate):
            top = Module((), None)
            read_file(root, top, entry, True)
            for violation in cycle_violations(crate, "modules", module_edges(top), rust_label):
                found.setdefault((violation.path, ",".join(violation.members)), violation)
    return list(found.values())


def gradle_modules(files: list[str]) -> list[str]:
    modules = {
        posixpath.dirname(path)
        for path in files
        if posixpath.basename(path) in GRADLE_BUILD_FILES and under(path, KOTLIN_ROOTS)
    }
    return sorted(modules, key=len, reverse=True)


def kotlin_declarations(code: str) -> set[str]:
    """Return the names that the Kotlin code declares, at any depth."""
    names = set()
    for match in KOTLIN_DECLARATION.finditer(code):
        head = re.split(r"\bby\b", match.group(2))[0]
        while (shorter := GENERIC_ARGUMENTS.sub("", head)) != head:
            head = shorter
        words = re.findall(r"\w+", head)
        if words:
            names.add(words[0] if match.group(1) in KOTLIN_TYPE_KEYWORDS else words[-1])
    return names


def kotlin_cycles(root: Path, files: list[str]) -> list[Violation]:
    modules = gradle_modules(files)
    sources: dict[str, list[tuple[str, tuple[str, ...], list[tuple[tuple[str, ...], int, str]]]]] = defaultdict(list)
    declared: dict[tuple[str, tuple[str, ...]], set[str]] = defaultdict(set)
    for path in files:
        gradle_module = next((module for module in modules if path.startswith(module + "/")), None)
        if gradle_module is None or not path.endswith(".kt"):
            continue
        parts = path[len(gradle_module) + 1 :].split("/")
        if len(parts) < 4 or parts[0] != "src" or parts[2] not in ("kotlin", "java"):
            continue
        if KOTLIN_TEST_SOURCE_SET.fullmatch(parts[1]):
            continue
        text = (root / path).read_text(encoding="utf-8")
        comments, strings = scan_c_like(text, rust=False)
        code = blank(text, comments + strings)
        found = KOTLIN_PACKAGE.search(code)
        if not found:
            continue
        package = tuple(found.group(1).split("."))
        imports = [
            (tuple(match.group(1).split(".")), code.count("\n", 0, match.start()) + 1, match.group(1))
            for match in KOTLIN_IMPORT.finditer(code)
        ]
        sources[gradle_module].append((path, package, imports))
        declared[gradle_module, package] |= kotlin_declarations(code)

    out = []
    for gradle_module in sorted(sources):
        packages = {package for _, package, _ in sources[gradle_module]}
        edges: dict[tuple[str, ...], dict[tuple[str, str], tuple[str, int, str]]] = defaultdict(dict)
        for path, package, imports in sources[gradle_module]:
            for imported, line, text in imports:
                home = next((imported[:n] for n in range(len(imported) - 1, 0, -1) if imported[:n] in packages), None)
                if home is None:
                    continue
                name = imported[len(home)]
                if name != "*" and name not in declared[gradle_module, home]:
                    continue
                found = sibling_edge(package, home)
                if found:
                    parent, source, target = found
                    edges[parent].setdefault((source, target), (path, line, f"import {text}"))
        out += cycle_violations(gradle_module, "packages", edges, ".".join)
    return out


def unit_directories(files: list[str]) -> set[str]:
    """Return the directories of the crates and the Gradle modules."""
    return {
        posixpath.dirname(path) for path in files if posixpath.basename(path) in ("Cargo.toml", *GRADLE_BUILD_FILES)
    }


def scopes_file(report: str) -> str:
    return f"{SCOPES_DIR}/{report}-enforced-scopes.txt"


SCOPES_FILE = scopes_file("structure")


def load_scopes(root: Path, files: list[str], report: str = "structure") -> tuple[list[str], list[str]]:
    """Return the enforced scope prefixes of `report` and one error for each line that is not a valid
    scope. A scope is the directory of a crate or of a Gradle module, or a directory above them: a
    narrower scope would leave the cycles of its crate or Gradle module out."""
    scopes, errors = [], []
    name = scopes_file(report)
    path = root / name
    if not path.is_file():
        return scopes, [f"{name}: the file is missing"]
    units = unit_directories(files)
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        scope = line.strip()
        if not scope:
            continue
        around = [unit for unit in units if scope != unit and under(scope, (unit,))]
        if scope != posixpath.normpath(scope) or not under(scope, ROOTS) or not (root / scope).is_dir():
            errors.append(f"{name}:{number}: `{scope}` is not a directory under {', '.join(ROOTS)}")
        elif around and scope not in units:
            unit = max(around, key=len)
            errors.append(f"{name}:{number}: `{scope}` is a part of `{unit}`; list `{unit}`")
        else:
            scopes.append(scope)
    return scopes, errors


def rust_root_of(path: str) -> str:
    """Return the crates directory of the Cargo workspace that holds the path."""
    return next((root for root in RUST_ROOTS if under(path, (root,))), RUST_ROOTS[0])


def top_area(path: str) -> str:
    return next(root for root in ROOTS if under(path, (root,)))


def build_report(files: list[str], violations: list[Violation], scopes: list[str], checks, area, notes=()) -> dict:
    owners = unit_directories(files)

    def unit(path: str) -> str:
        candidate = path
        while under(candidate, ROOTS):
            if candidate in owners:
                return candidate
            candidate = posixpath.dirname(candidate)
        return path

    def count(key) -> dict[str, dict[str, int]]:
        counts: dict[str, Counter] = defaultdict(Counter)
        for violation in violations:
            counts[key(violation)][violation.check] += 1
        return {name: {check: counts[name][check] for check in checks} for name in sorted(counts)}

    return {
        "checks": list(checks),
        "enforced_scopes": scopes,
        "notes": list(notes),
        "totals": count(lambda violation: "total").get("total", dict.fromkeys(checks, 0)),
        "areas": count(lambda violation: area(violation.path)),
        "scopes": count(lambda violation: unit(violation.path)),
        "violations": [
            {
                "check": violation.check,
                "area": area(violation.path),
                "scope": unit(violation.path),
                "path": violation.path,
                "enforced": under(violation.path, scopes),
                "title": violation.title,
                "members": violation.members,
                "notes": violation.notes,
                "edges": [vars(edge) for edge in violation.edges],
            }
            for violation in violations
        ],
    }


def table(header: str, rows: dict[str, dict[str, int]], checks: list[str]) -> list[str]:
    lines = [f"| {header} | {' | '.join(checks)} |", f"| --- | {' | '.join('---:' for _ in checks)} |"]
    lines += [f"| `{name}` | {' | '.join(str(counts[check]) for check in checks)} |" for name, counts in rows.items()]
    return lines


def markdown(report: dict, title: str) -> str:
    checks = report["checks"]
    enforced = ", ".join(f"`{scope}`" for scope in report["enforced_scopes"]) or "none"
    lines = [
        f"# {title}",
        "",
        f"Enforced scopes: {enforced}.",
        "",
        *(f"- {note}" for note in report["notes"]),
        *([""] if report["notes"] else []),
        "## Counts by area",
        "",
        *table("Area", {"total": report["totals"], **report["areas"]}, checks),
        "",
        "## Counts by scope",
        "",
        *table("Scope", report["scopes"], checks),
    ]
    for check in checks:
        lines += ["", f"## {check}", ""]
        for violation in report["violations"]:
            if violation["check"] != check:
                continue
            lines.append(f"- {'ENFORCED ' if violation['enforced'] else ''}{violation['title']}")
            lines += [f"  - {note}" for note in violation["notes"]]
            lines += [
                f"  - `{edge['source']} -> {edge['target']}` {edge['path']}:{edge['line']} `{edge['text']}`"
                for edge in violation["edges"]
            ]
    return "\n".join(lines) + "\n"


def emit(
    root: Path,
    name: str,
    title: str,
    files: list[str],
    violations: list[Violation],
    checks,
    area,
    check,
    notes=(),
    errors=(),
) -> int:
    """Write build/reports/structure/<name>.{json,md}, print the counts, and return the exit code."""
    scopes, scope_errors = load_scopes(root, files, name)
    scope_errors = [*scope_errors, *errors]
    report = build_report(files, violations, scopes, checks, area, notes)
    out = root / REPORT_DIR
    out.mkdir(parents=True, exist_ok=True)
    (out / f"{name}.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    (out / f"{name}.md").write_text(markdown(report, title), encoding="utf-8")

    width = max([len("total"), *(len(row) for row in (*report["areas"], *report["scopes"]))])
    for header, rows in (("area", {"total": report["totals"], **report["areas"]}), ("scope", report["scopes"])):
        print(f"{header:{width}}  {'  '.join(checks)}")
        for row, counts in rows.items():
            print(f"{row:{width}}  {'  '.join(f'{counts[c]:>{len(c)}}' for c in checks)}")
    print(f"reports: {REPORT_DIR}/{name}.json, {REPORT_DIR}/{name}.md")

    failures = [violation for violation in violations if under(violation.path, scopes)]
    for line in [*scope_errors, *(violation.message() for violation in failures)]:
        print(line, file=sys.stderr)
    if check and (scope_errors or failures):
        print(f"{name}: {len(failures)} violation(s) in enforced scopes", file=sys.stderr)
        return 1
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--check", action="store_true", help="exit 1 when an enforced scope has a violation")
    return parser


def main(argv: list[str] | None = None, root: Path = ROOT) -> int:
    args = build_parser().parse_args(argv)
    files = list_files(root)
    violations = wide_directories(files) + rust_cycles(root, files) + kotlin_cycles(root, files)
    return emit(root, "structure", "Structure report", files, violations, CHECKS, top_area, args.check)


if __name__ == "__main__":
    raise SystemExit(main())
