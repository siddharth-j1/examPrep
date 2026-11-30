"""Experiment E1: can MedGemma write good MCQs from textbook-style text, offline, on this laptop?

For each source question in a PYQ PDF, its explanation text (Concept + Explanation + Final answer +
Quick recall) stands in for a textbook passage. MedGemma writes ONE new MCQ about a different fact,
in the style of three other PYQs from the same PDF. Every question then goes through the checks the
app would use (PLAN.md §6c):

  1. structure   4 distinct, non-empty options; no "all/none of the above"; the correct option is
                 not a giveaway (at most 20 words and at most 2.5x the longest wrong option, and
                 not already stated in the question)
  2. grounded    the quoted proof sentence really is in the passage
  3. supported   the correct option's key words and its numbers, and every number in the question
                 except the patient's age, appear in the passage (an age that isn't in the passage
                 becomes a warning for the reviewer: invented ages can make a vignette misleading)
  4. novel       not a near-copy of the source question
  5. self-check  asked blind (no key) for the single best answer from the passage, the model picks the key

The source question is NOT shown to the model (a small model copies text it sees); check 4 measures
how often it lands on the same fact anyway.

Needs a running llama-server (OpenAI-compatible API), e.g.:
  llama-server -m models/medgemma-1.5-4b-it-Q4_K_M.gguf -c 4096 -t 4 --port 8088

Run (conda env "examprep"):
  python tools/medgemma_e1.py NEETPG-2026.pdf --count 20 --out tools/experiments/out
  # E2: real textbook text instead of the PDF's explanations (style examples still from the PDF)
  python tools/medgemma_e1.py NEETPG-2026.pdf --passages passages.json --count 10 --tag e2
passages.json = [{"id": ..., "title": ..., "text": ...}, ...]
"""

from __future__ import annotations

import argparse
import json
import random
import re
import sys
import time
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import parse_pyq  # noqa: E402  (same folder)
import pymupdf  # noqa: E402

LETTERS = "ABCD"
STOP = set("""a an the of in on at to for from by with and or but not no is are was were be been being this that these
those it its as which what who whom whose when where why how than then there their they them he she his her you your
we our i me my most more less least very also into over under after before during while about between both each
other such only same so can could may might must should would will shall do does did done has have had having
following true false correct incorrect best likely""".split())

# Evidence first: the model picks the proof sentence, then writes the question about it, then the
# correct answer as text and three wrong options. Code shuffles the options and sets the key, so the
# answer letter can never be mislabelled. (llama.cpp's grammar keeps this property order.)
GEN_SCHEMA = {
    "type": "object",
    "properties": {
        "source_sentence": {"type": "string"},
        "question": {"type": "string"},
        "correct_answer": {"type": "string"},
        "wrong_options": {"type": "array", "items": {"type": "string"}, "minItems": 3, "maxItems": 3},
        "explanation": {"type": "string"},
    },
    "required": ["source_sentence", "question", "correct_answer", "wrong_options", "explanation"],
}
CHECK_SCHEMA = {
    "type": "object",
    "properties": {"answer": {"type": "string", "enum": list(LETTERS)}},
    "required": ["answer"],
}


# ---------------------------------------------------------------- text helpers
def reflow(text: str) -> str:
    return re.sub(r"\s+", " ", text).strip()


def words(text: str) -> list[str]:
    return re.findall(r"[a-z0-9]+(?:[.\-][a-z0-9]+)*", text.lower())


def content_words(text: str) -> set[str]:
    return {w for w in words(text) if len(w) >= 3 and w not in STOP and not w.isdigit()}


def numbers(text: str) -> set[str]:
    return set(re.findall(r"\d+(?:\.\d+)?", text))


AGE = re.compile(r"\b(\d{1,3})[- ](?:year|yr|month|week|day)s?[- ]old\b", re.I)
PASSAGE_REF = re.compile(r"\b(according to|in|from|per) the (passage|text|source)\b", re.I)


def passage_of(q: parse_pyq.MCQ) -> str:
    parts = [q.sections.get(k, "") for k in ("concept", "explanation", "final answer", "quick recall")]
    return reflow(" ".join(p for p in parts if p))


def format_mcq(stem: str, options: list[str], answer: int | None = None) -> str:
    lines = [f"Q: {stem}"] + [f"{LETTERS[i]}) {o}" for i, o in enumerate(options)]
    if answer is not None:
        lines.append(f"Answer: {LETTERS[answer]}")
    return "\n".join(lines)


# ---------------------------------------------------------------- model calls
class Llm:
    def __init__(self, url: str):
        self.url = url.rstrip("/") + "/v1/chat/completions"

    def json_call(self, prompt: str, schema: dict, temperature: float, max_tokens: int) -> tuple[dict | None, dict]:
        body = {
            "messages": [{"role": "user", "content": prompt}],
            "temperature": temperature,
            "max_tokens": max_tokens,
            "response_format": {"type": "json_schema", "json_schema": {"name": "out", "schema": schema}},
            "cache_prompt": True,
        }
        req = urllib.request.Request(self.url, json.dumps(body).encode(), {"Content-Type": "application/json"})
        t0 = time.time()
        with urllib.request.urlopen(req, timeout=1800) as r:
            resp = json.load(r)
        timing = resp.get("timings", {}) | {"wall_s": round(time.time() - t0, 1)}
        text = resp["choices"][0]["message"]["content"]
        try:
            return json.loads(text), timing
        except json.JSONDecodeError:
            return None, timing | {"raw": text[:500]}


def gen_prompt(examples: str, passage: str) -> str:
    return f"""You write single-best-answer MCQs for the NEET-PG medical entrance exam.

STYLE EXAMPLES (previous-year questions on OTHER topics: copy their style only, never their content):

{examples}

TASK: write ONE new MCQ that tests a fact from the PASSAGE below.
1. "source_sentence": copy, word for word, one sentence from the PASSAGE that states a testable fact.
2. "question": a short clinical vignette or a direct question whose answer is that fact.
3. "correct_answer": the answer, as stated in the source sentence.
4. "wrong_options": three plausible but wrong answers of the same kind (other drugs, other nerves, other tests...); each must be wrong according to the passage.
5. "explanation": one or two sentences on why the answer is right.
Never use "All of the above" or "None of the above".

PASSAGE:
{passage}"""


def to_mcq(gen: dict, seed: int) -> dict:
    """Shuffle correct + wrong options deterministically and record the key."""
    opts = [gen["correct_answer"]] + list(gen["wrong_options"])
    order = list(range(4))
    random.Random(seed).shuffle(order)
    return gen | {"options": [opts[i] for i in order], "answer": LETTERS[order.index(0)]}


def check_prompt(passage: str, stem: str, options: list[str]) -> str:
    return f"""Read the PASSAGE and answer the single-best-answer QUESTION using ONLY the passage. Reply with the letter of the one best option.

PASSAGE:
{passage}

QUESTION:
{format_mcq(stem, options)}"""


# ---------------------------------------------------------------- checks
def run_checks(item: dict, passage: str, existing_stems: list[str]) -> dict[str, str | bool]:
    g = item["generated"]
    opts = [o.strip() for o in g["options"]]
    key = LETTERS.index(g["answer"])
    pw = set(words(passage))
    res: dict[str, str | bool] = {}

    distinct = len({o.lower() for o in opts}) == 4 and all(opts)
    banned = any(re.search(r"\b(all|none) of the above\b", o, re.I) for o in opts)
    key_len = len(opts[key].split())
    longest_wrong = max(len(o.split()) for i, o in enumerate(opts) if i != key)
    balanced = key_len <= 20 and key_len <= 2.5 * max(longest_wrong, 2)
    key_words = content_words(opts[key])
    in_stem = bool(key_words) and key_words <= content_words(g["question"])
    res["structure"] = distinct and not banned and balanced and not in_stem and bool(g["question"].strip()) \
        and not PASSAGE_REF.search(g["question"])

    src = content_words(g["source_sentence"])
    res["grounded"] = bool(src) and len(src & pw) / len(src) >= 0.9

    ans = content_words(opts[key])
    ans_ok = not ans or len(ans & pw) / len(ans) >= 0.6
    ages = set(AGE.findall(g["question"]))
    stem_numbers = numbers(AGE.sub(" ", g["question"]))
    nums_ok = (stem_numbers | numbers(opts[key])) <= numbers(passage)
    res["supported"] = ans_ok and nums_ok
    res["warnings"] = [f"age {a} not in source: check it fits" for a in sorted(ages) if a not in numbers(passage)]

    a = content_words(g["question"])
    res["novel"] = not a or all(len(a & b) / len(a | b) < 0.5 for b in map(content_words, existing_stems))

    picked = item.get("check", {}).get("answer")
    res["self_check"] = picked == g["answer"]
    if not res["self_check"]:
        res["self_check_detail"] = f"model answered {picked or 'nothing'}, key {g['answer']}"
    res["pass"] = all(res[k] for k in ("structure", "grounded", "supported", "novel", "self_check"))
    return res


# ---------------------------------------------------------------- main
def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("pdf")
    ap.add_argument("--count", type=int, default=20)
    ap.add_argument("--url", default="http://127.0.0.1:8088")
    ap.add_argument("--out", default="tools/experiments/out")
    ap.add_argument("--passages", help="JSON list of {id, title, text}: generate from these instead of the PDF's explanations")
    ap.add_argument("--tag", default="e1", help="output file prefix")
    ap.add_argument("--rescore", action="store_true", help="re-run the checks on saved results with the current rules")
    args = ap.parse_args()

    qs = parse_pyq.parse(parse_pyq.extract_lines(pymupdf.open(args.pdf)))
    usable = [q for q in qs if not q.flags and len(passage_of(q).split()) >= 80]
    # Style examples come from the end of the PDF; sources from the start, so they never overlap.
    style = usable[-3:]
    if args.passages:
        raw = [p for p in json.load(open(args.passages)) if "chapter review" not in p["title"].lower()]
        sources = [parse_pyq.MCQ(number=i + 1, page=0, stem=p["title"], options=[], answer_idx=None,
                                 sections={"concept": p["text"]}) for i, p in enumerate(raw[: args.count])]
    else:
        sources = usable[: min(args.count, len(usable) - 3)]
    examples = "\n\n".join(f"Example {i + 1}:\n{format_mcq(q.stem, q.options, q.answer_idx)}" for i, q in enumerate(style))

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    if args.rescore:
        items = json.loads((out / f"{args.tag}_results.json").read_text())
        by_number = {q.number: q for q in sources}
        for item in items:
            if "generated" not in item:
                continue
            passage = item.get("passage") or passage_of(by_number[item["source_number"]])
            existing = [x.stem for x in style] + ([] if args.passages else [item["source_stem"]])
            item["checks"] = run_checks(item, passage, existing)
        (out / f"{args.tag}_results.json").write_text(json.dumps(items, indent=1, ensure_ascii=False))
        write_report(items, out / f"{args.tag}_report.md")
        return 0
    llm = Llm(args.url)
    items = []
    for n, q in enumerate(sources, 1):
        passage = passage_of(q)
        item: dict = {"source_number": q.number, "source_stem": q.stem, "passage_words": len(passage.split())}
        if args.passages:
            item["passage"] = passage
        gen, t1 = llm.json_call(gen_prompt(examples, passage), GEN_SCHEMA, temperature=0.4, max_tokens=600)
        item["gen_timing"] = t1
        if gen is None:
            item["error"] = "invalid JSON"
            items.append(item)
            continue
        gen = to_mcq(gen, seed=q.number)
        item["generated"] = gen
        chk, t2 = llm.json_call(check_prompt(passage, gen["question"], gen["options"]), CHECK_SCHEMA, temperature=0.0, max_tokens=20)
        item["check"] = chk or {}
        item["check_timing"] = t2
        existing = [x.stem for x in style] + ([] if args.passages else [q.stem])
        item["checks"] = run_checks(item, passage, existing)
        items.append(item)
        status = "PASS" if item["checks"]["pass"] else "fail: " + ", ".join(
            k for k in ("structure", "grounded", "supported", "novel", "self_check") if not item["checks"][k])
        print(f"[{n}/{len(sources)}] Q{q.number}: {t1['wall_s'] + t2['wall_s']:.0f}s  {status}", flush=True)
        (out / f"{args.tag}_results.json").write_text(json.dumps(items, indent=1, ensure_ascii=False))

    write_report(items, out / f"{args.tag}_report.md")
    return 0


def write_report(items: list[dict], path: Path) -> None:
    ok = [i for i in items if "generated" in i]
    passed = [i for i in ok if i["checks"]["pass"]]
    gen_t = [i["gen_timing"] for i in ok]
    secs = [i["gen_timing"]["wall_s"] + i["check_timing"]["wall_s"] for i in ok]
    def avg(xs): return sum(xs) / len(xs) if xs else 0.0
    lines = [
        "# E1: MedGemma 1.5 4B (Q4_K_M) writing MCQs on this laptop (CPU only)",
        "",
        f"- Generated: {len(ok)}/{len(items)} (valid JSON)",
        f"- Passed every check: **{len(passed)}/{len(ok)}**",
    ]
    for k in ("structure", "grounded", "supported", "novel", "self_check"):
        lines.append(f"  - {k}: {sum(1 for i in ok if i['checks'][k])}/{len(ok)}")
    lines += [
        f"- Time per question (write + check): avg {avg(secs):.0f} s, max {max(secs, default=0):.0f} s",
        f"- Prompt processing: {avg([t.get('prompt_per_second', 0) for t in gen_t]):.1f} tokens/s · "
        f"generation: {avg([t.get('predicted_per_second', 0) for t in gen_t]):.1f} tokens/s",
        "",
    ]
    for i in items:
        if "generated" not in i:
            lines += [f"## Source Q{i['source_number']}: {i.get('error')}", ""]
            continue
        g, c = i["generated"], i["checks"]
        verdict = "✅ PASS" if c["pass"] else "❌ " + ", ".join(k for k in ("structure", "grounded", "supported", "novel", "self_check") if not c[k])
        lines += [f"## From source Q{i['source_number']} · {verdict}", "", g["question"], ""]
        lines += [f"- {'**' if LETTERS[k] == g['answer'] else ''}{LETTERS[k]}) {o}{'**' if LETTERS[k] == g['answer'] else ''}" for k, o in enumerate(g["options"])]
        lines += ["", f"*Explanation:* {g['explanation']}", "", f"*Proof sentence:* {g['source_sentence']}"]
        if "self_check_detail" in c:
            lines.append(f"\n*Self-check:* {c['self_check_detail']}")
        for w in c.get("warnings", []):
            lines.append(f"\n⚠ {w}")
        lines.append("")
    path.write_text("\n".join(lines))
    print("\n".join(lines[:12]))


if __name__ == "__main__":
    sys.exit(main())
