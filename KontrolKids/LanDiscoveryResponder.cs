using System.Net;
using System.Net.Sockets;
using System.Text.Json;

namespace KontrolKids;

/// <summary>
/// Responds only to the parent's explicit UDP discovery packet. It exposes
/// installation identity, machine name and app version; it does not accept
/// remote commands or transfer activity data.
/// </summary>
internal sealed class LanDiscoveryResponder : IDisposable
{
    private const int DiscoveryPort = 43821;
    private const int ProtocolVersion = 1;
    private const string RequestType = "kontrol_discover";
    private const string ResponseType = "kontrol_kids";
    private const string AppVersion = "0.2.0";

    private readonly string _deviceId;
    private readonly object _sync = new();
    private UdpClient? _listener;
    private CancellationTokenSource? _cancellation;

    public LanDiscoveryResponder(string deviceId)
    {
        _deviceId = string.IsNullOrWhiteSpace(deviceId)
            ? Guid.NewGuid().ToString("N")
            : deviceId;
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
                var listener = new UdpClient(AddressFamily.InterNetwork);
                listener.Client.ExclusiveAddressUse = false;
                listener.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                listener.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryPort));

                var cancellation = new CancellationTokenSource();
                _listener = listener;
                _cancellation = cancellation;
                _ = Task.Run(() => ListenAsync(listener, cancellation.Token));
                error = null;
                return true;
            }
            catch (Exception ex) when (ex is SocketException or ObjectDisposedException or InvalidOperationException)
            {
                _listener?.Dispose();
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
            var cancellation = _cancellation;
            var listener = _listener;
            _cancellation = null;
            _listener = null;

            try { cancellation?.Cancel(); } catch { }
            try { listener?.Dispose(); } catch { }
            try { cancellation?.Dispose(); } catch { }
        }
    }

    private async Task ListenAsync(UdpClient listener, CancellationToken cancellationToken)
    {
        while (!cancellationToken.IsCancellationRequested)
        {
            UdpReceiveResult received;
            try
            {
                received = await listener.ReceiveAsync(cancellationToken).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
            {
                break;
            }
            catch (ObjectDisposedException)
            {
                break;
            }
            catch (SocketException) when (cancellationToken.IsCancellationRequested)
            {
                break;
            }

            try
            {
                using var document = JsonDocument.Parse(received.Buffer);
                var root = document.RootElement;

                if (!root.TryGetProperty("type", out var typeValue) ||
                    typeValue.ValueKind != JsonValueKind.String ||
                    typeValue.GetString() != RequestType)
                    continue;

                // Parent builds have used both JSON naming conventions.
                if (!TryReadProtocolVersion(root, out var requestVersion) ||
                    requestVersion != ProtocolVersion)
                    continue;

                if (!root.TryGetProperty("nonce", out var nonceValue) ||
                    nonceValue.ValueKind != JsonValueKind.String)
                    continue;

                var nonce = nonceValue.GetString();
                if (string.IsNullOrWhiteSpace(nonce) || nonce.Length > 64)
                    continue;

                var computerName = Environment.MachineName;
                var response = JsonSerializer.SerializeToUtf8Bytes(new
                {
                    type = ResponseType,
                    message_type = ResponseType,
                    protocolVersion = ProtocolVersion,
                    protocol_version = ProtocolVersion,
                    nonce,
                    scan_nonce = nonce,

                    // Include both naming styles so existing Parent APK builds
                    // can read the same discovery response.
                    installation_id = _deviceId,
                    device_id = _deviceId,
                    deviceId = _deviceId,
                    id = _deviceId,

                    computer_name = computerName,
                    device_name = computerName,
                    deviceName = computerName,
                    name = computerName,

                    app_version = AppVersion,
                    appVersion = AppVersion,
                    version = AppVersion
                });

                await listener.SendAsync(response, received.RemoteEndPoint, cancellationToken)
                    .ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
            {
                break;
            }
            catch (ObjectDisposedException)
            {
                break;
            }
            catch (SocketException) when (cancellationToken.IsCancellationRequested)
            {
                break;
            }
            catch (JsonException)
            {
                // Ignore unrelated or malformed LAN datagrams.
            }
            catch (SocketException)
            {
                // A reply may fail when the sender leaves the network.
            }
        }
    }

    private static bool TryReadProtocolVersion(JsonElement root, out int version)
    {
        foreach (var propertyName in new[] { "protocolVersion", "protocol_version", "protocol" })
        {
            if (root.TryGetProperty(propertyName, out var value) &&
                value.ValueKind == JsonValueKind.Number &&
                value.TryGetInt32(out version))
                return true;
        }

        version = 0;
        return false;
    }

    public void Dispose() => Stop();
}
