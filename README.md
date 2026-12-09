# Lecture Cam Plus Ultra

Record your online lectures, shrink them, cut out the boring parts and get them written down. It all happens on your own phone or PC, and none of it needs the internet.

I made this for recording and reviewing my own lectures, and it grew from there. It's still a test build, so expect a few rough edges. Try it on files you have a copy of first, and please tell me when something breaks.

The code was written with Claude (Anthropic's AI); the ideas, testing and nagging were mine.

## What it can do

- Record the screen and sound of an online class, with bookmarks, a camera bubble and start/stop timers
- Compress a one-hour lecture to a fraction of its size, with clearer voices and evened-out volume
- Cut out breaks and long silences, add a title card, or crop down to just the slides
- Save every slide once as a PDF, or make a handout with what was said under each slide
- Write down what was said (Filipino, Taglish, English and more), offline
- Translate subtitles, e.g. Japanese to English or English to Filipino, keeping the times
- Turn a transcript into study notes and flashcards with an offline AI
- Search what was said across all your lectures and jump straight to that moment
- Make a short video of only the moments you bookmarked
- Add music, sound or subtitles to a video (videoke too)

## Downloading

Everything is on the [Releases page](https://github.com/huanglee26/LecCamPlusUltra-RT/releases).

There's a Windows app and an Android app, and each comes in two flavours: a light one, and a bigger one with the Whisper speech model built in. Whisper is what handles Filipino and Taglish, and the study notes AI only comes with the Whisper version.

| You want | Get this from Releases |
|---|---|
| Windows, light | `LectureCamPlusUltra-v…-windows.exe` |
| Windows with Whisper (about 170 MB) | `LCPUltra-Whisper-v…-windows.zip` |
| Android, light (**LecCamPlusUltra Lite**, blue icon) | `LecCamPlusUltra-v….apk` |
| Android with Whisper (about 200 MB, red icon) | `LecCamPlusUltra-Whisper-v….apk` |

Each version has one release (marked **Latest** for the newest) with all four files under **Assets**. The phone and PC apps share the version number.

On the PC, **Settings › Speed** has three switches: *Fast stitch* joins videos of the same format as they are, in seconds; *Faster Compress and editing* trades a little size or sharpness for time; and *Use ffmpeg* downloads ffmpeg once and runs Compress and Stitch with your graphics card, several times faster.

From v1.9.3 on, the apps update themselves: **Settings › Updates** checks for a newer build of the same edition when the app opens (twice a day at most), or when you tap **Check for updates**. **Update now** downloads it and installs it, and your settings stay. On a phone, Android asks once to allow installing updates from the app, then asks you to confirm each update. On a PC, the app swaps in the new version and restarts. If the app sits in a folder it can't change (such as Program Files), get the update from the Releases page instead. Tick *Also offer test builds* to try changes before they're released. The check only contacts GitHub, and you can turn it off.

On a phone, open the release page and tap the file. Since v1.7.0 the light and Whisper Android apps are separate apps, so you can have both installed.

Everything runs on your device and nothing gets uploaded. The apps only go online when you ask them to download something: a Whisper pack, the study notes model, or the translation languages (about 30 MB each on the phone, or one 660 MB pack on the PC). Old versions stay on the Releases page if you ever need to go back.

## Where your files end up

Everything goes into one folder, split into sub-folders:

| Sub-folder | What's in it |
|---|---|
| Recordings | screen and sound recordings, plus their bookmark notes |
| Videos | compressed, cut, merged and converted videos |
| Audio | MP3, M4A, WAV and so on |
| Pictures | slide pictures, picture ZIPs and contact sheets |
| PDFs | slides saved as PDF |
| Transcripts | transcripts, subtitles, karaoke lyrics and study notes |

On the PC that's `Documents › Lecture Cam Plus Ultra`. Save buttons put files there without asking. **Open folder** opens it and **Show in folder** points at one file. If you'd rather use a USB drive or another place, pick it in **Settings › Choose folder…** and the same sub-folders get made there.

On the phone it's `Documents › LecCamPlusUltra`, because Documents is the only place Android lets an app keep every kind of file together. Screen recordings can go somewhere else (an SD card, say) with **Settings › Recordings location**. If that place isn't there when you record, they fall back to Documents.

Pulling out an SD card mid-recording won't ruin it. The recording is kept in the phone's own memory until you stop, then saved in one piece, on the card if it's back or in Documents if not. Files still being copied to a card are named "… (saving…)", so a half-copied file never passes for a finished one.

Don't like sub-folders? Untick **Sort files into folders** in Settings.

**Subjects:** pick a subject on the Record screen (or add one with **New subject…**) and everything you save from then on goes in that subject's folder inside each type folder, like `Videos › Pharmacology` or `Transcripts › Pharmacology`. Each class stays together, and the Library gets a **Subject** filter. Change it when you switch classes, or pick **No subject** to go back to the plain folders. Taking a subject off the list never deletes its folders.

## Getting around

Both apps have the same layout: **Record**, **Tools**, **Library**, **Queue**, and Settings behind the gear. Tools is just a list. Tap one to open it, and **‹ All tools** (or Back on the phone) takes you back.

| Tool | What it's for |
|---|---|
| Compress | making videos smaller |
| Edit videos | cutting parts and silences, bookmark highlights, stitching videos together |
| Transcripts & translation | writing down what was said, translating subtitles |
| Study notes (AI) | summaries, key points and flashcards from a transcript (Whisper version) |
| Slides & handouts | slides as a PDF or pictures, lecture handouts, contact sheets |
| Sound & subtitles | adding sound, music or subtitles, videoke, karaoke from lyrics |
| Change format | video to MP3/M4A/WAV, MKV/WebM/MOV to MP4, MIDI to sound |

I've hidden most of the explanations to keep the screens tidy. Turn on **Settings › Help text** if you want them back, and look under **More options** on each tool for the settings you won't need often. There's a short tour the first time you open the app, and you can replay it from **Settings › Display › Introduction tour**.

A thin bar under the header shows how the Queue is doing from any screen, and a pop-up with **Open** appears when something's ready. On the PC you can drop files anywhere in the window. Shortcuts: **Ctrl+R** starts or stops recording, **Ctrl+1–5** jumps between Record, Tools, Library, Queue and Settings, **Ctrl+O** opens files for the tool on screen, and **Ctrl+,** opens Settings.

One thing to know: picking or dropping a file doesn't start anything straight away. A bar at the top says something like "lecture.mp4 — ready to convert" along with the settings it'll use ("Settings now: MP3 sound, 192 kbps"). Change whatever you need, then press the button on the bar. **Cancel** drops the files.

## Recording

Pick a preset (*Balanced* for slides, *Full motion* for videos, *Best quality* if you need the sharpest text), press **Start recording**, choose the screen or window, and press **Stop & save** when class is over.

While it records, a green bar shows the sound level. If it's been silent for 10 seconds you'll get a warning to check the sound choice and the volume.

Press **★ Bookmark** whenever something's worth coming back to, or type a quick note. On the PC, **Ctrl+Alt+B** works from any app, and on the phone there's a button on the recording notification. Bookmarks become chapters in the video, so you can jump to them in VLC and most players, and later make a highlights video from them.

A few other things worth knowing:

- You can set a time limit, or a time for recording to start on its own.
- On the PC you can record just one area of the screen (handy for keeping only the slides), and add a small round webcam bubble in a corner.
- There's a sound-only mode for tiny files.
- If you turn the phone while recording, it carries on in a new part that fills the screen. When you stop, the parts are stitched into one video in the Queue. Under More options you can keep them separate instead.
- Long recordings are saved bit by bit, so a crash or a dead battery loses at most about 3 minutes. The app also warns you when storage or battery is getting low, and stops and saves before either runs out.
- Videos played during the lecture (YouTube, Vimeo, Google Drive, videos inside PowerPoint) are recorded with their sound. Netflix and other copy-protected services come out black in every screen recorder. That's their protection, not a bug.

**Zoom, Google Meet and Teams:** use the Windows app and keep *Record the computer's sound* ticked. It takes the sound straight from Windows, so it doesn't matter which window you share. On phones, Android keeps call sound private, so while a call is on, apps like this one can't record its sound or the microphone. The app will warn you about that. Use your phone's own screen recorder instead (Quick settings › Screen recorder, with media sounds on), since many phones, Samsungs included, can record calls that way. Those videos show up in **Library › Phone recordings**, ready to compress, cut or transcribe.

## Compressing

Choose a quality (or "Choose a file size…" to aim for a size in MB) and a picture size, then add your videos. They're done one after another in the Queue.

You can also save a faster copy (1.25× to 2×) for quick reviews, and voices keep their normal pitch. Under More options: frames per second, sound quality or no sound, **Reduce background noise** (fans, aircon, hum), **Even out the volume** so quiet speakers get louder, and **My presets** for settings you use a lot.

## Transcripts

This writes down what was said and gives you a text file with times plus a subtitle file (.srt). Tick **Also make a copy of the video with the subtitles** if you want a subtitled video too.

The light apps use the speech recognition already on your device: Windows' own on the PC, and Android's on the phone (Android 13 or newer). It works fine for English, but most phones don't offer Filipino this way.

For Filipino and Taglish, get the **Whisper version** and pick a language marked **Whisper**. It's slower, so let it run in the Queue. On a phone it takes about as long as the recording itself, so keep it charging. On a PC, Whisper uses the graphics card (NVIDIA, AMD or Intel) when it can, which is much faster. If the graphics card gives up partway, the processor finishes the job, and the finished job tells you which one was used. If transcripts ever come out wrong on your PC, untick **Use the graphics card for Whisper**. Phones always use the processor, because their graphics chips aren't reliable with Whisper yet.

Under **Whisper model** you can download a different model once, then use it offline:

| Pack | Size | Good for |
|---|---|---|
| Fast | 57 MB | older phones and PCs (rougher Filipino) |
| Most accurate | 574 MB | the best Filipino and Taglish (slow on phones) |
| Accurate (older) | 514 MB | the previous accurate model |
| English only, fast | 57 MB | English lectures |

**Remove** a pack whenever you need the space back.

### Getting better transcripts

These help a lot, especially with names and technical words:

- **Subject:** pick the lecture's field and Whisper gets a list of that field's hard words. It starts on General (no subject). The fields are Medicine & health (medicine, anatomy, physiology, biochemistry, pharmacology, microbiology & parasitology, pathology, internal medicine, surgery & anesthesia, pediatrics, OB-GYN, nursing, med tech, public health), Sciences & math, Engineering & IT, Business, Social sciences & law, and Education & humanities. The word lists live in `tools/medical_words.py` if you want to add to them.
- **Words to expect:** type names and terms the speaker will say, separated by commas, e.g. "Dr. Castuera, photosynthesis".
- **Read the slides for words to expect:** the app reads the slides in the video and adds their terms.
- **Remember corrections:** when you fix a misheard word with Replace all, tick **Also fix it in future transcripts** and the app will correct it the same way from then on. Your saved fixes are listed in the Transcript card.

### Checking for likely mistakes (AI)

Open a transcript and press **Check for likely mistakes** (PC) or **Check** (phone). It looks for words that *sound like* a term it knows (from the Subject you pick, your Words to expect and your saved corrections), so "propopol" gets flagged as maybe "propofol", or "sub-briectomatitis" as maybe "seborrheic dermatitis". Then the AI reads each one in its sentence and says whether the speaker most likely meant the term.

You get a short list, like *0:12 propopol → propofol*, and you **Accept** or **Skip** each one (or **Accept all**). Nothing changes until you do, the times stay the same, and when you save, the file as it was before the check is kept as a copy, "… (before AI check).srt". Accepted fixes can also be saved as corrections for future transcripts.

It only suggests terms it knows, so it won't invent words. A name it has never seen still needs typing once in Words to expect, and after that it's remembered. It's quick because only the doubtful words go to the AI, not the whole transcript. Like Study notes, it comes with the Whisper version and uses the same AI model.

Whisper also skips long silences, and drops the lines it sometimes makes up ("Thank you for watching") or repeats. If a long transcript stops halfway (dead phone, app closed, PC restarted, or you pressed Stop), transcribe the same file again with the same language and model and it carries on where it left off. **Start over instead** forgets the unfinished ones.

## Study notes (AI)

This one's new in v1.6 and comes with the Whisper version. It reads a lecture's transcript, your own typed notes (.txt), slide pictures (pick several at once for one set of notes), a PDF of slides, or a lecture video (it finds the slides and reads them), and writes a notes file with a summary, the key points, the key terms the lecturer explained, and flashcards. If you use Anki, it can save the flashcards as an Anki file too (File › Import). Pick transcripts under **Tools › Study notes (AI)**, or use **⋮ › Study notes (AI)** on a transcript in the Library. Notes can be in English or Filipino (terms stay in English).

The AI is Google's Gemma 4 (Apache 2.0), run by llama.cpp right on your phone or PC. You download the model once from Hugging Face, and the app checks it against its exact size and fingerprint.

**Please check before you study from them.** The AI can leave things out, mix things up or get facts wrong, especially numbers, doses, values and names. It only knows what's in the transcript, so if Whisper misheard a word, the notes will have that wrong word too. Treat it as a study aid, not medical advice, and compare the notes with the lecture, the slides and your books. Every notes file starts with this reminder.

What you'll need:

| | Light model (Gemma 4 E2B, 2.8 GB) | Better model (Gemma 4 E4B, 4.6 GB) |
|---|---|---|
| Phone | 8 GB of memory (RAM), 4 GB free space, Android 10 or newer (phones from about 2019 on) | 12 GB of memory, 6 GB free space |
| PC | 8 GB of memory, 4 GB free space, Windows 10 or 11 (64-bit) | 16 GB of memory, 6 GB free space |
| Nice to have | PC: a graphics card with 4 GB of its own memory | PC: a graphics card with 6 GB |
| Time per hour of lecture | PC with a graphics card: about 1–3 minutes. PC processor only: roughly 10–30 minutes. Recent phone: roughly 15–45 minutes | about twice as long |

The app shows how much memory your device has and won't start a model your phone can't hold. Phones use their processor only, and they get warm, so keep yours charging.

You get two plain text files, saved next to the transcript and shown in the Library:

- **"Lecture name (study notes).txt"**: the reminder, then SUMMARY, KEY POINTS, KEY TERMS (term: meaning) and FLASHCARDS (Q and A). It opens in any notes app, Word or Google Docs.
- **"Lecture name (flashcards for Anki).txt"** (if you ticked Anki): the same flashcards, front and back, ready for Anki's File › Import.

A few tips:

- **It doesn't learn or remember anything.** The model is a fixed file. Each lecture starts fresh, and it doesn't remember earlier lectures, your edits or anything about you. Nothing gets sent anywhere either.
- **A better transcript gives better notes.** Fix misheard words before making notes (Replace all, with **Also fix it in future transcripts** ticked), and set the Subject and Words to expect before transcribing. Those are what the app *does* remember, and they make every transcript after that, and every set of notes, better.
- **Light is enough for most lectures.** Better is a bit more accurate and complete, but about half as fast.
- **Long lectures are read in parts,** so a point can slip through. Skim the transcript for anything the notes missed.
- **Check numbers, doses and names** against the slides or your references.
- **Treat the notes as a first draft** for review and flashcards, not as a replacement for the lecture or your own reading.

## Reading text files

Text files the app makes (study notes, transcripts saved as text, flashcards for Anki) open right in the app, with a find box and buttons to copy or share. You don't need a separate viewer. A transcript saved as text opens with its subtitles (times and video) when they're in the Library. **⋮ › Open in another app** is still there if you want it.

## Slides and handouts

The **Slide creator** saves each slide once, as a PDF or as pictures. It can also make a **contact sheet**: one picture with small frames and their times, so you can see a whole video at a glance.

Choose **Chapters from slides** to get a copy of the video with a chapter at each new slide, named from the slide's text when it can be read. In VLC and most players you can then skip through the lecture slide by slide. The picture isn't re-encoded, so it's quick, and your ★ bookmarks are kept.

Choose **Lecture handout** to get a letter-size PDF with each slide followed by what was said while it was on screen. It uses the video's transcript if you already have one (same name, "(subtitles).srt"). If not, it makes one first, in the language you picked under Transcripts.

(PC note: some iPad screen recordings only partly decode on Windows. The Slide creator notices and grabs the pictures another way, which is slower but complete.)

## Translating subtitles

Choose **From** and **To** (27 languages, including Filipino, Japanese, Korean, Chinese and Spanish) and add .srt or .vtt files. You get a new file like "lecture (Filipino).srt" with the same times, ready to merge into a video. The Library's subtitle files have a **Translate** button too.

It works offline after a one-time download: each language on the phone (about 30 MB, Google ML Kit), or the translation pack on the PC (about 660 MB, Transformers.js with the open-source M2M-100 model). Machine translation can get meanings wrong, and Filipino is weaker than English, Japanese or Spanish, so double-check the lines that matter.

## Editing videos

Add a video, move to a spot, then press **Cut from here** and **…to here** to remove a part. **Split here** makes separate videos, and **Find silences** marks the long quiet stretches for you. The timeline shows pictures along the video and the sound as a waveform, so breaks are easy to spot. Removed parts are shaded red.

For those quiet stretches, **Then** lets you cut them out, or **speed them up 2× or 4×** instead, so pauses and dead air go by quickly without losing anything; voices keep their normal pitch. Sped-up parts are shaded blue, and you can undo any of them.

**Bookmark highlights:** choose how much to keep around each ★ bookmark or note (say, 30 seconds before and after) and press **Keep only the bookmarked moments**. Everything else gets marked as cut (you can still change it), and **Add to queue** saves "lecture (highlights).mp4".

Under More options there's a **title card** for the start, **crop & zoom** to keep and enlarge one part of the picture, like the slides, and **blur** for hiding names, the chat or a phone number before you share a recording. Drag over each area (up to 6) and it stays blurred for the whole video.

**Stitch videos** joins several videos into one in whatever order you choose, with no gaps. Portrait and landscape videos are fitted into one shape with black bars where needed, and bookmarks are kept. On the PC you can also drop several videos anywhere and pick **Stitch into one**.

## Sound and subtitles

This combines a video (or a picture or slideshow) with sound and subtitles.

- **Add sound:** mix in music or another recording, or replace the video's sound. You can keep the video's length, repeat the sound, follow the sound's length, or run until the last subtitle.
- **Subtitles:** add a .srt, .vtt or .ass file and choose the size, position and colour. They're drawn into the picture, so they show up everywhere.
- **Remove the singing voice** to turn a song into a videoke track.
- **Audio to video:** turn an audio file into a video with a colour background or a slideshow.
- **Karaoke from lyrics:** give it the song's lyrics (a text or .lrc file) plus timed subtitles of the same song, such as a transcript. It matches the lyrics to the words it heard, even misheard ones, and makes a karaoke file where each word lights up as it's sung.

**Change format** is the simple one: video to MP3, MKV/WebM/MOV to MP4, and MIDI or karaoke (.kar) files to real sound (karaoke lyrics get saved as subtitles).

## Library

Everything the app saved shows up here as cards with a picture, name, size, date and folder. Tap one to open it. Use the **All files** drop-down to look at one folder at a time (on the phone there's also **Phone recordings**), and change the sort order next to it.

The search box has two modes. **Names** finds files by name as you type. **Spoken text** searches inside every lecture that has a transcript: type a word or two and press Search. Each result shows the time and the line, and tapping it opens the transcript at that moment with the video.

Each card has one quick button (Translate for subtitles; Send to a tool on the phone; Play on the PC) and **⋮** for everything else: open, share, send to a tool, show its location, rename, delete. Sending a file to a tool opens that tool with the file ready, and nothing starts until you press the button.

Open a subtitle file to read it next to its video. Tap a time to jump there, tap a line to fix it, then **Save changes**. **Find and replace** fixes a misheard word on every line at once, like a teacher's name or a medical term, and **Undo** takes it back.

**Phone recordings** (phone only): choose it in the drop-down once, allow access to videos, and the videos from your phone's own screen recorder are listed too, SD card included.

## Queue

Everything you add gets processed here, even while you use other tools (on the phone, even with the screen off). **Settings › Jobs at the same time** runs 1, 2 or 3 jobs side by side, though transcripts and study notes always run alone. Each job shows its status (Waiting, Working, Done or Failed) and a main button: Cancel, Open or Details. **⋯** has the rest.

File names can follow a pattern in Settings using {name}, {what}, {date} and {time}. If you close the app with jobs still waiting, it offers to resume them next time.

## When something goes wrong

If a job fails, tap **⋯ › Copy error details** on it in the Queue and paste that into a message to me. It says what failed, the app version and your phone or PC, plus the app's recent log, and nothing else. That's the fastest way to get a problem fixed.

## Building it yourself

Every push builds whichever app's folder changed. Watch it in the **Actions** tab, then grab the file from **Releases**. Phone changes are also run on an Android 14 emulator (`test/emulator-check.sh`): a test build opens every screen and runs short jobs on `test/sample.mp4`.

The Android app is signed with a fixed key, so each new build installs over the last one. The key isn't in this repository: GitHub adds it while building, from two repository secrets, `LCP_KEYSTORE_B64` (the key file in base64) and `LCP_KEY_PASSWORD`. Never commit a `.keystore` file here.

The two Android apps are separate since v1.7.0. The Whisper version kept `com.leccamplusultra.app`, so it updates as before and keeps its settings, saved corrections and downloads. The light one became **LecCamPlusUltra Lite** (`com.leccamplusultra.app.lite`) with its own settings and a blue icon. Both save into the same folders, but Android may only let each app's Library show the files it made. If you had the light version before v1.7.0, the old one stays installed until you uninstall it.

Before that, back in v0.4, the Android app split off from the original Lecture Cam + (`com.lecturerecorder.app`), so the two install side by side with their own settings and folders. On Windows, settings live in `%LOCALAPPDATA%\LecCamPlusUltra`, apart from the original's `LectureCam` folder.

## Version history

Everything that changed, version by version, is in [CHANGELOG.md](CHANGELOG.md). What's planned next is in [ROADMAP.md](ROADMAP.md).
