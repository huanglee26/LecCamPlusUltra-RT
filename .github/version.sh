#!/bin/bash
# One version number for the whole project. The PC label in windows/app.html and the phone's versionName in
# build.gradle must match, because every build of a version (phone and PC, light and Whisper) goes into one release.
PC="$(sed -n 's/.*class="ver" title="Version">\([^<]*\)<.*/\1/p' windows/app.html | head -1)"
PH="v$(sed -n "s/.*versionName '\([^']*\)'.*/\1/p" LecCamPlusUltra/app/build.gradle | head -1)"
[[ "$PC" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "::error::Can't read the version from windows/app.html (<span class=\"ver\" title=\"Version\">vX.Y.Z</span>)" >&2; exit 1; }
[ "$PC" = "$PH" ] || { echo "::error::The PC version ($PC, windows/app.html) and the phone version ($PH, build.gradle) must be the same: all builds of a version go into one release" >&2; exit 1; }
echo "$PC"
