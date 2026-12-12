# Kontrol Parent for Android

Android parent-side companion for Kontrol Kids on Windows.

## Current MVP
- Scans the current Wi-Fi LAN for Kontrol Kids discovery beacons over UDP port 43821.
- Shows discovered Windows computer name, LAN IP, installation ID and app version.
- Uses a visible user-initiated scan; no background scanning or hidden monitoring.
- Discovery only. Pairing, authenticated sessions, statistics and remote settings are not implemented yet.

## Build
Build the APK with:

```bash
./gradlew :parent:assembleDebug
```

APK: `parent/build/outputs/apk/debug/parent-debug.apk`

The Windows app must be running, LAN discovery must be enabled in its settings, and Windows Firewall must permit the app on private networks.
