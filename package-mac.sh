#!/bin/bash
# Builds Uniflow-Clipboard-Mac.dmg: the app for Apple and Intel Macs, ready to drag to Applications.
set -euo pipefail
cd "$(dirname "$0")"
O=build/dmg; rm -rf "$O"; APP="$O/Uniflow Clipboard.app"; mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
for a in arm64 x86_64; do swiftc -target $a-apple-macos13.0 -O mac/*.swift -module-name Uniflow -o "build/uniflow-$a" & P="${P:-} $!"; done
for p in $P; do wait "$p"; done
lipo -create build/uniflow-arm64 build/uniflow-x86_64 -output "$APP/Contents/MacOS/Uniflow Clipboard"
strip -x "$APP/Contents/MacOS/Uniflow Clipboard"
cp mac/icon.icns "$APP/Contents/Resources/"; cp mac/Info.plist "$APP/Contents/"
codesign --force --sign - "$APP"
ln -s /Applications "$O/Applications"
hdiutil create -quiet -ov -volname "Uniflow Clipboard" -srcfolder "$O" -format UDZO Uniflow-Clipboard-Mac.dmg
echo "Built Uniflow-Clipboard-Mac.dmg"
