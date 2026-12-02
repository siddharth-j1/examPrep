# ExamPrep (Android): plan

Status (2026-11-30, **v0.2.0**): **running on the Realme Narzo 20**: import → parse → folders/lock → quick practice + meter → timed tests + results, topic search, topic-based tests, pause/resume, Reports with charts, and **multiple exams** (§14). AI-written questions from textbooks: experiments done, plan in §6c.
Sample exam: NEET-PG. The app itself works for any exam. Placeholder name: **ExamPrep** (`com.examprep.app`).

---

## 0. Summary

- **A native Android app (Kotlin + Jetpack Compose) for phones and tablets.** All the core features run on the device, offline: PDF import, question parsing, quick practice, tests, stats and search. **No PDF is ever uploaded.**
- **Optional "bring your own API key"** (Gemini / Claude / ChatGPT) in Settings. It's used only for things a phone can't do well: AI-written questions, fixing questions the parser couldn't read, explanations for questions that don't have one, and topic summaries. It's off by default, and each feature shows exactly what text will be sent.
- **Must run on a 4 GB phone.** The dev device is a Realme Narzo 20 (Helio G85, Android 11) with only about 1.4 GB of RAM free in practice. That rules out on-device LLMs on phones. On 8 GB tablets, an optional on-device model is possible later.
- **Your PDF parsed 35/35 with plain rules, no AI.** Rule-based parsing is the main engine; AI is only the fallback.

---

## 1. Extraction test on `NEETPG-2026.pdf` (Phase 0 result)

| Check | Result |
|---|---|
| Pages / text layer | 68 pages, all with text, so **no OCR needed** |
| Questions found | **35 / 35**, 0 flagged |
| Options and answers | 4 options each. Answers read from "Correct answer: (B)" lines, 35/35 |
| Explanation sections | Concept 35 · Explanation 35 · Final Answer 35 · Quick recall 35 |
| Watermark | A diagonal "NEETFMGEPlans" text watermark (rotated 45°, size 46, ~30% opacity). Removed by ignoring rotated text. |
| Headers and footers | Removed: same text at the same height on many pages |
| Images | 1, on the instructions page. No image questions. |
| Known issue | Some words are glued together in explanations ("nucleusandparaventricular"). The PDF itself has no space there. Cosmetic only; stems and options are clean. |
| Subject labels | None in the PDF, so the app has to tag subjects itself (keyword lists offline, API optional) |
| Exam pattern on its instructions page | 180 questions, 3 h 30 min, +4 / −1. Used for the NEET-PG preset. (The PDF itself says this wasn't independently verified.) |

The prototype parser is `tools/parse_pyq.py` (run it in the conda env `examprep`). It's the reference for the Kotlin parser, and its JSON output becomes the Kotlin tests' expected results.

**Free bonus from this format:** every question carries "Quick recall" bullets and a "Concept" paragraph. These become **offline revision cards and topic notes with no AI at all**.

To make the parser general it still needs other formats: bare `1.` numbering with `(a)–(d)`, an answer-key table at the end, a scanned PDF, and a PDF with image questions.

---

## 2. What runs where

| Feature | On device (offline) | With API key (optional) |
|---|---|---|
| Import + parse digital PDFs | ✅ PdfBox-Android + rule parser | "Fix with AI" for flagged questions (sends only that question's text) |
| Scanned PDFs | ✅ ML Kit OCR (bundled model, offline). Slower and less accurate. | Better reading of bad pages (sends page images; asks once per document) |
| Subject folders, lock / unlock | ✅ | — |
| Quick question + accuracy meter | ✅ | — |
| Timed tests, results, time taken | ✅ | — |
| Topic search ("bones") | ✅ Keyword search + medical synonym list (bones → osteology, fracture, femur, ossification…) | Better topic tags |
| Meaning-based search | ✅ Optional "smart search pack" download (EmbeddingGemma 300M, ~200 MB) | — |
| Subject tagging | ✅ Keyword rules for each NEET-PG subject (rough, editable) | Accurate tags |
| Mistake notebook + spaced repetition | ✅ | — |
| Revision card for each wrong answer | ✅ Built from the PDF's own sentences (any phone) · ✅ rewritten by an optional on-device model with a fact check (§6b) | Same, with a cloud model |
| Revision cards | ✅ From the PDF's own Quick recall / Concept sections | — |
| Explanations for questions without one | ❌ | ✅ |
| AI-written questions in PYQ style | ❌ on 4 GB phones · ⚠️ maybe on 8 GB tablets later | ✅ Built from your PDFs' own Concept/Explanation text, checked before saving |
| Textbooks → revision pages | ✅ Text search | Summaries |
| Phone ↔ tablet | ✅ Backup file export / import | — |

---

## 3. Device limits and how the design handles them

**Dev phone:** Realme Narzo 20 (RMX2193), MediaTek Helio G85, Android 11 (API 30), 3.7 GB RAM (~1.4 GB free when idle), 720×1600 screen, **only 2.7 GB of storage free**.

- Parse **one page at a time**; never hold a whole PDF in memory. Imports run as background jobs (WorkManager) with a progress notification and keep going if the app is closed.
- App size target **under 25 MB**. ML Kit's bundled OCR adds about 4 MB (arm64 only). The embedding model is an optional download, not part of the app.
- Render page images only when they're on screen (review screen, figure crops).
- Database: Room/SQLite. Tens of thousands of questions take a few tens of MB.
- **No on-device LLM on 4 GB.** Gemma 4 E2B (~2.6 GB) needs 6–8 GB of RAM. Gemma 3 1B fits in 4 GB but is too weak to write reliable medical questions.
- Free up space on the Narzo before testing. 2.7 GB is tight for repeated installs plus PDFs.

---

## 4. Tech stack

| Layer | Choice | Why |
|---|---|---|
| Language / UI | Kotlin + Jetpack Compose + Material 3 adaptive | One codebase: bottom bar on phones, side rail and two panes on tablets |
| SDK levels | minSdk 26 (Android 8), compile/target = installed SDK (API 37) | Covers almost all devices, including the Narzo (API 30) |
| PDF text | **PdfBox-Android** (Apache-2.0, pure Java) | Gives character positions, size and rotation, so watermarks can be removed. No native library. |
| PDF text (fallback) | PDFium binding (`io.legere:pdfiumandroid`, ~+10 MB) | Only if PdfBox reads some PDFs badly |
| PDF rendering | Android's built-in `PdfRenderer` | Free, for the review screen, figure crops and OCR input |
| OCR | ML Kit Text Recognition v2, **bundled** model | Works offline from install |
| Parser | Pure Kotlin module with no Android dependencies | Tests run on the laptop in seconds against the Python prototype's output |
| Database | Room + FTS4 full-text search | Offline search |
| Background work | WorkManager | Long imports survive the app being closed |
| Settings / keys | DataStore; API keys encrypted with an Android Keystore key | Keys never stored as plain text and never included in exports |
| Networking (AI features only) | OkHttp / Ktor; official SDKs where they run on Android | — |
| Spaced repetition | FSRS (small algorithm; port it or use an existing Kotlin version) | Same algorithm as Anki |
| Later, optional | EmbeddingGemma 300M via LiteRT (smart search pack); Gemma 4 E2B via LiteRT-LM on ≥ 8 GB devices | — |
| Laptop dev tools | Android SDK (installed), JDK 17, Gradle wrapper, adb to the Narzo (no emulator: 7.5 GB of laptop RAM is too little); Python tools in conda env `examprep` | — |

**Project layout**
```
examPrep/
  android/        Gradle project
    app/          Compose UI, Room, WorkManager, PDF + OCR adapters
    parser/       pure-Kotlin MCQ parser (JVM unit tests)
  tools/          Python prototypes (conda env: examprep)
  samples/        your PDFs (git-ignored: copyrighted)
  PLAN.md
```

---

## 5. Parser design (structure and evidence, v0.3.0)

`android/parser/…/McqParser.kt` is the reference. `tools/parse_pyq.py` is the first prototype, kept for line dumps (test fixtures). The parser doesn't have one rule per PDF layout: it reads the document's own structure and weighs evidence.

1. **Read text** (`PdfLineExtractor`): lines with position, bold and horizontal extent. Rotated and faint text (watermarks) are dropped. Pictures are recorded where they are drawn; logos repeated on many pages, tiny icons and full-page backgrounds are skipped, and tiled pictures are merged.
2. **Reading order** (`ReadingOrder`): two-column pages are detected from the page itself (an empty gutter with wrapped text on both sides over a tall stretch) and read left column first. Option grids `(a) X   (b) Y` stay row by row.
3. **Clean** (`LineCleaner`, `TextNormalizer`): running headers/footers go; invisible characters (zero-width spaces) go; look-alikes are folded (full-width letters, ligatures, ① → (1)). This is not full NFKC, which would turn 10⁹/L into 109/L.
4. **Markers and runs:** every line-start counter (`Q.12.`, `QUESTION 3 / 40`, `12.`, `(b)`, `C.`, `3)`, `(iv)`, `Option B:`) is a marker. Markers written the same way form a family. A family counting up is a run:
   - a run with other runs nested between its members numbers questions;
   - a run from 1/A with nothing nested is a list (options, statements in a stem, points in an explanation).
   - Options written on one line, even after the stem, are split first.
5. **Question numbering by fit:** a small dynamic program picks, within each numeric family, the markers that best explain the document. It rewards one option list after each question and numbers that count up (or restart at 1), and penalises a list item whose next item comes before any options. A stray `1.` inside an explanation, or numbered statements, stay text. `Q.` numbering is always used.
6. **Options:** in the document's option style (letters / numbers / roman), the last list before the answer or explanation begins. Earlier lists (statements) stay in the stem; later ones (explanation points) stay in the explanation. The last option takes a following line only if it's clearly a continuation (lower-case start, unfinished phrase, or a wrapped line).
7. **Everything else is classified:**
   - answer lines (also `Answer:` with the answer on the next line);
   - sections (Concept / Explanation / Solution / Ref / Final answer / Quick recall / Key points…);
   - metadata (`Topic:`, `Subject:`, `Chapter 3`…) and subject headings (short, isolated lines that carry over to later questions);
   - answer-key tables, horizontal (`1-b 2-c 3-a`) or vertical, per chapter or at the end;
   - pictures, attached where they sit in reading order (also on the next page).
   - Whether `Topic:` lines come before or after their question is decided from the document. Unlabelled text after answers counts as an explanation only if the document does it regularly, so a closing advert isn't one.
8. **Answer from evidence:**
   - the answer's text, fuzzy-matched to the options (case, punctuation and typos like "hemoglobinemia" for "methemoglobinemia");
   - a letter or number, cross-checked with any text after it;
   - a key table;
   - a single bold option.
   - "Correct Answer: EMLA…" is text, not option E.
9. **Flags, never guesses:** conflicting or unmatched answers, duplicate options, option count outside 2–6, empty stem or option, a mention of a picture with none found. Flagged questions wait in Review, where they can be corrected by hand.

Tests: the 2026 golden (35/35, unchanged since the prototype), the 2024 PDF (40/40; Q28 is flagged because the PDF itself has two identical options and an answer that isn't among them), and synthetic layouts (inline options, statements, key tables, unnumbered questions, two columns, option grids, pictures…).

---

## 6. Bring-your-own API key

- **Settings → AI providers:** paste a key for Gemini, Claude and/or OpenAI, tap **Test key**, and choose a provider for each feature.
- Keys are stored encrypted on the device and are **never** included in backups or exports.
- Every AI feature is **off until a key is added**. Each one shows what will be sent and sends as little as possible: one question's text or one passage, never a whole PDF. The exception is page images of scanned PDFs, which you approve once per document.
- Results are saved locally, so each AI call happens only once. AI-written questions become part of your offline question bank.
- AI-written questions are labelled **"AI – unverified"**, kept in a separate bank, built from your own PDFs' explanations, and checked by a second AI call before saving. In studies, even GPT-4-class models made factual errors in about 6% of medical MCQs.
- **Cost guide** (list prices, Nov 2026): Claude Haiku 5.5 is $0.10 in / $0.50 out per million tokens; Sonnet 5.5 is $2 / $10. 1,000 generated questions cost about **$1 on a Haiku-class model** or **$10–15 on a Sonnet-class model**. Gemini has a free tier, but Google uses free-tier data to improve its products, and the app should say so.

---

## 6b. On-device AI for mistake cards, without adding wrong facts

**Goal:** after a wrong answer, a short card ("Answer: C. Key fact: … Why not A: …") for quick revision, made **offline**, that **never adds facts that aren't in your PDF**.

**Where wrong information comes from:** a small model answering from its own memory. So the rule is **the model may only rephrase text from your PDF, and code checks it did.**

| Tier | How the card is made | Runs on | Can it add new facts? |
|---|---|---|---|
| **0. Default** | Picks existing sentences: the PDF's "Final answer", the most relevant "Quick recall" bullets, your chosen option vs the correct one | Every phone, instant, no download | **No**, it only copies |
| **1. On-device model (optional download)** | Rewrites those same sentences into a 3-line card | **8 GB tablets:** Gemma 4 E2B via LiteRT-LM (~2.6 GB), fast enough to use live · **4 GB phones:** Gemma 3 1B int4 (~0.5 GB), queued **overnight while charging** · Medical-tuned option for 8 GB: MedGemma 1.5 4B int4 (~2.4 GB, slower, separate licence terms) | Possible, so the fact check below catches it |
| **2. Cloud (your API key)** | Same prompt, same fact check | Any device | Possible, so it gets the same check |

**Fact check, done by code rather than a model (cards that fail it are discarded and tier 0 is used):**
- Every number and unit in the card (doses, ages, cut-offs, %) must appear in the source text.
- Every medical term (drug, disease, nerve, investigation) must appear in the source text.
- The card's answer must be the PDF's answer key.
- A length limit applies.
- Each card is labelled "Condensed from your PDF" with a **View source** link, and you can edit or delete it.

**Limits, stated plainly:**
- No check catches everything. A model could still pair two correct facts the wrong way round. Keeping cards short and showing the source keeps this rare and easy to spot.
- If a question has **no explanation** in the PDF, there's nothing to summarise. In that case the app shows only the answer and no AI card is made offline.
- **Speed on the Narzo (Helio G85) is not measured yet.** That's the first experiment in Phase 4. Overnight batching makes even slow speeds fine.

**About "Mirage":** it's Cactus Compute's 22 MB on-device **vision** model (released Nov 2026), for object detection, OCR and segmentation. It can't write or summarise text, so it isn't right for cards. It could help later with finding the labels on anatomy diagrams for hide-the-label quizzes (Phase 5).

---

## 6c. AI-written MCQs from your textbooks and notes (MedGemma or others)

**Short answer:** yes, but not on a 4 GB phone. Every AI question must go through checks and your review before it can appear in practice.

| Where it runs | Model | Verdict |
|---|---|---|
| 4 GB phone (the Narzo) | MedGemma 1.5 4B (~2.4 GB int4) | ❌ Doesn't fit: only ~1.3 GB of RAM is free |
| 4 GB phone | Gemma 3 1B (~0.5 GB) | ⚠️ Runs, but too weak to write reliable medical MCQs. Not recommended. |
| 8 GB phone / tablet | MedGemma 1.5 4B or Gemma 4 E4B via LiteRT-LM | ✅ Overnight batches while charging. Speed not measured yet. |
| This laptop (i3, 7.5 GB, no GPU) | MedGemma 4B Q4 GGUF via llama.cpp | ✅ Overnight, then copy the finished question bank to the phone. Stays offline. |
| Any device + your API key | Claude / Gemini / GPT | ✅ Fastest and best quality. Sends only the passage text, never the PDF. |

**How it would work:**
1. **Import a textbook or notes PDF** into a subject folder. It's split into passages by headings (~300–800 words each) and indexed by the same topic search.
2. **Pick what to generate from:** a folder, a topic ("bones") or a chapter, plus how many questions. The folder's own PYQs set the style.
3. **Generate:** the prompt carries 3–5 PYQs from that folder as style examples and **one passage as the only allowed source**. The model returns the stem, 4 options, the answer, an explanation, and **the exact sentence from the passage that proves the answer**.
4. **Checks done by code:**
   - Valid structure and 4 distinct options.
   - The quoted proof sentence really exists in the passage.
   - The correct option's key terms and every number appear in the passage.
   - It isn't a near-duplicate of a question you already have.
5. **Blind self-check:** the model answers its own question from the passage without seeing the key. If it doesn't land on the key, the question is dropped. A second, different model is better where one is available.
6. **Your review:** everything lands in the Review screen as **"AI · unverified"**, next to its source passage. Only questions you accept join practice. They keep an **AI** badge, and a test option can leave them out.

**Limits:**
- The hardest error to catch automatically is a distractor that is *also* correct. Your review step is what catches it.
- Expect a good share of questions to be rejected.
- Small models tend to write easier, recall-style questions than real PYQs.

### Experiment results (2026-11-30)

**Setup:** MedGemma 1.5 4B Q4_K_M (2.49 GB, unsloth GGUF build; Google's Health AI Developer Foundations terms apply) via llama.cpp (conda env `examprep`) on the laptop's CPU. Script: `tools/medgemma_e1.py`. Outputs go to `tools/experiments/out/` (git-ignored: they contain source text).

| | E1: your PDF's explanations (exam-style notes) | E2: textbook prose (OpenStax *Anatomy & Physiology 2e*, bone chapter, CC BY-NC-SA) |
|---|---|---|
| Generated (valid JSON) | 19 / 20 | 10 / 10 |
| Passed every check | 12 | 3 |
| My review of the passed ones | 9 good, 1 arguable distractor, 2 bad (both flagged "age not in source") | 1 good, 1 usable after fixing the vignette, 1 bad (two other options also true) |
| Good questions wrongly rejected | 0 | 0 |
| Time per question (write + check) | ~63 s | ~52 s |

- **Speed:** ~20 tokens/s reading (~54 with prompt caching) and ~5 tokens/s writing. It needs ~3 GB of free RAM. With the Android build daemons running, the weights were pushed out of memory and it ran at 2 tokens/s.
- **What changed the results (all now in both the Python script and `AiMcq.kt`):**
  - **Never show the model an existing question.** It copied the source question or a style example word for word in 3 of the first 6 tries.
  - **Evidence-first JSON, with code shuffling the options and setting the key.** One question had a correct stem but the wrong answer letter.
  - **Rejected giveaways:** a correct option much longer than the others, the answer already in the question, and "according to the passage".
  - **Invented patient ages warn the reviewer instead of rejecting.** Most were harmless, but two made a vignette misleading.
  - **The same-model blind self-check is weak.** In one design it marked all four options correct every time. It catches some wrong keys but not a second correct option.
- **Verdict:** usable as a **question drafter**, not an author. From exam-style notes, about 1 good question per 2 attempts; from textbook prose, about 1 per 5–10. Every question still needs a human glance.

### Phone plan (decided after E1/E2, pending go-ahead)

- **Runtime:** a small JNI bridge of our own around llama.cpp (arm64 only, about 3 MB in the app), with grammar-constrained JSON exactly like the laptop. Rejected:
  - Llamatik: about 20 MB more in the app.
  - The free tier of `llama-android`: no JSON grammar and no temperature control.
- **Model:** the same 2.49 GB GGUF, downloaded in-app from Hugging Face after the user accepts MedGemma's terms. Wi-Fi only, resumable, with a storage check first.
- **Offered only on devices with ≥ 6 GB RAM (8 GB recommended).** On 4 GB phones (like the Narzo) the option explains why it isn't available.
- **Runs overnight while charging** (WorkManager). Results land in Review as "AI · unverified".
- **Works on 4 GB phones today:** generate on the laptop with the script, then import the question-bank file into the app (import feature still to build).

---

## 7. Screens (phone / tablet)

1. **Home:** quick question + meter (overall, last 50, today). On a tablet: question on the left, explanation on the right.
2. **Library:** subject folders, lock toggle, Import PDF (system file picker), import progress, review badge.
3. **Review import:** list of parsed questions with flags; edit, accept or reject; view the original page.
4. **Test:** setup (source, count, timer, marking) → runner (question palette, mark for review, timer) → results (score with +4/−1, time, subject breakdown, answer review).
5. **Search:** "bones" → matching questions → *Quiz on these* or *Revise* (Concept + Quick recall cards).
6. **Revise:** revision cards and concept notes by subject and topic.
7. **Mistakes:** wrong and guessed questions, your notes, what's due today.
8. **Stats:** accuracy by subject, trend, time per question.
9. **Settings:** AI providers and keys, exam preset (NEET-PG 180 Q / 3 h 30 / +4 −1, editable), backup/restore, smart search pack download.

---

## 8. Roadmap

| Phase | Contents | Offline? |
|---|---|---|
| **0. Extraction test** | ✅ Done for `NEETPG-2026.pdf` (35/35) | — |
| **1. MVP** | ✅ Gradle project; Kotlin parser + tests; import PDF → parse → review; folders + lock; quick question + meter; test mode + results | 100% |
| **2. More sources** | ✅ topic search (FTS4 + porter stemming + medical related terms) · ✅ other question formats (structure-based parser) · ✅ answer-key tables · ✅ figure crops for image questions · ✅ subject/topic tagging (from the PDF, and by hand) · ✅ editing questions in review · ✅ PDF viewer · ✅ multi-file import · "Open with / Share to ExamPrep" for PDFs from Telegram or WhatsApp, ML Kit OCR for scans, duplicate detection, backup/restore | 100% |
| **3. Learning loop** | ✅ topic tests · ✅ pause/resume tests · ✅ Reports (score trend, activity heatmap, accuracy by folder, test history) · Mistake notebook, FSRS, tier-0 mistake cards, Sure/50-50/Guess tap | 100% |
| **3b. AI questions from textbooks** | ✅ E1/E2 experiments + checks in `AiMcq.kt` (tests pass) · question-bank import from laptop · textbook/notes import as passages · phone runtime (JNI llama.cpp) + model download for ≥ 6 GB devices · review queue for AI questions | Offline (laptop or ≥ 6 GB device), cloud optional |
| **4. AI** | On-device model download + overnight card queue (tier 1, §6b); Settings + API keys; Fix with AI, explanations, AI-written questions (checked), summaries | Offline first, cloud optional |
| **5. Bigger devices + textbooks** | Smart search pack, textbook import + revise pages, hide-the-label diagram quizzes | Mostly |

**Phase 1 results (on the Narzo 20, 2026-11-30):**
- Import: 68 pages read in **8.1 s**; **35/35 questions identical** to the laptop prototype (stems, options, answers, all sections, pages). This retires the PdfBox-vs-MuPDF risk.
- Checked on the phone: quick question + meter; 10-question timed test with mark-for-review, palette, submit, results (score with +4/−1, time per question); lock hides a folder's questions from practice.
- Release APK is **8.1 MB**. No INTERNET permission; Android auto-backup is off, so nothing leaves the phone.
- Bugs found on the device and fixed:
  - Android's regex engine rejects the `(?U)` flag.
  - A crash in one import could kill the whole app.
  - A failed import blocked re-importing the same file.
  - PDF line breaks inside explanations (fixed with display reflow).
- Known gaps:
  - ~~A running test is lost if Android kills the app mid-test~~ (fixed: tests save every change and resume).
  - ~~The review screen can accept/reject but not edit~~ (v0.3.0: questions can be corrected).
  - The system file picker on this realme phone ignores *automated* taps, so testing uses a debug-only import hook (§13). Real finger taps work.

---

## 9. Not feasible or not worth it on a 4 GB phone

- An on-device LLM for writing or parsing questions.
- The big OCR models (PaddleOCR-VL, GLM-OCR). They take about 1 minute per page even on a laptop CPU.
- Keeping an embedding model loaded all the time. Load it only while indexing or searching, and only if the pack was downloaded.
- Handwriting OCR and AI-generated diagrams.

---

## 10. Risks

| Risk | Mitigation |
|---|---|
| Different PDF formats | A rule plus a sample PDF for each format; Fix with AI as fallback |
| Memory-based PYQs can have wrong keys (this PDF says so itself) | "Report wrong key" button; flag repeats whose keys disagree |
| Low storage on budget phones | Small app, optional downloads; a PDF can be deleted after import and its questions stay |
| PdfBox reads some PDFs differently from MuPDF | Compare against the prototype's output; switch to PDFium if needed |
| Copyright | The app ships no content. Users import their own PDFs. No public sharing of extracted banks. |

---

## 11. Existing apps (short)

- **NotebookLM:** AI quizzes from uploaded PDFs, but in the cloud, writes new questions instead of using your PYQs, and has no locked folders or exam mode.
- **Anki:** the best spaced repetition, but not an MCQ test engine.
- **Marrow / PrepLadder / Pre PG:** large ready-made question banks, but you can't import your own PDFs.
- **GitHub scripts:** toy-level extractors.

**No offline app turns your own PDFs into a practice bank like this**, which is the gap this app fills.

---

## 12. Needed from you

- More PDFs in other formats: bare numbering, answer key at the end, a scanned one, one with image questions.
- App name and package id (e.g. `com.<you>.examprep`).
- Will it go on the Play Store eventually? The current library choices all have permissive licences, so either way works.
- About 1 GB more free storage on the Narzo.

**Added 2026-11-30 (checked on the Narzo):**
- **Database v1 → v2 migration:** your existing 35 questions upgraded intact.
- **Topic search:** "bones" finds 6 questions, matched words in bold, explanation-only hits labelled. *Practise these* / *Test on these* carry the topic over.
- **Topic test:** "bones" in Test setup gives 6 questions.
- **Pause/resume:** back or *Pause* saves the test. It survived a force-stop, and the clock didn't run while paused (06:46 → 06:44 after resuming).
- **Reports tab:**
  - Stat tiles.
  - Score per test (line chart, tap a point for details).
  - 18-week activity heatmap of questions or tests per day, with streak.
  - Accuracy by folder, weakest first.
  - Test history; tap one to open its results.
- Chart colors were validated with the dataviz palette script against the app's light and dark surfaces.
- 14 parser/search/reflow tests pass.

---

## 14. Exams (v0.2.0)

The app isn't tied to NEET-PG. Everything belongs to an **exam**, and the whole app shows only the active exam.

- **First launch:** "What are you preparing for?"
  - **Medical:** NEET-PG (180 Q / 3 h 30 / +4 −1, as printed in the 2026 paper), INI-CET (200 Q / 3 h / +1 −⅓), FMGE (300 Q / 5 h in two parts / +1 0).
  - **Any other exam:** custom.
  - Then a format screen (name, marking chips or custom values incl. "1/3", paper questions and minutes giving the pace, 4 or 5 options, optional exam date, the medical related-terms switch), then optional subject folders (19 for medical exams).
  - **Skip** creates NEET-PG with defaults.
- **Exam chip** ("NEET-PG ▾", with days left if a date is set) in every main tab's top bar opens **My exams**: switch, edit format, add, delete (with confirmation).
- **Switching changes everything:** Library, Practice and meter, Search, Test setup, paused tests and Reports are all scoped to the exam.
- **Per-exam formats:** test marking and pace default to the exam's; **Full mock** builds a whole paper (or all available questions at exam pace); decimal marks are stored and shown ("−0.33").
- **Separate folders per exam,** plus **Copy to another exam** in a folder's ⋮ menu. It copies PDFs and questions, not answer history.
- **Data:** DB v3 adds `exams`; `folders.examId` (FK, cascade) and `test_sessions.examId`; marks became REAL; the active exam is kept in SharedPreferences.
  - Migration 2→3 rebuilds two tables and refuses to run if SQLite foreign keys are on (dropping `folders` would otherwise cascade-delete PDFs).
  - Checked on the user's real data on the Narzo: identical counts before and after, integrity check clean. A backup was pulled to `backups/` first (git-ignored).
- **Tested on the Narzo (shrunk test copy, then removed):** first launch → INI-CET with 19 folders; import into it; a −⅓ test scoring −0.33/10; added NEET-PG; switched both ways; copied a folder across; NEET-PG's Reports stayed empty.
- **Later:** NEET-PG's locked timed sections; one combined report across exams; backup/export per exam.

## 15. PDFs, pictures and corrections (v0.3.0)

Prompted by the 2024 PYQ PDF: all 40 of its questions were flagged under the v0.2 parser.
- **Causes:**
  - options numbered `1.`–`4.` with zero-width spaces after the numbers;
  - answers written as option text, with case differences and a typo;
  - `Correct Answer: EMLA…` read as option E;
  - `Topic:` lines and subject headings;
  - pictures between stem and options, sometimes on the next page.
- **Parser:** rewritten around structure and evidence (§5). 2024: 40/40 parsed, 38 accepted. The other two are flagged truthfully: Q28 is wrong in the PDF, and Q20 refers to a picture the PDF doesn't contain. 2026 golden unchanged.
- **Pictures:** the picture's area of the page is rendered with Android's PdfRenderer, so arrows and labels drawn over it are kept. Saved as JPEGs under `filesDir/images/<docId>/` (18 pictures ≈ 1 MB). Shown between stem and options (practice, tests, results, search, review, editor) and in explanations; tap to zoom.
- **PDF viewer:** a document row opens the PDF in the app (pages rendered on demand, a 6-page cache, go to page, tap a page to zoom). "See in PDF (page N)" from any question.
- **Multi-file import:** pick several PDFs at once. All are copied in immediately and listed as "Waiting to be read…", then read one at a time (a lock keeps 4 GB phones from running two at once).
- **Correcting questions:** an editor for the question text, options (add/remove), the correct answer, and subject/topic. It shows the PDF's own answer and a link to its page. A saved correction goes into practice when complete and survives re-reading the PDF.
- **Subject and topic by hand:**
  - Every question shows "Subject · Topic". Tap it to move the question to another subject folder (or a new one) and set its topic (existing or new). The PDF's own subject/topic is offered as a suggestion.
  - **Flag for review** takes a question out of practice.
  - Pool, tests, folder counts and accuracy by subject follow the folder a question is filed under (`COALESCE(q.folderId, d.folderId)`). Topic search indexes the topic, and topic-tagged questions rank first.
- **Read again (newest reader):** re-parses a PDF in place. Questions are matched by number and text, so IDs, answer history, filing and corrections are kept. If reading fails, the old questions stay.
- **Data:** DB v4 adds to `questions`:
  - `images`, `explanationImages`, `meta`, `answerText`, `topic`, `folderId`, `edited`;
  - the FTS index is rebuilt with `topic`.
  - Migration 3→4 only adds columns. It was dry-run on a copy of the phone DB, then run on the Narzo: 75 questions and 51 answers before and after, same question IDs.
- **Checked on the Narzo:** 2024 re-read in ~18 s with 18/18 pictures; the R8 build (`.rtest`) gives identical results.
- **Not checked:** the new screens by eye, because the phone was locked.

## 16. Imports that finish, and more PDF layouts (v0.3.1)

A tester left many PDFs importing overnight. In the morning they weren't there, and many questions were waiting in Review.

**Why imports were lost:** in v0.3.0 reading ran only while the app was alive. With the screen off, Android (ColorOS especially) freezes or kills background apps. The next start marked the PDFs "Import was interrupted", and nothing resumed them.

**Imports now:**
- **The documents table is the queue.** Picking files only lists them ("Waiting to be read…").
- **A WorkManager job copies and reads them one at a time,** as a foreground job with a notification ("Reading PDFs · 3 of 12 · page 40 of 111"). It keeps running with the screen off.
- **If Android kills the app, the job comes back by itself.** Tested on the Narzo: an import crashed mid-read restarted after about 20 s and finished.
- **Read access to the picked file is kept** (persistable URI permission), so an interrupted copy can resume. It's released after copying.
- **A PDF that crashes the app 3 times is marked failed,** not retried forever. Failed PDFs have **Try again**. Queued PDFs can be cancelled.
- **Nothing is deleted automatically** except an exact duplicate in the same folder, and that shows a message.
- **New permissions:** FOREGROUND_SERVICE(_DATA_SYNC) and POST_NOTIFICATIONS. WorkManager adds WAKE_LOCK, ACCESS_NETWORK_STATE and RECEIVE_BOOT_COMPLETED (resume after a reboot). Still no INTERNET.

**Parser and extractor, tested on a third real layout** (`NEETPG-2025.pdf`, 111 pages). It went from 23 to **178 questions, 174 answered**. The 5 still flagged are faults in the PDF: no answer marked (3), options only inside a picture (1), a duplicated option (1).
- **"Q." without a number** starts a question. A document can mix "Q." and "Q12." (2025 switches at page 81).
- **Answers by visual emphasis:** the one option that stands out from the others by bold, colour or a tick. Fake bold (regular font drawn again as an outline) counts as bold. A line is bold when most of its letters are, so "C. **Ketosis**" counts.
- **Picture options** ("A. [graph]"): pictures are placed in reading order by their bottom edge, so each sits after the letter beside it, and a picture in an option's place with no text is that option. Stored per option and shown in option cards and the editor.
- **Picture placement by what the question says:**
  - pictures before or among the options belong to the question;
  - after the options, a picture belongs to the question only if it points at one ("the image below", "point c", "the following ECG") and has none yet;
  - otherwise it's an explanation picture, shown only after answering. In 2025 these are lecture slides with the answer circled, which would give the answer away.
- **Picture filtering:** repeated logos and faint watermarks are filtered before tiles are merged. Tiles must touch exactly, so stacked option pictures stay separate.

**Original snippet:** each question stores its region (first line to end of answer, its column on two-column pages). Review and the editor show the PDF's own rendering of it, and any question can show it from its ⋮ menu. When the parser is unsure, you compare against the original instead of trusting it.

**`pdfcheck` (laptop):** runs the app's own extractor source, compiled against desktop PDFBox, and the parser on any PDF. It prints questions, flags and the flagged questions, and can dump lines for test fixtures. It matches the phone's results (2024: 40/18 pictures/2 flagged).

---

## 6d. Small on-device models for PDF reading (research 2026-12-03)

The question: can a small offline model resolve what rules can't (which picture goes with which question, A–D vs 1–4, scanned pages)? Summary of a sourced survey; the speeds for the Helio G85 are estimates, not measured.
- **Mirage (Cactus, ~22 MB):** Apache-2.0, but built for photos. OCR is Latin-only and capped at 32 lines per image, there are no document benchmarks, and on Android it's reachable only through a C API. Not usable for full pages yet.
- **Fits a 4 GB phone, bundled, under ~30 MB:**
  - **OCR for scanned pages:** PaddleOCR (PP-OCRv5 mobile, Apache-2.0, ONNX Runtime). ML Kit Text Recognition v2 is the easier option, but its terms are proprietary.
  - **Layout detection:** PP-DocLayout-S (~5 MB, Apache-2.0; classes include image and figure title).
  - Both give boxes that feed the existing parser.
- **Too slow for 4 GB:** document VLMs (Granite-Docling-258M: ~35 s/page on a 2026 flagship, minutes on the Narzo; PaddleOCR-VL needs ~2 GB).
- **For ≥ 6 GB phones, as an optional download:** a VLM that only judges crops of flagged questions and pre-fills Review, never deciding on its own. Gemma 4 E2B (LiteRT-LM, Apache-2.0) or Qwen3.5-2B (llama.cpp).
- **Plan:** rules first (done). Then OCR for scans and a layout detector to check picture placement. A VLM helper only on big phones. **First experiment:** PaddleOCR mobile vs ML Kit on 10 scanned pages on the Narzo (target < 5 s/page, < 300 MB), then PP-DocLayout-S on picture pages.

---

## 13. Developer notes

```bash
# Python prototype + fixture generation (conda env "examprep": Python 3.12, PyMuPDF)
~/miniconda3/envs/examprep/bin/python tools/parse_pyq.py NEETPG-2026.pdf \
  -o android/parser/src/test/resources/fixtures/neetpg2026.expected.json \
  --dump-lines android/parser/src/test/resources/fixtures/neetpg2026.lines.json

cd android
./gradlew :parser:test          # parser + reflow tests on the laptop (parity test needs the fixtures)
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Debug builds only: import without the file picker
adb push ../NEETPG-2026.pdf /sdcard/Android/data/com.examprep.app/files/
adb shell am start -n com.examprep.app/.MainActivity --es debug_import NEETPG-2026.pdf --es folder "'PYQ 2026'"
adb logcat -s ExamPrepImport     # one line per import: pages, pictures, style, questions, flagged, sections, time

# What the app would import from any PDF, on the laptop (app's extractor + parser; no picture crops)
./gradlew -q :pdfcheck:run --args="../NEETPG-2025.pdf --show 10"          # paths are relative to android/..
./gradlew -q :pdfcheck:run --args="NEETPG-2025.pdf --json q.json --lines lines.json"

# Debug builds only: re-read an imported PDF with the current parser (keeps history), or open a screen
adb shell am start -S -n com.examprep.app/.MainActivity --es debug_reread "NEETPG-2024.pdf"
adb shell am start -S -n com.examprep.app/.MainActivity --es debug_route "review/2"   # also edit/<qid>, pdf/<docId>?page=N

# 2024 fixture (line dump only; the expectations live in ParserRobustnessTest)
~/miniconda3/envs/examprep/bin/python tools/parse_pyq.py NEETPG-2024.pdf \
  --dump-lines android/parser/src/test/resources/fixtures/neetpg2024.lines.json
```

- Toolchain: AGP 9.5.3, Gradle 9.9.3, Kotlin 2.4.21, KSP 2.3.14, Compose BOM 2026.11.01, Room 2.8.5, PdfBox-Android 2.0.27.0. compileSdk 37.1 (Compose 1.13 needs it), minSdk 26, JDK 17.
- Fixtures contain copyrighted PDF text and are git-ignored. Don't publish them.
- `McqParser.kt` is the reference parser; `tools/parse_pyq.py` is the old prototype and only dumps lines now. The 2026 golden (from the prototype) and the 2024 expectations must keep passing.
- On ColorOS the debug import shortcut only works on a fresh start: use `am start -S …`. Sent to an already-running app, the intent doesn't reach it.
- Shrunk-build check without touching the installed app: `./gradlew :app:assembleReleaseTest` installs as `com.examprep.app.rtest`, next to the real app. Uninstall it afterwards.
- Release: bump `versionCode`/`versionName`, run `./gradlew :app:assembleRelease` (signed with `android/signing/`, git-ignored), copy the APK to `apk/ExamPrep-v<ver>.apk` with its `.sha256`, update `index.html` (version, size, SHA-256, links), then add a GitHub Release.

---

## Sources

- Android PDF libraries: [TTSing PR #12 (PdfBox vs PDFium)](https://github.com/PedroLFerraz/TTSing/pull/12), [PdfBox-Android TextPosition](https://github.com/TomRoush/PdfBox-Android/blob/master/library/src/main/java/com/tom_roush/pdfbox/text/TextPosition.java), [fcat PDFium PR](https://github.com/heppycat/fcat/pull/3), [Pvot-Documents PR #2](https://github.com/PVOT-OSS/Pvot-Documents/pull/2)
- ML Kit OCR: [Text recognition v2 on Android](https://developers.google.com/ml-kit/vision/text-recognition/android), [Reduce app size](https://developers.google.com/ml-kit/tips/reduce-app-size)
- Mirage (Cactus Compute): [announcement](https://x.com/cactuscompute/status/2118761482343313844), [AlphaSignal](https://alphasignal.ai/model/cactus-compute-s-mirage-squeezes-six-vision-tasks-into-a-22-mb-phone-model), [model notes](https://ai-opensource.com/models/mirage/)
- MedGemma on device: [MedGemma 1.5 4B LiteRT](https://huggingface.co/litert-community/MedGemma-1.5-4B-IT), [MedGemma 1.5 + LiteRT blog](https://ai4medresearch.github.io/blog/2026/medgemma1-5)
- Small models for summarisation: [mobile LLM comparison](https://www.promptquorum.com/power-local-llm/mobile-llm-models-phi4-gemma-smollm), [on-device AI 2026 guide](https://www.aimagicx.com/blog/on-device-ai-models-local-llm-guide-2026), [FaithBench](https://arxiv.org/pdf/2410.13210)
- On-device LLMs: [LiteRT-LM blog](https://developers.googleblog.com/blazing-fast-on-device-genai-with-litert-lm/), [On-device AI on Android 2026](https://www.forasoft.com/blog/article/neural-networks-on-android-369), [Gemma 4 on Android guide](https://dev.to/rahul_patwa_f99f19cd1519b/gemma-4-on-android-complete-developer-guide-to-on-device-ai-f5b)
- Embeddings on device: [EmbeddingGemma](https://developers.googleblog.com/introducing-embeddinggemma/), [EmbeddingGemma 2](https://developers.googleblog.com/google-ai-edge-with-embeddinggemma-2/), [LiteRT-LM embedding models](https://developers.google.com/edge/litert-lm/embedding_models), [NeonLib Android retrieval](https://discuss.ai.google.dev/t/neonlib-on-device-android-document-retrieval-with-embeddinggemma-and-litert/197847)
- Big OCR models' CPU speed: [Kalamu issue #105](https://github.com/fmadore/Kalamu/issues/105), [vdf.ai local OCR](https://vdf.ai/blog/best-local-ocr-models/)
- Quality of AI-written medical MCQs: [PLOS ONE meta-analysis](https://www.ncbi.nlm.nih.gov/pmc/articles/PMC12758716/), [NUS TAPS commentary](https://medicine.nus.edu.sg/taps/?p=73257)
- NotebookLM quizzes: [Google Workspace update](https://workspaceupdates.googleblog.com/2025/09/flashcards-quizzes-reports-notebook-lm-google-education.html)
- Gemini free tier: [pricing](https://ai.google.dev/gemini-api/docs/pricing)
