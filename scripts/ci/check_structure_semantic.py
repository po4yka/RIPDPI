#!/usr/bin/env python3
"""Semantic structure checks for the Rust workspace: tangle, shallow-module, field-leak.

The checks read a `rust-analyzer scip` index of native/rust, built one time for
each run with the pinned toolchain in a work directory outside the repository.
The index gives each definition, each reference with its target, and the text
of each signature. It has no mark for a write or a borrow, so field-leak reads
the source text at the reference for those two.

A thing is a type with all that is written for it (fields, variants, methods,
in any `impl` block), a free function, or a free constant or static. The home
of a thing is the module that defines it. A thing knows another thing when its
code names an item of that thing. Test-only code is not read.

- tangle: things that know each other in a circle, written in more than one
  module, or more than 7 things in one circle. The modules of a circle are the
  homes of its things and the modules of the references that tie it, so a
  moved `impl` block, a module moved below its sibling, and a method changed
  into a free function do not hide it.
- shallow-module: a crate, or a module with child modules, that shows more
  than 7 functions to code outside it and hides no more functions than it
  shows, where the functions it shows make a list longer than 7: more than 7
  things, or more than 7 functions of one thing. A free function is on the
  list of each type of the module that it knows. A wrapper (a function that
  only passes a call on, or only hands out or sets a field) and a function of
  a trait `impl` block are not counted; a use of a wrapper is a use of the
  function behind it.
- field-leak: a struct guards its fields when it keeps one or more fields that
  are not `pub` and that no code outside it uses, and has a method with a
  `self` parameter, not a wrapper, that uses its fields. Each field of such a
  struct that code outside it writes, borrows, indexes, calls a method on, or
  reaches into, directly or through a getter or a setter, is a leak. A read of
  a value is not a leak: a copy, a `clone`, or a borrow or a method call that
  does not change plain data (a number, text, a path, an address, a time).
  Code inside a struct is its definition, its methods in any `impl` block,
  and the things in a circle with it.

The default mode writes build/reports/structure/semantic.{json,md}, prints the
counts, and exits 0. --check exits 1 for a finding in a scope that
config/static/semantic-enforced-scopes.txt lists. No other input sets one
finding apart. --index reads an index that an earlier run made; --check always
makes its own index.

A module that is off on this platform is not in the index. Each such file is
listed in the report and is not read. --check fails when the index has no file
of an enforced scope.

Limits. Macros are read as rust-analyzer expands them, but a wrapper and a
write are found in the source text, so code that a macro makes is not seen
there. A string in a call is not seen as an argument. A pattern and a struct
literal are told apart by the tokens after the closing brace. A method that
changes plain data is known by its name. An `impl` block gets its type from
the nearest reference above it to a type of that name. A library and a binary
of one package have equal symbols for items of equal paths; the first one is
read.
"""

from __future__ import annotations

import argparse
import functools
import hashlib
import json
import os
import posixpath
import re
import shutil
import subprocess
import tempfile
from collections import defaultdict
from dataclasses import dataclass, field
from pathlib import Path

from check_structure import (
    ROOT,
    RUST_ROOTS,
    Edge,
    Module,
    Source,
    Violation,
    closing,
    closing_brace,
    crate_entries,
    emit,
    list_files,
    load_scopes,
    read_file,
    rust_root_of,
    strongly_connected,
    under,
)

WORKSPACE = "native/rust"
CHECKS = ("tangle", "shallow-module", "field-leak")
HELD_IN_MIND = 7
WORK_DIR_VARIABLE = "RIPDPI_STRUCTURE_WORK_DIR"

FUNCTION_KINDS = {17, 26, 70, 80}
TYPE_KINDS = {11, 49, 53, 55, 59}
STRUCT_KINDS = {49, 59}
CONSTANT_KINDS = {8, 82}
FIELD_KIND = 15
VARIANT_KIND = 12
HOLDER_KINDS = {"function", "type", "field", "variant", "constant", "other"}

PLAIN_DATA = {
    *("bool", "char", "str", "String", "f32", "f64", "isize", "usize"),
    *("i8", "i16", "i32", "i64", "i128", "u8", "u16", "u32", "u64", "u128"),
    *("Path", "PathBuf", "OsStr", "OsString", "CStr", "CString"),
    *("Ipv4Addr", "Ipv6Addr", "IpAddr", "SocketAddr", "Duration", "SystemTime", "Instant"),
}
PLAIN_WRAPPERS = {"Option", "Box", "Vec"}
MARKERS = ("PhantomData", "PhantomPinned")
COPIES_OUT = {"clone", "cloned", "copied", "to_owned", "load"}
CHANGES_VALUE = re.compile(
    r"(?:push|pop|insert|remove|clear|truncate|extend|append|retain|drain|sort|dedup|reserve|shrink|take|swap"
    r"|fill|resize|rotate|reverse|split_off|make_ascii|store|fetch|get_or_insert|as_mut|get_mut|replace_range"
    r"|set_)\w*|set|\w*_mut"
)
NOT_OPERANDS = {"return", "in", "else", "match", "if", "while", "break", "yield", "mut", "move"}
PATTERN_END = re.compile(r"=(?!=)|\|(?!\|)|:(?!:)|in\b|if\b|@")
VISIBILITY = re.compile(r"pub\b(?:\s*\([^)]*\))?\s*")

NAME = re.compile(r"[A-Za-z_]\w*")
SELF_PARAMETER = re.compile(r"\(\s*(&\s*(?:'\w+\s+)?(mut\s+)?)?(?:mut\s+)?self\b")
ASSIGNMENT = re.compile(r"(?:=(?![=>])|(?:[-+*/%^&|]|<<|>>)=)")
METHOD_CALL = re.compile(r"\.\s*(\w+)\s*(?:::\s*<[^()]*>\s*)?\(")
MEMBER = re.compile(r"\.\s*\w")
FORWARDER = re.compile(
    r"(?:self\.(?P<field>\w+)\.)?(?:[A-Za-z_]\w*(?:::|\.))*[A-Za-z_]\w*(?:::<[^(){};]*>)?"
    r"\((?P<arguments>[^(){};]*)\)(?:\.await)?\??;?"
)
ARGUMENT_PREFIX = re.compile(r"(?:&\s*mut\s+|&\s*|\*\s*)+")
ACCESSORS = (
    (re.compile(r"&mutself\.(\w+)"), "lend-mut"),
    (re.compile(r"&self\.(\w+)"), "lend"),
    (re.compile(r"self\.(\w+)"), "copy"),
    (re.compile(r"self\.(\w+)\.(?:clone|cloned|copied|to_owned|load)\([^()]*\)"), "copy"),
    (re.compile(r"self\.(\w+)\.(?:as_ref|as_deref|as_str|as_slice|as_path|as_bytes|iter)\(\)"), "lend"),
    (re.compile(r"self\.(\w+)\.(?:as_mut|as_deref_mut|as_mut_slice|iter_mut)\(\)"), "lend-mut"),
    (re.compile(r"self\.(\w+)=\w+;?"), "set"),
)


@dataclass
class Item:
    symbol: str
    kind: str
    scip_kind: int
    crate: str
    module: tuple[str, ...]
    name: str
    file: str
    line: int
    span: tuple[int, int, int, int]
    signature: str
    trait_impl: bool = False
    thing: str | None = None
    owner_hint: str | None = None


@dataclass
class Reference:
    file: str
    line: int
    offset: int
    end: int
    target: str
    holder: str | None
    module: tuple[str, tuple[str, ...]]


@dataclass
class Model:
    sources: dict[str, Source]
    items: dict[str, Item] = field(default_factory=dict)
    references: list[Reference] = field(default_factory=list)
    held: dict[str, list[Reference]] = field(default_factory=lambda: defaultdict(list))
    wrappers: dict[str, tuple | None] = field(default_factory=dict)
    crate_dirs: list[str] = field(default_factory=list)
    unread: list[str] = field(default_factory=list)

    def thing(self, symbol: str | None) -> str | None:
        item = self.items.get(symbol) if symbol else None
        return item.thing if item else None

    def home(self, thing: str) -> tuple[str, tuple[str, ...]]:
        item = self.items[thing]
        return item.crate, item.module

    def crate_dir(self, file: str) -> str:
        found = (directory for directory in self.crate_dirs if under(file, (directory,)))
        return next(found, posixpath.dirname(file))

    def display(self, symbol: str) -> str:
        item = self.items[symbol]
        owner = self.items[item.thing].name if item.thing and item.thing != symbol else None
        return "::".join((*item.module, *([owner] if owner else []), item.name))


def varint(data: bytes, index: int) -> tuple[int, int]:
    value = shift = 0
    while True:
        byte = data[index]
        index += 1
        value |= (byte & 0x7F) << shift
        shift += 7
        if byte < 0x80:
            return value, index


def message_fields(data: bytes):
    """Yield (field number, value) of a protobuf message; a value is an int or bytes."""
    index = 0
    while index < len(data):
        key, index = varint(data, index)
        number, wire = key >> 3, key & 7
        if wire == 0:
            value, index = varint(data, index)
        elif wire == 2:
            size, index = varint(data, index)
            value, index = data[index : index + size], index + size
        else:
            size = 8 if wire == 1 else 4
            value, index = data[index : index + size], index + size
        yield number, value


def packed(data: bytes) -> list[int]:
    values, index = [], 0
    while index < len(data):
        value, index = varint(data, index)
        values.append(value)
    return values


def read_index(path: Path):
    """Yield (document path, occurrences, symbol information) of a SCIP index. An occurrence is
    (line, start, end, symbol, is definition, enclosing range); the information is (symbol, kind, signature)."""
    for number, document in message_fields(path.read_bytes()):
        if number != 2:
            continue
        name, occurrences, information = "", [], []
        for part, value in message_fields(document):
            if part == 1:
                name = value.decode()
            elif part == 2:
                span, symbol, roles, enclosing = [], "", 0, []
                for key, entry in message_fields(value):
                    if key == 1:
                        span = packed(entry)
                    elif key == 2:
                        symbol = entry.decode()
                    elif key == 3:
                        roles = entry
                    elif key == 7:
                        enclosing = packed(entry)
                if symbol and not symbol.startswith("local ") and len(span) >= 3:
                    if len(enclosing) == 3:
                        enclosing = [enclosing[0], enclosing[1], enclosing[0], enclosing[2]]
                    occurrences.append((span[0], span[1], span[-1], symbol, bool(roles & 1), tuple(enclosing)))
            elif part == 3:
                symbol, kind, signature = "", 0, ""
                for key, entry in message_fields(value):
                    if key == 1:
                        symbol = entry.decode()
                    elif key == 5:
                        kind = entry
                    elif key == 7:
                        signature = next((text.decode() for at, text in message_fields(entry) if at == 5), "")
                information.append((symbol, kind, signature))
        yield name, occurrences, information


def read_name(text: str, index: int) -> tuple[str, int]:
    if text[index] != "`":
        end = index
        while end < len(text) and (text[end].isalnum() or text[end] in "_+-$"):
            end += 1
        return text[index:end], end
    pieces, index = [], index + 1
    while True:
        end = text.index("`", index)
        if text[end + 1 : end + 2] != "`":
            return "".join([*pieces, text[index:end]]), end + 1
        pieces.append(text[index : end + 1])
        index = end + 2


@functools.cache
def parse_symbol(symbol: str) -> tuple[str, tuple[str, ...], list[tuple[str, str]], int] | None:
    """Return (crate, module path, descriptors below the module, length of the symbol of the first
    such descriptor) of a rust-analyzer symbol. A descriptor is (name, suffix)."""
    head = symbol.split(" ", 4)
    if len(head) < 5 or head[0] != "rust-analyzer":
        return None
    text, base = head[4], len(symbol) - len(head[4])
    parts: list[tuple[str, str, int]] = []
    index = 0
    try:
        while index < len(text):
            if text[index] in "[(":
                closer = "[]" if text[index] == "[" else "()"
                name, index = read_name(text, index + 1)
                index += 1
                parts.append((name, closer, index))
                continue
            name, index = read_name(text, index)
            suffix = text[index]
            if suffix == "(":
                index = text.index(")", index) + 2
                parts.append((name, "().", index))
            elif suffix in "/#.:!":
                index += 1
                parts.append((name, suffix, index))
            else:
                return None
    except (ValueError, IndexError):
        return None
    if [part[:2] for part in parts] == [("crate", "/")]:
        return head[2], (), [], 0
    depth = 0
    while depth < len(parts) and parts[depth][1] == "/":
        depth += 1
    module = tuple(name for name, _, _ in parts[:depth])
    rest = parts[depth:]
    return head[2], module, [part[:2] for part in rest], base + rest[0][2] if rest else 0


def item_kind(scip_kind: int, rest: list[tuple[str, str]]) -> str:
    if not rest:
        return "module"
    if scip_kind in FUNCTION_KINDS:
        return "function"
    if scip_kind == FIELD_KIND:
        return "field"
    if scip_kind == VARIANT_KIND:
        return "variant"
    if scip_kind in CONSTANT_KINDS:
        return "constant"
    if scip_kind in TYPE_KINDS and len(rest) == 1:
        return "type"
    return "other"


def production_sources(root: Path, files: list[str]) -> tuple[dict[str, Source], list[str]]:
    """Return the source of each file that a crate reads as non-test code, and the crate directories."""
    sources: dict[str, Source] = {}
    crates = []
    for manifest in files:
        if posixpath.basename(manifest) != "Cargo.toml" or not under(manifest, RUST_ROOTS):
            continue
        crate = posixpath.dirname(manifest)
        entries = crate_entries(root, crate)
        if entries:
            crates.append(crate)
        for entry in entries:
            top = Module((), None)
            read_file(root, top, entry, True)
            for module in top.walk():
                for source, _ in module.bodies:
                    sources[source.file] = source
    return sources, sorted(crates, key=len, reverse=True)


def offset_of(source: Source, line: int, column: int) -> int:
    start = source.line_starts[line]
    end = source.line_starts[line + 1] if line + 1 < len(source.line_starts) else len(source.text)
    text = source.text[start:end]
    return start + (column if text.isascii() else len(text.encode()[:column].decode(errors="ignore")))


def load_model(root: Path, files: list[str], index: Path, workspace: str = WORKSPACE) -> Model:
    sources, crate_dirs = production_sources(root, files)
    model = Model(sources, crate_dirs=crate_dirs)
    documents = []
    signatures: dict[str, tuple[int, str]] = {}
    for name, occurrences, information in read_index(index):
        file = posixpath.normpath(f"{workspace}/{name}")
        if file in sources:
            documents.append((file, sorted(occurrences)))
            signatures.update((symbol, (kind, signature)) for symbol, kind, signature in information)
    model.unread = sorted(set(sources) - {file for file, _ in documents})

    modules: dict[str, list[tuple[tuple[int, int, int, int], tuple[str, tuple[str, ...]]]]] = defaultdict(list)
    kept = []
    for file, occurrences in documents:
        source = sources[file]
        last_type: dict[str, str] = {}
        inside_until = (-1, -1)
        live = []
        for line, start, end, symbol, is_definition, enclosing in occurrences:
            parsed = parse_symbol(symbol)
            if parsed is None or line >= len(source.line_starts):
                continue
            offset = offset_of(source, line, start)
            crate, module, rest, root_length = parsed
            if not rest and is_definition and enclosing:
                modules[file].append((enclosing, (crate, module)))
            if end > start and source.code[offset : offset + 1].isspace():
                continue
            if not is_definition:
                if [suffix for _, suffix in rest] == ["#"] and (line, start) > inside_until:
                    last_type[rest[0][0]] = symbol
                live.append((line, start, offset, offset + end - start, symbol))
                continue
            if enclosing and rest:
                inside_until = max(inside_until, enclosing[2:])
            if symbol in model.items or not enclosing or not rest:
                continue
            kind, signature = signatures.get(symbol, (0, ""))
            item = Item(
                symbol, item_kind(kind, rest), kind, crate, module, rest[-1][0], file, line + 1, enclosing, signature
            )
            if rest[0] == ("impl", "#"):
                item.trait_impl = len(rest) > 2 and rest[2][1] == "[]"
                written = re.sub(r"'\w+", "", rest[1][0])
                names = [word for word in NAME.findall(written) if word not in ("dyn", "mut", "impl", "const")]
                item.owner_hint = last_type.get(names[0], f"?{names[0]}") if names else None
            elif rest[0][1] in ("#", "().", "."):
                item.owner_hint = symbol[:root_length]
            model.items[symbol] = item
        kept.append((file, live))

    types_by_name: dict[tuple[str, str], list[Item]] = defaultdict(list)
    for item in model.items.values():
        if item.kind == "type":
            types_by_name[item.crate, item.name].append(item)
    for item in model.items.values():
        hint = item.owner_hint
        if hint and hint.startswith("?"):
            named = types_by_name.get((item.crate, hint[1:]), [])
            near = [found for found in named if found.module == item.module] or named
            hint = near[0].symbol if len(near) == 1 else None
        owner = model.items.get(hint) if hint else None
        if owner is not None and owner.kind in ("type", "function", "constant"):
            item.thing = owner.symbol
        elif item.kind in ("function", "constant"):
            item.thing = item.symbol

    holders_of: dict[str, list[tuple[tuple[int, int, int, int], str]]] = defaultdict(list)
    for item in model.items.values():
        if item.kind in HOLDER_KINDS and item.thing:
            holders_of[item.file].append((item.span, item.symbol))
    for file, live in kept:
        holders = sorted(holders_of[file])
        spans = sorted(modules[file])
        open_holders: list[tuple[tuple[int, int, int, int], str]] = []
        following = 0
        for line, start, offset, end, symbol in live:
            if symbol not in model.items:
                continue
            at = (line, start)
            while following < len(holders) and holders[following][0][:2] <= at:
                while open_holders and open_holders[-1][0][2:] < holders[following][0][:2]:
                    open_holders.pop()
                open_holders.append(holders[following])
                following += 1
            while open_holders and open_holders[-1][0][2:] < at:
                open_holders.pop()
            holder = open_holders[-1][1] if open_holders else None
            module = next((found for span, found in reversed(spans) if span[:2] <= at <= span[2:]), None)
            if holder:
                held = model.items[holder]
                module = (held.crate, held.module)
            if module is None:
                continue
            reference = Reference(file, line + 1, offset, end, symbol, holder, module)
            model.references.append(reference)
            if holder:
                model.held[holder].append(reference)
    return model


def body_of(model: Model, item: Item) -> str | None:
    """Return the text between the braces of a function, with each run of white space as one space."""
    source = model.sources[item.file]
    start = offset_of(source, item.span[0], item.span[1])
    end = offset_of(source, item.span[2], item.span[3])
    opening = source.code.find("{", start, end)
    if opening < 0:
        return None
    return " ".join(source.code[opening + 1 : closing_brace(source.code, opening) - 1].split())


def parameters(signature: str) -> set[str]:
    """Return the names of the parameters of the function with this signature."""
    head = re.search(r"\bfn\s+\w+\s*", signature)
    if head is None:
        return set()
    index = head.end()
    if signature[index : index + 1] == "<":
        depth = 0
        while index < len(signature):
            depth += (signature[index] == "<") - (signature[index] == ">" and signature[index - 1] != "-")
            index += 1
            if depth == 0:
                break
    opening = signature.find("(", index)
    if opening < 0:
        return set()
    depth, names, start = 0, {"self"}, opening + 1
    for index in range(opening, len(signature)):
        ch = signature[index]
        depth += (ch in "(<[") - (ch in ")>]" and signature[index - 1 : index] != "-")
        if (ch == "," and depth == 1) or depth == 0:
            names.add(signature[start:index].split(":")[0].replace("mut ", "").strip())
            start = index + 1
        if depth == 0:
            break
    return names


def wrapper(model: Model, symbol: str) -> tuple | None:
    """Return ("forwarder", target) for a function that only passes a call on, ("accessor", field, mode)
    for a function that only hands out or sets a field of `self`, and None for a working function."""
    if symbol in model.wrappers:
        return model.wrappers[symbol]
    item = model.items[symbol]
    found = None
    body = body_of(model, item) if item.kind == "function" else None
    if body:
        owned = [ref for ref in model.held[symbol] if model.items[ref.target].kind == "field"]
        owned = [ref for ref in owned if model.thing(ref.target) == item.thing]
        compact = body.replace(" ", "")
        if SELF_PARAMETER.search(item.signature) and owned:
            mode = next((mode for pattern, mode in ACCESSORS if pattern.fullmatch(compact)), None)
            if mode:
                found = ("accessor", owned[0].target, mode)
        call = FORWARDER.fullmatch(body) if found is None else None
        if call:
            names = parameters(item.signature)
            passed = [ARGUMENT_PREFIX.sub("", part.strip()) for part in call.group("arguments").split(",")]
            calls = [ref.target for ref in model.held[symbol] if model.items[ref.target].kind == "function"]
            if all(not part or part in names for part in passed):
                found = ("forwarder", calls[-1] if calls else None)
    model.wrappers[symbol] = found
    return found


def behind(model: Model, symbol: str) -> str | None:
    """Return the working function that a use of the function `symbol` uses, past forwarders."""
    seen = set()
    while symbol is not None and symbol not in seen:
        seen.add(symbol)
        found = wrapper(model, symbol)
        if found is None:
            return symbol
        if found[0] == "accessor":
            return None
        symbol = found[1]
    return None


def knowledge(model: Model) -> dict[tuple[str, str], list[Reference]]:
    """Return the references of each (thing that knows, thing that is known) pair."""
    knows: dict[tuple[str, str], list[Reference]] = defaultdict(list)
    for reference in model.references:
        user, used = model.thing(reference.holder), model.thing(reference.target)
        if user and used and user != used:
            knows[user, used].append(reference)
    return knows


def circles(knows) -> list[list[str]]:
    return strongly_connected(knows)


def module_name(module: tuple[str, tuple[str, ...]]) -> str:
    return "::".join(("crate", *module[1]))


def tangles(model: Model, knows, groups: list[list[str]]) -> list[Violation]:
    circle = {thing: number for number, group in enumerate(groups) for thing in group}
    tied: dict[int, dict[tuple[str, str], list[Reference]]] = defaultdict(dict)
    for (user, used), references in knows.items():
        if user in circle and circle[user] == circle.get(used):
            tied[circle[user]][user, used] = references
    out = []
    for number, group in enumerate(groups):
        ties = tied[number]
        written = {model.home(thing) for thing in group}
        written |= {reference.module for references in ties.values() for reference in references}
        if len(written) < 2 and len(group) <= HELD_IN_MIND:
            continue
        names = sorted(model.display(thing) for thing in group)
        crate = model.crate_dir(model.items[group[0]].file)
        where = f"across {len(written)} modules" if len(written) > 1 else f"all in `{module_name(next(iter(written)))}`"
        title = f"{crate}: tangle, {len(group)} things know each other in a circle, {where}: {', '.join(names)}"
        edges = [
            Edge(model.display(user), model.display(used), refs[0].file, refs[0].line, model.display(refs[0].target))
            for (user, used), refs in sorted(
                ties.items(), key=lambda tie: (model.display(tie[0][0]), model.display(tie[0][1]))
            )
        ]
        notes = [f"written in: {', '.join(sorted(module_name(module) for module in written))}"]
        out.append(Violation("tangle", crate, title, names, edges, notes))
    return sorted(out, key=lambda violation: violation.title)


def shallow_modules(model: Model, knows) -> list[Violation]:
    def working(symbol: str) -> bool:
        item = model.items[symbol]
        return item.kind == "function" and item.thing is not None and not item.trait_impl and not wrapper(model, symbol)

    def around(home: tuple[str, tuple[str, ...]]):
        crate, path = home
        return [(crate, path[:depth]) for depth in range(len(path), -1, -1)]

    def within(home: tuple[str, tuple[str, ...]], module: tuple[str, tuple[str, ...]]) -> bool:
        return home[0] == module[0] and home[1][: len(module[1])] == module[1]

    homes = {(item.crate, item.module) for item in model.items.values() if item.thing}
    judged = {(crate, ()) for crate, _ in homes}
    judged |= {(crate, path[:depth]) for crate, path in homes for depth in range(1, len(path))}

    total: dict[tuple, int] = defaultdict(int)
    for symbol, item in model.items.items():
        if working(symbol):
            for module in around(model.home(item.thing)):
                total[module] += module in judged
    shown: dict[tuple, set[str]] = defaultdict(set)
    for reference in model.references:
        if model.items[reference.target].kind != "function":
            continue
        function = behind(model, reference.target)
        if function is None or not working(function):
            continue
        user = model.thing(reference.holder)
        user_home = model.home(user) if user else reference.module
        for module in around(model.home(model.items[function].thing)):
            if within(user_home, module):
                break
            if module in judged:
                shown[module].add(function)

    known: dict[str, set[str]] = defaultdict(set)
    for user, used in knows:
        if model.items[user].kind == "function" and model.items[used].kind == "type":
            known[user].add(used)

    out = []
    for module in sorted(shown):
        functions = shown[module]
        hidden = total[module] - len(functions)
        lists: dict[str, list[str]] = defaultdict(list)
        for function in sorted(functions):
            thing = model.items[function].thing
            types = (
                [used for used in sorted(known[thing]) if within(model.home(used), module)] if thing == function else []
            )
            for owner in types or [thing]:
                lists[owner].append(model.items[function].name)
        notes = []
        if len(lists) > HELD_IN_MIND:
            notes.append(f"shows {len(lists)} things: {', '.join(sorted(model.items[owner].name for owner in lists))}")
        for owner, names in sorted(lists.items(), key=lambda entry: (-len(entry[1]), entry[0])):
            if len(names) > HELD_IN_MIND:
                notes.append(f"`{model.items[owner].name}` shows {len(names)} functions: {', '.join(sorted(names))}")
        if len(functions) <= HELD_IN_MIND or not notes or hidden > len(functions):
            continue
        crate = model.crate_dir(model.items[min(functions)].file)
        title = (
            f"{crate}: shallow-module, `{module_name(module)}` shows {len(functions)} "
            f"of its {total[module]} functions to code outside it"
        )
        out.append(Violation("shallow-module", crate, title, sorted(model.display(f) for f in functions), [], notes))
    return out


def type_of_field(signature: str) -> str:
    signature = VISIBILITY.sub("", signature, count=1) if VISIBILITY.match(signature) else signature
    return signature.split(":", 1)[1].strip() if ":" in signature else ""


def is_plain(text: str) -> bool:
    """Return whether a value of the type is plain data, alone or in an Option, Box, Vec, array, slice, or tuple."""
    text = re.sub(r"&\s*(?:'\w+\s*)?(?:mut\s+)?", "", text).strip()
    if text.startswith("(") and text.endswith(")"):
        return all(is_plain(part) for part in split_top(text[1:-1]) if part)
    if text.startswith("[") and text.endswith("]"):
        return is_plain(split_top(text[1:-1], ";")[0])
    head, _, arguments = text.partition("<")
    name = head.split("::")[-1].strip()
    if not arguments:
        return name in PLAIN_DATA
    inner = [part for part in split_top(arguments.rstrip()[:-1]) if part not in ("Global", "")]
    return name in PLAIN_WRAPPERS and len(inner) == 1 and is_plain(inner[0])


def split_top(text: str, separator: str = ",") -> list[str]:
    parts, depth, start = [], 0, 0
    for index, ch in enumerate(text):
        depth += (ch in "(<[") - (ch in ")>]")
        if ch == separator and depth == 0:
            parts.append(text[start:index].strip())
            start = index + 1
    return [*parts, text[start:].strip()]


def after_value(code: str, end: int, plain: bool) -> str | None:
    """Return what the code does with the value that ends at `end`: write, index, method call, reach,
    read for a copy, and None when the code does nothing there."""
    rest = code[end : end + 240].lstrip()
    if ASSIGNMENT.match(rest):
        return "write"
    if rest.startswith("["):
        return "index"
    call = METHOD_CALL.match(rest)
    if call:
        name = call.group(1)
        if name in COPIES_OUT or (name == "get" and rest[call.end() :].lstrip().startswith(")")):
            return "read"
        return "read" if plain and not CHANGES_VALUE.fullmatch(name) else "method call"
    if rest.startswith(".await"):
        return "read"
    if MEMBER.match(rest):
        return "read" if plain else "reach"
    return None


def before(code: str, index: int) -> int:
    """Return the offset after the last character that is not white space before `index`."""
    while index > 0 and code[index - 1].isspace():
        index -= 1
    return index


def place_start(code: str, dot: int) -> int:
    """Return the offset where the place expression that ends at the `.` at `dot` starts."""
    index = dot
    while True:
        index = before(code, index)
        while code[index - 1 : index] == "?":
            index = before(code, index - 1)
        if index > 0 and code[index - 1] in ")]":
            closer = code[index - 1]
            opener = "(" if closer == ")" else "["
            depth = 0
            while index > 0:
                index -= 1
                depth += (code[index] == closer) - (code[index] == opener)
                if depth == 0:
                    break
        while index > 0 and (code[index - 1].isalnum() or code[index - 1] == "_"):
            index -= 1
        end = before(code, index)
        if code[end - 1 : end] == ".":
            index = end - 1
        elif code[end - 2 : end] == "::":
            index = end - 2
        else:
            return index


def word_before(code: str, end: int) -> str:
    start = end
    while start > 0 and (code[start - 1].isalnum() or code[start - 1] == "_"):
        start -= 1
    return code[start:end]


def borrow_of(code: str, dot: int, plain: bool) -> str | None:
    """Return borrow when the place expression that ends at `dot` is borrowed for change, or is
    borrowed and is not plain data."""
    end = before(code, place_start(code, dot))
    while code[end - 1 : end] == "*":
        end = before(code, end - 1)
    if word_before(code, end) == "mut":
        end = before(code, end - 3)
        return "borrow" if code[end - 1 : end] == "&" else None
    if code[end - 1 : end] != "&" or code[end - 2 : end] == "&&" or plain:
        return None
    operand = before(code, end - 1)
    word = word_before(code, operand)
    is_operator = code[operand - 1 : operand] in (")", "]") or (word != "" and word not in NOT_OPERANDS)
    return None if is_operator else "borrow"


def group_around(code: str, index: int) -> int:
    """Return the offset of the bracket that opens the group around `index`, or -1 when the
    statement starts first or no bracket is near."""
    depth = 0
    for at in range(index - 1, max(index - 400, -1), -1):
        ch = code[at]
        if ch in ")]}":
            depth += 1
        elif ch in "([{":
            if depth == 0:
                return at
            depth -= 1
        elif ch == ";" and depth == 0:
            return -1
    return -1


def brace_use(code: str, start: int) -> str | None:
    """Return write for a field in a struct literal and None for a field in a pattern. A pattern
    has `=`, `=>`, `|`, `:`, `in`, `if`, or `@` after it, or is in a pattern or in `matches!`."""
    opening = group_around(code, start)
    if opening < 0 or code[opening] != "{":
        return None
    for _ in range(6):
        end = closing(code, opening, {"{": "{}", "(": "()", "[": "[]"}[code[opening]])
        if PATTERN_END.match(code[end : end + 40].lstrip()):
            return None
        outer = group_around(code, opening)
        if outer < 0:
            return "write"
        name_end = before(code, outer)
        name = word_before(code, name_end)
        if code[name_end - 1 : name_end] == "!" and word_before(code, name_end - 1) == "matches":
            return None
        if code[outer] == "{" and not name[:1].isupper():
            return "write"
        opening = outer
    return "write"


def use_of_place(code: str, start: int, end: int, plain: bool) -> str | None:
    """Return None when the code reads the value of the field named at code[start:end], else what it
    does with the field: write, borrow, index, method call, reach."""
    dot = before(code, start) - 1
    if code[dot : dot + 1] != ".":
        return brace_use(code, start)
    use = after_value(code, end, plain) or borrow_of(code, dot, plain)
    return None if use == "read" else use


def field_use(model: Model, reference: Reference, plain: bool) -> str | None:
    return use_of_place(model.sources[reference.file].code, reference.offset, reference.end, plain)


def accessor_use(model: Model, reference: Reference, mode: str, plain: bool) -> str | None:
    if mode == "copy":
        return None
    if mode == "set":
        return "write"
    if mode == "lend-mut":
        return "borrow"
    code = model.sources[reference.file].code
    opening = code.find("(", reference.end)
    if opening < 0 or code[reference.end : opening].strip():
        return None if plain else "borrow"
    depth, index = 0, opening
    while index < len(code):
        depth += (code[index] == "(") - (code[index] == ")")
        index += 1
        if depth == 0:
            break
    use = after_value(code, index, plain) or ("read" if plain else "borrow")
    return None if use == "read" else use


def field_leaks(model: Model, groups: list[list[str]]) -> list[Violation]:
    circle = {thing: number for number, group in enumerate(groups) for thing in group}
    fields: dict[str, list[Item]] = defaultdict(list)
    for item in model.items.values():
        owner = model.items.get(item.thing) if item.thing else None
        if item.kind != "field" or owner is None or owner.scip_kind not in STRUCT_KINDS:
            continue
        direct = item.symbol.startswith(owner.symbol) and item.symbol[len(owner.symbol) :].count(".") == 1
        if direct and not any(marker in item.signature for marker in MARKERS):
            fields[owner.symbol].append(item)

    outside: dict[str, list[tuple[Reference, str | None]]] = defaultdict(list)
    works: set[str] = set()
    for reference in model.references:
        target = model.items[reference.target]
        through = None
        if target.kind == "function":
            found = wrapper(model, reference.target)
            if not found or found[0] != "accessor":
                continue
            through, target = target, model.items[found[1]]
        if target.kind != "field" or target.thing not in fields:
            continue
        owner, user = target.thing, model.thing(reference.holder)
        if user is None:
            continue
        if user == owner or (owner in circle and circle.get(user) == circle[owner]):
            holder = model.items[reference.holder]
            if user == owner and holder.kind == "function" and SELF_PARAMETER.search(holder.signature):
                works |= {owner} if not wrapper(model, reference.holder) else set()
            continue
        plain = is_plain(type_of_field(target.signature))
        if through is None:
            use = field_use(model, reference, plain)
        else:
            use = accessor_use(model, reference, model.wrappers[through.symbol][2], plain)
            use = use and f"{use} through `{through.name}`"
        outside[target.symbol].append((reference, use))

    out = []
    for owner, owned in sorted(fields.items()):
        keeps = any(not VISIBILITY.match(item.signature) and not outside[item.symbol] for item in owned)
        if not keeps or owner not in works:
            continue
        crate = model.crate_dir(model.items[owner].file)
        for item in sorted(owned, key=lambda item: item.symbol):
            uses = [(reference, use) for reference, use in outside[item.symbol] if use]
            if not uses:
                continue
            kinds = sorted({use for _, use in uses})
            title = (
                f"{crate}: field-leak, code outside `{model.display(owner)}` works on its field "
                f"`{item.name}`: {len(uses)} uses ({', '.join(kinds)})"
            )
            edges = [
                Edge(
                    model.display(model.thing(reference.holder)),
                    f"{model.display(owner)}::{item.name}",
                    reference.file,
                    reference.line,
                    use,
                )
                for reference, use in sorted(uses, key=lambda entry: (entry[0].file, entry[0].line))
            ]
            out.append(Violation("field-leak", crate, title, [f"{model.display(owner)}::{item.name}"], edges))
    return out


def analyze(model: Model) -> list[Violation]:
    knows = knowledge(model)
    groups = circles(knows)
    return tangles(model, knows, groups) + shallow_modules(model, knows) + field_leaks(model, groups)


def rust_analyzer() -> str:
    """Return the path of the rust-analyzer of the toolchain that native/rust pins."""
    path = ""
    if shutil.which("rustup"):
        command = ["rustup", "which", "rust-analyzer"]
        found = subprocess.run(command, cwd=ROOT / WORKSPACE, capture_output=True, text=True, check=False)
        path = found.stdout.strip() if found.returncode == 0 else ""
    path = path or shutil.which("rust-analyzer")
    if not path:
        raise SystemExit("rust-analyzer is not installed; the pinned toolchain in native/rust lists the component")
    return path


def build_index(workspace: Path, work_dir: Path, locked: bool) -> Path:
    """Run `rust-analyzer scip` on the Cargo workspace and return the path of the index."""
    work_dir.mkdir(parents=True, exist_ok=True)
    tool = rust_analyzer()
    index = work_dir / "index.scip"
    command = [tool, "scip", ".", "--exclude-vendored-libraries", "--output", str(index)]
    if locked:
        config = work_dir / "rust-analyzer.json"
        config.write_text(json.dumps({"cargo": {"extraArgs": ["--locked"]}}), encoding="utf-8")
        command += ["--config-path", str(config)]
    environment = {
        **os.environ,
        "CARGO_TARGET_DIR": str(work_dir / "target"),
        "CARGO_PROFILE_DEV_DEBUG": "0",
        "PATH": os.pathsep.join([str(Path(tool).parent), os.environ.get("PATH", "")]),
    }
    log = work_dir / "rust-analyzer.log"
    with log.open("w", encoding="utf-8") as output:
        done = subprocess.run(command, cwd=workspace, env=environment, check=False, stdout=output, stderr=output)
    if done.returncode != 0:
        tail = "\n".join(log.read_text(encoding="utf-8", errors="replace").splitlines()[-20:])
        raise SystemExit(f"rust-analyzer scip failed with exit code {done.returncode}; log: {log}\n{tail}")
    return index


def default_work_dir(root: Path) -> Path:
    named = os.environ.get(WORK_DIR_VARIABLE)
    if named:
        return Path(named)
    return Path(tempfile.gettempdir()) / f"ripdpi-structure-{hashlib.sha256(str(root).encode()).hexdigest()[:12]}"


def group_of(path: str) -> str:
    return "/".join(path.split("/")[: rust_root_of(path).count("/") + 2])


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true", help="exit 1 when an enforced scope has a finding")
    mode.add_argument("--index", help="read this rust-analyzer scip index of native/rust and do not make one")
    return parser


def run(root: Path, index: Path, check: bool) -> int:
    """Read the index, write the reports, and return the exit code."""
    files = list_files(root)
    model = load_model(root, files, index)
    read = set(model.sources) - set(model.unread)
    scopes, _ = load_scopes(root, files, "semantic")
    errors = [
        f"{scope}: the index has no file of this scope"
        for scope in scopes
        if any(under(file, (scope,)) for file in model.sources) and not any(under(file, (scope,)) for file in read)
    ]
    notes = [f"not in the index, not read: {file}" for file in model.unread]
    print(f"{len(read)} source files read, {len(model.unread)} not in the index")
    return emit(
        root, "semantic", "Semantic structure report", files, analyze(model), CHECKS, group_of, check, notes, errors
    )


def main(argv: list[str] | None = None, root: Path = ROOT) -> int:
    args = build_parser().parse_args(argv)
    index = Path(args.index) if args.index else build_index(root / WORKSPACE, default_work_dir(root), locked=True)
    return run(root, index, args.check)


if __name__ == "__main__":
    raise SystemExit(main())
