#!/bin/sh
# Makes the macOS app icon (.icns) from a square PNG.  Usage: macos/make-icns.sh <png> <out.icns>
set -eu
set_dir=$(mktemp -d)/RedTV.iconset
mkdir -p "$set_dir"
for s in 16 32 128 256 512; do
    sips -z $s $s "$1" --out "$set_dir/icon_${s}x${s}.png" >/dev/null
    sips -z $((s * 2)) $((s * 2)) "$1" --out "$set_dir/icon_${s}x${s}@2x.png" >/dev/null
done
mkdir -p "$(dirname "$2")"
iconutil -c icns "$set_dir" -o "$2"
echo "icon: $2"
