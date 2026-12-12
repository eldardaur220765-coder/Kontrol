# Kontrol

Android parental-control application. A single APK is installed on the child's phone; parent settings are protected by a PIN created during first-run setup.

## Implemented

- Kotlin + Jetpack Compose interface with a dark glass-inspired design.
- Parent PIN creation and verification. PIN is stored as a salted PBKDF2-HMAC-SHA256 hash.
- Initial setup wizard.
- Installed-app and game list.
- Per-app blocking after the parent explicitly enables the Kontrol Accessibility Service in Android settings.
- Per-app daily usage limits, enforced by the same user-enabled service while it remains enabled.
- Today's total foreground usage and per-app usage statistics through Android Usage Access.
- Local-only settings and usage counters; no activity history or app launches log is uploaded.

## Android permissions and limitations

- Usage statistics require granting **Usage Access** in Android settings.
- App blocking and daily limits require explicitly enabling the **Kontrol Accessibility Service**. Android users can disable that service in system settings; it is not tamper-proof parental supervision.
- Per-app network blocking is not implemented in the standard APK build. Android does not expose a normal app-level switch for that; it requires a VPN firewall or managed device-owner deployment.
- Strong app suspension and device-wide restrictions require Device Owner / managed-device provisioning.

## Build

GitHub Actions builds a debug APK and publishes it as the `ParentControl-debug` workflow artifact. The workflow downloads files using the GitHub API because this repository uses SHA-256 Git object IDs, which are incompatible with the stock Git checkout action in the current runner.
