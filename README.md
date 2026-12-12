# Kontrol

Parental-control project with two applications:

- **Kontrol Kids (Windows):** visible child-side app. Windows source lives in the `windows-kids-mvp` branch under `KontrolKids/`.
- **Kontrol Parent (Android):** parent-side companion app. The Android project is in `app/`.

## Kontrol Parent — Android 0.2.1

- Parent PIN protected by PBKDF2-HMAC-SHA256 with a random salt.
- Dark Compose interface with Computers and Settings tabs.
- Manual local Wi-Fi discovery of Kontrol Kids computers using a directed UDP broadcast.
- Discovery responses are accepted only when they echo the current random scan nonce and protocol version.
- Only minimal device information is shown: computer name, local IP address, and child app version.
- Search runs only after the parent taps the search button. No external server or cloud account is used.
- The app does not connect to, control, or change settings on a found computer during discovery.

### LAN discovery protocol v1

The parent sends a UDP datagram to the local subnet broadcast address on port `43821`:

```json
{"type":"kontrol_discover","protocolVersion":1,"nonce":"<random-uuid>","client":"Kontrol Parent"}
```

A compatible Windows Kontrol Kids instance replies to the sender's UDP source address and port with:

```json
{"type":"kontrol_kids","protocolVersion":1,"nonce":"<same-uuid>","deviceId":"<stable-install-id>","deviceName":"<computer-name>","appVersion":"0.1.0"}
```

The Windows discovery responder will be included in the next Windows client update. Until that update is installed, this Android build can perform the search but the current Windows 0.1.0 build does not yet answer discovery packets.

### Android local-network permission

This build targets Android SDK 35. Android's current documentation states that the new `ACCESS_LOCAL_NETWORK` runtime permission is required for apps targeting API 37 or higher; when we raise the target SDK to 37, this app must declare and request it before sending or receiving LAN packets.

## Build

GitHub Actions builds a debug APK as the `Kontrol-Parent-debug` artifact.
