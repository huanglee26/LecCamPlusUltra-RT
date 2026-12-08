#!/bin/bash
# Adds files to this version's release. One release (tag vX.Y.Z) holds every build of that version:
# phone and PC, light and Whisper. The phone and PC builds run at the same time, so this retries.
# Usage: bash .github/publish.sh FILE...
V="$(bash .github/version.sh)" || exit 1
bash .github/release-notes.sh "$V" > notes.md
for i in 1 2 3 4; do
  gh release view "$V" > /dev/null 2>&1 || gh release create "$V" --title "Lecture Cam Plus Ultra $V" --notes-file notes.md --target "$GITHUB_SHA" || true
  gh release edit "$V" --title "Lecture Cam Plus Ultra $V" --notes-file notes.md > /dev/null 2>&1 || true   # in step with CHANGELOG.md
  gh release upload "$V" "$@" --clobber && exit 0
  sleep $((i * 15))
done
echo "::error::Couldn't add the files to the $V release"
exit 1
