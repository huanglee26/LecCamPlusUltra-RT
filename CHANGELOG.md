# LecCamPlusUltra (Lecture Cam +) — Changelog

From v0.2 onwards both apps live in the **Lecture Cam Plus Ultra** repository.
Each app's version number goes up only when that app changes.

## v1.9.3 — Dec 2026

| App | Type | Change |
|---|---|---|
| PC | Added | **Settings › Speed.** **Fast stitch** (on): videos with the same format and size are joined as they are, in seconds, like ffmpeg's copy. **Faster Compress and editing** (off): the encoder's fast mode, for when time matters more than size. **Use ffmpeg for Compress and Stitch**: download ffmpeg once (an LGPL build, about 40 to 70 MB) and Compress and Stitch run through it with your graphics card (NVIDIA, AMD, Intel or Windows' own encoder), several times faster. Files the app keeps in its own storage, and jobs with speed-up or sound clean-up, still use the app's own engine |
| PC | Added | **Sharper recordings.** Three switches on the Record page. **Record sharp, then shrink** (on): records at full screen size and high quality, then makes the small file with Compress when you stop, so text and motion stay clear at about the same final size (the big recording is removed unless *Keep the full-quality recording too* is ticked, or if shrinking doesn't make it smaller). **Use the graphics card (H.264)** (on): records the way Game Bar and NVIDIA do, with less work for the computer. Turn either off to record the old way |
| Both | Added | **Updates inside the app**, for all four builds: Settings › Updates shows your version and checks GitHub for a newer build of the same edition (light or Whisper), when the app opens (twice a day at most) or when you tap Check for updates. **Update now** downloads it and installs it, keeping your settings. On the phone, Android asks you to allow installing updates from the app the first time, then to confirm; the PC app puts the new version in place and restarts. Tick *Also offer test builds* to get test builds too. This works from v1.9.3 on, so v1.9.3 itself is installed by hand |
| Both | Changed | The light phone app now has internet access, only for the update check and download (it contacts GitHub, nothing else). Untick *Check for updates when the app opens* to keep it from going online by itself |
| Both | Changed | **Tools clear themselves for the next one.** After you add something to the Queue in Edit videos (Cut and Stitch) or Sound & subtitles, the chosen files, cuts, crop, blur, title card, sound, subtitles, start time and shift are cleared. Edit videos has **Bring the last edit back** in case you wanted a change. Settings you keep, such as quality, stay |
| Both | Changed | **Less text on screen.** The explanations under options (Words to expect, Subject, the switches, Saved corrections and others) are now help text, shown only when Settings › Help text under options is on. Short notes stay. *Read the slides for words to expect* is now **Also use words on the slides**. A tool's long name wraps instead of being cut off |
| Both | Added | **↺ Start over** at the top of every tool clears its files and one-off choices (and playback speed in Compress) in one tap |
| Both | Changed | Files chosen with a tool's own button go straight to the Queue, since the settings are right above it. The "ready to compress" box now only shows for files sent from the Library or another app, and it goes away if you open a different tool |
| Both | Changed | **One release per version.** Each version is now a single release (tag v1.9.3, and so on) with all four builds under Assets: phone light, phone Whisper, PC light, PC Whisper. No more separate "-whisper", "latest" and "windows-latest" releases. The release page starts with a short table saying which file to get |
| Both | Changed | **Test builds first.** Before each release, a test build comes out as a pre-release (for example **v1.9.3-test**) with the same four files, to try on your devices. The real release follows once it's checked, and the test build is then removed |
| Both | Changed | The phone and PC apps now share one version number, so both say v1.9.3 (the phone skips v1.9.2) |
| PC | Fixed | **"The object can not be modified in this way."** Some jobs failed with this when the app's temporary storage refused the file. The job now tries again in memory by itself, and short outputs (transcripts, translations, study notes) are always made in memory. If it still fails, the error says which kind of problem it was |
| Both | Changed | **Easier-to-read handout PDF.** What was said is now grouped into short paragraphs (a new one at a pause or every few sentences), "uh" and "um" are taken out, sentences start with a capital, and the time sits in a narrow column on the left |
| Both | Changed | **Quick settings under Record.** Name, Subject, Quality and Sound sit right under the Record button; the rest stays under More options. On the phone they step aside while recording, so bookmarks come first |
| Both | Added | **Next steps after a recording**: Make it smaller, Cut quiet parts, Transcript, Study notes and Slides, one tap each, right under Record |
| Both | Changed | **Tools page in three groups**: Clean up (Compress, Edit videos), Study (Transcripts, Study notes, Slides & handouts, Search spoken text) and Extras (Sound & subtitles, Change format) |
| Both | Changed | **Queue shows what's going on**: the Queue button reads "2 working…" or "3 waiting" instead of a bare number |
| PC | Changed | **ffmpeg lives in its own "tools" release** on GitHub, not in every version's files, so each release has just the four app files. The app downloads it from there |
| PC | Removed | The light PC zip (the small .zip next to the .exe). The .exe is all you need |

## v1.9.2 — 8 Dec 2026 (Windows v1.9.2)

A fix from the stability round, and the project's new public home: **github.com/huanglee26/LecCamPlusUltra-RT**.

| App | Type | Change |
|---|---|---|
| PC | Fixed | **Recordings had no sound** when a window was picked in the share dialog, or “Share system audio” wasn't ticked. With *Record the computer's sound* on, the Windows app now takes the sound straight from Windows when the share dialog didn't include it, and follows you if you switch to headphones while recording |
| PC | Changed | The share dialog also offers the sound when you share a single window (where Windows supports it). If the sound still can't be recorded, the message says why and what to tick, even when the microphone is on |
| Both | Changed | **New home:** the project moved to the public repository LecCamPlusUltra-RT, so builds are no longer limited by GitHub's monthly minutes. Both editions (light and Whisper) are built there. The phone's signing key isn't in the code; GitHub adds it from the repository's secrets, so updates still install over your current apps |
| Both | Changed | GitHub's build copies are deleted after 3 days. Every version stays in Releases |

## v1.9.1 — 2 Dec 2026 (Android v1.9.1, Windows v1.9.1)

The first stability round before 2.0.

| App | Type | Change |
|---|---|---|
| Both | New | **Copy error details** (Queue › ⋯ on a failed job): what failed, the app version, the phone or PC, and the recent log, ready to paste in a message to the developer. Nothing else is included |
| Phone | New | **Checked on an Android 14 emulator** on GitHub for every change: it opens every screen and runs Compress, faster playback with noise reduction, a cut with a faster quiet part, a blurred area and a title card, slides, a contact sheet, chapters from slides and video → M4A on a sample video, and fails on any crash |
| Phone | Fixed | **Chapters from slides** works on videos that can't be copied as they are (e.g. WebM): it makes a new copy instead of stopping |
| Both | Fixed | **Study notes from a PDF** say plainly when the PDF is password-protected or damaged, instead of “No slides were found” |

## v1.9.0 — 2 Dec 2026 (Android v1.9.0, Windows v1.9.0)

Five tools from the extended plan.

| App | Type | Change |
|---|---|---|
| Both | New | **Speed up quiet parts** (Edit videos › Find silences › Then): play pauses and dead air 2× or 4× faster instead of cutting them, with the same voice pitch. They're marked in blue; undo any you want at normal speed. On the PC the preview plays them faster too |
| Both | New | **Chapters from slides** (Slides & handouts): a copy of the video with a chapter at each new slide, named from the slide's text when it can be read, to skip through a lecture slide by slide in VLC and most players. The picture isn't re-encoded, so it's quick, and bookmarks are kept |
| Both | New | **Blur an area** (Edit videos › More options): up to 6 areas, for example names, the chat or a phone number, blurred for the whole video before sharing |
| Both | New | **Subjects** (Record › Subject): everything you save goes in that subject's folder inside each type folder, e.g. Videos › Pharmacology, so each class stays together. The Library gets a Subject filter |
| Both | New | **Study notes and flashcards from more than transcripts**: your own typed notes (.txt), slide pictures (several at once make one set), a PDF of slides, or a lecture video (its slides are found and read). The text is read on the device, and the notes say what they were made from |

## v1.8.0 — 2 Dec 2026 (Android v1.8.0, Windows v1.8.0)

Fewer misheard words in transcripts, and text files open in the app.

| App | Type | Change |
|---|---|---|
| Both | New | **Check for likely mistakes (AI)** in the transcript viewer: finds words that sound like a known term (the Subject's terms, your words to expect and saved corrections), e.g. “propopol” → “propofol”, “sub-briectomatitis” → “seborrheic dermatitis”, and the AI checks each one in its sentence. Only doubtful words go to the AI, so it's quick |
| Both | New | You **Accept** or **Skip** each suggestion (or Accept all); nothing changes until you do, times stay the same, and the file before the check is kept as a copy, “… (before AI check).srt”, when you save. Accepted fixes can be saved as corrections for future transcripts |
| Both | New | Saved corrections are also offered for older transcripts made before the correction was saved |
| Both | New | **Text files open in the app** (study notes, transcripts as text, flashcards for Anki), with find, copy and share, instead of another app such as the HTML viewer. A transcript .txt opens its subtitles with times and the video when they're in the Library |
| Both | Changed | **Karaoke from song lyrics** (Sound & subtitles) is folded away until you open it, and laid out as two clear steps: a. the lyrics, b. a transcript of the same song for the timing, with a ✓ as each is chosen |
| Both | Changed | “Teacher” is now “speaker” throughout (Words to expect, Search spoken text, title cards), so it fits any talk, not just classes |
| Both | Not changed | The check comes with “LCPUltra + Whisper model” and uses the Study notes AI model (Light or Better) |

## v1.7.0 — 1 Dec 2026 (Android v1.7.0)

| App | Type | Change |
|---|---|---|
| Phone | Changed | **Lite and Whisper are now separate apps**: the lightweight version is now **LecCamPlusUltra Lite** (its own app), so it installs next to “LCPUltra + Whisper model” instead of replacing it, and the other way round |
| Phone | Changed | **Lite has a blue icon** (the Whisper version keeps the red one), so the two are easy to tell apart on the home screen |
| Phone | Not changed | “LCPUltra + Whisper model” keeps its app ID, so it updates as before and keeps its settings, saved corrections, Whisper and AI downloads |
| Phone | Note | If you had the lightweight version before, it stays installed after you install Lite: uninstall the old one (its settings aren't moved over). Each app's Library may only show the recordings that app made |

## v1.6.0 — 1 Dec 2026 (Android v1.6.0, Windows v1.6.0)

Study notes made by an AI on your own phone or PC.

| App | Type | Change |
|---|---|---|
| Both | New | **Study notes (AI)** (Tools › Study notes, or ⋮ › Study notes on a transcript in the Library): from a transcript, a notes file with a **summary**, the **key points**, the **key terms** the lecturer explained and **flashcards**, plus the flashcards as a file for **Anki**. In English, or in Filipino with the terms in English |
| Both | New | **Offline AI**: Google's **Gemma 4** (Apache 2.0), run by llama.cpp on the device. Two models, downloaded once from Hugging Face: **Light** (Gemma 4 E2B, 2.8 GB) and **Better** (Gemma 4 E4B, 4.6 GB). Each download is checked against its exact size and fingerprint (SHA-256), and carries on if the connection drops |
| Both | New | **Limits, stated plainly**: the tool, and every notes file, say that the AI can leave things out or get facts wrong (especially numbers, doses and names), only knows the transcript, and is a study aid, not medical advice |
| Both | New | **What the device needs**, shown before downloading: Light model 8 GB of memory (RAM), Better model 12 GB on phones and 16 GB on PCs; a graphics card is recommended on PCs. The app shows how much memory the phone or PC has, warns on PCs and won't start a model a phone can't hold, or a phone whose processor is too old |
| PC | New | Uses the **graphics card** when it can (as Whisper does in v1.5.0). If the graphics card fails, or writes something that isn't notes (some drivers give nonsense), that part is redone on the processor |
| Both | New | **Subject for every course, not just medicine**: 18 new subjects in 5 more fields (Sciences & math, Engineering & IT, Business, Social sciences & law, Education & humanities), 1,369 built-in terms in all. The list is now grouped by field, and a new install starts on **General (no subject)**. A subject you'd already picked stays picked |
| Both | Changed | Words to expect example is now general: “e.g. Dr. Castuera, photosynthesis, supply and demand” |
| Both | Not changed | Study notes come with “LCPUltra + Whisper model”; the normal app shows how to get it |
| Both | Checked | The AI checked on GitHub with the real Gemma 4 E2B model: its size and fingerprint match the app's, and on the processor it wrote accurate notes in the expected format from a sample lecture (34 seconds). On Mesa's stand-in graphics card it wrote nonsense, which is why the processor now redoes such parts. The phone's AI library is built and checked to use only Android's own libraries. PC and phone read the AI's answers the same way (bold, numbers, bullets, dashes), split long transcripts the same way, and the PC's graphics-card fallback was tested |

## v1.5.0 — 1 Dec 2026 (Windows v1.5.0)

Faster transcripts on PCs. The phone app is unchanged (still v1.4.0).

| App | Type | Change |
|---|---|---|
| PC | New | **Whisper on the graphics card**: transcripts run on the PC's graphics card (NVIDIA, AMD or Intel, through Vulkan, which every recent graphics driver has), much faster on most PCs. The Vulkan part loads only on PCs that can use it; others use the processor as before |
| PC | New | **Never stuck on a bad graphics driver**: if Whisper stops on the graphics card, the processor finishes the job (lines already done aren't repeated) |
| PC | New | The finished job says where Whisper ran, e.g. “on the graphics card (NVIDIA GeForce RTX 3060)” or “on the processor (no graphics card Whisper can use)” |
| PC | New | **Use the graphics card for Whisper** (Transcript card, on at first): untick it to always use the processor |
| PC | Fixed | **Much faster silence skipping** (from v1.3.0): Whisper's silence detection always used 4 processor threads, which on PCs with 2 cores made it about 100 times slower than it should be (an 11-second clip took over a minute; now a twentieth of a second). It now uses the same threads as Whisper |
| Phone | Not changed | Phones keep using the processor: their graphics chips aren't reliable with Whisper yet (some fail to load the model, others give worse transcripts or run slower) |
| PC | Checked | Silence detection is timed on every build, so a slowdown like this is caught. Whisper is checked on GitHub on a stand-in graphics card (Mesa's software Vulkan): the graphics card part loads, is used, names the card and transcribes correctly, with silence skipping and words to expect. Also checked with the graphics card turned off, and on a PC with no graphics card |

## v1.4.0 — 1 Dec 2026 (Android v1.4.0, Windows v1.4.0)

A cleaner look on both apps: dark grey cards and a red accent (the light version follows the phone's or PC's setting).

| App | Type | Change |
|---|---|---|
| Both | Improved | **Library, decluttered**: one search box with **Search in: Names / Spoken text**; a **folder drop-down** (All files, Recordings, Videos, Audio, Pictures, PDFs, Transcripts and, on the phone, Phone recordings), each with what it holds and how many files; **sort** and “Showing 6 of 122” on one line; each file is a card with its picture or symbol, name, size (small files in KB; transcripts show how many words, e.g. “412 words”) and date, and folder, **one quick button** (Translate for subtitles; Play or Send to a tool for videos and sound) and **⋮** for the rest (share, open file location, rename, delete) |
| Both | Improved | **New look everywhere**: deeper dark colours with a brighter red accent, rounder cards, buttons and fields, and a matching light version. Filled red buttons use a deeper red, so their white text stays easy to read |
| Both | Improved | **Tools** tiles each have a red symbol, like the Library's cards |
| Phone | Improved | Dialogs, lists and menus now follow the phone's dark mode too (they stayed light before) |
| Both | Checked | All 23 PC test files pass on the new layout; every element and picture the phone code refers to exists; the new phone symbols checked by drawing them |

## v1.3.0 — 27 Nov 2026 (Android v1.3.0, Windows v1.3.0)

Better transcripts, especially for medical lectures.

| App | Type | Change |
|---|---|---|
| Both | New | **Subject** (Transcript card): built-in medical terms for 13 fields plus Medicine (general), 613 terms in all (drug and germ names, eponyms, lab tests, Philippine health programmes). Medicine is chosen at first; General turns it off. The terms are given to Whisper for the whole recording (and to the phone's own speech recognition), so they're spelled right more often. The ready bar shows the subject, e.g. “Settings now: English, Pharmacology” |
| Both | New | **Words to expect**: type names and terms the teacher will say, separated by commas |
| Both | New | **Read the slides for words to expect** (on at first): the video's slides are read on the device (PC: Windows' own text recognition; phone: Google ML Kit) and their terms are added. Medical terms on the slides come first, and two-word terms stay together (“brachial plexus”) |
| Both | New | **Remember corrections**: Replace all in a transcript with **Also fix it in future transcripts** ticked saves the fix (e.g. “santo” → “Santos”), and new transcripts are corrected the same way; Undo takes it back. The saved corrections are listed in the Transcript card, each with Remove |
| Both | New | **Carries on after a stop**: if a long transcript stops halfway (phone died, app closed, PC restarted, or Stop pressed), transcribing the same file again with the same language and model carries on from where it stopped instead of starting over. The job says e.g. “carried on from 00:41:10”. **Start over instead** forgets unfinished transcripts |
| Both | New | **Most accurate** Whisper pack is now the newer **large-v3-turbo** model (574 MB): more accurate and faster than the old one, which stays as **Accurate (older)** |
| Both | Improved | **Skips silence** (PC: Silero voice detection) and **leaves out invented or repeated lines** such as “Thank you for watching” or the same sentence looping; the job says how many were left out |
| Both | Checked | Bug sweep: new tests for words to expect, slides, corrections, subjects and carrying on, plus all the old PC tests; both apps' word picking gives the same results; the phone's new code checked on plain Java; every element the code refers to exists on both apps |

## v1.2.0 — 26 Nov 2026 (Android v1.2.0, Windows v1.2.0)

Easier to find your way: the tools are grouped by what you want to do.

| App | Type | Change |
|---|---|---|
| Both | Improved | **Tools** is now a list of six tools, each with a one-line description: **Compress**, **Edit videos**, **Transcripts & translation**, **Slides & handouts**, **Sound & subtitles** and **Change format**. Tap one to open it; **‹ All tools** (or the phone's Back) returns to the list. The PC's top bar is now Record · Tools · Library · Queue · Settings, like the phone |
| Both | Improved | Things moved to where people look for them: Stitch videos is in **Edit videos** (with Cut and Bookmark highlights); Transcript and Translate subtitles in **Transcripts & translation**; the Slide creator in **Slides & handouts**; MIDI → audio (PC) in **Change format** |
| Both | Improved | The Library has **one search box** with a switch: **Names** (as you type) or **What was said** (press Search). “Search what was said” buttons on the Tools screens open it ready to search |
| Both | Improved | Messages that named the old tabs (“Convert tab”, “Merge tab”) now name the new places; PC keyboard shortcuts are Ctrl+1–5 for Record, Tools, Library, Queue, Settings |
| Both | Checked | Every button kept: all PC tests updated to the new layout and passing (20 test files, every tool), every element the code refers to exists on both apps, phone app built and checked |

## v1.1.1 — 26 Nov 2026 (Android v1.1.1)

| App | Type | Change |
|---|---|---|
| Phone | Improved | Smaller download: the translator (ML Kit) made the app 39 MB because it came for every kind of processor; it now includes only the ones phones and tablets use (64-bit and 32-bit ARM) |

## v1.1.0 — 26 Nov 2026 (Android v1.1.0, Windows v1.1.0)

The first features from the extended-release plan (ROADMAP.md, items 1 to 4).

| App | Type | Change |
|---|---|---|
| Both | New | **Lecture handout** (Convert › Slide creator › Lecture handout): one letter-size PDF with each slide followed by what was said while it was on screen. The words come from the video's transcript already in the folder (PC: or a subtitle file you choose); if there is none, a transcript is made first and saved. The phone's PDF has real, searchable text |
| Both | New | **Search what was said** (Library): searches every lecture's transcript for a word or phrase (capitals and accents don't matter); tap a result to open the transcript at that moment with the video playing there and the word marked |
| Both | New | **Translate subtitles** (Convert): 27 languages, any to any, e.g. Japanese → English, English → Filipino, Spanish → Japanese; the times stay the same and the result is saved as e.g. “lecture (Filipino).srt”. Offline after a one-time download: phone, about 30 MB per language (Google ML Kit); PC, the translation pack, about 660 MB (Transformers.js and the M2M-100 model). Subtitle files in the Library have **Translate** too |
| Both | New | **Bookmark highlights** (Cut): keeps only the time around each ★ bookmark and note (10 s to 2 min before, 30 s to 5 min after) and saves “lecture (highlights).mp4” |
| Both | Improved | Bug sweep: every PC tool tested again (old and new tests), the translation checked for real on GitHub with the downloaded pack, both apps built and checked without errors |

## v1.0.5 — 26 Nov 2026 (Android v1.0.5, Windows v1.0.5)

| App | Type | Change |
|---|---|---|
| Both | Improved | **Check the settings before anything starts**: files chosen or dropped on Compress, Convert, Transcript, the Slide creator and the MIDI converter (PC) wait behind the “ready” bar instead of starting straight away. The bar shows the settings they will get (e.g. “Settings now: MP3 sound, 192 kbps”) and follows every change; press the bar's button to start, or Cancel |
| Both | Improved | **Buttons change colour when pressed**: light red with a red edge (dark red for red buttons), held for a moment so a quick tap or click is seen. Works in light and dark themes |

## v1.0.4 — 26 Nov 2026 (Android v1.0.4, Windows v1.0.4)

| App | Type | Change |
|---|---|---|
| Both | Improved | **Pictures from a video** is now called **Slide creator** (Convert tab, Library's Send to, and the PC's drop menu) |
| PC | Fixed | Slides from an iPad screen recording came out cut, with only about half the width of the picture. Some graphics-card decoders give a cut picture for such videos. The Slide creator now compares the first picture with the size the video player shows; if they differ it uses the computer's own decoder, or takes the pictures through the video player |
| PC | Fixed | The same check for Compress, Cut, Merge and Stitch: they use a decoder that gives the whole picture, or say in the result when none does |
| Phone | Checked | The phone's Slide creator reads pictures through Android's own frame reader, which uses the video's real size, so it doesn't have this problem |

## v1.0.3 — 26 Nov 2026 (Android v1.0.3)

| App | Type | Change |
|---|---|---|
| Phone | New | **Phone recordings** in the Library: tap **Show phone recordings** once and allow access to videos, and the videos made by the phone's own screen recorder (Samsung *DCIM › Screen recordings*, Xiaomi, Pixel and others, on the phone or an SD card) are listed with the rest, ready to play, compress, cut, stitch or transcribe |
| Phone | Improved | Live-call tips, the call warning and the README now point to the phone's own screen recorder for live Zoom, Meet and Teams classes (many phones, including Samsung, let it record calls with sound) |
| Phone | Fixed | Bug sweep: on Android 10, renaming or deleting a video another app saved now asks for permission instead of failing; a file without a name no longer stops the Library from loading; a Library refresh asked for while one is running is no longer skipped; on Android 14, if only some videos are allowed, holding **Phone recordings** lets you choose others; the Library refreshes when you come back to the app |

## v1.0.2 — 25 Nov 2026 (Android v1.0.2)

| App | Type | Change |
|---|---|---|
| Phone | Fixed | Wrong advice about live calls: the tips said Zoom and Meet are recorded with sound, and suggested the microphone with the speaker on. Android keeps call sound private: during a Zoom, Meet, Teams or phone call no other app can record the call's sound or the microphone. The tips now say so and point to the Windows app |
| Phone | New | **Call warning**: if a call is using the sound when you tap Record, the app explains it before starting (Record without sound, or Cancel); if a call starts during a recording, the Record tab and the notification say that part has no sound |

## v1.0.1 — 25 Nov 2026 (Android v1.0.1, Windows v1.0.1)

| App | Type | Change |
|---|---|---|
| Both | Fixed | **Send to** from the Library started Compress, Convert and Save the slides straight away with the last settings. The file now waits on the tool's screen with a bar (“slides.mp4 — ready to compress”): choose the settings, then press the bar's button, or Cancel |
| Both | Fixed | The same for videos shared to the phone app from other apps, and for Compress, Transcribe, Convert and Save the slides in the PC's drop menu |
| Both | New | **Transcript and subtitles** in the Library's Send to (phone) and ⋯ menu (PC), separate from Convert |

## v1.0 — 25 Nov 2026 (Android v1.0, Windows v1.0)

The first full version: recording, compressing, cutting, converting, merging, stitching, transcripts, karaoke and the Library,
offline on phone and PC, after the polish, reliability and bug-sweep rounds of v0.10.x.

| App | Type | Change |
|---|---|---|
| Phone | Fixed | Folders that can't rename files (some cloud folders and drives) no longer keep the temporary “(saving…)” name: files are written there under their real name |
| Both | Improved | Final bug sweep: code check without errors, every PC function tested again (record, compress, convert, cut, merge, stitch, transcripts, karaoke, Library, queue) |

## v0.10.11 — 25 Nov 2026 (Android v0.10.11)

| App | Type | Change |
|---|---|---|
| Phone | Improved | **Safe saving to SD cards and drives**: files are written as “… (saving…)” and get their real name only when complete, so removing the card while saving never leaves a broken file that looks finished. Unfinished leftovers are removed automatically the next time the app opens with the card inserted |
| Phone | Improved | If the recordings folder stops being available while a recording with several parts is saved, the remaining parts (and the notes) go to the default folder too, so they stay together |

## v0.10.10 — 25 Nov 2026 (Android v0.10.10)

| App | Type | Change |
|---|---|---|
| Phone | New | **Recordings location** in Settings: a folder just for screen and sound recordings, separate from the folder for other results. Recordings, their notes and recordings stitched after turning the phone are saved straight into it. Default: Documents › LecCamPlusUltra › Recordings, as before. If the folder isn't available (e.g. a removed SD card), recordings are saved in the default folder and the Record tab says so |
| Phone | Improved | The Library also lists the files in your recordings folder, and **Open file location** opens it |

## v0.10.9 — 25 Nov 2026 (Android v0.10.9, Windows v0.10.9)

| App | Type | Change |
|---|---|---|
| Both | Changed | **Join videos** is now called **Stitch videos**, and “join” reads “stitch” wherever videos are put together into one: Merge, Cut, the Library's Send to, the PC's drop menu (**Stitch into one**), recordings made of parts, and file names (“… (stitched).mp4”) |

## v0.10.8 — 25 Nov 2026 (Android v0.10.8, Windows v0.10.8)

| App | Type | Change |
|---|---|---|
| Phone | New | **Open file location** (folder icon) on every file in the Library: opens the phone's Files app at the file's folder, or shows where it is with a button to open your Files app |
| Phone | Fixed | Closing the transcript viewer with **Save** could lose your changes when the file had to be saved as a copy: it now closes only after saving |
| Phone | Fixed | Two-line subtitles in other subtitle files were merged into one line when saved from the viewer; they now keep their lines |
| Both | Fixed | A subtitle line whose words were all deleted in the viewer is left out of the saved file instead of being saved empty |
| Phone | Fixed | Files saved by an earlier install can now be renamed and deleted in the Library: Android asks for your permission instead of refusing |
| Phone | Fixed | Old subtitle files named “….srt.txt” can be renamed back to “.srt” in the Library (the extra .txt is removed) |

## v0.10.7 — 25 Nov 2026 (Android v0.10.7, Windows v0.10.7)

| App | Type | Change |
|---|---|---|
| Both | New | **Find and replace** in the transcript viewer: fix a word that was misheard on every line at once (e.g. a teacher's name or a medical term). Shows how many times it was found, keeps capitals at the start of sentences, and can be undone. PC: the boxes above the lines, found words highlighted; phone: **Replace** at the top |
| Phone | New | **Video and lines side by side** in the transcript viewer when the phone is sideways or on a tablet; turning the phone switches the layout without stopping the video |

## v0.10.6 — 25 Nov 2026 (Android v0.10.6, Windows v0.10.6)

| App | Type | Change |
|---|---|---|
| Both | New | **Karaoke from a lyrics text** (Merge › Subtitles): choose the song's lyrics (.txt or .lrc) and timed subtitles of the same song, e.g. a transcript from Convert. The lyrics keep their own words and lines and get the times of the subtitles, even where words were misheard; missing parts are spread in between. The result is a karaoke .ass file (each word lights up as it is sung), saved in Transcripts and used as the subtitles right away |
| Both | Improved | Second bug sweep: number entry, background updates and every Convert format checked; karaoke protected against very long files |

## v0.10.5 — 25 Nov 2026 (Android v0.10.5, Windows v0.10.5)

Bug sweep, towards v1.0.

| App | Type | Change |
|---|---|---|
| Phone | Fixed | Stopping a recording from the notification while in another app could make the app close when it started joining the parts (Android doesn't allow that from the background). The join now waits and starts when you open the app; a notification asks you to |
| Phone | Fixed | Joining videos whose size couldn't be read no longer makes a tiny 16×16 video; the first video's size is used |
| Phone | Fixed | “The parts were replaced” no longer shows when Android didn't allow deleting them (e.g. after reinstalling); the note says they were kept |
| PC | Fixed | A failed write while saving (e.g. a full disk) is now reported as an error instead of possibly leaving a broken file marked as done; cancelling no longer leaves hidden errors behind |
| PC | Improved | Safety: the page can only open media, documents and subtitles with their apps (other files are shown in the folder instead), and can only rewrite transcripts and subtitles |
| Phone | Improved | Cut: pictures and waveforms for several long videos are made one at a time, so the phone stays responsive |
| Phone | Improved | Screen-reader names for the preview pictures in Cut, Merge and Compare; no password-manager pop-ups on plain text boxes |
| Phone | Improved | Code check cleaned up: the 612 warnings about media features Google marks as “unstable” are now marked as intended, so real problems stand out |

## v0.10.4 — 25 Nov 2026 (Android v0.10.4, Windows v0.10.4)

Polish and wording, towards v1.0.

| App | Type | Change |
|---|---|---|
| Phone | Fixed | **Library**: the icon buttons ran off the right edge on narrow phones. They are now a bit smaller, on their own row under the picture, starting from the left |
| Phone | Improved | **Queue** and **Join videos**: buttons moved under the file name, so names and details are no longer squeezed on narrow phones |
| Phone | Improved | **Settings** in the header is now a gear icon, leaving more room for the title |
| Phone | Improved | The **Tips** card on Record follows **Help text** (hidden unless switched on), and points to Tools › Cut |
| Phone | Changed | Clearer labels: *What to record*, *How to add it*, *What to make*, and *Smoothness* instead of *Frames per second* |
| Both | Changed | Quality choices read the same everywhere: *Smaller file, Balanced, High quality* |
| Both | Changed | Messages use the same short forms throughout (e.g. “couldn’t”, “can’t”) |

## v0.10.3 — 25 Nov 2026 (Android v0.10.3)

Recording reliability, the first step towards v1.0.

| App | Type | Change |
|---|---|---|
| Phone | Fixed | When the sound stopped during a recording (e.g. a call took the microphone, or Android restarted its sound system), the app kept retrying without a pause, using battery and processor. It now waits, reopens the sound by itself and tells you |
| Phone | Fixed | If the phone's video encoder fails during a long recording (e.g. when the phone gets hot), a new one is started and the recording continues in the same video; before, the rest was recorded with sound only |
| Phone | Fixed | The low-battery warning no longer stays on screen once the charger is plugged in |
| Phone | Improved | **Saving progress** after Stop, in the Record tab and the notification |
| Phone | Improved | A crash or flat battery now loses at most about 3 minutes (was 5) |
| Phone | Improved | At very low battery the recording stops at 4% instead of 3%, leaving charge to save it |

## v0.10.2 — 25 Nov 2026 (Android v0.10.2)

| App | Type | Change |
|---|---|---|
| Phone | Fixed | **Stop ends the recording at once**: the timer stops and the screen share ends when you tap Stop, instead of running on until the file is saved |
| Phone | Fixed | **Recording notification buttons** (Pause, ★ Bookmark, Stop & save) now show on phones that folded the notification away, also when it is collapsed and on the lock screen, and appear without delay |
| Phone | Improved | Less battery use while recording: the app stops updating its screen while you are in another app |
| Phone | Improved | While saving, no button is highlighted, and the status says how long saving takes |

## v0.10.1 — 25 Nov 2026 (Android v0.10.1, Windows v0.10.1)

| App | Type | Change |
|---|---|---|
| Phone | New | **Parts joined after recording**: turning the phone while recording still starts a new part, but when you stop, the parts are joined into one video in the Queue (in Recordings), fitted into the shape used most. The parts are removed once the joined video is saved. Choose *kept as separate files* under More options to keep them apart |
| Both | New | **Join videos** in the Merge tab: several videos into one, in your order, without gaps. Portrait and landscape videos are fitted into one shape (used most, like the first, landscape or portrait). Bookmarks are kept |
| Both | New | Shortcuts to joining: **Join with other videos** under Send to in the Library (phone), and **Join into one** when you drop several videos on the window (PC) |

## v0.10 — 25 Nov 2026 (Android v0.10, Windows v0.10)

| App | Type | Change |
|---|---|---|
| Phone | Changed | **Four tabs** with icons: Record, Tools, Library and Queue. Tools holds Compress, Convert, Cut and Merge behind a switcher at the top |
| Both | New | **Queue cards**: a picture of each file, a coloured status (Waiting, Working, Done, Failed), a slim progress bar, one main button and a ⋯ menu for the rest. Errors show one short line, with **Details** for the full message |
| Both | New | **Progress from any screen**: a thin bar under the header while the Queue works, and a pop-up when a file is ready, with **Open** |
| Both | New | **Library with pictures**: video, picture and PDF previews, sorting (newest, oldest, name, size) and **icon buttons** for play, share, send to a tool, rename and delete. Hold an icon to see its name |
| Both | New | **Sound level meter** while recording, with a warning after 10 seconds of silence |
| Both | New | **Transcript viewer**: read a transcript next to its video, tap a time to jump there, correct a line and save the subtitles. Open it from the Queue or the Library |
| Both | New | **Cut timeline** with pictures and the sound's waveform; removed parts are shaded red. Tap or drag to move |
| Both | New | **Introduction tour** on first start, three short steps. Show it again in Settings › Display |
| Both | Improved | One main (red) button per screen; empty screens explain what to do and offer a button to start |
| Both | Improved | Accessibility: names for icons and pictures read aloud, touch targets of at least 48 dp on the phone |
| PC | New | **Drop files anywhere** in the window and choose what to do with them; **keyboard shortcuts**: Ctrl+R record or stop, Ctrl+1 to Ctrl+8 tabs, Ctrl+O open files, Ctrl+, Settings |

## v0.9.5 — 25 Nov 2026 (Android v0.9.5)

| App | Type | Change |
|---|---|---|
| Phone | Fixed | Buttons that were invisible because they had no width: **Help text** and **Appearance** in Settings, **Packs** under Whisper model, **Refresh** in the Library, and **Save**/**Delete** for My presets |

## v0.9.4 — 25 Nov 2026 (Android v0.9.4, Windows v0.9.4)

| App | Type | Change |
|---|---|---|
| Both | New | **Subtitled copy from a transcript**: tick *Also make a copy of the video with the subtitles* under Transcript & subtitles, and a video with the subtitles drawn in is added to the Queue automatically (subtitle style from the Merge tab) |
| PC | Fixed | A save that the Windows app never answered could leave a job at “saving…” and keep the close warning on; it now gives up after 20 seconds with a message |
| Phone | Fixed | A job failing at once could make the queue finish twice; the queue now handles this safely |
| PC | Improved | Temporary memory used for saving recordings and subtitles is released afterwards |
| Both | Improved | Code check: Android lint now runs on every phone build (report only); unused code removed |

## v0.9.3 — 25 Nov 2026 (Android v0.9.3, Windows v0.9.3)

| App | Type | Change |
|---|---|---|
| Both | New | **Settings** (⚙ in the header on the phone, the last tab on the PC): save location, sorting into folders, file names, jobs at the same time, help text, appearance and About |
| Both | Changed | The save-location line no longer repeats on every tab; the Queue shows only the jobs |
| Both | Improved | More professional wording throughout, e.g. “Queued”, “Processing · 53%”, clearer error messages with an error code |

## v0.9.2 — 25 Nov 2026 (Android v0.9.2, Windows v0.9.2)

| App | Type | Change |
|---|---|---|
| Both | New | **Jobs side by side**: the Queue can run 2 or 3 jobs at the same time (e.g. compress one video while another is cut). Choose in Queue › *Jobs at the same time*; 2 is the default. Transcripts still run alone, because each one uses the whole processor |

## v0.9.1 — 25 Nov 2026 (Android v0.9.1, Windows v0.9.1)

| App | Type | Change |
|---|---|---|
| Both | Faster | **Most accurate** Whisper pack: prepared once after download (a few seconds to a minute) in a format phones and PCs run much faster. Packs downloaded in v0.9 are prepared the next time you use them |
| Both | Faster | Built-in **Balanced** Whisper model stored in the same fast format (about 40% faster in tests); the Whisper apps are also about 45 MB smaller |
| PC | Faster | Whisper writes one best guess per word instead of comparing five (about 25% faster) |
| Phone | Fixed | **Merge failed on HDR videos** from the phone camera (“Video frame processing error”): HDR videos are now turned into normal colours when subtitles, titles or crops are added, and when compressing |
| Both | Fixed | Subtitle files saved into a chosen folder were named “….srt.txt”; they now keep “.srt” (and “.ass”). Rename older ones by removing the “.txt” |

## v0.9 — 25 Nov 2026 (Android v0.9, Windows v0.9)

| App | Type | Change |
|---|---|---|
| Phone | New | **LCPUltra + Whisper model for Android**: a separate APK (about 200 MB) with Whisper built in, for offline transcripts in **Filipino, Taglish**, English and many more languages. It installs over the normal app |
| Both | New | **Whisper packs** (Whisper editions): download, once, **Fast** (57 MB), **Most accurate** (514 MB) or **English only, fast** (57 MB) under *Whisper model*; they then work offline. Packs can be removed to free space |
| Phone | Fixed | The app no longer says Filipino can be downloaded for the phone's own speech recognition; most phones don't offer it. It points to the Whisper app instead |

## v0.8 — 25 Nov 2026 (Android v0.8, Windows v0.8)

| App | Type | Change |
|---|---|---|
| Both | New | **One folder for everything**, sorted into **Recordings, Videos, Audio, Pictures, PDFs, Transcripts** (PC: Documents › Lecture Cam Plus Ultra; phone: Documents › LecCamPlusUltra). A chosen folder gets the same sub-folders; **Sort into folders** can turn them off |
| PC | New | Save buttons save straight into the folder (no dialog); finished jobs and recordings are saved by themselves; **Open folder** and **Show in folder** buttons |
| Both | New | **Library**: folder buttons (Recordings, Videos, PDFs…) show one kind of file at a time |
| Both | Changed | Plainer labels: the notes in brackets are gone from lists and settings (e.g. quality presets now read “Smooth: 720p, 20 fps”) |
| PC | New | **LCPUltra + Whisper model**: a separate download with the Whisper model built in, for offline transcripts in **Filipino, Taglish**, English and many more languages |

## v0.7 — 25 Nov 2026 (Android v0.7, Windows v0.7)

| App | Type | Change |
|---|---|---|
| Both | New | **Transcript & subtitles** (Convert tab): writes down what is said, offline, as a text file with times plus a subtitle file (.srt) |
| PC | New | Transcripts use the speech recognition built into Windows (English and other installed languages); **Add subtitles to the video** opens them in Merge |
| Phone | New | Transcripts use the phone's own offline speech recognition (Android 13+); languages marked "download first" (e.g. Filipino on many phones) are downloaded by Android |
| Both | Changed | File-name box shows **Default name**; its explanation is under Tips |
| Both | New | Each version is now published as **its own release** (v0.7, v0.8, …) with the Android and Windows files, so older versions stay available |
| Both | Improved | README: a plain-language guide to every feature |

## v0.6.1 — 25 Nov 2026 (Android v0.6.1, Windows v0.6.1)

| App | Type | Change |
|---|---|---|
| Phone | Fixed | **Turning the phone while recording**: the picture no longer shrinks into the starting shape. The recording continues in a new part that fills the screen (e.g. part 1 portrait, part 2 landscape). Record › More options › "When you turn the phone" can keep one video instead |
| Both | Changed | Tabs renamed: **Cut & join → Cut**, **Audio & subtitles → Merge** (and every message that mentions them) |
| Phone | Improved | MIDI messages in Merge now point to the phone's own Convert tab |

## v0.6 — 25 Nov 2026 (Android v0.6, Windows v0.6)

| App | Type | Change |
|---|---|---|
| PC | New | **Camera bubble**: your webcam in a round picture in a corner of the screen recording (choose camera, corner and size); stays live even when the screen doesn't change |
| Phone | New | **MIDI → audio** in the Convert tab (MP3, M4A or WAV), with the same built-in instruments as the PC; karaoke lyrics from .kar files are saved as a subtitle file |
| Phone | New | **Colour picker** for the background (audio → video) and the subtitle text colour; PC also gets a subtitle text colour |
| Phone | New | **24 fps** recording preset ("Movie-like: 720p, 24 fps") |
| Both | Improved | **Cleaner, minimal design**: explanations are hidden until you switch **Tips** on (button at the top); less-used settings are folded under **More options** in Record, Compress and Cut |
| Both | Improved | **Plain words**: e.g. "Picture size" instead of "Resolution", "Smoothness" instead of "Frame rate", "Picture detail" instead of "Video bitrate", "No sound" instead of "Remove audio"; clearer file-name help with an example |

## v0.5.3 — 24 Nov 2026 (Android v0.5.3, Windows v0.5.3)

| App | Type | Change |
|---|---|---|
| PC | Fixed | **"No video frames could be made"** with videos saved in chunks (fragmented MP4, common for YouTube downloads): the PC app now reads them, including their length, in every tab |
| Phone | Fixed | The length of such videos is now read correctly, so "Length of the result" works with them |
| PC | Fixed | The Queue shows the name a file was really saved as (e.g. "Test 2.mp4" when "Test.mp4" already existed) |
| Both | Improved | A note appears when a file-name pattern would give every file the same name |

## v0.5.2 — 24 Nov 2026 (Android v0.5.2, Windows v0.5.2)

| App | Type | Change |
|---|---|---|
| Both | Changed | App name shown as **Lecture Cam Plus *Ultra*** with "Ultra" in a red gradient (PC: header, window title and recording info; phone: header). The phone's home-screen label stays LecCamPlusUltra |

## v0.5.1 — 24 Nov 2026 (Android v0.5.1, Windows v0.5.1)

| App | Type | Change |
|---|---|---|
| Both | Fixed | Audio & subtitles: the result no longer always stops at the end of the video. New **Length of the result**: same as the video / same as the video with the added sound repeated / **same as the added sound (the video repeats or is cut)** / **until the last subtitle (the video repeats)** |
| PC | New | **Default save place for recordings**: choose a folder once (e.g. on an external drive) and recordings are saved there automatically, never replacing an existing file |
| PC | New | **Name the recording before it starts** (optional dialog; can be turned off). The phone keeps its Recording name box |
| Both | New | **Best quality recording** preset: full screen size, 30 fps, high bitrate, for sharp text without blur (PC also: 1440p and "Full screen size" resolutions, bitrate up to 16 Mbps) |
| Both | New | **My presets** in Compress (save, choose, delete your own settings); PC also **saves your own recording presets** |
| Both | New | **File-name pattern** (Queue tab) with {name}, {what}, {date}, {time}, for new jobs and recordings |

## v0.5 — 24 Nov 2026 (Android v0.5, Windows v0.5)

| App | Type | Change |
|---|---|---|
| Both | New | **Faster playback export** (Compress tab): 1.25×, 1.5×, 1.75× or 2×, with the voice at normal pitch; files get smaller too |
| Both | New | **Reduce background noise** and **Even out the volume** (Compress tab) for clearer lecture audio |
| Both | New | **Unfinished jobs survive closing the app**: next time, Resume puts them back in the Queue (they start again from the beginning; Audio & subtitles jobs on the phone, and PC files added in ways the app can't reopen, need adding again) |
| Both | New | **Library tab**: your saved videos, audio, slides and pictures with search; Play/Open, Share (phone), Send to Compress, Cut, Convert or Slides, Rename, Delete (PC: output folder or any folder; phone: LecCamPlusUltra folders and the chosen folder) |
| Both | New | **30 and 60 fps recording** (PC: in the frame-rate list plus "Full motion" and "Extra smooth" presets; phone: "Sharp videos: 1080p, 30 fps" and "Extra smooth: 720p, 60 fps" presets) |

## v0.4 — 24 Nov 2026 (Android v0.4, Windows v0.4)

| App | Type | Change |
|---|---|---|
| Phone | Changed | **Renamed to LecCamPlusUltra** and made its own app (package `com.leccamplusultra.app`): it installs **next to** the original Lecture Cam + (v0.1 base repo) instead of replacing it, with its own settings and its own folders (Movies, Music, Pictures, Documents › LecCamPlusUltra) |
| PC | Changed | Settings kept in their own folder (`%LOCALAPPDATA%\LecCamPlusUltra`), separate from the original Lecture Cam + |
| Both | New | **Slides → PDF or pictures** (Convert tab › Pictures from a video): each new slide is saved once, after it stops changing; choose how big a change counts as a new slide |
| Both | New | **Contact sheet**: one picture with a 3×3 to 6×6 grid of frames and their times |
| Both | New | **Title card** in Cut & join: a title and optional second line, full screen (4 s or 6 s) or over the video (5 s), fading out |
| Both | New | **Crop & zoom** in Cut & join: drag a box over the picture (e.g. just the slides); that part is enlarged to fill the video |
| Both | Improved | Wording: "audio" instead of "song" everywhere; examples are general, not only medical |
| Both | Improved | Record tab explains external videos: YouTube, Vimeo, Google Drive, Zoom/Meet and videos in PowerPoint are recorded with sound; copy-protected services (Netflix, Disney+, Prime Video) come out black in every screen recorder |

## v0.3 — 24 Nov 2026 (Android v0.3, Windows v0.3)

| App | Type | Change |
|---|---|---|
| Both | New | **Stop automatically after** 30 minutes to 4 hours |
| Both | New | **Start at** a set time: allow capture now, recording begins then (shows a countdown; Cancel before it starts) |
| Both | New | **Storage and battery warnings** while recording, and an automatic stop-and-save before either runs out |
| PC | New | **Record part of the screen**: drag a box over the shared screen (e.g. just the slides) — sharper, smaller, no notifications in the video; "Same area as last time" remembers it |
| Phone | New | **Sound-only recording** (no video), saved as .m4a in Music › Lecture Cam |
| Both | Improved | Settings for the timer and screen area are remembered |

## v0.2 — 24 Nov 2026 (Android v0.2, Windows v0.2)

| App | Type | Change |
|---|---|---|
| Both | New | **Bookmarks** while recording: ★ button (PC: also **Ctrl+Alt+B** from any app; phone: **★ Bookmark** on the recording notification) |
| Both | New | **Typed notes** with the time they were added, e.g. "Exam: drug of choice" |
| Both | New | **Chapters**: bookmarks and notes are saved as chapters inside the video (VLC, MPC and most players can jump between them), plus a notes file; shown on the Cut timeline with **Split here**; kept through Compress, Cut, Convert and Audio |
| Phone | New | **Crash-safe recordings**: saved in 5-minute checkpoints and joined at Stop; after a crash, dead battery or force-stop, the recording is recovered the next time the app opens (loses at most the last few minutes) |
| Both | Improved | Version number shown in the app header |
| PC | Improved | The app keeps full speed while minimised (timers aren't slowed down) |

## v0.1 — 24 Nov 2026 (Android v0.1, Windows v0.1)

| App | Type | Change |
|---|---|---|
| Both | New | **Rename** button on every Queue job (waiting, running or finished); extension kept, unsafe characters removed |
| Both | New | **Choose where results are saved** (any folder, incl. SD card / USB / external drive); **Use default** to switch back; falls back to the default with a note if the drive is missing |
| PC | New | Chosen folder remembered by name; **Reconnect** after a restart |
| Phone | New | **Recording name** box on the Record tab |
| Both | New | **Convert** tab: MP3, M4A, WAV, MP4 (PC also WebM), e.g. MP4 → MP3 |
| Both | New | **Song → video**: colour background or picture **slideshow** (crossfade / slide / cut, slow zoom) |
| Both | New | **End the video when the added sound ends** (auto-cut) |
| Both | New | Lyrics **position**: as in the file / always bottom / always top |
| Both | New | **20 fps** recording (PC list; phone "Smooth: 720p, 20 fps" preset) |
| Both | Improved | **Vocal removal** rewritten (voice −33 dB Normal / −39 dB Strong; bass and stereo kept); Normal/Strong choice |
| Phone | Fix | Song-video export error (`IllegalStateException`) |
| Phone | Fix | Cut tab: broken picture after the first cut (HEVC); now copies only when safe, otherwise re-encodes |
| Phone | Fix | App closed when adding files to Convert |
| Phone | Fix | Song preview could glitch while changing settings; clearer MP3 → MP4 and MIDI messages |
| Both | Improved | Matching labels in both apps; unused code removed (PC); phone build runs only on phone changes |

## Before versioning (up to 24 Nov 2026)

| App | Type | Change |
|---|---|---|
| PC | New | Screen recorder for long lectures, small files; packaged as an .exe; works offline |
| PC | Improved | Runs in its own window (no Microsoft Edge pop-ups) |
| Both | New | Compress videos of many formats; WebM → MP4 |
| Phone | New | Android app (recorder + compressor), built by GitHub |
| Both | New | Background **Queue** for many files; side-by-side before/after **Compare** |
| Both | New | **Cut & join** with tabs; automatic silence finder; split into parts |
| Both | New | Add/overlay another sound or a video's sound; vocal reduction (videoke) |
| Both | New | Subtitles (.srt, .vtt, .ass) burned in, with karaoke; two-row option for overlapping lines |
| PC | New | MIDI → sound converter (with karaoke lyrics from .kar); MP3 song + lyrics → video |
| Both | Improved | Dark mode; new icon and name **Lecture Cam +**; faster processing |
| Phone | Fix | MIDI picked as sound (asset loader error); "Coefficient at index 2 is negative" |
| Both | Improved | Features from the phone app brought to the PC app |
