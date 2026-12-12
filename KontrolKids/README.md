# Kontrol Kids for Windows — 0.2.1

The Windows child-side companion for Kontrol.

## Current features
- Dark WPF desktop application.
- Daily active-use counter for the whole computer.
- Foreground application usage statistics.
- Overall daily computer limit and per-app daily limits.
- Enumeration of installed desktop applications from Windows uninstall registry entries and Start Menu shortcuts, where a launch executable can be resolved.
- LAN discovery for Kontrol Parent over UDP port 43821.
- Paired parent API over TCP port 43822:
  - one-time pairing using the six-digit code shown in Settings;
  - installed application catalogue;
  - daily PC and per-app limit updates;
  - usage and current limit status.
- Limits are stored locally under `%LOCALAPPDATA%\\KontrolKids\\state.json`.

## Pairing and network
1. Keep Kontrol Kids running on the Windows computer.
2. Open Settings and find **Код подключения родителя**.
3. In Kontrol Parent, select this computer and enter the six-digit code.
4. Allow Kontrol Kids through Windows Firewall on private networks if Windows asks.

Only private IPv4 LAN addresses are accepted by the TCP API. The pairing code is used once to issue a random parent token; subsequent requests require that token. The LAN transport is not encrypted, so use a trusted private Wi-Fi network.

## Limitations
- Monitoring and limit enforcement work while Kontrol Kids is running. This build is not yet a Windows service.
- Usage is estimated from the foreground window while recent keyboard/mouse activity is detected. No screenshots, keystrokes, window-title history, or web history are recorded.
- The application catalogue includes desktop programs for which an executable process name can be identified. Some Store apps or shortcuts without a resolvable executable may be absent.
- At an individual app limit, the active app receives a normal `WM_CLOSE` request. Apps can ignore that request or prompt to save work.
- When the overall computer limit is reached, Kontrol Kids calls the Windows `LockWorkStation` API to lock the current Windows session. If the user unlocks while the limit remains exhausted, the app requests the lock again.
- A normal desktop app is not tamper-proof. A user with Task Manager access, another Windows account, or administrator rights may close or remove it.

## Build
GitHub Actions publishes a self-contained Windows x64 executable as the `KontrolKids-Windows-x64` artifact. Local build requires the .NET 10 SDK:

```powershell
dotnet publish .\\KontrolKids\\KontrolKids.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o .\\publish\\KontrolKids
```
