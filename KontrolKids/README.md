# Kontrol Kids for Windows — 0.1.1

The Windows child-side companion for Kontrol.

## Features
- Dark WPF desktop interface.
- Daily active-use counter for the computer.
- Foreground application usage statistics (process name and time).
- Configurable overall daily limit and per-app daily limits.
- Parent mode protected by a PIN stored as a salted PBKDF2-HMAC-SHA256 hash.
- Optional visible Windows Startup-folder shortcut.
- Local JSON storage under `%LOCALAPPDATA%\\KontrolKids\\state.json`.
- At a limit, the active app receives a normal `WM_CLOSE` request. No process is force-killed.

## Limitations
- Monitoring and limit handling work while Kontrol Kids is running. The startup option starts the visible app at user sign-in; this is not a Windows service.
- Usage is estimated from the foreground window while recent keyboard/mouse activity is detected. No screenshots, keystrokes, window-title history, or web history are recorded.
- Apps appear in the limits list after first use while Kontrol Kids is running.
- A normal desktop app is not tamper-proof. A user with Task Manager access, another Windows account, or administrator rights may close or remove it.
- A `WM_CLOSE` request asks the target app to close normally so it can prompt to save work. Apps can ignore that request.
- The overall limit requests normal closure of the current non-system foreground app after the limit is reached; it does not lock Windows or sign the user out.
- LAN pairing and remote control from the Android parent app will be added later. This version works offline.

## Build
GitHub Actions publishes a self-contained Windows x64 executable as the `KontrolKids-Windows-x64` artifact. Local build requires the .NET 10 SDK:

```powershell
dotnet publish .\KontrolKids\KontrolKids.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o .\publish\KontrolKids
```


## Local network discovery

The child app can be found by Kontrol Parent on the same local network while the Windows app is running and the visible setting **Allow Kontrol Parent to find this computer** is enabled.

- The Windows client listens for discovery datagrams on UDP port 43821.
- It answers only valid `kontrol_discover` requests with the matching protocol version and scan nonce.
- The response contains a stable random installation ID, the Windows computer name, and app version.
- It does not expose usage statistics, accept remote commands, or create a remote-control session.
- The setting can be disabled in the child app's visible Settings tab. Windows Firewall may ask to allow the app on private networks.


## Version 0.2.0 — parent LAN inventory
- Adds a Windows installed-application catalogue using Windows uninstall registry entries and Start Menu shortcuts.
- Resolves a launch process name for entries where an executable path can be identified.
- Exposes a read-only TCP inventory endpoint on private LAN port 43822 for Kontrol Parent.
- The endpoint accepts only `get_installed_apps`; it does not accept remote commands or modify limits.
