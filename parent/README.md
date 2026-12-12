# Kontrol Parent for Android

Android parent-side companion for Kontrol Kids on Windows.

## Parent app 0.2.0
- Scans the current Wi-Fi LAN for Kontrol Kids over UDP port 43821.
- Shows discovered Windows computer name, LAN IP, installation ID and app version.
- Provides parent-side screens for the PC daily limit, per-application limits and usage statistics.
- Stores limit settings as local drafts per selected computer. Drafts are clearly marked as not synchronized.
- Does not claim to apply limits or show usage values until the Windows Kids control protocol is implemented.

## Current integration boundary
The current Windows Kids build only responds to discovery requests. It does not yet expose an authenticated control connection, activity statistics, installed-app inventory or remote settings API. Those features must be added to Kids before Parent can synchronize drafts or display live values.

## Build
Build the APK with:

```bash
gradle :parent:assembleDebug
```

APK: `parent/build/outputs/apk/debug/parent-debug.apk`

The Windows app must be running, LAN discovery must be enabled in its settings, and Windows Firewall must permit the app on private networks.
