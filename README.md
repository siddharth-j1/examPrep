# ExamPrep

An offline Android app that turns your own PYQ PDFs into a practice question bank, for NEET-PG, INI-CET, FMGE or any MCQ exam.

- **Exams**: pick your exam on first launch (marking, paper length and pace are filled in and editable). Prepare for several exams at once: each has its own folders, practice, tests and report card, and switching changes the whole app.
- **Import** MCQ PDFs into subject folders, several at once; questions, options, answers, explanations and pictures are read on the phone (no upload). The parser follows each PDF's own structure (numbering, option style, answer keys, two-column pages) instead of one fixed layout.
- **Review and correct**: anything uncertain waits in Review; fix the text, options or answer yourself, see the original page in the built-in PDF viewer, or read a PDF again with a newer parser (history and corrections kept).
- **Subject and topic** on every question (from the PDF, or set by hand); move a question that's filed under the wrong subject.
- **Lock** folders you haven't studied yet; their questions stay out of practice and tests.
- **Practice**: one random question at a time, with an accuracy meter (overall, last 50, today).
- **Search** by topic ("bones" also finds osteo…, fractures, femur…), then practise or take a test on it.
- **Tests**: your exam's marking (decimals like −⅓ work) and pace, full mock papers, mark for review, pause and resume later.
- **Reports**: score trend, activity calendar, accuracy by folder, test history.

Runs on 4 GB RAM phones (tested on a Realme Narzo 20) and tablets. Release APK is about 8.5 MB.

## Install

Download [`apk/ExamPrep-v0.3.0.apk`](apk/ExamPrep-v0.3.0.apk) on an Android phone (Android 8 or newer, 64-bit), open it, and allow "install unknown apps" when asked. The SHA-256 checksum is in `apk/ExamPrep-v0.3.0.apk.sha256`. Older versions are on the [Releases](https://github.com/siddharth-j1/examPrep/releases) page.

If a development (debug) build is already installed, uninstall it first: the two are signed with different keys, so Android won't update one with the other.

## Build

Requirements: JDK 17, Android SDK with platform `android-37.1`.

```bash
cd android
./gradlew :parser:test        # parser, search and text tests (JVM)
./gradlew :app:assembleDebug  # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease # signed only if android/signing/keystore.properties exists (kept out of git)
```

## Layout

| Path | What |
|---|---|
| `android/app` | Kotlin + Jetpack Compose app (Room database, PdfBox-Android) |
| `android/parser` | Pure-Kotlin MCQ parser, topic search and text reflow, with JVM tests |
| `tools/parse_pyq.py` | Python prototype of the parser (PyMuPDF); generates parser test fixtures |
| `PLAN.md` | Plan, design decisions, roadmap and developer notes |

Question PDFs are not included: import your own.
