using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;

namespace KontrolKids;

internal static class Program
{
    [STAThread]
    public static void Main()
    {
        var app = new Application { ShutdownMode = ShutdownMode.OnMainWindowClose };
        app.Run(new MainWindow());
    }
}

public sealed class MainWindow : Window
{
    private const uint WmClose = 0x0010;
    private const int ActiveInputThresholdMs = 60_000;
    private static readonly Brush WindowBrush = BrushFrom("#0B1020");
    private static readonly Brush PanelBrush = BrushFrom("#121A2B");
    private static readonly Brush AccentBrush = BrushFrom("#70D6C5");
    private static readonly Brush TextBrush = BrushFrom("#F2F5FA");
    private static readonly Brush MutedBrush = BrushFrom("#9AA8BD");
    private static readonly Brush LineBrush = BrushFrom("#29364D");

    private readonly string _dataDirectory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "KontrolKids");
    private readonly string _statePath;
    private readonly DispatcherTimer _timer;
    private readonly Dictionary<int, DateTime> _lastCloseRequest = new();
    private readonly Dictionary<string, AppLimitVisual> _appLimitVisuals = new(StringComparer.OrdinalIgnoreCase);
    private LocalState _state;
    private DateTime _lastSave = DateTime.MinValue;
    private DateTime _lastWorkstationLockRequest = DateTime.MinValue;
    private bool _showingNoAppLimits;

    private TextBlock _remaining = null!;
    private TextBlock _used = null!;
    private TextBlock _status = null!;
    private TextBlock _footer = null!;
    private TextBlock _pairingCode = null!;
    private StackPanel _appLimitList = null!;

    private LanDiscoveryResponder _discoveryResponder = null!;
    private ParentInventoryServer _inventoryServer = null!;

    public MainWindow()
    {
        _statePath = Path.Combine(_dataDirectory, "state.json");
        _state = LoadState();
        if (string.IsNullOrWhiteSpace(_state.ParentPairingCode))
        {
            _state.ParentPairingCode = RandomNumberGenerator.GetInt32(100_000, 1_000_000).ToString();
            SaveState();
        }
        _state.LanDiscoveryEnabled = true;
        SaveState();
        _discoveryResponder = new LanDiscoveryResponder(_state.DeviceId);
        _inventoryServer = new ParentInventoryServer(
            _state.DeviceId,
            InstalledAppCatalog.GetInstalledApps,
            () => _state.ParentPairingCode,
            () => _state.ParentApiToken,
            token => Dispatcher.Invoke(() => { _state.ParentApiToken = token; SaveState(); }),
            () => Dispatcher.Invoke(() => GetRemoteStatus()),
            (overall, apps) => Dispatcher.Invoke(() => ApplyRemoteLimits(overall, apps)));
        Title = "Kontrol Kids";
        Width = 860;
        Height = 760;
        MinWidth = 640;
        MinHeight = 580;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Background = WindowBrush;
        Foreground = TextBrush;
        FontFamily = new FontFamily("Segoe UI");
        Content = BuildInterface();

        RefreshAppLimits();
        RefreshDashboard();
        _initializing = false;

        _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _timer.Tick += (_, _) => Tick();
        _timer.Start();
        if (!_discoveryResponder.Start(out var discoveryError))
            _footer.Text = "Поиск по локальной сети недоступен: " + discoveryError;
        if (!_inventoryServer.Start(out var inventoryError))
            _footer.Text = "Подключение Kontrol Parent недоступно: " + inventoryError;
        Closed += (_, _) => { _timer.Stop(); _discoveryResponder.Dispose(); _inventoryServer.Dispose(); SaveState(); };
    }

    private UIElement BuildInterface()
    {
        var root = new Grid { Margin = new Thickness(22) };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(16) });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var brand = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        brand.Children.Add(new Border
        {
            Width = 46,
            Height = 46,
            CornerRadius = new CornerRadius(14),
            Background = BrushFrom("#203D4B"),
            Child = new TextBlock
            {
                Text = "K",
                Foreground = AccentBrush,
                FontSize = 27,
                FontWeight = FontWeights.Bold,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            }
        });
        var brandText = new StackPanel { Margin = new Thickness(14, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center };
        brandText.Children.Add(Txt("Kontrol Kids", 23, TextBrush, FontWeights.Bold));
        brandText.Children.Add(Txt("Твоё время за компьютером", 12, MutedBrush));
        brand.Children.Add(brandText);

        var header = Card(brand, 18, new Thickness(19, 14, 19, 14));
        Grid.SetRow(header, 0);
        root.Children.Add(header);

        var tabs = new TabControl
        {
            Background = Brushes.Transparent,
            BorderThickness = new Thickness(0),
            Padding = new Thickness(0)
        };
        tabs.Items.Add(new TabItem { Header = "Лимиты", Content = BuildLimitsTab() });
        tabs.Items.Add(new TabItem { Header = "Код", Content = BuildCodeTab() });
        StyleTabs(tabs);
        Grid.SetRow(tabs, 2);
        root.Children.Add(tabs);

        var footerDock = new DockPanel();
        footerDock.Children.Add(Txt("Kontrol Kids · 0.3.0", 11, MutedBrush, dock: Dock.Right));
        _footer = Txt("Лимиты задаются родителем через Kontrol Parent", 11, MutedBrush);
        footerDock.Children.Add(_footer);
        var footer = Card(footerDock, 10, new Thickness(12, 8, 12, 8));
        footer.Margin = new Thickness(0, 12, 0, 0);
        Grid.SetRow(footer, 3);
        root.Children.Add(footer);
        return root;
    }

    private UIElement BuildLimitsTab()
    {
        var panel = new StackPanel { Margin = new Thickness(0, 10, 0, 0) };

        var computerLimitContent = new StackPanel();
        computerLimitContent.Children.Add(Txt("ДО БЛОКИРОВКИ КОМПЬЮТЕРА", 12, BrushFrom("#A8DBD4"), FontWeights.Bold));
        _remaining = Txt("--:--:--", 48, TextBrush, FontWeights.Bold);
        _remaining.Margin = new Thickness(0, 9, 0, 7);
        computerLimitContent.Children.Add(_remaining);
        _status = Txt("Ожидание лимита от родителя", 13, BrushFrom("#B8D9D7"));
        computerLimitContent.Children.Add(_status);
        _used = Txt("Использовано сегодня: 00:00:00", 12, MutedBrush);
        _used.Margin = new Thickness(0, 13, 0, 0);
        computerLimitContent.Children.Add(_used);

        var computerLimitCard = Card(computerLimitContent, 18, new Thickness(24));
        computerLimitCard.Background = BrushFrom("#173440");
        computerLimitCard.BorderBrush = BrushFrom("#2A6870");
        computerLimitCard.Margin = new Thickness(0, 0, 0, 22);
        panel.Children.Add(computerLimitCard);

        panel.Children.Add(Txt("Лимиты приложений", 20, TextBrush, FontWeights.Bold));
        panel.Children.Add(Txt("Здесь показаны только приложения, для которых родитель установил отдельный лимит.", 12, MutedBrush));
        _appLimitList = new StackPanel { Margin = new Thickness(0, 9, 0, 0) };
        panel.Children.Add(_appLimitList);

        return new ScrollViewer
        {
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Content = panel
        };
    }

    private UIElement BuildCodeTab()
    {
        var panel = new StackPanel
        {
            Margin = new Thickness(0, 10, 0, 0),
            MaxWidth = 650,
            HorizontalAlignment = HorizontalAlignment.Left
        };
        panel.Children.Add(Txt("Подключение родителя", 21, TextBrush, FontWeights.Bold));
        panel.Children.Add(Txt("Открой Kontrol Parent на телефоне, выбери этот компьютер и введи код ниже.", 13, MutedBrush));

        var codeContent = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center };
        codeContent.Children.Add(Txt("КОД ПОДКЛЮЧЕНИЯ", 12, MutedBrush, FontWeights.Bold));
        _pairingCode = Txt(_state.ParentPairingCode, 48, AccentBrush, FontWeights.Bold);
        _pairingCode.HorizontalAlignment = HorizontalAlignment.Center;
        _pairingCode.Margin = new Thickness(0, 10, 0, 12);
        codeContent.Children.Add(_pairingCode);

        var copyButton = Btn("Скопировать код", (_, _) =>
        {
            try
            {
                Clipboard.SetText(_state.ParentPairingCode);
                _footer.Text = "Код скопирован.";
            }
            catch (Exception ex)
            {
                _footer.Text = "Не удалось скопировать код: " + ex.Message;
            }
        });
        copyButton.HorizontalAlignment = HorizontalAlignment.Center;
        codeContent.Children.Add(copyButton);

        var codeCard = Card(codeContent, 18, new Thickness(25));
        codeCard.Margin = new Thickness(0, 20, 0, 16);
        panel.Children.Add(codeCard);

        var explanation = Txt(
            "Этот код нужен для первоначального подключения компьютера к телефону родителя. После подключения родитель сможет назначать общий лимит компьютера и ограничения для отдельных приложений.",
            12,
            MutedBrush);
        explanation.TextWrapping = TextWrapping.Wrap;
        var explanationCard = Card(explanation, 14, new Thickness(18));
        panel.Children.Add(explanationCard);
        return new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = panel };
    }

    private AppLimitVisual CreateAppLimitVisual(string processName)
    {
        var content = new Grid();
        content.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        content.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var left = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        var name = string.IsNullOrWhiteSpace(processName)
            ? "Приложение"
            : char.ToUpperInvariant(processName[0]) + processName[1..];
        left.Children.Add(Txt(name, 17, TextBrush, FontWeights.SemiBold));
        var details = Txt("", 11, MutedBrush);
        details.Margin = new Thickness(0, 5, 0, 0);
        left.Children.Add(details);
        content.Children.Add(left);

        var right = new StackPanel
        {
            HorizontalAlignment = HorizontalAlignment.Right,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(18, 0, 0, 0)
        };
        var remaining = Txt("", 20, AccentBrush, FontWeights.Bold);
        remaining.TextAlignment = TextAlignment.Right;
        var state = Txt("", 11, MutedBrush);
        state.TextAlignment = TextAlignment.Right;
        right.Children.Add(remaining);
        right.Children.Add(state);
        Grid.SetColumn(right, 1);
        content.Children.Add(right);

        var card = Card(content, 13, new Thickness(16, 13, 16, 13));
        card.Margin = new Thickness(0, 0, 0, 9);
        _appLimitList.Children.Add(card);
        return new AppLimitVisual(remaining, details, state);
    }

    private void Tick()
    {
        if (!string.Equals(_state.DateKey, DateTime.Today.ToString("yyyy-MM-dd"), StringComparison.Ordinal))
        {
            _state.DateKey = DateTime.Today.ToString("yyyy-MM-dd");
            _state.TotalUsageSeconds = 0;
            _state.AppUsageSeconds.Clear();
            _lastCloseRequest.Clear();
            _lastWorkstationLockRequest = DateTime.MinValue;
            _footer.Text = "Начался новый день. Дневные счётчики сброшены.";
        }

        var foreground = GetForegroundProcess();
        if (foreground is not null)
        {
            if (IsUserRecentlyActive())
            {
                var name = foreground.Value.Name;
                _state.TotalUsageSeconds++;
                _state.AppUsageSeconds[name] = _state.AppUsageSeconds.TryGetValue(name, out var seconds) ? seconds + 1 : 1;
                var appLimit = _state.AppLimitsMinutes.TryGetValue(name, out var limit) ? limit : 0;
                var appLimitReached = appLimit > 0 && _state.AppUsageSeconds[name] >= appLimit * 60;
                if (appLimitReached && !IsProtectedProcess(name))
                {
                    RequestClose(foreground.Value.WindowHandle, foreground.Value.ProcessId);
                    _footer.Text = $"Лимит {name} достигнут: отправлен запрос на штатное закрытие.";
                }
            }
        }
        var overallLimitReached = _state.OverallLimitMinutes > 0 &&
            _state.TotalUsageSeconds >= _state.OverallLimitMinutes * 60;
        if (overallLimitReached && (DateTime.Now - _lastWorkstationLockRequest).TotalSeconds >= 15)
        {
            _lastWorkstationLockRequest = DateTime.Now;
            if (LockWorkStation())
                _footer.Text = "Общий дневной лимит достигнут. Сеанс Windows заблокирован.";
            else
                _footer.Text = "Общий лимит достигнут, но Windows не смогла заблокировать сеанс.";
        }

        RefreshAppLimits();
        RefreshDashboard();
        if ((DateTime.Now - _lastSave).TotalSeconds >= 10) SaveState();
    }

    private void RequestClose(IntPtr windowHandle, int processId)
    {
        if (windowHandle == IntPtr.Zero) return;
        if (_lastCloseRequest.TryGetValue(processId, out var last) && (DateTime.Now - last).TotalSeconds < 20) return;
        _lastCloseRequest[processId] = DateTime.Now;
        _ = PostMessage(windowHandle, WmClose, IntPtr.Zero, IntPtr.Zero);
    }

    private void RefreshAppLimits()
    {
        var limitedApps = _state.AppLimitsMinutes
            .Where(item => !string.IsNullOrWhiteSpace(item.Key) && item.Value > 0)
            .OrderBy(item => item.Key, StringComparer.OrdinalIgnoreCase)
            .ToArray();

        if (limitedApps.Length == 0)
        {
            if (!_showingNoAppLimits)
            {
                _appLimitList.Children.Clear();
                _appLimitVisuals.Clear();
                var emptyText = Txt("Пока нет приложений с отдельными ограничениями.", 13, MutedBrush);
                var emptyCard = Card(emptyText, 13, new Thickness(16));
                _appLimitList.Children.Add(emptyCard);
                _showingNoAppLimits = true;
            }
            return;
        }

        var requestedNames = limitedApps.Select(item => item.Key).ToHashSet(StringComparer.OrdinalIgnoreCase);
        if (_showingNoAppLimits || !_appLimitVisuals.Keys.ToHashSet(StringComparer.OrdinalIgnoreCase).SetEquals(requestedNames))
        {
            _appLimitList.Children.Clear();
            _appLimitVisuals.Clear();
            foreach (var item in limitedApps)
                _appLimitVisuals[item.Key] = CreateAppLimitVisual(item.Key);
            _showingNoAppLimits = false;
        }

        foreach (var item in limitedApps)
        {
            if (!_appLimitVisuals.TryGetValue(item.Key, out var visual))
                continue;

            var usedSeconds = _state.AppUsageSeconds.TryGetValue(item.Key, out var used) ? used : 0;
            var remainingSeconds = Math.Max(0, item.Value * 60 - usedSeconds);
            visual.Details.Text = $"Лимит: {FormatTime(item.Value * 60)} · Использовано: {FormatTime(usedSeconds)}";

            if (remainingSeconds <= 0)
            {
                visual.Remaining.Text = "Время вышло";
                visual.Remaining.Foreground = BrushFrom("#FF8E8E");
                visual.State.Text = "Лимит на сегодня исчерпан";
                visual.State.Foreground = BrushFrom("#FF8E8E");
            }
            else
            {
                visual.Remaining.Text = FormatTime(remainingSeconds);
                visual.Remaining.Foreground = AccentBrush;
                visual.State.Text = "Осталось";
                visual.State.Foreground = MutedBrush;
            }
        }
    }

    private void RefreshDashboard()
    {
        _used.Text = "Использовано сегодня: " + FormatTime(_state.TotalUsageSeconds);
        if (_state.OverallLimitMinutes <= 0)
        {
            _remaining.Text = "Без лимита";
            _status.Text = "Родитель не установил общий лимит компьютера.";
        }
        else
        {
            var limitSeconds = _state.OverallLimitMinutes * 60;
            var left = Math.Max(0, limitSeconds - _state.TotalUsageSeconds);
            _remaining.Text = left == 0 ? "00:00:00" : FormatTime(left);
            _status.Text = left == 0
                ? "Время на компьютере закончилось"
                : $"Осталось из {FormatTime(limitSeconds)} на сегодня";
        }
    }

    private LocalState LoadState()
    {
        try
        {
            Directory.CreateDirectory(_dataDirectory);
            if (!File.Exists(_statePath)) return new LocalState();
            var value = JsonSerializer.Deserialize<LocalState>(File.ReadAllText(_statePath)) ?? new LocalState();
            value.AppUsageSeconds = new Dictionary<string, int>(value.AppUsageSeconds ?? new(), StringComparer.OrdinalIgnoreCase);
            value.AppLimitsMinutes = new Dictionary<string, int>(value.AppLimitsMinutes ?? new(), StringComparer.OrdinalIgnoreCase);
            if (string.IsNullOrWhiteSpace(value.DeviceId)) value.DeviceId = Guid.NewGuid().ToString("N");
            if (string.IsNullOrWhiteSpace(value.ParentPairingCode))
                value.ParentPairingCode = RandomNumberGenerator.GetInt32(100_000, 1_000_000).ToString();
            value.OverallLimitMinutes = Math.Clamp(value.OverallLimitMinutes, 0, 1440);
            if (value.DateKey != DateTime.Today.ToString("yyyy-MM-dd"))
            {
                value.DateKey = DateTime.Today.ToString("yyyy-MM-dd");
                value.TotalUsageSeconds = 0;
                value.AppUsageSeconds.Clear();
            }
            return value;
        }
        catch { return new LocalState(); }
    }

    private void SaveState()
    {
        try
        {
            Directory.CreateDirectory(_dataDirectory);
            File.WriteAllText(_statePath, JsonSerializer.Serialize(_state, new JsonSerializerOptions { WriteIndented = true }));
            _lastSave = DateTime.Now;
        }
        catch (Exception ex) { if (_footer is not null) _footer.Text = "Ошибка сохранения: " + ex.Message; }
    }

    private object GetRemoteStatus()
    {
        var appUsage = _state.AppUsageSeconds
            .Select(item => new { processName = item.Key, usedSeconds = item.Value })
            .OrderBy(item => item.processName, StringComparer.OrdinalIgnoreCase)
            .ToArray();
        var appLimits = _state.AppLimitsMinutes
            .Where(item => item.Value > 0)
            .Select(item => new { processName = item.Key, limitMinutes = item.Value })
            .OrderBy(item => item.processName, StringComparer.OrdinalIgnoreCase)
            .ToArray();

        return new
        {
            type = "usage_status",
            dateKey = _state.DateKey,
            totalUsageSeconds = _state.TotalUsageSeconds,
            overallLimitMinutes = _state.OverallLimitMinutes,
            appUsage,
            appLimits
        };
    }

    private void ApplyRemoteLimits(int overallLimitMinutes, Dictionary<string, int> appLimits)
    {
        _state.OverallLimitMinutes = Math.Clamp(overallLimitMinutes, 0, 1440);
        _state.AppLimitsMinutes = new Dictionary<string, int>(
            appLimits.Where(item => !string.IsNullOrWhiteSpace(item.Key) && item.Value is >= 1 and <= 1440),
            StringComparer.OrdinalIgnoreCase);
        SaveState();
        RefreshAppLimits();
        RefreshDashboard();
        if (_footer is not null)
            _footer.Text = "Лимиты обновлены из Kontrol Parent.";
    }

    private static bool IsUserRecentlyActive()
    {
        var info = new LastInputInfo { Size = (uint)Marshal.SizeOf<LastInputInfo>() };
        if (!GetLastInputInfo(ref info)) return true;
        return unchecked((uint)Environment.TickCount - info.Time) < ActiveInputThresholdMs;
    }

    private static (string Name, int ProcessId, IntPtr WindowHandle)? GetForegroundProcess()
    {
        var handle = GetForegroundWindow();
        if (handle == IntPtr.Zero) return null;
        _ = GetWindowThreadProcessId(handle, out var pid);
        if (pid == 0 || pid == (uint)Environment.ProcessId) return null;
        try
        {
            using var process = Process.GetProcessById((int)pid);
            if (string.Equals(process.ProcessName, "KontrolKids", StringComparison.OrdinalIgnoreCase)) return null;
            return (process.ProcessName, (int)pid, handle);
        }
        catch { return null; }
    }

    private static bool IsProtectedProcess(string processName) =>
        new[] { "explorer", "dwm", "winlogon", "csrss", "services", "lsass", "smss", "fontdrvhost", "sihost", "taskhostw" }
            .Contains(processName, StringComparer.OrdinalIgnoreCase);

    private static string FormatTime(int seconds)
    {
        var span = TimeSpan.FromSeconds(Math.Max(0, seconds));
        return $"{(int)span.TotalHours:00}:{span.Minutes:00}:{span.Seconds:00}";
    }

    private static TextBlock Txt(string text, double size, Brush? brush = null, FontWeight? weight = null, Dock? dock = null)
    {
        var block = new TextBlock { Text = text, FontSize = size, Foreground = brush ?? TextBrush, FontWeight = weight ?? FontWeights.Normal, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 2, 0, 2) };
        if (dock.HasValue) DockPanel.SetDock(block, dock.Value);
        return block;
    }

    private static Button Btn(string text, RoutedEventHandler handler)
    {
        var button = new Button { Content = text, Padding = new Thickness(15, 9, 15, 9), Background = AccentBrush, Foreground = BrushFrom("#07131B"), BorderThickness = new Thickness(0), FontWeight = FontWeights.SemiBold, Cursor = System.Windows.Input.Cursors.Hand };
        button.Click += handler;
        return button;
    }

    private static Border Card(UIElement child, double radius, Thickness padding) =>
        new() { Child = child, Background = PanelBrush, BorderBrush = LineBrush, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(radius), Padding = padding };

    private static Brush BrushFrom(string color) => new SolidColorBrush((Color)ColorConverter.ConvertFromString(color)!);

    private static void StyleTabs(TabControl tabs)
    {
        tabs.Foreground = TextBrush;
        tabs.Background = Brushes.Transparent;
        tabs.BorderBrush = Brushes.Transparent;
        tabs.Padding = new Thickness(0);
        var style = new Style(typeof(TabItem));
        style.Setters.Add(new Setter(Control.ForegroundProperty, MutedBrush));
        style.Setters.Add(new Setter(Control.BackgroundProperty, PanelBrush));
        style.Setters.Add(new Setter(Control.PaddingProperty, new Thickness(18, 10, 18, 10)));
        style.Setters.Add(new Setter(Control.MarginProperty, new Thickness(0, 0, 8, 8)));
        style.Setters.Add(new Setter(Control.BorderBrushProperty, LineBrush));
        style.Setters.Add(new Setter(Control.BorderThicknessProperty, new Thickness(1)));
        tabs.ItemContainerStyle = style;
    }

    [StructLayout(LayoutKind.Sequential)] private struct LastInputInfo { public uint Size; public uint Time; }
    [DllImport("user32.dll")] private static extern bool GetLastInputInfo(ref LastInputInfo info);
    [DllImport("user32.dll")] private static extern bool LockWorkStation();
    [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr window, out uint processId);
    [DllImport("user32.dll", SetLastError = true)] private static extern bool PostMessage(IntPtr window, uint message, IntPtr wParam, IntPtr lParam);
}

public sealed class AppLimitVisual
{
    public TextBlock Remaining { get; }
    public TextBlock Details { get; }
    public TextBlock State { get; }

    public AppLimitVisual(TextBlock remaining, TextBlock details, TextBlock state)
    {
        Remaining = remaining;
        Details = details;
        State = state;
    }
}

public sealed class LocalState
{
    public string DateKey { get; set; } = DateTime.Today.ToString("yyyy-MM-dd");
    public int TotalUsageSeconds { get; set; }
    public int OverallLimitMinutes { get; set; } = 180;
    public string DeviceId { get; set; } = Guid.NewGuid().ToString("N");
    public bool LanDiscoveryEnabled { get; set; } = true;
    public string ParentPairingCode { get; set; } = "";
    public string? ParentApiToken { get; set; }
    public Dictionary<string, int> AppUsageSeconds { get; set; } = new(StringComparer.OrdinalIgnoreCase);
    public Dictionary<string, int> AppLimitsMinutes { get; set; } = new(StringComparer.OrdinalIgnoreCase);
    public string? ParentPinSalt { get; set; }
    public string? ParentPinHash { get; set; }
}
