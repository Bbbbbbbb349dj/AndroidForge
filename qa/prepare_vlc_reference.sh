#!/usr/bin/env bash
# Unmodified official VideoLAN reference only. Isolated emulator, no app data resets.
set -euo pipefail
mkdir -p vlc-reference
curl --fail --location --retry 3 --connect-timeout 20 --max-time 180 \
  https://download.videolan.org/pub/videolan/vlc-android/3.6.5/VLC-Android-3.6.5-x86_64.apk \
  -o vlc-reference/VLC-Android-3.6.5-x86_64.apk
printf 'd7049239374c91c11b143bb517fcd8210b85281480d903087cac90ebbab09ec2  vlc-reference/VLC-Android-3.6.5-x86_64.apk\n' | sha256sum -c -
# Pinned checksum read from official VideoLAN .apk.sha256, not a mirror HTML hash.
