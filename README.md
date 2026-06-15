# Vocage for Android

A minimal, gesture-driven vocabulary flashcard app for Android. Basically a vibecoded clone of [Vocage](https://github.com/proycon/vocage), so I can leaern on mu phone

Vocabulary lives in plain TSV files you manage yourself.

![banner](image.png)

---

## Screenshots

<p float="left">
  <img src="1.png" width="22%" />
  <img src="2.png" width="22%" />
  <img src="3.png" width="22%" />
  <img src="4.png" width="22%" />
</p>

*File list with progress bars · Card front · Swipe right to pass · Swipe left to keep*

---

## How it works

Open a vocabulary file and you get a stack of flashcards. Tap a card to flip it, then decide:

| Gesture | Action | Effect |
|---|---|---|
| Swipe right | **Pass** | Card moves to the next deck, review scheduled further out |
| Swipe left | **Keep** | Card stays on its deck, due immediately for this session |
| Swipe down | **Demote** | Card drops to a lower deck (or deck 1 if `returntofirst` is set) |

A **deck bar** at the bottom shows how many cards are in each deck. Tap a deck segment to see which words are in it. When all due cards are reviewed, progress is automatically saved back to the file.

---

## File format

Vocage reads and writes plain **TSV** (tab-separated values) files. Metadata lives in comment lines starting with `#--`.

```tsv
#--columns word,translation
#--showcolumns word
#--showcolumns translation
#--intervals 0,1440,10080,43200,129600,518400

Hund	dog		
Katze	cat	deck#2	due@2026-06-20 09:00:00
unterzeichnen	to sign		
```

## Features

- Spaced repetition with configurable per-deck intervals (defaults match classic Leitner: 0 / 1d / 1w / 1mo / 3mo / 1y)
- Due-count and next-due countdown on the file list
- Colour-coded deck distribution bars per file
- Notification reminders when cards come due (survives reboots)
- Multiple files, all independent
- **Settings** (per session, not per file):
  - Reverse language order — swap front and back
  - Due only — skip cards that aren't due yet
  - Ordered mode — go through cards in file order instead of randomly
  - Seen only — skip cards that have never been reviewed

---

## Building

Standard Android project. Open `app-project/` in Android Studio or build from the command line:

```sh
cd app-project
./gradlew assembleDebug
```

Requires Android SDK 35, min API 26 (Android 8.0).
