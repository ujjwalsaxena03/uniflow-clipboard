#!/bin/bash
# Stops Uniflow Clipboard and removes it from this Mac, including the pairing code.
ID=com.ujjwal.copysync
launchctl bootout "gui/$(id -u)/$ID" 2>/dev/null
rm -f "${HOME:?}/Library/LaunchAgents/$ID.plist" "${HOME:?}/Library/Logs/CopySync.log" "${HOME:?}/Library/Logs/Uniflow Clipboard.log"
rm -rf "${HOME:?}/Applications/Uniflow Clipboard.app" "${HOME:?}/Applications/Copy Sync.app" "${HOME:?}/Library/Application Support/CopySync"
W="${HOME:?}/Library/Services/Send to Phone.workflow"   # only the one this app made
if plutil -extract CopySyncApp raw "$W/Contents/Info.plist" >/dev/null 2>&1; then rm -rf "$W"; fi
defaults delete $ID 2>/dev/null
echo "Uniflow Clipboard has been removed."
