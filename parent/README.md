# Kontrol Parent for Android

Android parent-side companion for Kontrol Kids on Windows.

## Parent app 0.3.0
- Scans the current Wi-Fi LAN for Kontrol Kids over UDP port 43821.
- Shows discovered Windows computer name, LAN IP, installation ID and app version.
- Requests the Windows installed-application catalogue over TCP port 43822.
- Displays program name, publisher and the resolved Windows process name where available.
- Lets the parent choose an installed program and save an app time-limit draft associated with its process.
- Saves the overall computer limit and per-app limit drafts locally on this Android device, per selected PC.
- Clearly labels drafts as not synchronized. It does not claim that changes were applied to Windows.

## Current integration boundary
The current Windows inventory endpoint is read-only. Remote setting changes, live usage values and computer countdown are not yet synchronized. A separate authenticated pairing/control protocol must be added before those features are enabled.

Some Windows uninstall entries do not expose an executable path. Those apps remain visible in the list but cannot be selected for a process-based time limit until an executable can be resolved.

## Build
```bash
gradle :parent:assembleDebug
```

APK: `parent/build/outputs/apk/debug/parent-debug.apk`
