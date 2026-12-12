#!/bin/sh
# Compose regenerates jpackage's private resource directory, so apply the volume
# icon to a writable copy and atomically replace only the generated DMG.
set -eu

if [ "$#" -ne 2 ]; then
    echo "Usage: $0 image.dmg icon.icns" >&2
    exit 2
fi
atelier_dmg=$1
atelier_icon=$2
test -f "$atelier_dmg"
test -f "$atelier_icon"
xcrun --find SetFile >/dev/null
atelier_work=$(mktemp -d "$(dirname "$atelier_dmg")/.dmg-icon.XXXXXX")
atelier_mount="$atelier_work/mounted"
atelier_attached=false
cleanup() {
    if [ "$atelier_attached" = true ]; then
        hdiutil detach "$atelier_mount" >/dev/null || return
    fi
    rm -rf "$atelier_work"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM

hdiutil convert "$atelier_dmg" -format UDRW -o "$atelier_work/writable.dmg" >/dev/null
mkdir "$atelier_mount"
hdiutil attach "$atelier_work/writable.dmg" -readwrite -owners off -nobrowse -noautoopen \
    -mountpoint "$atelier_mount" >/dev/null
atelier_attached=true
chmod u+w "$atelier_mount"
if [ -e "$atelier_mount/.VolumeIcon.icns" ]; then
    chmod u+w "$atelier_mount/.VolumeIcon.icns"
fi
cp "$atelier_icon" "$atelier_mount/.VolumeIcon.icns"
xcrun SetFile -a C "$atelier_mount"
cmp "$atelier_icon" "$atelier_mount/.VolumeIcon.icns"
hdiutil detach "$atelier_mount" >/dev/null
atelier_attached=false
hdiutil convert "$atelier_work/writable.dmg" -format UDZO \
    -o "$atelier_work/finished.dmg" >/dev/null
hdiutil verify "$atelier_work/finished.dmg" >/dev/null
mv -f "$atelier_work/finished.dmg" "$atelier_dmg"
echo "Atelier DMG volume icon applied."
