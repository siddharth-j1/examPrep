"""First prototype MCQ extractor for digital (text-layer) PYQ PDFs.

Legacy: the reference parser is now android/parser/.../McqParser.kt (structure
and evidence based, see PLAN.md section 5). This script is kept to dump a PDF's
lines as test fixtures (--dump-lines); its own parsing only handles the 2026
layout. Run inside the `examprep` conda env:

    conda run -n examprep python tools/parse_pyq.py NEETPG-2024.pdf --dump-lines lines.json
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from collections import Counter
from dataclasses import asdict, dataclass, field

import pymupdf

# ---------- patterns (generic first, source-specific variants added as found) ----------
# Question-start styles, most explicit first. The dominant style in a document wins.
Q_STYLES = {
    "header": re.compile(r"^QUESTION\s+(\d+)(?:\s*/\s*\d+)?\b", re.I),  # "QUESTION 01 / 35"
    "qdot": re.compile(r"^Q\.?\s*(\d+)\s*[.):]", re.I),                    # "Q1." "Q.1)" "Q 1:"
    "bare": re.compile(r"^(\d{1,3})\s*[.)]\s+(?=\S)"),                     # "1. " "1) "
}
OPTION = re.compile(r"^\(?([A-Ea-e])[).]\s*(.*)$")
ANSWER = re.compile(r"^(?:Correct\s+answer|Answer|Ans|Correct\s+option|Key)\s*[:\-–]\s*\(?([A-Ea-e])\)?\s*(.*)$", re.I)
SECTION = re.compile(r"^(Concept|Explanation|Final Answer|Quick recall|Ref(?:erence)?|Exp)\s*:?\s*$", re.I)
SOFT_HYPHEN = re.compile(r"(\w)- (\w)")  # "hypothala- mic" -> "hypothalamic"


@dataclass
class Line:
    page: int
    y: float
    text: str
    bold: bool


@dataclass
class MCQ:
    number: int
    page: int
    stem: str
    options: list[str]
    answer_idx: int | None
    sections: dict[str, str] = field(default_factory=dict)
    flags: list[str] = field(default_factory=list)


def join_spans(spans: list[dict]) -> str:
    """Join spans, inserting a space where the PDF omitted one between styled runs."""
    out = ""
    prev = None
    for s in spans:
        t = s["text"]
        if prev is not None and t and out and not out.endswith(" ") and not t.startswith(" "):
            gap = s["bbox"][0] - prev["bbox"][2]
            if gap > 0.12 * s["size"]:
                out += " "
        out += t
        prev = s
    return re.sub(r"\s+", " ", out).strip()


def extract_lines(doc: pymupdf.Document) -> list[Line]:
    lines: list[Line] = []
    for pno, page in enumerate(doc):
        h = page.rect.height
        for b in page.get_text("dict")["blocks"]:
            for l in b.get("lines", []):
                dx, dy = l["dir"]
                if abs(dy) > 0.01:  # rotated text = watermark
                    continue
                spans = [s for s in l["spans"] if s.get("alpha", 255) > 200 and s["text"].strip()]
                if not spans:
                    continue
                y = l["bbox"][1]
                if y < 0.06 * h or y > 0.94 * h:  # running header / footer band
                    continue
                text = join_spans(spans)
                bold = all("Bold" in s["font"] for s in spans)
                lines.append(Line(pno + 1, y / h, text, bold))
    return drop_repeated(lines, len(doc))


def drop_repeated(lines: list[Line], n_pages: int) -> list[Line]:
    """Remove running headers/footers: the same text at the same height on many pages, near the edge.
    (Headings like "Concept:" / "Final Answer:" repeat too, but at varying heights.)"""
    key = lambda l: (l.text, round(l.y * 50))  # 2%-of-page height buckets
    counts = Counter(key(l) for l in lines)
    limit = max(3, n_pages // 3)
    return [l for l in lines if counts[key(l)] < limit or 0.12 < l.y < 0.88]


def detect_style(lines: list[Line]) -> str:
    counts = {k: sum(1 for l in lines if rx.match(l.text)) for k, rx in Q_STYLES.items()}
    for k in ("header", "qdot"):
        if counts[k] >= 3:
            return k
    return "bare"


def options_follow(lines: list[Line], start: int, q_rx: re.Pattern, window: int = 15) -> bool:
    """True if a first option ("(a)", "A.") appears after line `start` before the next numbered line."""
    for ln in lines[start + 1 : start + 1 + window]:
        om = OPTION.match(ln.text)
        if om and om.group(1).upper() == "A":
            return True
        if q_rx.match(ln.text):
            return False
    return False


def parse(lines: list[Line]) -> list[MCQ]:
    style = detect_style(lines)
    q_rx = Q_STYLES[style]
    qs: list[MCQ] = []
    cur: MCQ | None = None
    mode = "stem"  # stem | option | answer | section:<name>
    for i, ln in enumerate(lines):
        t = ln.text
        m = q_rx.match(t)
        if m:
            num = int(m.group(1))
            # Bare "12." also starts numbered lists inside explanations: accept it as a new question
            # only when it's the next number, the current question has options, and an "(a)" option
            # follows before the next numbered line.
            ok = style != "bare" or cur is None or (
                num == cur.number + 1 and len(cur.options) >= 2 and options_follow(lines, i, q_rx))
            if ok:
                cur = MCQ(number=num, page=ln.page, stem=t[m.end():].strip(), options=[], answer_idx=None)
                qs.append(cur)
                mode = "stem"
                continue
        if cur is None:
            continue
        if mode in ("stem", "option"):
            om = OPTION.match(t)
            if om and ord(om.group(1).upper()) - 65 == len(cur.options):
                cur.options.append(om.group(2).strip())
                mode = "option"
                continue
        am = ANSWER.match(t)
        if am:
            cur.answer_idx = ord(am.group(1).upper()) - 65
            mode = "answer"
            continue
        sm = SECTION.match(t)
        if sm:
            mode = "section:" + sm.group(1).strip().lower()
            cur.sections.setdefault(mode[8:], "")
            continue
        if mode == "stem":
            cur.stem = (cur.stem + " " + t).strip()
        elif mode == "option":
            cur.options[-1] = (cur.options[-1] + " " + t).strip()
        elif mode.startswith("section:"):
            key = mode[8:]
            cur.sections[key] = (cur.sections[key] + "\n" + t).strip()
        # mode == "answer": answer text repeats the option, ignore
    for q in qs:
        q.stem = SOFT_HYPHEN.sub(r"\1\2", q.stem)
        q.options = [SOFT_HYPHEN.sub(r"\1\2", o) for o in q.options]
        validate(q)
    print(f"question style: {style}")
    return qs


def validate(q: MCQ) -> None:
    if not q.stem:
        q.flags.append("empty_stem")
    if not 2 <= len(q.options) <= 5:
        q.flags.append(f"option_count_{len(q.options)}")
    if q.answer_idx is None:
        q.flags.append("no_answer")
    elif q.answer_idx >= len(q.options):
        q.flags.append("answer_out_of_range")
    if len(set(o.lower() for o in q.options)) != len(q.options):
        q.flags.append("duplicate_options")
    if re.search(r"\b(image|figure|shown below|picture|x-ray shown)\b", q.stem, re.I):
        q.flags.append("mentions_image")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("pdf")
    ap.add_argument("-o", "--out", help="write parsed questions JSON")
    ap.add_argument("--dump-lines", help="write the cleaned text lines JSON (parser test input)")
    args = ap.parse_args()
    doc = pymupdf.open(args.pdf)
    has_text = sum(1 for p in doc if p.get_text().strip())
    lines = extract_lines(doc)
    if args.dump_lines:
        with open(args.dump_lines, "w") as f:
            json.dump([asdict(l) for l in lines], f, indent=0, ensure_ascii=False)
    qs = parse(lines)
    clean = [q for q in qs if not q.flags]
    print(f"pages: {len(doc)} (text layer on {has_text})")
    print(f"questions found: {len(qs)}  clean: {len(clean)}  flagged: {len(qs) - len(clean)}")
    for q in qs:
        if q.flags:
            print(f"  Q{q.number} p{q.page}: {', '.join(q.flags)}")
    secs = Counter(k for q in qs for k in q.sections)
    print("sections captured:", dict(secs))
    if args.out:
        with open(args.out, "w") as f:
            json.dump([asdict(q) for q in qs], f, indent=1, ensure_ascii=False)
        print("wrote", args.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
