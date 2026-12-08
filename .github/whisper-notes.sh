#!/bin/bash
# Release notes for "LCPUltra + Whisper model" (used by the phone and the Windows builds).
V="$1"
cat <<NOTES
**LCPUltra + Whisper model**: Lecture Cam Plus Ultra with the Whisper model built in, for offline transcripts in **Filipino, Taglish**, English and many more languages.

- **Phone:** \`LecCamPlusUltra-Whisper-$V.apk\` (about 160 MB). It installs over the normal phone app and keeps your settings.
- **PC:** \`LCPUltra-Whisper-$V-windows.zip\` (about 150 MB). Unzip it anywhere and keep the \`whisper\` folder next to LectureCamPlus.exe.

**Study notes (AI)** come with this version too: a summary, key terms and flashcards from a transcript, by Google's Gemma 4 on the device (the model is downloaded in the app, 2.8 or 4.6 GB).

On a PC, Whisper uses the **graphics card** when it can (much faster on most PCs; the processor otherwise). Phones use the processor.

Extra Whisper packs (Fast, Most accurate: the newer large-v3-turbo model, Accurate (older), English only) can be downloaded inside the app: Tools › Transcripts & translation › Whisper model.
The normal, smaller downloads are in the [$V release](https://github.com/huanglee26/LecCamPlusUltra-RT/releases/tag/$V).

NOTES
awk -v v="## $V " 'index($0,v)==1{f=1;print;next} /^## /{if(f)exit} f' CHANGELOG.md
