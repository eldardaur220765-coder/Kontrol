# Kontrol Parent for Android

Android parent-side companion for Kontrol Kids on Windows.

## Parent app 0.3.0
- Discovers Kontrol Kids computers on the current Wi-Fi LAN.
- Pairs to a selected PC using the six-digit code shown in the Windows Kids Settings screen.
- Requests the installed desktop application catalogue from the selected computer.
- Searches installed applications and sets or removes a daily limit for a selected program.
- Sets the overall daily computer limit.
- Reads the computer usage counter and per-application usage statistics from Kids.
- Stores the pairing token privately on the Android device for later reconnection.

## Network protocol
- UDP 43821: LAN discovery.
- TCP 43822: pairing, installed application inventory, status and limit updates.
- The first pairing uses a code shown on the Windows computer. Later calls require the random token returned by the PC.
- The TCP connection is limited to private IPv4 LAN addresses. It is not encrypted, so use a trusted private Wi-Fi network.

## Important
The catalogue contains desktop applications for which Windows can resolve an executable process name. Some Microsoft Store apps, special shell links or programs with no discoverable executable path may not appear. Kids must be running and allowed through Windows Firewall on private networks.

## Build
Build the APK with:

```bash
gradle :parent:assembleDebug
```

APK: `parent/build/outputs/apk/debug/parent-debug.apk`
