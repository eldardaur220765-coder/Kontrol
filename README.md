# Kontrol

Parental-control project with an Android parent app and a Windows child app.

## Android application
The `app/` directory contains the Kotlin + Jetpack Compose Android application.

- LAN discovery of the Windows child computer.
- Six-digit initial pairing with Kontrol Kids.
- Overview with the remaining PC time and overall daily limit.
- Installed desktop app catalogue with search and per-app limit management.
- Today's overall computer usage and per-app usage statistics.
- Limits are sent to the Windows computer and enforced locally while Kontrol Kids is running.

### Android permissions and limitations
- Usage statistics require granting **Usage Access** in Android settings.
- App blocking and daily limits require explicitly enabling the **Kontrol Accessibility Service**. Android users can disable that service in system settings; it is not tamper-proof parental supervision.
- Per-app network blocking is not implemented in the standard APK build. Android does not expose a normal app-level switch for that; it requires a VPN firewall or managed device-owner deployment.
- Strong app suspension and device-wide restrictions require Device Owner / managed-device provisioning.

## Windows child application
The `KontrolKids/` directory contains the Windows child-side application.

- Two child-facing tabs: **Лимиты** and **Код**.
- A large PC countdown card, followed by only the apps that have a limit assigned by the parent.
- Per-app remaining time or an **«Время вышло»** status.
- A six-digit pairing code with a copy action.
- Parent-managed limits; no limit editing or parent settings are exposed in the Kids interface.
- Windows session locking when the overall PC limit is reached.

The Windows version is a user-mode desktop app, not a tamper-proof system service. Monitoring and limit enforcement work while the app is running. See `KontrolKids/README.md` for details.

## Build
- Android: GitHub Actions builds a debug APK as the `Kontrol-debug` artifact.
- Windows: GitHub Actions builds a self-contained Windows x64 executable as the `KontrolKids-Windows-x64` artifact.
