# Roadmap

## Done: v1.0 (25 Nov 2026)

The v0.10.x rounds polished and optimized the apps (speed, battery, reliability, wording) before v1.0.

## Done: v1.1.0 (26 Nov 2026)

| # | Tool | Where |
|---|---|---|
| 1 | **Lecture handout**: one PDF with each slide followed by what was said | Convert › Slide creator |
| 2 | **Search what was said** in every lecture's transcript, and jump to the moment | Library |
| 3 | **Translate subtitles**, any of 27 languages to any other, keeping the times (phone: Google ML Kit; PC: Transformers.js + M2M-100 translation pack) | Convert › Translate subtitles |
| 4 | **Bookmark highlights**: keep only the moments around the ★ bookmarks | Cut |

## Done: v1.3.0 (27 Nov 2026)

Better transcripts: Subject (built-in terms for 32 fields, medicine to law), words to expect, words read off the slides, remembered corrections,
the large-v3-turbo Whisper pack, silence skipped and invented lines left out, and carrying on after a stop.

## Done: v1.4.0 (1 Dec 2026)

A cleaner look: the decluttered Library (folder drop-down, ⋮ menus) and the dark-grey-and-red style on every screen.

## Done: v1.5.0 (1 Dec 2026)

Whisper on the graphics card (PC, through Vulkan), with the processor as the fallback. Phones keep the processor:
their graphics chips aren't reliable with Whisper yet.

## Done: v1.6.0 (1 Dec 2026)

Study notes (AI): a summary, key points, key terms and flashcards (also for Anki) from a transcript, by Gemma 4 on the
phone or PC, offline after a one-time download. Part of item 12 (flashcards from typed notes and slide pictures is still to come).

## Done: v1.8.0 (2 Dec 2026)

Check for likely mistakes (AI) in transcripts, text files open in the app, clearer karaoke steps, "speaker" instead of "teacher".

## Done: v1.9.0 (2 Dec 2026)

Items 6, 7, 8, 11 and 12 of the extended release: quiet parts sped up instead of cut, chapters from slides, blur an area,
subject folders, and study notes and flashcards from typed notes, slide pictures, slide PDFs and lecture videos.

## Next: extended release (planned, not started)

All of these work offline.

| # | Tool | What it does |
|---|---|---|
| 5 | **Snap slide** | A notification button that saves the current screen as a picture while recording |
| 9 | **Camera bubble on the phone** | Front camera in a corner of the recording, like on the PC |
| 10 | **Listen like a podcast** | A sound-only copy with chapters and faster playback |
| 13 | **Auto update** | Check once a day and ask before installing (waiting on where updates are hosted: the source repository is private) |
