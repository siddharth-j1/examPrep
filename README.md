# ExamPrep

An offline Android app that turns your own PYQ PDFs into a practice question bank. Built for NEET-PG as the sample exam, but works for any MCQ exam.

- **Import** MCQ PDFs into subject folders; questions, options, answers and explanations are read on the phone (no upload).
- **Lock** folders you haven't studied yet; their questions stay out of practice and tests.
- **Practice**: one random question at a time, with an accuracy meter (overall, last 50, today).
- **Search** by topic ("bones" also finds osteo…, fractures, femur…), then practise or take a test on it.
- **Tests**: timed, +4/−1 marking, mark for review, pause and resume later.
- **Reports**: score trend, activity calendar, accuracy by folder, test history.

Runs on 4 GB RAM phones (tested on a Realme Narzo 20) and tablets. Release APK is about 8 MB.

## Install

Download [`apk/ExamPrep-v0.1.1.apk`](apk/ExamPrep-v0.1.1.apk) on an Android phone (Android 8 or newer, 64-bit), open it, and allow "install unknown apps" when asked. The SHA-256 checksum is in `apk/ExamPrep-v0.1.1.apk.sha256`.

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
