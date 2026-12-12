using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Runtime.CompilerServices;
using System.Security.Cryptography;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Data;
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
    private readonly ObservableCollection<UsageRow> _rows = new();
    private LocalState _state;
    private DateTime _lastSave = DateTime.MinValue;
    private DateTime _lastWorkstationLockRequest = DateTime.MinValue;
    private bool _initializing = true;
    private bool _parentMode;

    private TextBlock _remaining = null!;
    private TextBlock _used = null!;
    private TextBlock _currentApp = null!;
    private TextBlock _status = null!;
    private TextBlock _footer = null!;
    private TextBlock _pinStatus = null!;
    private TextBox _overallLimit = null!;
    private PasswordBox _unlockPin = null!;
    private PasswordBox _newPin = null!;
    private PasswordBox _confirmPin = null!;
    private Button _unlockButton = null!;
    private Button _lockButton = null!;
    private Button _savePinButton = null!;
    private Button _saveOverallButton = null!;
    private DataGrid _limitsGrid = null!;
    private CheckBox _startupCheck = null!;
    private CheckBox _discoveryCheck = null!;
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
        Width = 1160;
        Height = 780;
        MinWidth = 960;
        MinHeight = 660;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Background = WindowBrush;
        Foreground = TextBrush;
        FontFamily = new FontFamily("Segoe UI");
        Content = BuildInterface();

        _parentMode = !HasParentPin();
        UpdateParentModeUi();
        RefreshRows();
        RefreshDashboard();
        _initializing = false;

        _timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _timer.Tick += (_, _) => Tick();
        _timer.Start();
        if (_state.LanDiscoveryEnabled && !_discoveryResponder.Start(out var discoveryError))
            _footer.Text = "Поиск по локальной сети недоступен: " + discoveryError;
        if (_state.LanDiscoveryEnabled && !_inventoryServer.Start(out var inventoryError))
            _footer.Text = "Список приложений недоступен по локальной сети: " + inventoryError;
        Closed += (_, _) => { _timer.Stop(); _discoveryResponder.Dispose(); _inventoryServer.Dispose(); SaveState(); };
    }

    private UIElement BuildInterface()
    {
        var root = new Grid { Margin = new Thickness(22) };
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(16) });
        root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var headerGrid = new Grid();
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var brand = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        brand.Children.Add(new Border { Width = 42, Height = 42, CornerRadius = new CornerRadius(13), Background = BrushFrom("#203D4B"), Child = new TextBlock { Text = "K", Foreground = AccentBrush, FontSize = 25, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center } });
        var brandText = new StackPanel { Margin = new Thickness(13, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center };
        brandText.Children.Add(Txt("Kontrol Kids", 22, TextBrush, FontWeights.Bold));
        brandText.Children.Add(Txt("Детский режим · экранное время на этом компьютере", 12, MutedBrush));
        brand.Children.Add(brandText);
        headerGrid.Children.Add(brand);

        var parentControls = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        _unlockPin = new PasswordBox { Width = 145, Padding = new Thickness(10, 7, 10, 7), Background = BrushFrom("#0D1524"), Foreground = TextBrush, BorderBrush = LineBrush, Margin = new Thickness(0, 0, 8, 0) };
        _unlockButton = Btn("Родительский режим", UnlockParent);
        _lockButton = Btn("Закрыть доступ", LockParent);
        _lockButton.Margin = new Thickness(8, 0, 0, 0);
        _lockButton.Background = BrushFrom("#334158");
        _lockButton.Foreground = TextBrush;
        parentControls.Children.Add(_unlockPin);
        parentControls.Children.Add(_unlockButton);
        parentControls.Children.Add(_lockButton);
        Grid.SetColumn(parentControls, 1);
        headerGrid.Children.Add(parentControls);
        var header = Card(headerGrid, 19, new Thickness(20, 15, 20, 15));
        Grid.SetRow(header, 0);
        root.Children.Add(header);

        var tabs = new TabControl { Background = Brushes.Transparent, BorderThickness = new Thickness(0), Padding = new Thickness(0) };
        tabs.Items.Add(new TabItem { Header = "Обзор", Content = BuildOverviewTab() });
        tabs.Items.Add(new TabItem { Header = "Лимиты приложений", Content = BuildLimitsTab() });
        tabs.Items.Add(new TabItem { Header = "Настройки", Content = BuildSettingsTab() });
        StyleTabs(tabs);
        Grid.SetRow(tabs, 2);
        root.Children.Add(tabs);

        var footerDock = new DockPanel();
        footerDock.Children.Add(Txt("Kontrol Kids · 0.2.1", 11, MutedBrush, dock: Dock.Right));
        _footer = Txt("Готово к отслеживанию", 11, MutedBrush);
        footerDock.Children.Add(_footer);
        var footer = Card(footerDock, 10, new Thickness(12, 8, 12, 8));
        footer.Margin = new Thickness(0, 12, 0, 0);
        Grid.SetRow(footer, 3);
        root.Children.Add(footer);
        return root;
    }

    private UIElement BuildOverviewTab()
    {
        var panel = new StackPanel { Margin = new Thickness(0, 10, 0, 0) };
        var metrics = new Grid();
        metrics.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(2, GridUnitType.Star) });
        metrics.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var remainingContent = new StackPanel();
        remainingContent.Children.Add(Txt("ОСТАЛОСЬ СЕГОДНЯ", 11, BrushFrom("#A8DBD4"), FontWeights.Bold));
        _remaining = Txt("03:00:00", 39, TextBrush, FontWeights.Bold);
        _remaining.Margin = new Thickness(0, 4, 0, 2);
        remainingContent.Children.Add(_remaining);
        _status = Txt("Дневной лимит ещё не исчерпан", 12, BrushFrom("#B8D9D7"));
        remainingContent.Children.Add(_status);
        var total = Card(remainingContent, 14, new Thickness(18));
        total.Background = BrushFrom("#173440");
        total.BorderBrush = BrushFrom("#2A6870");
        metrics.Children.Add(total);

        var usedPanel = new StackPanel { Margin = new Thickness(18, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center };
        usedPanel.Children.Add(Txt("ИСПОЛЬЗОВАНО", 10, MutedBrush, FontWeights.Bold));
        _used = Txt("00:00:00", 25, TextBrush, FontWeights.SemiBold);
        _used.Margin = new Thickness(0, 7, 0, 0);
        usedPanel.Children.Add(_used);
        var usedCard = Card(usedPanel, 14, new Thickness(18));
        Grid.SetColumn(usedCard, 1);
        metrics.Children.Add(usedCard);
        panel.Children.Add(metrics);

        var current = new StackPanel { Margin = new Thickness(0, 15, 0, 15) };
        current.Children.Add(Txt("СЕЙЧАС НА ПЕРЕДНЕМ ПЛАНЕ", 10, MutedBrush, FontWeights.Bold));
        _currentApp = Txt("Ожидание активности", 18, TextBrush, FontWeights.SemiBold);
        _currentApp.Margin = new Thickness(0, 6, 0, 0);
        current.Children.Add(_currentApp);
        panel.Children.Add(Card(current, 14, new Thickness(16)));

        panel.Children.Add(Txt("Использование приложений сегодня", 17, TextBrush, FontWeights.SemiBold));
        var grid = CreateUsageGrid(false);
        grid.MinHeight = 280;
        grid.MaxHeight = 380;
        panel.Children.Add(grid);
        panel.Children.Add(Txt("Время учитывается, когда приложение находится на переднем плане и недавно была активность клавиатуры или мыши. Данные не покидают этот компьютер.", 11, MutedBrush));
        return new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = panel };
    }

    private UIElement BuildLimitsTab()
    {
        var panel = new StackPanel { Margin = new Thickness(0, 10, 0, 0) };
        panel.Children.Add(Txt("Настройка времени", 20, TextBrush, FontWeights.Bold));
        panel.Children.Add(Txt("Изменять лимиты может только родитель после ввода PIN. Приложения появятся в списке после первого использования.", 12, MutedBrush));

        var limitGrid = new Grid();
        limitGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        limitGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(145) });
        limitGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var labels = new StackPanel();
        labels.Children.Add(Txt("Общий дневной лимит компьютера", 14, TextBrush, FontWeights.SemiBold));
        labels.Children.Add(Txt("В минутах. Значение 0 отключает общий лимит.", 11, MutedBrush));
        limitGrid.Children.Add(labels);
        _overallLimit = new TextBox { Text = "180", Padding = new Thickness(10, 8, 10, 8), Background = BrushFrom("#0D1524"), Foreground = TextBrush, BorderBrush = LineBrush, VerticalContentAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 0, 0, 0) };
        Grid.SetColumn(_overallLimit, 1);
        limitGrid.Children.Add(_overallLimit);
        _saveOverallButton = Btn("Сохранить", SaveOverallLimit);
        _saveOverallButton.Margin = new Thickness(10, 0, 0, 0);
        Grid.SetColumn(_saveOverallButton, 2);
        limitGrid.Children.Add(_saveOverallButton);
        var limitCard = Card(limitGrid, 14, new Thickness(16));
        limitCard.Margin = new Thickness(0, 15, 0, 15);
        panel.Children.Add(limitCard);

        panel.Children.Add(Txt("Лимиты отдельных приложений", 16, TextBrush, FontWeights.SemiBold));
        _limitsGrid = CreateUsageGrid(true);
        _limitsGrid.MinHeight = 330;
        _limitsGrid.CellEditEnding += (_, _) => Dispatcher.BeginInvoke(new Action(SaveState), DispatcherPriority.Background);
        panel.Children.Add(_limitsGrid);
        panel.Children.Add(Txt("0 = без лимита. При достижении лимита приложению отправляется обычный запрос на закрытие; принудительное завершение процесса не используется.", 11, MutedBrush));
        return new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = panel };
    }

    private UIElement BuildSettingsTab()
    {
        var panel = new StackPanel { Margin = new Thickness(0, 10, 0, 0), MaxWidth = 760, HorizontalAlignment = HorizontalAlignment.Left };
        panel.Children.Add(Txt("Родительский доступ", 20, TextBrush, FontWeights.Bold));
        _pinStatus = Txt("Создайте PIN, чтобы защитить изменение лимитов.", 12, MutedBrush);
        panel.Children.Add(_pinStatus);

        var pinPanel = new StackPanel();
        pinPanel.Children.Add(Txt("Новый PIN (4–12 цифр)", 13, TextBrush, FontWeights.SemiBold));
        _newPin = PasswordInput();
        pinPanel.Children.Add(_newPin);
        pinPanel.Children.Add(Txt("Повторите PIN", 13, TextBrush, FontWeights.SemiBold));
        _confirmPin = PasswordInput();
        pinPanel.Children.Add(_confirmPin);
        _savePinButton = Btn("Сохранить PIN", SaveParentPin);
        _savePinButton.HorizontalAlignment = HorizontalAlignment.Left;
        _savePinButton.Margin = new Thickness(0, 5, 0, 0);
        pinPanel.Children.Add(_savePinButton);
        var pinCard = Card(pinPanel, 14, new Thickness(18));
        pinCard.Margin = new Thickness(0, 14, 0, 0);
        panel.Children.Add(pinCard);

        var startupPanel = new StackPanel();
        startupPanel.Children.Add(Txt("Запуск вместе с Windows", 14, TextBrush, FontWeights.SemiBold));
        startupPanel.Children.Add(Txt("Создаёт обычный ярлык в папке автозагрузки текущего пользователя. Программа остаётся видимой в панели задач.", 11, MutedBrush));
        _startupCheck = new CheckBox { Content = "Запускать Kontrol Kids при входе в Windows", IsChecked = IsStartupShortcutPresent(), Foreground = TextBrush, Margin = new Thickness(0, 12, 0, 0) };
        _startupCheck.Checked += StartupChanged;
        _startupCheck.Unchecked += StartupChanged;
        startupPanel.Children.Add(_startupCheck);
        var startupCard = Card(startupPanel, 14, new Thickness(18));
        startupCard.Margin = new Thickness(0, 14, 0, 0);
        panel.Children.Add(startupCard);

        var discoveryPanel = new StackPanel();
        discoveryPanel.Children.Add(Txt("Поиск с телефона родителя", 14, TextBrush, FontWeights.SemiBold));
        discoveryPanel.Children.Add(Txt("Когда функция включена, Kontrol Kids отвечает на запросы обнаружения только в локальной сети. Передаются имя компьютера и версия приложения; управление компьютером этим ответом не предоставляется.", 11, MutedBrush));
        _discoveryCheck = new CheckBox
        {
            Content = "Разрешить Kontrol Parent находить этот компьютер по Wi-Fi",
            IsChecked = _state.LanDiscoveryEnabled,
            Foreground = TextBrush,
            Margin = new Thickness(0, 12, 0, 0)
        };
        _discoveryCheck.Checked += DiscoveryChanged;
        _discoveryCheck.Unchecked += DiscoveryChanged;
        discoveryPanel.Children.Add(_discoveryCheck);
        var discoveryCard = Card(discoveryPanel, 14, new Thickness(18));
        discoveryCard.Margin = new Thickness(0, 14, 0, 0);
        panel.Children.Add(discoveryCard);

        var pairingPanel = new StackPanel();
        pairingPanel.Children.Add(Txt("Код подключения родителя", 14, TextBrush, FontWeights.SemiBold));
        pairingPanel.Children.Add(Txt("Введите этот код в Kontrol Parent на телефоне. Он нужен для первого сопряжения компьютера с родительским устройством.", 11, MutedBrush));
        pairingPanel.Children.Add(Txt(_state.ParentPairingCode, 30, AccentBrush, FontWeights.Bold));
        var pairingCard = Card(pairingPanel, 14, new Thickness(18));
        pairingCard.Margin = new Thickness(0, 14, 0, 0);
        panel.Children.Add(pairingCard);

        var note = Txt("Важно: это первая Windows-версия. Сбор статистики и лимиты работают, пока Kontrol Kids запущен. Программа не является системной службой и не может гарантировать блокировку при закрытии приложения, использовании другой учётной записи или удалении. Родительский PIN защищает настройки внутри программы, но не заменяет отдельную учётную запись Windows.", 12, MutedBrush);
        note.TextWrapping = TextWrapping.Wrap;
        var noteCard = Card(note, 14, new Thickness(18));
        noteCard.Background = BrushFrom("#182338");
        noteCard.Margin = new Thickness(0, 14, 0, 0);
        panel.Children.Add(noteCard);
        return new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Content = panel };
    }

    private DataGrid CreateUsageGrid(bool editable)
    {
        var grid = new DataGrid
        {
            ItemsSource = _rows,
            AutoGenerateColumns = false,
            IsReadOnly = !editable,
            CanUserAddRows = false,
            CanUserResizeRows = false,
            HeadersVisibility = DataGridHeadersVisibility.Column,
            GridLinesVisibility = DataGridGridLinesVisibility.None,
            Background = PanelBrush,
            Foreground = TextBrush,
            BorderBrush = LineBrush,
            RowBackground = PanelBrush,
            AlternatingRowBackground = BrushFrom("#162136"),
            ColumnHeaderHeight = 38,
            RowHeight = 42,
            Margin = new Thickness(0, 9, 0, 10)
        };
        var headerStyle = new Style(typeof(DataGridColumnHeader));
        headerStyle.Setters.Add(new Setter(Control.BackgroundProperty, BrushFrom("#203047")));
        headerStyle.Setters.Add(new Setter(Control.ForegroundProperty, TextBrush));
        headerStyle.Setters.Add(new Setter(Control.PaddingProperty, new Thickness(10, 5, 10, 5)));
        grid.ColumnHeaderStyle = headerStyle;
        grid.Columns.Add(new DataGridTextColumn { Header = "Приложение", Binding = new Binding(nameof(UsageRow.DisplayName)), IsReadOnly = true, Width = new DataGridLength(2, DataGridLengthUnitType.Star) });
        grid.Columns.Add(new DataGridTextColumn { Header = "Процесс", Binding = new Binding(nameof(UsageRow.ProcessName)), IsReadOnly = true, Width = new DataGridLength(1, DataGridLengthUnitType.Star) });
        grid.Columns.Add(new DataGridTextColumn { Header = "Использовано", Binding = new Binding(nameof(UsageRow.UsedText)), IsReadOnly = true, Width = new DataGridLength(1, DataGridLengthUnitType.Star) });
        if (editable)
            grid.Columns.Add(new DataGridTextColumn { Header = "Лимит, мин (0 = выкл.)", Binding = new Binding(nameof(UsageRow.DailyLimitMinutes)) { UpdateSourceTrigger = UpdateSourceTrigger.LostFocus }, IsReadOnly = false, Width = new DataGridLength(1, DataGridLengthUnitType.Star) });
        else
            grid.Columns.Add(new DataGridTextColumn { Header = "Дневной лимит", Binding = new Binding(nameof(UsageRow.LimitText)), IsReadOnly = true, Width = new DataGridLength(1, DataGridLengthUnitType.Star) });
        return grid;
    }

    private void Tick()
    {
        if (!string.Equals(_state.DateKey, DateTime.Today.ToString("yyyy-MM-dd"), StringComparison.Ordinal))
        {
            _state.DateKey = DateTime.Today.ToString("yyyy-MM-dd");
            _state.TotalUsageSeconds = 0;
            _state.AppUsageSeconds.Clear();
            _rows.Clear();
            _lastCloseRequest.Clear();
            _lastWorkstationLockRequest = DateTime.MinValue;
            _footer.Text = "Начался новый день. Дневные счётчики сброшены.";
        }

        var foreground = GetForegroundProcess();
        if (foreground is not null)
        {
            _currentApp.Text = foreground.Value.Name;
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
        else
        {
            _currentApp.Text = "Ожидание активности";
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

        RefreshRows();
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

    private void RefreshRows()
    {
        foreach (var name in _state.AppUsageSeconds.Keys.OrderByDescending(key => _state.AppUsageSeconds[key]).ToList())
        {
            var row = _rows.FirstOrDefault(item => string.Equals(item.ProcessName, name, StringComparison.OrdinalIgnoreCase));
            var limit = _state.AppLimitsMinutes.TryGetValue(name, out var minutes) ? minutes : 0;
            if (row is null) _rows.Add(new UsageRow(name, _state.AppUsageSeconds[name], limit, OnLimitChanged));
            else { row.UpdateUsed(_state.AppUsageSeconds[name]); row.UpdateLimit(limit); }
        }
    }

    private void RefreshDashboard()
    {
        _used.Text = FormatTime(_state.TotalUsageSeconds);
        if (_state.OverallLimitMinutes <= 0)
        {
            _remaining.Text = "Без лимита";
            _status.Text = "Общий дневной лимит отключён";
        }
        else
        {
            var left = Math.Max(0, _state.OverallLimitMinutes * 60 - _state.TotalUsageSeconds);
            _remaining.Text = FormatTime(left);
            _status.Text = left == 0 ? "Дневной лимит исчерпан" : $"Из {_state.OverallLimitMinutes} минут на сегодня";
        }
        if (_overallLimit is not null && !_overallLimit.IsKeyboardFocused) _overallLimit.Text = _state.OverallLimitMinutes.ToString();
    }

    private void OnLimitChanged(string processName, int minutes)
    {
        if (!_parentMode) return;
        _state.AppLimitsMinutes[processName] = Math.Clamp(minutes, 0, 1440);
        SaveState();
        _footer.Text = minutes <= 0 ? $"Лимит для {processName} отключён." : $"Для {processName} установлен лимит {minutes} мин.";
    }

    private void SaveOverallLimit(object? sender, RoutedEventArgs e)
    {
        if (!_parentMode) return;
        if (!int.TryParse(_overallLimit.Text, out var minutes) || minutes is < 0 or > 1440)
        {
            MessageBox.Show("Введите число от 0 до 1440 минут.", "Kontrol Kids", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }
        _state.OverallLimitMinutes = minutes;
        SaveState();
        RefreshDashboard();
        _footer.Text = minutes == 0 ? "Общий дневной лимит отключён." : $"Общий лимит установлен: {minutes} мин.";
    }

    private void UnlockParent(object? sender, RoutedEventArgs e)
    {
        var pin = _unlockPin.Password;
        _unlockPin.Clear();
        if (!HasParentPin()) { MessageBox.Show("Создайте PIN во вкладке «Настройки».", "Kontrol Kids", MessageBoxButton.OK, MessageBoxImage.Information); return; }
        if (!VerifyPin(pin)) { MessageBox.Show("Неверный PIN.", "Kontrol Kids", MessageBoxButton.OK, MessageBoxImage.Warning); return; }
        _parentMode = true;
        UpdateParentModeUi();
        _footer.Text = "Родительский режим включён.";
    }

    private void LockParent(object? sender, RoutedEventArgs e)
    {
        _parentMode = false;
        UpdateParentModeUi();
        _footer.Text = "Настройки снова защищены PIN-кодом.";
    }

    private void UpdateParentModeUi()
    {
        if (_unlockButton is null) return;
        _unlockPin.Visibility = _parentMode ? Visibility.Collapsed : Visibility.Visible;
        _unlockButton.Visibility = _parentMode ? Visibility.Collapsed : Visibility.Visible;
        _lockButton.Visibility = _parentMode && HasParentPin() ? Visibility.Visible : Visibility.Collapsed;
        _saveOverallButton.IsEnabled = _parentMode;
        _overallLimit.IsEnabled = _parentMode;
        _limitsGrid.IsReadOnly = !_parentMode;
        _savePinButton.IsEnabled = _parentMode || !HasParentPin();
        _discoveryCheck.IsEnabled = _parentMode;
        _pinStatus.Text = HasParentPin()
            ? (_parentMode ? "Родительский режим открыт. Здесь можно изменить PIN." : "PIN настроен. Для изменения лимитов откройте родительский режим в верхней части окна.")
            : "Родительский PIN ещё не создан. Создайте его перед настройкой ограничений.";
    }

    private void SaveParentPin(object? sender, RoutedEventArgs e)
    {
        if (HasParentPin() && !_parentMode) return;
        var pin = _newPin.Password;
        if (pin.Length is < 4 or > 12 || pin.Any(character => !char.IsDigit(character)))
        {
            MessageBox.Show("PIN должен содержать от 4 до 12 цифр.", "Kontrol Kids", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }
        if (pin != _confirmPin.Password)
        {
            MessageBox.Show("PIN-коды не совпадают.", "Kontrol Kids", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }
        var salt = RandomNumberGenerator.GetBytes(16);
        var hash = Rfc2898DeriveBytes.Pbkdf2(pin, salt, 160_000, HashAlgorithmName.SHA256, 32);
        _state.ParentPinSalt = Convert.ToBase64String(salt);
        _state.ParentPinHash = Convert.ToBase64String(hash);
        _newPin.Clear();
        _confirmPin.Clear();
        _parentMode = true;
        SaveState();
        UpdateParentModeUi();
        _footer.Text = "Родительский PIN сохранён.";
        MessageBox.Show("PIN сохранён.", "Kontrol Kids", MessageBoxButton.OK, MessageBoxImage.Information);
    }

    private void StartupChanged(object sender, RoutedEventArgs e)
    {
        if (_initializing) return;
        var shortcutPath = GetStartupShortcutPath();
        try
        {
            if (_startupCheck.IsChecked == true)
            {
                var executable = Environment.ProcessPath ?? throw new InvalidOperationException("Не удалось определить путь программы.");
                var shellType = Type.GetTypeFromProgID("WScript.Shell") ?? throw new InvalidOperationException("Компонент создания ярлыка недоступен.");
                dynamic shell = Activator.CreateInstance(shellType)!;
                dynamic shortcut = shell.CreateShortcut(shortcutPath);
                shortcut.TargetPath = executable;
                shortcut.WorkingDirectory = Path.GetDirectoryName(executable) ?? AppContext.BaseDirectory;
                shortcut.Description = "Kontrol Kids — учёт экранного времени";
                shortcut.Save();
                Marshal.FinalReleaseComObject(shortcut);
                Marshal.FinalReleaseComObject(shell);
                _footer.Text = "Автозапуск включён.";
            }
            else
            {
                if (File.Exists(shortcutPath)) File.Delete(shortcutPath);
                _footer.Text = "Автозапуск отключён.";
            }
        }
        catch (Exception ex)
        {
            MessageBox.Show("Не удалось изменить автозапуск: " + ex.Message, "Kontrol Kids", MessageBoxButton.OK, MessageBoxImage.Warning);
            _initializing = true;
            _startupCheck.IsChecked = File.Exists(shortcutPath);
            _initializing = false;
        }
    }

    private void DiscoveryChanged(object sender, RoutedEventArgs e)
    {
        if (_initializing || !_parentMode) return;

        var enabled = _discoveryCheck.IsChecked == true;
        if (enabled)
        {
            if (!_discoveryResponder.Start(out var error))
            {
                _state.LanDiscoveryEnabled = false;
                _initializing = true;
                _discoveryCheck.IsChecked = false;
                _initializing = false;
                MessageBox.Show(
                    "Не удалось включить обнаружение в локальной сети: " + error,
                    "Kontrol Kids",
                    MessageBoxButton.OK,
                    MessageBoxImage.Warning);
                _footer.Text = "Обнаружение в локальной сети выключено.";
                SaveState();
                return;
            }
            if (!_inventoryServer.Start(out var inventoryError))
            {
                _discoveryResponder.Stop();
                _state.LanDiscoveryEnabled = false;
                _initializing = true;
                _discoveryCheck.IsChecked = false;
                _initializing = false;
                MessageBox.Show("Не удалось включить передачу списка приложений: " + inventoryError, "Kontrol Kids", MessageBoxButton.OK, MessageBoxImage.Warning);
                SaveState();
                return;
            }
            _state.LanDiscoveryEnabled = true;
            _footer.Text = "Компьютер виден в локальной сети. Список приложений доступен Kontrol Parent.";
        }
        else
        {
            _state.LanDiscoveryEnabled = false;
            _discoveryResponder.Stop();
            _inventoryServer.Stop();
            _footer.Text = "Обнаружение и подключение Kontrol Parent выключены.";
        }
        SaveState();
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
        RefreshRows();
        RefreshDashboard();
        if (_footer is not null)
            _footer.Text = "Лимиты обновлены из Kontrol Parent.";
    }

    private bool HasParentPin() => !string.IsNullOrWhiteSpace(_state.ParentPinSalt) && !string.IsNullOrWhiteSpace(_state.ParentPinHash);

    private bool VerifyPin(string pin)
    {
        try
        {
            if (!HasParentPin()) return false;
            var salt = Convert.FromBase64String(_state.ParentPinSalt!);
            var expected = Convert.FromBase64String(_state.ParentPinHash!);
            var actual = Rfc2898DeriveBytes.Pbkdf2(pin, salt, 160_000, HashAlgorithmName.SHA256, expected.Length);
            return CryptographicOperations.FixedTimeEquals(actual, expected);
        }
        catch { return false; }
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

    private static string GetStartupShortcutPath() => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Startup), "Kontrol Kids.lnk");
    private static bool IsStartupShortcutPresent() => File.Exists(GetStartupShortcutPath());
    private static PasswordBox PasswordInput() => new() { Width = 240, Padding = new Thickness(10, 7, 10, 7), Background = BrushFrom("#0D1524"), Foreground = TextBrush, BorderBrush = LineBrush, Margin = new Thickness(0, 7, 0, 13) };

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

public sealed class UsageRow : INotifyPropertyChanged
{
    private readonly Action<string, int> _changed;
    private int _usedSeconds;
    private int _dailyLimitMinutes;
    public string ProcessName { get; }
    public string DisplayName { get; }
    public string UsedText => TimeSpan.FromSeconds(_usedSeconds).ToString(@"hh\:mm\:ss");
    public string LimitText => _dailyLimitMinutes <= 0 ? "Без лимита" : $"{_dailyLimitMinutes} мин";
    public int DailyLimitMinutes
    {
        get => _dailyLimitMinutes;
        set
        {
            var next = Math.Clamp(value, 0, 1440);
            if (_dailyLimitMinutes == next) return;
            _dailyLimitMinutes = next;
            OnPropertyChanged();
            OnPropertyChanged(nameof(LimitText));
            _changed(ProcessName, next);
        }
    }
    public event PropertyChangedEventHandler? PropertyChanged;
    public UsageRow(string name, int seconds, int limit, Action<string, int> changed)
    {
        ProcessName = name;
        DisplayName = string.IsNullOrWhiteSpace(name) ? "Приложение" : char.ToUpperInvariant(name[0]) + name[1..];
        _usedSeconds = seconds;
        _dailyLimitMinutes = limit;
        _changed = changed;
    }
    public void UpdateUsed(int value) { if (_usedSeconds == value) return; _usedSeconds = value; OnPropertyChanged(nameof(UsedText)); }
    public void UpdateLimit(int value) { if (_dailyLimitMinutes == value) return; _dailyLimitMinutes = value; OnPropertyChanged(nameof(DailyLimitMinutes)); OnPropertyChanged(nameof(LimitText)); }
    private void OnPropertyChanged([CallerMemberName] string? name = null) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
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
