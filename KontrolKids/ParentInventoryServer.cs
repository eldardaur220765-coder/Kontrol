using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace KontrolKids;

/// <summary>
/// LAN API for the paired Android parent app. Pairing is initiated with the
/// six-digit code shown in the Kids settings screen. All later requests require
/// the random bearer token issued during pairing.
/// </summary>
internal sealed class ParentInventoryServer : IDisposable
{
    public const int Port = 43822;

    private readonly Func<IReadOnlyList<InstalledAppInfo>> _catalog;
    private readonly Func<string> _pairingCode;
    private readonly Func<string?> _getToken;
    private readonly Action<string> _saveToken;
    private readonly Func<object> _status;
    private readonly Action<int, Dictionary<string, int>> _applyLimits;
    private readonly string _deviceId;
    private readonly object _sync = new();
    private TcpListener? _listener;
    private CancellationTokenSource? _cancellation;

    public ParentInventoryServer(
        string deviceId,
        Func<IReadOnlyList<InstalledAppInfo>> catalog,
        Func<string> pairingCode,
        Func<string?> getToken,
        Action<string> saveToken,
        Func<object> status,
        Action<int, Dictionary<string, int>> applyLimits)
    {
        _deviceId = deviceId;
        _catalog = catalog;
        _pairingCode = pairingCode;
        _getToken = getToken;
        _saveToken = saveToken;
        _status = status;
        _applyLimits = applyLimits;
    }

    public bool Start(out string? error)
    {
        lock (_sync)
        {
            if (_listener is not null)
            {
                error = null;
                return true;
            }

            try
            {
                var listener = new TcpListener(IPAddress.Any, Port);
                listener.Start(16);
                var cancellation = new CancellationTokenSource();
                _listener = listener;
                _cancellation = cancellation;
                _ = Task.Run(() => AcceptLoopAsync(listener, cancellation.Token));
                error = null;
                return true;
            }
            catch (Exception ex) when (ex is SocketException or ObjectDisposedException or InvalidOperationException)
            {
                _listener?.Stop();
                _listener = null;
                _cancellation?.Dispose();
                _cancellation = null;
                error = ex.Message;
                return false;
            }
        }
    }

    public void Stop()
    {
        lock (_sync)
        {
            var listener = _listener;
            var cancellation = _cancellation;
            _listener = null;
            _cancellation = null;
            try { cancellation?.Cancel(); } catch { }
            try { listener?.Stop(); } catch { }
            try { cancellation?.Dispose(); } catch { }
        }
    }

    private async Task AcceptLoopAsync(TcpListener listener, CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            TcpClient client;
            try { client = await listener.AcceptTcpClientAsync(token).ConfigureAwait(false); }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { break; }
            catch (ObjectDisposedException) { break; }
            catch (SocketException) when (token.IsCancellationRequested) { break; }
            catch (SocketException) { continue; }

            _ = Task.Run(() => HandleClientAsync(client, token), CancellationToken.None);
        }
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken token)
    {
        using (client)
        {
            try
            {
                if (client.Client.RemoteEndPoint is not IPEndPoint remote || !IsPrivateAddress(remote.Address))
                    return;

                client.ReceiveTimeout = 5000;
                client.SendTimeout = 5000;
                await using var stream = client.GetStream();
                using var reader = new StreamReader(stream, Encoding.UTF8, false, 4096, leaveOpen: true);
                await using var writer = new StreamWriter(stream, new UTF8Encoding(false), 4096, leaveOpen: true)
                {
                    AutoFlush = true,
                    NewLine = "\n"
                };

                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
                timeout.CancelAfter(TimeSpan.FromSeconds(8));
                var requestLine = await reader.ReadLineAsync(timeout.Token).ConfigureAwait(false);
                if (string.IsNullOrWhiteSpace(requestLine) || requestLine.Length > 32_768) return;

                using var request = JsonDocument.Parse(requestLine);
                var root = request.RootElement;
                if (!TryGetString(root, "type", out var requestType)) return;

                switch (requestType)
                {
                    case "pair":
                        await HandlePairAsync(root, writer).ConfigureAwait(false);
                        break;

                    case "get_installed_apps":
                        if (!IsAuthorized(root))
                        {
                            await WriteResponseAsync(writer, new { type = "error", error = "unauthorized" }).ConfigureAwait(false);
                            break;
                        }
                        var apps = _catalog()
                            .Select(app => new
                            {
                                id = app.Id,
                                name = app.Name,
                                processName = app.ProcessName,
                                publisher = app.Publisher,
                                version = app.Version
                            })
                            .ToArray();
                        await WriteResponseAsync(writer, new
                        {
                            type = "installed_apps",
                            protocolVersion = 1,
                            deviceId = _deviceId,
                            deviceName = Environment.MachineName,
                            appCount = apps.Length,
                            apps
                        }).ConfigureAwait(false);
                        break;

                    case "get_status":
                        if (!IsAuthorized(root))
                        {
                            await WriteResponseAsync(writer, new { type = "error", error = "unauthorized" }).ConfigureAwait(false);
                            break;
                        }
                        await WriteResponseAsync(writer, _status()).ConfigureAwait(false);
                        break;

                    case "set_limits":
                        if (!IsAuthorized(root))
                        {
                            await WriteResponseAsync(writer, new { type = "error", error = "unauthorized" }).ConfigureAwait(false);
                            break;
                        }
                        if (!TryParseLimits(root, out var overallLimit, out var appLimits, out var validationError))
                        {
                            await WriteResponseAsync(writer, new { type = "error", error = validationError }).ConfigureAwait(false);
                            break;
                        }
                        _applyLimits(overallLimit, appLimits);
                        await WriteResponseAsync(writer, new { type = "limits_saved", success = true }).ConfigureAwait(false);
                        break;

                    default:
                        await WriteResponseAsync(writer, new { type = "error", error = "unknown_command" }).ConfigureAwait(false);
                        break;
                }
            }
            catch (OperationCanceledException) { }
            catch (IOException) { }
            catch (SocketException) { }
            catch (JsonException) { }
            catch (ObjectDisposedException) { }
            catch (InvalidOperationException) { }
        }
    }

    private async Task HandlePairAsync(JsonElement root, StreamWriter writer)
    {
        if (!TryGetString(root, "code", out var suppliedCode))
        {
            await WriteResponseAsync(writer, new { type = "error", error = "pairing_code_required" }).ConfigureAwait(false);
            return;
        }

        var expected = _pairingCode();
        var suppliedBytes = Encoding.UTF8.GetBytes(suppliedCode);
        var expectedBytes = Encoding.UTF8.GetBytes(expected);
        var matches = suppliedBytes.Length == expectedBytes.Length &&
            CryptographicOperations.FixedTimeEquals(suppliedBytes, expectedBytes);
        if (!matches)
        {
            await WriteResponseAsync(writer, new { type = "error", error = "invalid_pairing_code" }).ConfigureAwait(false);
            return;
        }

        var authToken = _getToken();
        if (string.IsNullOrWhiteSpace(authToken))
        {
            authToken = Convert.ToHexString(RandomNumberGenerator.GetBytes(32));
            _saveToken(authToken);
        }

        await WriteResponseAsync(writer, new
        {
            type = "paired",
            success = true,
            deviceId = _deviceId,
            token = authToken
        }).ConfigureAwait(false);
    }

    private bool IsAuthorized(JsonElement root)
    {
        if (!TryGetString(root, "token", out var suppliedToken)) return false;
        var expectedToken = _getToken();
        if (string.IsNullOrWhiteSpace(expectedToken)) return false;
        var suppliedBytes = Encoding.UTF8.GetBytes(suppliedToken);
        var expectedBytes = Encoding.UTF8.GetBytes(expectedToken);
        return suppliedBytes.Length == expectedBytes.Length &&
            CryptographicOperations.FixedTimeEquals(suppliedBytes, expectedBytes);
    }

    private static bool TryParseLimits(
        JsonElement root,
        out int overallLimit,
        out Dictionary<string, int> appLimits,
        out string error)
    {
        overallLimit = 0;
        appLimits = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        error = "invalid_limits";

        if (!root.TryGetProperty("overallLimitMinutes", out var overallElement) ||
            !overallElement.TryGetInt32(out overallLimit) ||
            overallLimit is < 0 or > 1440)
            return false;

        if (!root.TryGetProperty("appLimits", out var appsElement) || appsElement.ValueKind != JsonValueKind.Array)
            return false;

        if (appsElement.GetArrayLength() > 500)
        {
            error = "too_many_app_limits";
            return false;
        }

        foreach (var item in appsElement.EnumerateArray())
        {
            if (!TryGetString(item, "processName", out var processName) ||
                !item.TryGetProperty("limitMinutes", out var limitElement) ||
                !limitElement.TryGetInt32(out var minutes) ||
                string.IsNullOrWhiteSpace(processName) ||
                processName.Length > 100 ||
                processName.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 ||
                minutes is < 1 or > 1440)
                return false;

            appLimits[Path.GetFileNameWithoutExtension(processName)] = minutes;
        }

        error = "";
        return true;
    }

    private static bool TryGetString(JsonElement root, string property, out string value)
    {
        value = "";
        if (!root.TryGetProperty(property, out var element) || element.ValueKind != JsonValueKind.String)
            return false;
        value = element.GetString() ?? "";
        return value.Length > 0;
    }

    private static Task WriteResponseAsync(StreamWriter writer, object response) =>
        writer.WriteLineAsync(JsonSerializer.Serialize(response));

    private static bool IsPrivateAddress(IPAddress address)
    {
        if (IPAddress.IsLoopback(address)) return true;
        if (address.AddressFamily != AddressFamily.InterNetwork) return false;
        var bytes = address.GetAddressBytes();
        return bytes[0] == 10 ||
               (bytes[0] == 172 && bytes[1] is >= 16 and <= 31) ||
               (bytes[0] == 192 && bytes[1] == 168) ||
               (bytes[0] == 169 && bytes[1] == 254);
    }

    public void Dispose() => Stop();
}
