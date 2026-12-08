# LecCamPlusUltra

A lightweight Android app for students: record lectures in little space, then compress, cut, join and add sound, all on the phone. Android 10 or newer. Light and dark mode.

## The tabs

- **● Record**: screen recorder for long lectures (5–30 fps, H.264 or HEVC, phone audio and/or microphone). Pause and stop from the notification. Can split long recordings into parts so nothing is lost if the battery dies.
- **⇣ Compress**: make videos smaller and convert them to MP4 (opens MP4, MOV, MKV, WebM and iPhone HEVC). Quality, target size, resolution and frame rate settings.
- **✂ Cut**: remove breaks and dead air, split a recording into parts, or join several clips. **Find silences** marks quiet stretches automatically for you to review. Save as one video or separate parts.
- **♪ Audio & subtitles**: add music, narration or another video's sound (mix or replace, volumes, start point, repeat). Burn in subtitles from **.srt, .vtt, .ass or .ssa** files, with a timing shift and a live preview. ASS files keep their own fonts, colours, positions, fades and **karaoke** highlighting (`\k`, `\kf`). **Reduce vocals** removes the centre voice of most stereo songs, which together with karaoke lyrics makes a videoke video.
- **☰ Queue**: everything you add from the Compress, Cut and Audio tabs runs one after another in the background. Progress and "Cancel all" are in the notification. Finished compressions have a **Compare** button for a side-by-side check against the original.

Everything is saved in **Movies › LecCamPlusUltra**.

## Get the APK

The repository builds the APK automatically with GitHub Actions on every change (about 5–8 minutes). Download it from the repository's **Releases → latest build** page on your phone and install it. New builds install over the old app.

## Notes

- **Phone audio** captures YouTube, Chrome, video players and most apps. Android blocks every app from recording call audio in Zoom, Meet and Teams, so for live calls choose **Microphone** and use the speaker.
- **HEVC** recordings are about 40% smaller. Windows needs the free "HEVC Video Extensions" to play them.
- On Android 12+, the 🌓 button at the top switches between Auto, Dark and Light.

## Third-party code
MP3 saving (Convert tab) uses **jump3r 1.0.5**, a Java port of the LAME MP3 encoder (LGPL), downloaded by Gradle
during the build and packed into the APK unchanged. Everything runs offline on the phone.
