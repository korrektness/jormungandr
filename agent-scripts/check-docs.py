#!/usr/bin/env python3
"""Checks that the repository's Markdown refers to things that exist. Takes no arguments and needs no build.

Reports each relative link whose file or heading is missing, and each code span that names a source file, such as
`conversion/OpaqueCalls.kt` or `FoldState.kt::ownedPath`, when no file in the checkout ends with that path or that file
does not contain the symbol. Exits 1 when it reports anything.
"""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LINK = re.compile(r"\]\(([^)\s]+)\)")
SPAN = re.compile(r"`([^`]+)`")
SOURCE = re.compile(r"((?:[\w.-]+/)*[\w-]+\.(?:kts?|java|py|sh|md|ya?ml))(?:::(.+))?")


def headings(doc):
    fenced = False
    for line in doc.read_text().splitlines():
        if line.startswith("```"):
            fenced = not fenced
        elif not fenced and re.match(r"#+ ", line):
            title = re.sub(r"[^\w\- ]", "", line.lstrip("#").strip().lower())
            yield title.replace(" ", "-")


def broken_link(doc, target):
    if re.match(r"[a-z]+:", target):
        return None
    path, _, heading = target.partition("#")
    resolved = (doc.parent / path).resolve() if path else doc
    if not resolved.exists():
        return f"link to missing file {target}"
    if heading and heading not in headings(resolved):
        return f"link to missing heading {target}"
    return None


def broken_citation(files, span):
    match = SOURCE.fullmatch(span)
    if match is None:
        return None
    path, symbols = match.groups()
    path = path.removeprefix("./")
    cited = [file for file in files if file == path or file.endswith("/" + path)]
    if not cited:
        return f"no file {path}"
    text = "".join((ROOT / file).read_text() for file in cited) if symbols else ""
    missing = [symbol for symbol in (symbols or "").split(",") if symbol.split(".")[-1] not in text]
    return f"{path} does not contain {', '.join(missing)}" if missing else None


def main():
    listed = subprocess.run(["git", "ls-files", "--cached", "--others", "--exclude-standard"], cwd=ROOT,
                            capture_output=True, text=True, check=True).stdout.splitlines()
    files = [file for file in listed if (ROOT / file).is_file()]
    broken = 0
    for file in files:
        doc = ROOT / file
        if not file.endswith(".md") or doc.is_symlink() or "/testData/" in file:
            continue
        for number, line in enumerate(doc.read_text().splitlines(), 1):
            problems = [broken_link(doc, target) for target in LINK.findall(line)]
            problems += [broken_citation(files, span) for span in SPAN.findall(line)]
            for problem in filter(None, problems):
                print(f"{file}:{number}: {problem}")
                broken += 1
    return 1 if broken else 0


if __name__ == "__main__":
    sys.exit(main())
