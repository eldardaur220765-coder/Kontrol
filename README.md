# ParentControl

Android parental-control application. A single APK is installed on the child's phone; parent settings are protected by a PIN created during first-run setup.

## Current baseline

- Kotlin + Jetpack Compose
- First-run parent PIN creation and confirmation
- PIN verification before opening the control dashboard
- Glass-inspired dark interface
- Dashboard sections prepared for app controls, screen-time limits, and usage statistics

## Build

The GitHub Actions workflow builds a debug APK on pushes and pull requests.

## Android limitations

Usage statistics require the user to grant Usage Access in Android settings. Strong app restrictions depend on Android version, device policy mode, and system permissions; the app must not claim to enforce restrictions that Android does not permit.
