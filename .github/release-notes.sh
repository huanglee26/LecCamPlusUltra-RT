#!/bin/bash
# The description of a version's release: which file to get, then that version's part of CHANGELOG.md.
V="$1"
cat <<NOTES
### Which file do I need?

| Device | Light | With the Whisper model |
|---|---|---|
| **Android phone** | \`LecCamPlusUltra-$V.apk\` (about 30 MB, blue icon) | \`LecCamPlusUltra-Whisper-$V.apk\` (about 200 MB, red icon) |
| **Windows PC** | \`LectureCamPlusUltra-$V-windows.exe\` (just double-click it) | \`LCPUltra-Whisper-$V-windows.zip\` (about 170 MB) |

- **Whisper versions** do offline transcripts in **Filipino, Taglish**, English and more, and include **Study notes (AI)**: a summary, key terms and flashcards (the AI model is downloaded in the app, 2.8 or 4.6 GB). Extra Whisper packs are in the app: Tools › Transcripts & translation › Whisper model.
- **Phone:** open this page on the phone and tap the .apk. The light and Whisper apps are separate apps, so you can have both; each updates over its own older version and keeps your settings.
- **PC with Whisper:** unzip it anywhere and keep the \`whisper\` and \`ai\` folders next to LectureCamPlus.exe.
- \`LectureCamPlusUltra-$V-windows.zip\` is the light Windows app in a zip, for PCs that block downloaded .exe files.
- \`ffmpeg-windows.zip\` is fetched by the PC app when you turn on ffmpeg in Settings › Speed; you don't need to download it yourself.
- **Already have v1.9.3 or newer?** The app updates itself: Settings › Updates. (The small \`build-….json\` files are for that.)

NOTES
awk -v v="## $V " 'index($0,v)==1{f=1;print;next} /^## /{if(f)exit} f' CHANGELOG.md
