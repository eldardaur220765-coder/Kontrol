using Microsoft.Win32;
using System.IO;
using System.Runtime.InteropServices;

namespace KontrolKids;

public sealed record InstalledAppInfo(
    string Id,
    string Name,
    string ProcessName,
    string Publisher,
    string Version
);

internal static class InstalledAppCatalog
{
    private static readonly string UninstallPath = @"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall";

    public static IReadOnlyList<InstalledAppInfo> GetInstalledApps()
    {
        var shortcutTargets = ReadStartMenuShortcuts();
        var byId = new Dictionary<string, InstalledAppInfo>(StringComparer.OrdinalIgnoreCase);

        foreach (var hive in new[] { RegistryHive.LocalMachine, RegistryHive.CurrentUser })
        {
            foreach (var view in new[] { RegistryView.Registry64, RegistryView.Registry32 })
            {
                try
                {
                    using var baseKey = RegistryKey.OpenBaseKey(hive, view);
                    using var uninstallKey = baseKey.OpenSubKey(UninstallPath);
                    if (uninstallKey is null) continue;

                    foreach (var subKeyName in uninstallKey.GetSubKeyNames())
                    {
                        try
                        {
                            using var appKey = uninstallKey.OpenSubKey(subKeyName);
                            if (appKey is null) continue;

                            var name = ReadString(appKey, "DisplayName");
                            if (string.IsNullOrWhiteSpace(name)) continue;
                            if (ReadDword(appKey, "SystemComponent") == 1) continue;
                            if (!string.IsNullOrWhiteSpace(ReadString(appKey, "ParentKeyName"))) continue;
                            var releaseType = ReadString(appKey, "ReleaseType");
                            if (!string.IsNullOrWhiteSpace(releaseType)) continue;

                            var publisher = ReadString(appKey, "Publisher") ?? "";
                            var version = ReadString(appKey, "DisplayVersion") ?? "";
                            var executable = ResolveExecutable(
                                ReadString(appKey, "DisplayIcon"),
                                ReadString(appKey, "InstallLocation"),
                                name,
                                shortcutTargets);
                            var processName = executable is null
                                ? ""
                                : Path.GetFileNameWithoutExtension(executable);

                            var id = Normalize(name) + "|" + Normalize(publisher);
                            if (string.IsNullOrWhiteSpace(id) || id == "|") id = Normalize(subKeyName);
                            if (!byId.ContainsKey(id))
                                byId[id] = new InstalledAppInfo(id, name.Trim(), processName, publisher, version);
                        }
                        catch { /* An individual uninstall entry can be malformed or inaccessible. */ }
                    }
                }
                catch { /* Registry view may be unavailable on this Windows installation. */ }
            }
        }

        // Include Start Menu applications which do not register an Uninstall entry.
        var knownProcesses = new HashSet<string>(
            byId.Values.Where(app => !string.IsNullOrWhiteSpace(app.ProcessName)).Select(app => app.ProcessName),
            StringComparer.OrdinalIgnoreCase);
        foreach (var item in shortcutTargets)
        {
            var processName = Path.GetFileNameWithoutExtension(item.Value);
            if (string.IsNullOrWhiteSpace(processName) || IsWindowsComponent(processName)) continue;
            if (!knownProcesses.Add(processName)) continue;
            var id = "shortcut|" + Normalize(item.Key);
            byId.TryAdd(id, new InstalledAppInfo(id, item.Key, processName, "", ""));
        }

        return byId.Values
            .OrderBy(app => app.Name, StringComparer.CurrentCultureIgnoreCase)
            .Take(1000)
            .ToArray();
    }

    private static Dictionary<string, string> ReadStartMenuShortcuts()
    {
        var result = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var roots = new[]
        {
            Environment.GetFolderPath(Environment.SpecialFolder.CommonStartMenu),
            Environment.GetFolderPath(Environment.SpecialFolder.StartMenu)
        }.Where(Directory.Exists).Distinct(StringComparer.OrdinalIgnoreCase);

        foreach (var root in roots)
        {
            string[] shortcuts;
            try { shortcuts = Directory.EnumerateFiles(root, "*.lnk", SearchOption.AllDirectories).Take(2500).ToArray(); }
            catch { continue; }

            foreach (var shortcutPath in shortcuts)
            {
                object? shell = null;
                object? shortcut = null;
                try
                {
                    var shellType = Type.GetTypeFromProgID("WScript.Shell");
                    if (shellType is null) break;
                    shell = Activator.CreateInstance(shellType);
                    if (shell is null) break;
                    dynamic dynamicShell = shell;
                    shortcut = dynamicShell.CreateShortcut(shortcutPath);
                    dynamic dynamicShortcut = shortcut;
                    var target = (string?)dynamicShortcut.TargetPath;
                    if (string.IsNullOrWhiteSpace(target) || !File.Exists(target)) continue;
                    var name = Path.GetFileNameWithoutExtension(shortcutPath);
                    result.TryAdd(name, target);
                }
                catch { }
                finally
                {
                    if (shortcut is not null && Marshal.IsComObject(shortcut))
                        Marshal.FinalReleaseComObject(shortcut);
                    if (shell is not null && Marshal.IsComObject(shell))
                        Marshal.FinalReleaseComObject(shell);
                }
            }
        }
        return result;
    }

    private static string? ResolveExecutable(
        string? displayIcon,
        string? installLocation,
        string displayName,
        IReadOnlyDictionary<string, string> shortcutTargets)
    {
        var iconPath = ExtractExecutablePath(displayIcon);
        if (iconPath is not null && File.Exists(iconPath)) return iconPath;

        var normalizedName = Normalize(displayName);
        var exact = shortcutTargets.FirstOrDefault(item =>
            Normalize(item.Key).Equals(normalizedName, StringComparison.OrdinalIgnoreCase));
        if (!string.IsNullOrWhiteSpace(exact.Value) && File.Exists(exact.Value)) return exact.Value;

        var closeMatch = shortcutTargets
            .Where(item =>
            {
                var key = Normalize(item.Key);
                return key.Length >= 4 &&
                    (normalizedName.Contains(key, StringComparison.OrdinalIgnoreCase) ||
                     key.Contains(normalizedName, StringComparison.OrdinalIgnoreCase));
            })
            .Select(item => item.Value)
            .FirstOrDefault(File.Exists);
        if (closeMatch is not null) return closeMatch;

        if (!string.IsNullOrWhiteSpace(installLocation) && Directory.Exists(installLocation))
        {
            var directoryName = Path.GetFileName(installLocation.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar));
            var candidate = Path.Combine(installLocation, directoryName + ".exe");
            if (File.Exists(candidate)) return candidate;
        }
        return null;
    }

    private static string? ExtractExecutablePath(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        var value = Environment.ExpandEnvironmentVariables(raw.Trim());
        if (value.StartsWith('"'))
        {
            var endQuote = value.IndexOf('"', 1);
            if (endQuote > 1) value = value[1..endQuote];
        }
        else
        {
            var comma = value.LastIndexOf(',');
            if (comma > 0) value = value[..comma];
            value = value.Trim();
            if (!File.Exists(value))
            {
                var exeEnd = value.IndexOf(".exe", StringComparison.OrdinalIgnoreCase);
                if (exeEnd >= 0) value = value[..(exeEnd + 4)];
            }
        }
        value = value.Trim().Trim('"');
        return value.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) ? value : null;
    }

    private static string Normalize(string value) =>
        new(value.Where(char.IsLetterOrDigit).Select(char.ToLowerInvariant).ToArray());

    private static string? ReadString(RegistryKey key, string name) =>
        key.GetValue(name) is string text ? text : null;

    private static int ReadDword(RegistryKey key, string name)
    {
        try { return Convert.ToInt32(key.GetValue(name) ?? 0); }
        catch { return 0; }
    }

    private static bool IsWindowsComponent(string name) =>
        new[] { "explorer", "dwm", "winlogon", "csrss", "services", "lsass", "smss", "fontdrvhost", "sihost", "taskhostw" }
            .Contains(name, StringComparer.OrdinalIgnoreCase);
}
