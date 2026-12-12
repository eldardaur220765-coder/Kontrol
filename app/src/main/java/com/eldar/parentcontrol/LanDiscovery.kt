package com.eldar.parentcontrol

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class FoundDevice(
    val deviceId: String,
    val deviceName: String,
    val ip: String,
    val appVersion: String,
    val protocolVersion: Int
)

internal object LanDiscovery {
    const val DISCOVERY_PORT = 43821
    private const val PROTOCOL_VERSION = 1
    private const val RESPONSE_TYPE = "kontrol_kids"
    private const val SCAN_DURATION_MS = 5_000L
    private const val SOCKET_TIMEOUT_MS = 250

    suspend fun scan(context: Context): List<FoundDevice> = withContext(Dispatchers.IO) {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = connectivity.activeNetwork
            ?: throw IOException("Нет активного сетевого подключения.")
        val capabilities = connectivity.getNetworkCapabilities(activeNetwork)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            throw IOException("Подключите телефон к Wi-Fi сети, где находится детский компьютер.")
        }

        val broadcastAddresses = findBroadcastAddresses()
        if (broadcastAddresses.isEmpty()) {
            throw IOException("Не удалось определить адрес локальной Wi-Fi сети. Проверьте подключение к Wi-Fi.")
        }

        val nonce = UUID.randomUUID().toString()
        val request = JSONObject()
            .put("type", "kontrol_discover")
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("nonce", nonce)
            .put("client", "Kontrol Parent")
            .toString()
            .toByteArray(StandardCharsets.UTF_8)

        val devices = linkedMapOf<String, FoundDevice>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = SOCKET_TIMEOUT_MS

            broadcastAddresses.forEach { address ->
                socket.send(DatagramPacket(request, request.size, address, DISCOVERY_PORT))
            }

            val deadline = SystemClock.elapsedRealtime() + SCAN_DURATION_MS
            while (SystemClock.elapsedRealtime() < deadline) {
                val buffer = ByteArray(4096)
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }

                val payload = try {
                    JSONObject(String(packet.data, 0, packet.length, StandardCharsets.UTF_8))
                } catch (_: Exception) {
                    continue
                }

                if (payload.optString("type") != RESPONSE_TYPE) continue
                if (payload.optInt("protocolVersion", -1) != PROTOCOL_VERSION) continue
                if (payload.optString("nonce") != nonce) continue

                val deviceId = payload.optString("deviceId").trim()
                val name = payload.optString("deviceName").trim()
                if (deviceId.isBlank() || name.isBlank()) continue

                val ip = packet.address.hostAddress ?: continue
                val device = FoundDevice(
                    deviceId = deviceId.take(128),
                    deviceName = name.take(64),
                    ip = ip,
                    appVersion = payload.optString("appVersion", "неизвестно").take(32),
                    protocolVersion = payload.optInt("protocolVersion", PROTOCOL_VERSION)
                )
                devices[device.deviceId] = device
            }
        }
        devices.values.sortedBy { it.deviceName.lowercase() }
    }

    private fun findBroadcastAddresses(): Set<InetAddress> {
        val addresses = linkedSetOf<InetAddress>()
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptySet()
        while (interfaces.hasMoreElements()) {
            val networkInterface = interfaces.nextElement()
            try {
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                for (interfaceAddress in networkInterface.interfaceAddresses) {
                    if (interfaceAddress.address !is Inet4Address) continue
                    val broadcast = interfaceAddress.broadcast ?: continue
                    if (broadcast.isLoopbackAddress || broadcast.isMulticastAddress) continue
                    addresses += broadcast
                }
            } catch (_: Exception) {
                // An interface may disappear while the phone roams between Wi-Fi access points.
            }
        }
        return addresses
    }
}
