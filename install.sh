#!/bin/bash
# Installs Uniflow Clipboard for Mac in ~/Applications and starts it at login. No password needed.
set -euo pipefail
cd "$(dirname "$0")"
APP="$HOME/Applications/Uniflow Clipboard.app"; ID=com.ujjwal.copysync; PLIST="$HOME/Library/LaunchAgents/$ID.plist"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources" "$HOME/Library/LaunchAgents" "$HOME/Library/Logs"
if [ -z "${NO_START:-}" ]; then launchctl bootout "gui/$(id -u)/$ID" 2>/dev/null || true; fi
echo "Building…"
# without a target, some compilers mark the app as needing a newer macOS than this one
swiftc -target "$(uname -m)-apple-macos13.0" -O mac/*.swift -o "$APP/Contents/MacOS/Uniflow Clipboard"
cp mac/icon.icns "$APP/Contents/Resources/icon.icns"
rm -rf "${HOME:?}/Applications/Copy Sync.app"   # this app under its first name
cp mac/Info.plist "$APP/Contents/Info.plist"
codesign --force --sign - "$APP"
cat > "$PLIST" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$ID</string>
  <key>ProgramArguments</key><array><string>$APP/Contents/MacOS/Uniflow Clipboard</string></array>
  <key>AssociatedBundleIdentifiers</key><string>$ID</string>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict>
  <key>ProcessType</key><string>Interactive</string>
  <key>StandardOutPath</key><string>$HOME/Library/Logs/Uniflow Clipboard.log</string>
  <key>StandardErrorPath</key><string>$HOME/Library/Logs/Uniflow Clipboard.log</string>
</dict></plist>
P
if [ -n "${NO_START:-}" ]; then exit; fi
for _ in 1 2 3 4 5; do launchctl bootstrap "gui/$(id -u)" "$PLIST" 2>/dev/null && break; sleep 1; done
echo
echo "Uniflow Clipboard is running. Look for the Uniflow icon in the menu bar."
echo "If its window is open, follow it to pair your phone."
