"""Check the indexed course report with PyMuPDF. No network access is used."""
import argparse
import hashlib
import re
from collections import Counter
from pathlib import Path

import pymupdf as pdf

from verify_docs import FLOW_KEYS, GH, ROOT, expect, stable_path

# The text on p. II comes from the author's six-paragraph manuscript.
# Include punctuation, mathematical symbols and all non-space characters.
ABSTRACT_SHA256 = "87503ff036436007f9ac1756606a6e1e02dc1077d63dcac5d800785682161fe7"
CHAPTERS = (
    "系统总体设计", "类与接口设计", "核心业务实现", "图形界面设计",
    "范式对比总结", "测试与联调", "系统性能实测", "异步邮箱提醒",
    "代取交接设计", "柜台核销处理", "批量入库与代取广场", "寄件与结算",
)
FEATURES = {
    "整体架构与数据流": "architecture", "邮件与短信提醒": "reminders",
    "个人收款码自动充值": "recharge", "双端界面实现": "clients",
    "代取与交接": "delegation", "数据库与写入约束": "storage",
}


def check_manuscript(doc, toc):
    titles = [name for level, name, _ in toc[2:] if level == 1]
    expect(titles == [f"{i} {t}" for i, t in enumerate(CHAPTERS, 1)], "Chapter order or headings changed")
    area = pdf.Rect(45, 50, 550, 792)  # Inside the running head and footer of an A4 page.
    page = doc[2]
    content = compact(page.get_text(clip=area))
    expect(content.startswith("摘要"), "Missing abstract heading")
    body = content[2:]
    expect(hashlib.sha256(body.encode("utf-8")).hexdigest() == ABSTRACT_SHA256,
           "The text of the author's abstract changed on p. II. Compare it with the manuscript.")
    starts = ("面向校园快递驿站", "首先是需求用例", "在类与接口设计上", "在数据流分析与整体架构设计上",
              "在五项关键业务算法上", "在编程范式对比")
    lines = [compact(line[4]) for line in page.get_text("blocks", clip=area) if 74 <= line[0] <= 82]
    expect(len(lines) == len(starts) and all(line.startswith(begin) for line, begin in zip(lines, starts)),
           "Expected the six indented paragraphs on p. II")
    print(f"Abstract: {len(starts)} paragraphs, {len(body)} characters, SHA-256 matches")


def check_guides(page_count, pages):
    """Compare printed page references in both reading guides with actual PDF destinations."""
    intro = (ROOT / "README.md").read_text(encoding="utf-8")
    guide = (ROOT / "docs/flows/README.md").read_text(encoding="utf-8")
    expect(set(pages) == set(FLOW_KEYS), "Missing or duplicate featured diagram")
    expect(f"系统设计报告 PDF · {page_count} 页" in intro, "Update the page count in README.md")
    featured = "、".join(str(pages[key]) for key in FLOW_KEYS[:4])
    expect(f"正文第 {featured} 页" in intro, f"Update the four README page references to {featured}")
    for key in FLOW_KEYS:
        rows = [row for row in guide.splitlines() if row.startswith("|") and f"]({key}.png)" in row]
        expect(len(rows) == 1 and f"第 {pages[key]} 页" in rows[0],
               f"Incorrect page for {key} in docs/flows/README.md")
    for file in ("bench_data/README.md", "docs/benchmarks.md"):
        chapter = CHAPTERS.index("系统性能实测") + 1
        expect(f"第 {chapter} 章" in (ROOT / file).read_text(encoding="utf-8"),
               f"Check the chapter reference in {file}")
    print("Reading guides: " + ", ".join(f"{k} p.{pages[k]}" for k in FLOW_KEYS))



def compact(text):
    return re.sub(r"\s+", "", text)


def check_report(path, public):
    with pdf.open(path) as doc:
        expect(len(doc) > 3 and not doc.needs_pass, "Report is incomplete or encrypted")
        toc = doc.get_toc()
        expect(toc[:2] == [[1, "目录", 2], [1, "摘要", 3]], "Front matter changed")
        check_manuscript(doc, toc)
        index = [entry for entry in toc[2:] if entry[0] <= 2]
        links = [p.get_links() for p in doc]
        pages = [p.get_text("blocks") for p in doc]
        texts = [compact("".join(b[4] for b in blocks)) for blocks in pages]
        counts = Counter()
        external = set()
        captions = {k: [] for k in ("图", "表", "Code", "Algorithm")}
        if public:
            identity = re.compile(r"(?<!\d)20\d{10}(?!\d)|(?<!\d)1[3-9]\d{9}(?!\d)|[\w.]+@[\w.-]+\.[A-Za-z]+")
            fields = [str(doc.metadata), *["\n".join(b[4] for b in blocks) for blocks in pages]]
            expect(not any(identity.search(s) for s in fields),
                   "Inspect the public PDF for personal IDs, phone numbers or e-mail addresses")
        for i, (p, items, blocks, text) in enumerate(zip(doc, links, pages, texts)):
            where = f"PDF page {i + 1}"
            expect(abs(p.rect.width - 595.28) < 1 and abs(p.rect.height - 841.89) < 1,
                   where + ": expected a portrait A4 page")
            expect(text and "\ufffd" not in text and "??" not in text, where + ": missing text or reference")
            if i:
                label = {1: "I", 2: "II"}.get(i, str(i - 2))
                expect(p.get_label() == label, where + ": PDF page labels and paper pages differ")
                expect(text.endswith(f"第{label}页"), where + ": incorrect printed page number")
                expect(any(a.get("nameddest") == "contents" and a["page"] == 1 for a in items),
                       where + ": no working return link")
            if i > 2:
                for b in blocks:
                    m = re.match(r"^(图|表|Code)\s*(\d+)[ \t]*\n", b[4])
                    if not m and b[0] < 62:
                        m = re.match(r"^(Algorithm) (\d+) ", b[4])
                    if m:
                        captions[m[1]].append((int(m[2]), i))
            for a in items:
                expect(p.rect.contains(a["from"]) and not a["from"].is_empty,
                       where + ": hyperlink outside the page")
                if "uri" in a:
                    uri = a["uri"]
                    expect(uri.startswith("https://"), where + ": unexpected URI")
                    if uri.startswith((GH + "tree/main/", GH + "blob/main/")):
                        stable_path(ROOT, uri.split("/main/", 1)[1].split("#", 1)[0])
                    external.add(uri)
                    counts["external"] += 1
                else:
                    expect(0 <= a.get("page", -1) < len(doc), where + ": link has no destination")
                    counts["internal"] += 1
        for kind, items in captions.items():
            numbers = [n for n, _ in items]
            expected_count = {"图": 70, "表": 33, "Algorithm": 10, "Code": 39}[kind]
            expect(numbers == list(range(1, expected_count + 1)),
                   f"{kind}: repeated, missing or out-of-order caption")
        for _, name, n in toc:
            expect(1 <= n <= len(doc) and compact(name.split(" ", 1)[-1]) in texts[n - 1],
                   f"Bookmark target mismatch: {name}")
        rows = [a for a in links[1] if a.get("nameddest") != "contents"]
        expect(len(rows) == len(index) + 6, "Missing contents entry or featured diagram")
        featured_pages = {}
        for j, link in enumerate(rows):
            rect = link["from"] + (-0.5, -0.5, 0.5, 0.5)
            actual = re.sub(r"\.{2,}", "", compact(doc[1].get_textbox(rect)))
            if j < len(index):
                _, title, dest = index[j]
                expect(link["page"] == dest - 1 and actual == compact(title) + str(dest - 3),
                       f"Contents entry does not match bookmark: {title}")
            else:
                figure = re.fullmatch(r"图(\d+)([^\d.]+)(\d+)", actual)
                expect(figure and (int(figure[1]), link["page"]) in captions["图"]
                       and int(figure[3]) == link["page"] - 2, f"Figure shortcut mismatch: {actual}")
                expect(figure[2] in FEATURES, f"Unknown diagram title: {figure[2]}")
                featured_pages[FEATURES[figure[2]]] = int(figure[3])
        check_guides(len(doc), featured_pages)
        print(f"{path.name}: {len(doc)} pages, {len(toc)} bookmarks, {len(index)} contents entries, "
              f"6 shortcuts, {len(captions['图'])} figures, {len(captions['表'])} tables, "
              f"{len(captions['Code'])} listings, {len(captions['Algorithm'])} algorithms")
        print(f"Links: {counts['internal']} internal, {counts['external']} external "
              f"({len(external)} unique URLs, offline checks only)")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("pdf", type=Path, nargs="?")
    cli.add_argument("--signed", action="store_true", help="Allow IDs on a private course submission")
    args = cli.parse_args()
    path = args.pdf or ROOT / "docs/system-design-report.pdf"
    if args.pdf is None and not path.exists() and (ROOT / "期末考试系统设计总结文档.pdf").exists():
        path = ROOT / "期末考试系统设计总结文档.pdf"
        args.signed = True
    check_report(path, not args.signed)
