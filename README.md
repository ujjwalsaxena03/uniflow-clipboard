<img src="docs/icon.png" width="96" alt="Uniflow Clipboard icon: an Android phone and a MacBook with a Wi-Fi signal">

<!-- change the version and date with each release, together with the date in both apps. They are part of the title so that they sit above its line -->
# Uniflow Clipboard<br><sub><sub><sup>[v1.0.5 ↗](https://github.com/ujjwalsaxena03/uniflow-clipboard/releases/latest) • last updated: 03 Jan, 2027 • private and encrypted</sup></sub></sub>

**Copy and paste text, images, files between your Android and Mac.**

Copy on one device and paste on the other, with nothing to tap in between. Private and encrypted: data goes directly between your two devices and is never stored on a server. Both need to be on the same Wi-Fi or on your phone's hotspot. Without either, you can still copy texts over Bluetooth.

![Uniflow Clipboard on Android, in light and dark mode, and on the Mac](docs/screenshots.png)

## Download
- **Mac:** [Uniflow-Clipboard-Mac.dmg](https://github.com/ujjwalsaxena03/uniflow-clipboard/releases/latest/download/Uniflow-Clipboard-Mac.dmg) (macOS 13 or newer, Apple and Intel)
- **Android:** [uniflow-clipboard.apk](https://github.com/ujjwalsaxena03/uniflow-clipboard/releases/latest/download/uniflow-clipboard.apk) (Android 10 or newer, 13 or newer works best)
- **Guide:** [How-to-install.txt](https://github.com/ujjwalsaxena03/uniflow-clipboard/releases/latest/download/How-to-install.txt) (the steps below, in a short file you can send to someone)

Tested on a real Google Pixel 11 and Macbook Air M2: text, images and files all work in both directions over Wi-Fi, and text works over Bluetooth. Other phone brands and Intel Macs haven't been tried yet, so please [open an issue](https://github.com/ujjwalsaxena03/uniflow-clipboard/issues) if something doesn't work on yours.

## Set up
1. **Mac:** open `Uniflow-Clipboard-Mac.dmg`, drag the app into Applications and open it from there. macOS blocks it the first time: click **Done**, then go to **System Settings → Privacy & Security**, scroll down, click **Open Anyway** and enter your Mac password. The Uniflow Clipboard window opens and waits for your phone. Click **Allow** if macOS asks about the local network, the clipboard or incoming connections. Without these it can't connect or copy.
2. **Phone:** open `uniflow-clipboard.apk` and install it. Allow installing from that source if asked.

   **If Play Protect blocks it** ("App blocked to protect your device"): it does this to apps from outside the Play Store that use Accessibility. To install it:
   - Open the **Play Store**, tap your profile picture → **Play Protect** → the gear at the top → turn off **Scan apps with Play Protect**.
   - Install the APK again.
   - Go back and **turn Play Protect on again**. It protects your phone from harmful apps, so don't leave it off.
3. **Pair:** in the phone app, tap **Connect to my Mac**. Both screens show the same number. Tap **Yes, it matches** on the phone and click **Connect** on the Mac.
4. **Two permissions:** the phone app then shows one step at a time.
   - **Accessibility** lets it notice when you copy. If Android says it's a restricted setting, open **App settings → ⋮ → Allow restricted settings**, then try again.
   - **Background** keeps the connection open when the app is closed.

The phone app says **Connected** when it's ready.

The Mac app lives in the menu bar, and its icon also shows in the Dock while its window is open. To keep it in the Dock, right-click that icon and choose **Options → Keep in Dock**. Closing the window is fine, but **Quit** stops copying until you open the app again.

To pair again later, click the Uniflow icon in the Mac's menu bar → **Pair a Phone**, then tap **Connect to a different Mac** or **Connect again** in the phone app.

## Without Wi-Fi: Bluetooth
Uniflow can use Bluetooth when there's no Wi-Fi or hotspot, like on a flight. It only works for texts. Images and files still need Wi-Fi or a hotspot. The phone needs Android 12 or newer.

**Set it up once, while both are on Wi-Fi:**
1. In the phone app, tap **Set up Bluetooth**, or **Set up now** under **Use Bluetooth when Wi-Fi isn't available**. Tap **Allow** when Android asks about nearby devices.
2. Click **Allow** on the Mac when it asks about Bluetooth.
3. The phone says "You're all set. You can now copy texts without Wi-Fi."

After that it switches by itself: Wi-Fi is always tried first, and both apps say **Connected over Bluetooth** when that's in use. Keep Bluetooth on, and the Mac awake and nearby. You don't need to pair them in the Bluetooth settings.

If you have no Wi-Fi the first time, turn on the same switch in the Mac window too. This still needs the two to have been paired in Uniflow before.

## Sending files

- **Phone to Mac:** tap **Share → Uniflow Clipboard** in any app. You can see the progress and cancel while it sends. This works even when Accessibility is off.
- **Mac to phone:** turn on **Send files to phone** in the Mac window (it's off at first). Then right-click files in Finder → **Send to Phone** (it may be under **Quick Actions** or **Services**), or drag files onto the Uniflow icon in the menu bar.

Files are saved in the other device's Downloads folder. The Mac shows a notification when one arrives: click **Allow** when macOS asks, the first time. The phone does too if you turn on **Tell me when a file arrives**. Folders arrive on the phone as a zip. To open an APK by tapping its notification, allow Uniflow to install apps when Android asks, or tap **Show in Downloads** and open it from there. If **Send to Phone** is missing, look in System Settings → Keyboard → Keyboard Shortcuts → Services → Files and Folders.

## Updating
The apps don't update by themselves, so download the latest files from the links above. Your pairing is kept.

1. **Mac:** quit Uniflow from its menu bar icon, then drag the new app into Applications and replace the old one. macOS may ask for **Open Anyway** again.
2. **Phone:** open the new APK and tap **Update**.

Your version is at the bottom of both apps. What changed in each one is on the [releases page](https://github.com/ujjwalsaxena03/uniflow-clipboard/releases).

## Good to know
- **Reconnecting:** this is automatic, but can take up to a minute after the Mac app was closed or the network changed. Opening the phone app makes it quicker.
- **Different networks:** nothing syncs until both are on the same one, unless Bluetooth is set up. The latest copy is then sent automatically.
- **Public Wi-Fi:** many of these networks stop devices from reaching each other. Use the hotspot instead, or Bluetooth for texts.
- **Passwords:** text that an app marks as private is not sent. Not every app marks it.
- **Limits:** about 400,000 characters of English (fewer for Hindi or emoji), and images up to 50 MB. Files have no set limit.
- **Copied photos:** the newest photo from your phone is also kept as a private file on the Mac while it's on the clipboard, so websites get the original and not a much larger copy. It's deleted about 10 minutes after you copy something else.
- **Copied image files:** copying an image file in Finder does not sync. Open the image and copy it from there.
- **The paste message:** Android may say "Uniflow Clipboard pasted from your clipboard" after a copy. Turning off **Show clipboard access** in the phone's privacy settings hides it for every app.
- **Advanced Protection:** if this is on in Android 17, the app cannot notice copies.
- **The pairing code is a password.** Tap-to-pair sends it encrypted. Anyone who has it on your network can read and change what you copy.
- **Logs:** the phone app's **Recent activity** (today only) and `~/Library/Logs/Uniflow Clipboard.log` on the Mac. Neither contains your text.

The Mac app starts when you log in. Change that from the Uniflow icon → **Open at login**.

To remove it, turn off **Send files to phone** and **Open at login** in the Mac app, quit it and move it to the Trash. Uninstall the app on the phone. If you used `install.sh`, run `uninstall.sh` instead.

## Building it yourself
Nothing here needs Xcode or Gradle.

**Mac:** `./install.sh` builds the Mac app and installs it. `./package-mac.sh` creates `Uniflow-Clipboard-Mac.dmg`. Both need Apple's command line tools (`xcode-select --install`).

**Android:** `JAVA_HOME=<a JDK 17> ./android/build.sh` creates `build/uniflow-clipboard.apk`. It needs Android SDK platform 34 and build-tools 35.0.0. Your build is signed with a new key of your own, kept in `build/debug.keystore`, so it can't install over the downloaded app: uninstall that first.

## How it stays private
The Accessibility permission technically lets an Android app see what's on the screen. Uniflow uses it only to notice that you copied something, and never saves or sends your screen. It asks for no access to your photos, contacts, messages, camera, microphone or location.

Two more permissions stay off until you allow them:
- **Nearby devices**, only to reach your Mac over Bluetooth. It is not used to find your location.
- **Install unknown apps**, only to open an APK you sent from your Mac when you tap its notification. Android still asks you before every install.

Everything between the devices, over Wi-Fi or Bluetooth, is encrypted with AES-256-GCM, using a pairing code created on your Mac. Tap-to-pair passes that code over an encrypted exchange (ECDH P-256), and the 6-digit number on both screens shows that nobody is in between. The design has not been independently audited.

## Credits
The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the [Creative Commons 3.0 Attribution License](https://creativecommons.org/licenses/by/3.0/). Android is a trademark of Google LLC. Apple, the Apple logo, Mac and macOS are trademarks of Apple Inc. This project is not made or endorsed by Google or Apple.

Built by [Ujjwal](https://ujjwalsaxena.com)
