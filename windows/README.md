# Lecture Cam + for Windows

A desktop app with its own window and icon. It never opens a web browser and works fully offline.
Built with .NET Framework 4.8 (built into Windows 10/11) and Microsoft WebView2 (built into Windows 11
and most Windows 10 PCs).

Tabs:
- **Record**: low-storage screen + sound recorder for lectures.
- **Compress**: make videos smaller / convert to MP4 (MP4, MOV, M4V, MKV, WebM).
- **Cut & join**: remove breaks (with automatic *Find silences*), split into parts, join clips. Keyboard: Space, ←/→, [ ], S.
- **Audio & subtitles**: add or replace sound, reduce vocals (videoke), burn in .srt/.vtt/.ass subtitles
  (ASS karaoke \k \kf supported, overlapping lines stacked in two rows), or turn a song (MP3, M4A, WAV, MIDI)
  into a lyric video with a background colour or picture. Includes a MIDI → M4A/WAV converter that also
  turns .kar lyrics into karaoke subtitles.
- **Queue**: everything runs one after another in the background; Compare shows the original and the result side by side.

`app.html` is the app; `MainForm.cs` hosts it in a window; `.github/workflows/build-windows.yml`
builds `LectureCamPlus.exe` and adds it to that version's release (vX.Y.Z), next to the phone and Whisper builds.

MP3 saving uses **lamejs** (LGPL-3.0, https://github.com/zhuker/lamejs), downloaded during the build
and packed into the .exe unchanged. If it can't be downloaded, the app is built without MP3 saving.
