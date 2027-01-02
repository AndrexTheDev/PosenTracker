#!/usr/bin/env python3
"""Check that relative links in the repo's Markdown files resolve.

Stdlib only. Default targets: README.md, docs/*.md and the two component
READMEs. External URLs (http/https/mailto) and pure anchors are skipped;
relative targets may carry a #fragment (stripped before resolving).
Exit 1 (with a list) if any target is missing, else 0.
"""

import re
import sys
from pathlib import Path

LINK_RE = re.compile(r"\]\(([^)]+)\)")
SKIP_PREFIXES = ("http://", "https://", "mailto:", "#")
DEFAULT_FILES = ["README.md", "docs/*.md", "ml/float-detector/README.md",
                 "ml/float-detector/MODEL_INTAKE.md",
                 "server/weather-proxy/README.md"]


def collect_files(patterns):
    files = []
    for pattern in patterns:
        if any(ch in pattern for ch in "*?["):
            files.extend(sorted(Path(".").glob(pattern)))
        else:
            files.append(Path(pattern))
    return [f for f in files if f.is_file()]


def find_missing(md_files):
    missing = []
    checked = 0
    for md in md_files:
        text = md.read_text(encoding="utf-8")
        for raw in LINK_RE.findall(text):
            target = raw.strip().strip("<>").split()[0] if raw.strip() else ""
            if not target or target.startswith(SKIP_PREFIXES):
                continue
            path_part = target.split("#")[0]
            if not path_part:
                continue
            checked += 1
            if not (md.parent / path_part).resolve().exists():
                missing.append(f"{md}: {target}")
    return checked, missing


def main(argv=None):
    args = list(sys.argv[1:] if argv is None else argv)
    files = collect_files(args or DEFAULT_FILES)
    if not files:
        print("error: no markdown files selected", file=sys.stderr)
        return 2
    checked, missing = find_missing(files)
    if missing:
        print(f"{len(missing)} broken relative link(s) in {len(files)} files:", file=sys.stderr)
        for m in missing:
            print(f"  {m}", file=sys.stderr)
        return 1
    print(f"OK: {checked} relative links in {len(files)} files resolve")
    return 0


if __name__ == "__main__":
    sys.exit(main())
