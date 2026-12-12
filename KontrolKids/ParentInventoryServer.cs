using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace KontrolKids;

/// <summary>
/// Read-only installed application inventory endpoint for devices on the same private LAN.
/// No remote settings or process-control commands are accepted by this endpoint.
/// </summary>
internal sealed class ParentInventoryServer : IDisposable
{
    public const int Port = 43822;

    private readonly Func<IReadOnlyList<InstalledAppInfo>> _catalog;
    private readonly string _deviceId;
    private readonly object _sync = new();
    private TcpListener? _listener;
    private CancellationTokenSource? _cancellation;

    public ParentInventoryServer(string deviceId, Func<IReadOnlyList<InstalledAppInfo>> catalog)
    {
        _deviceId = deviceId;
        _catalog = catalog;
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
                timeout.CancelAfter(TimeSpan.FromSeconds(5));
                var requestLine = await reader.ReadLineAsync(timeout.Token).ConfigureAwait(false);
                if (string.IsNullOrWhiteSpace(requestLine) || requestLine.Length > 8192) return;

                using var request = JsonDocument.Parse(requestLine);
                var root = request.RootElement;
                if (!root.TryGetProperty("type", out var type) ||
                    type.ValueKind != JsonValueKind.String ||
                    type.GetString() != "get_installed_apps")
                    return;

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

                var response = JsonSerializer.Serialize(new
                {
                    type = "installed_apps",
                    protocolVersion = 1,
                    deviceId = _deviceId,
                    deviceName = Environment.MachineName,
                    appCount = apps.Length,
                    apps
                });

                await writer.WriteLineAsync(response).ConfigureAwait(false);
            }
            catch (OperationCanceledException) { }
            catch (IOException) { }
            catch (SocketException) { }
            catch (JsonException) { }
            catch (ObjectDisposedException) { }
        }
    }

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
