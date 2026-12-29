"""Offline checks for Markdown targets, figures, PDF mirrors and the original datasets."""
import csv
import hashlib
import json
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
GH = "https://github.com/yangchanglele/campus-express-station-java/"
FLOW_KEYS = ("architecture", "reminders", "recharge", "clients", "delegation", "storage")


def expect(condition, problem):
    if not condition:
        raise ValueError(problem)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def stable_path(base, link):
    path = (base / link).resolve()
    expect(path.is_relative_to(ROOT), f"Path leaves repository: {link}")
    current = ROOT
    for name in path.relative_to(ROOT).parts:
        expect(name in {p.name for p in current.iterdir()}, f"Missing or wrong case: {link}")
        current = current / name
    return current


def check_links():
    docs = [ROOT / "README.md", ROOT / "lib/README.md", ROOT / "bench_data/README.md",
            *sorted((ROOT / "docs").rglob("*.md"))]
    local = external = anchors = 0
    linked_shots = set()
    for md in docs:
        body = md.read_text(encoding="utf-8")
        expect("\ufffd" not in body, f"{md}: invalid Unicode")
        for href in re.findall(r"\]\(([^)\s]+)\)", body):
            if href.startswith(GH + "blob/main/") or href.startswith(GH + "tree/main/"):
                href = "/" + href.split("/main/", 1)[1]
            parsed = urlsplit(href)
            if parsed.scheme:
                expect(parsed.scheme == "https" or parsed.hostname == "127.0.0.1",
                       f"{md}: unexpected protocol: {href}")
                external += 1
                continue
            base = ROOT if parsed.path.startswith("/") else md.parent
            target = stable_path(base, unquote(parsed.path).lstrip("/")) if parsed.path else md
            local += 1
            if target.is_relative_to(ROOT / "screenshots"):
                linked_shots.add(target)
            if not parsed.fragment:
                continue
            anchors += 1
            code_range = re.fullmatch(r"L(\d+)(?:-L(\d+))?", parsed.fragment)
            text = target.read_text(encoding="utf-8")
            if code_range:
                start, end = map(int, (code_range[1], code_range[2] or code_range[1]))
                expect(0 < start <= end <= len(text.splitlines()), f"Bad line range: {href}")
            else:
                expect(f'id="{unquote(parsed.fragment)}"' in text, f"Bad anchor: {href}")
    if (ROOT / "screenshots").is_dir():
        shots = set((ROOT / "screenshots").rglob("*.png"))
        expect(shots == linked_shots, f"Unlinked screenshot(s): {shots - linked_shots}")
    print(f"Markdown: {len(docs)} files, {local} local links, {anchors} anchors, "
          f"{external} external links (format only)")


def check_figures():
    flows = ROOT / "docs/flows"
    audit = json.loads((flows / "audit.json").read_text(encoding="utf-8"))
    expect(set(FLOW_KEYS) == set(audit), "Diagram set has changed")
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    for key in FLOW_KEYS:
        expect(f"](docs/flows/{key}.png)" in readme, f"{key}: no embedded README preview")
        entry = audit[key]
        expect(entry["automatic_checks_passed"] and not entry["failures"], f"{key}: diagram audit")
        expect(entry["sha256"] == digest(flows / (key + ".pdf")), f"{key}: stale PDF audit")
        expect((flows / (key + ".png")).read_bytes().startswith(b"\x89PNG\r\n\x1a\n"),
               f"{key}: PNG header")
        svg = ET.parse(flows / (key + ".svg")).getroot()
        expect(svg.tag.endswith("svg") and svg.get("viewBox"), f"{key}: invalid SVG")
        expect(any(e.tag.endswith("}text") for e in svg.iter()), f"{key}: text is not editable")
        expect(not any(e.tag.endswith("}script") for e in svg.iter()), f"{key}: script in SVG")
    feature = ROOT / "docs/feature-map.pdf"
    mirror = ROOT / "web-workbench/web/feature-map.pdf"
    expect(feature.read_bytes() == mirror.read_bytes(), "Web feature map is out of date")
    audit = json.loads((ROOT / "docs/feature-map.audit.json").read_text(encoding="utf-8"))
    expect(audit["automatic_checks_passed"] and digest(feature) == audit["sha256"],
           "Feature map PDF needs a fresh audit")
    report = ROOT / "docs/system-design-report.pdf"
    if not report.is_file():
        report = ROOT / "期末考试系统设计总结文档.pdf"
    for path in (report, feature):
        data = path.read_bytes()
        expect(data.startswith(b"%PDF-") and data.rstrip().endswith(b"%%EOF"),
               f"Missing or incomplete PDF: {path}")
    print("Figures: 6 PDF / PNG / editable SVG sets, report and feature-map mirror OK")


def check_experiments():
    root = ROOT / "bench_data"
    manifest = json.loads((root / "manifest_sha256.json").read_text(encoding="utf-8"))
    expect(len(manifest) == 13 and set(manifest) == {p.name for p in root.glob("exp*")},
           "Expected the 13 original experiment files")
    for name, record in manifest.items():
        path = stable_path(root, name)
        expect(path.stat().st_size == record["bytes"] and digest(path) == record["sha256"],
               f"{name} changed. Check line endings before updating any data.")
    events = json.loads((root / "exp1_wire_packets.json").read_text(encoding="utf-8"))
    expect(Counter(r["dir"] for r in events) == {"TCP": 10, "C->S": 120, "S->C": 124},
           "Communication totals changed")

    def rows(name):
        with (root / name).open(encoding="utf-8-sig", newline="") as handle:
            return list(csv.DictReader(handle))

    stress = rows("exp2_stress_raw.csv")
    mixed = Counter(r["op_type"] for r in stress if r["workload"] == "MIXED_70_30")
    expect(len(stress) == 3734 and mixed == {"load": 606, "receive": 262, "checkout": 262},
           "Stress workload mix changed")
    pool = {r["variant"]: r for r in rows("exp6_v10_pool_index.csv")
            if r["section"] == "POOL" and r["threads"] == "16"}
    drop = 100 * (1 - float(pool["JDK_POOL"]["p95_ms"]) / float(pool["SHORT_CONN"]["p95_ms"]))
    expect(round(drop, 2) == 90.36, "Wrong 16-thread P95 reduction")
    print(f"Data: {len(manifest)} SHA-256 checks, {len(events)} events, "
          f"{len(stress):,} operations, P95 decrease {drop:.2f}%")


if __name__ == "__main__":
    try:
        check_links()
        check_figures()
        check_experiments()
    except (OSError, KeyError, ValueError, ET.ParseError) as exc:
        sys.exit(f"Documentation check failed: {exc}")
