# Kontrol

Parental-control project with an Android parent app and a Windows child app.

## Android application
The `app/` directory contains the Kotlin + Jetpack Compose Android application.

- Parent PIN creation and verification. PIN is stored as a salted PBKDF2-HMAC-SHA256 hash.
- Initial setup wizard.
- Installed-app and game list.
- Per-app blocking after the parent explicitly enables the Kontrol Accessibility Service in Android settings.
- Per-app daily usage limits, enforced by the same user-enabled service while it remains enabled.
- Today's total foreground usage and per-app usage statistics through Android Usage Access.
- Local-only settings and usage counters; no activity history or app launches log is uploaded.

### Android permissions and limitations
- Usage statistics require granting **Usage Access** in Android settings.
- App blocking and daily limits require explicitly enabling the **Kontrol Accessibility Service**. Android users can disable that service in system settings; it is not tamper-proof parental supervision.
- Per-app network blocking is not implemented in the standard APK build. Android does not expose a normal app-level switch for that; it requires a VPN firewall or managed device-owner deployment.
- Strong app suspension and device-wide restrictions require Device Owner / managed-device provisioning.

## Windows child application
The `KontrolKids/` directory contains the first Windows child-side application.

- Visible WPF desktop interface with remaining-time dashboard.
- Daily active-use counter and foreground application usage statistics.
- Parent-PIN-protected overall and per-app daily limits.
- Optional visible shortcut in the Windows Startup folder.
- Local JSON storage; the Windows app currently works offline.

The Windows version is a user-mode desktop app, not a tamper-proof system service. Its monitoring and limit handling work while the app is running. When a time limit is reached it sends the foreground app a normal close request; it does not force-kill processes or lock Windows. See `KontrolKids/README.md` for details.

## Build
- Android: GitHub Actions builds a debug APK as the `Kontrol-debug` artifact.
- Windows: GitHub Actions builds a self-contained Windows x64 executable as the `KontrolKids-Windows-x64` artifact.
