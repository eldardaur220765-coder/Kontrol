# Kontrol Kids for Windows — 0.3.0

The Windows child-side companion for Kontrol.

## Child interface
- Two tabs only: **Лимиты** and **Код**.
- The **Лимиты** tab shows the remaining time before the overall PC limit is reached in the largest card.
- Below it, only applications with a daily limit assigned by the parent are displayed.
- Each limited application shows its remaining time or **«Время вышло»** after its limit is exhausted.
- Apps without a parent-assigned limit are not shown.
- The **Код** tab shows the six-digit parent-pairing code and provides a copy button.
- Children cannot edit limits or access parent settings from the Kids interface. All limit changes are made from Kontrol Parent.

## Monitoring and limits
- Daily active-use counter for the whole computer.
- Foreground application usage statistics.
- Overall daily PC limit and per-app daily limits, managed remotely by Kontrol Parent.
- When the overall computer limit is reached, Kontrol Kids calls the Windows `LockWorkStation` API to lock the current Windows session. If the user unlocks while the limit remains exhausted, the app requests the lock again.
- At an individual app limit, the active app receives a normal `WM_CLOSE` request. Apps can ignore that request or prompt to save work.
- Limits and usage are stored locally under `%LOCALAPPDATA%\\KontrolKids\\state.json`.

## Pairing and network
1. Keep Kontrol Kids running on the Windows computer.
2. Open the **Код** tab and copy the six-digit pairing code.
3. In Kontrol Parent, select this computer and enter the code.
4. Allow Kontrol Kids through Windows Firewall on private networks if Windows asks.

LAN discovery uses UDP port 43821. The paired parent API uses TCP port 43822. Only private IPv4 LAN addresses are accepted. The pairing code is used to issue a random parent token; subsequent requests require that token. The LAN transport is not encrypted, so use a trusted private Wi-Fi network.

## Limitations
- Monitoring and limit enforcement work while Kontrol Kids is running. This build is not yet a Windows service.
- Usage is estimated from the foreground window while recent keyboard/mouse activity is detected. No screenshots, keystrokes, window-title history, or web history are recorded.
- The application catalogue includes desktop programs for which an executable process name can be identified. Some Store apps or shortcuts without a resolvable executable may be absent.
- A normal desktop app is not tamper-proof. A user with Task Manager access, another Windows account, or administrator rights may close or remove it.

## Build
GitHub Actions publishes a self-contained Windows x64 executable as the `KontrolKids-Windows-x64` artifact. Local build requires the .NET 10 SDK:

```powershell
dotnet publish .\\KontrolKids\\KontrolKids.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o .\\publish\\KontrolKids
```
