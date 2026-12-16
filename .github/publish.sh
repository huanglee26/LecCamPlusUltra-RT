#!/bin/bash
# Adds files to this version's release. One release holds every build of a version:
# phone and PC, light and Whisper. The phone and PC builds run at the same time, so this retries.
#   main          → the real release, tag vX.Y.Z (marked Latest); its test build is removed
#   a ...-dev branch → a TEST build first, tag vX.Y.Z-test (a pre-release, never marked Latest)
# Usage: bash .github/publish.sh EDITION FILE...   (EDITION: android, android-whisper, windows or windows-whisper)
# With the files goes build-EDITION.json (version, commit, file): the apps' updaters read it to find a newer build of their edition.
ED="$1"; shift
V="$(bash .github/version.sh)" || exit 1
case "$ED" in android|android-whisper|windows|windows-whisper) ;; *) echo "::error::publish.sh: unknown edition '$ED'"; exit 1 ;; esac
printf '{"edition":"%s","version":"%s","commit":"%s","file":"%s"}\n' "$ED" "$V" "$GITHUB_SHA" "$(basename "$1")" > "build-$ED.json"
set -- "$@" "build-$ED.json"
if [ "$GITHUB_REF" = "refs/heads/main" ]; then
  T="$V"; TITLE="Lecture Cam Plus Ultra $V"; FLAGS="--latest"
  bash .github/release-notes.sh "$V" > notes.md
else
  T="$V-test"; TITLE="TEST build: Lecture Cam Plus Ultra $V (not final)"; FLAGS="--prerelease --latest=false"
  { echo "> **Test build, not the final release.** It's for checking the changes before $V comes out, and it's replaced each time the ${GITHUB_REF#refs/heads/} branch changes. The phone apps install over your current ones, and the final $V installs over this."
    echo; bash .github/release-notes.sh "$V"; } > notes.md
fi
for i in 1 2 3 4; do
  gh release view "$T" > /dev/null 2>&1 || gh release create "$T" --title "$TITLE" --notes-file notes.md --target "$GITHUB_SHA" $FLAGS || true
  gh release edit "$T" --title "$TITLE" --notes-file notes.md $FLAGS > /dev/null 2>&1 || true   # in step with CHANGELOG.md
  if gh release upload "$T" "$@" --clobber; then
    # files that aren't made any more: ffmpeg has its own "tools" release, and the light PC app is just the .exe
    for old in ffmpeg-windows.zip "LectureCamPlusUltra-$V-windows.zip"; do gh release delete-asset "$T" "$old" --yes > /dev/null 2>&1 || true; done
    # the real release is out: its test build isn't needed any more
    [ "$T" = "$V" ] && { gh release delete "$V-test" --yes --cleanup-tag > /dev/null 2>&1 || true; }
    exit 0
  fi
  sleep $((i * 15))
done
echo "::error::Couldn't add the files to the $T release"
exit 1
