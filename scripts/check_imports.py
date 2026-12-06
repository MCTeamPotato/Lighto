#!/usr/bin/env python3
"""Assert the Lighto package dependency rules.

Run from the project root:  python scripts/check_imports.py
Exit code 0 means clean, 1 means at least one violation.
"""
from __future__ import annotations

import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "src" / "main" / "java" / "me" / "kall" / "lighto"
BASE = "me.kall.lighto"

PACKAGE_RE = re.compile(r"^package\s+([\w.]+);", re.MULTILINE)
IMPORT_RE = re.compile(r"^import\s+(?:static\s+)?([\w.]+);", re.MULTILINE)

GROUPS = {"table", "light", "config", "client", "command", "edit", "ui", "render", "compat", "mixin", "api"}


def group_of(package: str) -> str:
    """Top-level Lighto package, or "" for the root bootstrap package."""
    if package == BASE:
        return ""
    if package.startswith(BASE + "."):
        first = package[len(BASE) + 1:].split(".", 1)[0]
        return first if first in GROUPS else ""
    return "<external>"


def import_group(imp: str) -> str | None:
    """Group an import targets, or None when it is not a Lighto import."""
    if imp == BASE:
        return ""
    if not imp.startswith(BASE + "."):
        return None
    first = imp[len(BASE) + 1:].split(".", 1)[0]
    return first if first in GROUPS else ""


def iter_sources():
    for path in sorted(SRC.rglob("*.java")):
        text = path.read_text(encoding="utf-8")
        package = PACKAGE_RE.search(text).group(1)
        imports = IMPORT_RE.findall(text)
        yield path, package, imports


def main() -> int:
    violations: list[str] = []
    graph: dict[str, set[str]] = defaultdict(set)
    group_files: dict[str, list[str]] = defaultdict(list)

    for path, package, imports in iter_sources():
        rel = path.relative_to(SRC).as_posix()
        group = group_of(package)
        group_files[group].append(rel)

        for imp in imports:
            imp_group = import_group(imp)

            if imp_group is not None and imp_group not in ("", "<external>") and imp_group != group:
                graph[group].add(imp_group)

            if group in ("table", "light", "config"):
                if imp_group in ("client", "edit", "ui", "render", "compat", "mixin"):
                    violations.append(f"{rel}: {group} must not import {imp_group} ({imp})")
                if group == "table" and imp_group == "api":
                    violations.append(f"{rel}: table must not import api ({imp})")

            if group != "ui":
                if imp.startswith("icyllis.modernui"):
                    violations.append(f"{rel}: only ui may import Modern UI ({imp})")
                if imp.startswith("me.kall.narutoui"):
                    violations.append(f"{rel}: only ui may import NarutoUI ({imp})")

            if group in ("table", "light", "config", "client", "edit", "render", "api"):
                if imp.startswith(("me.jellysquid", "com.misanthropy", "net.irisshaders")):
                    violations.append(f"{rel}: core package must not import {imp}")

    # Cycle detection over the top-level groups (root and mixin are entry points, not part of the
    # cycle check because they are allowed to reach everything).
    checkable = {g: out for g, out in graph.items() if g not in ("", "mixin") and g != "<external>"}
    color: dict[str, int] = {}

    def visit(node: str, stack: list[str]) -> None:
        color[node] = 1
        stack.append(node)
        for nxt in sorted(checkable.get(node, ())):
            if nxt not in checkable:
                continue
            if color.get(nxt) == 1:
                cycle = " -> ".join(stack[stack.index(nxt):] + [nxt])
                violations.append(f"package cycle: {cycle}")
            elif color.get(nxt, 0) == 0:
                visit(nxt, stack)
        stack.pop()
        color[node] = 2

    for node in sorted(checkable):
        if color.get(node, 0) == 0:
            visit(node, [])

    if violations:
        print("dependency check FAILED")
        for v in violations:
            print("  " + v)
        return 1

    print(f"dependency check OK ({sum(len(v) for v in group_files.values())} files)")
    for group in sorted(group_files):
        print(f"  {group or '<root>'}: {len(group_files[group])}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
