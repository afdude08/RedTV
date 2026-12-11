#!/bin/sh
# Signs the built RedTV.app ad hoc, as one piece, and packs it in a .dmg with a link to Applications.
# Run from the repository root after `gradlew :app:createDistributable`. Prints the .dmg's path.
#
# Not signed with an Apple Developer ID (nor notarized): macOS asks once whether to open it
# (System Settings > Privacy & Security > Open Anyway). Signing the whole app the same way matters: an app whose
# signature doesn't cover all of its files is called "damaged" by macOS, with no way to open it.
set -eu
app=app/build/compose/binaries/main/app/RedTV.app
out=app/build/dmg
[ -d "$app" ] || { echo "$app is missing: run gradlew :app:createDistributable first" >&2; exit 1; }

xattr -cr "$app"
codesign --force --deep --sign - "$app"
codesign --verify --deep --strict "$app"

version=$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "$app/Contents/Info.plist")
arch=$(uname -m); [ "$arch" = x86_64 ] && arch=Intel # the name people see: RedTV-<version>-Intel.dmg
stage=$(mktemp -d)/RedTV
mkdir -p "$stage" "$out"
cp -R "$app" "$stage/"
ln -s /Applications "$stage/Applications"
dmg="$out/RedTV-$version-$arch.dmg"
rm -f "$dmg"
hdiutil create -quiet -volname RedTV -srcfolder "$stage" -fs HFS+ -format UDZO "$dmg"
echo "$dmg"
