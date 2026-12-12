package com.kontrol.parent

import android.content.Context
import android.net.DhcpInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID

private const val DISCOVERY_PORT = 43821
private const val PROTOCOL_VERSION = 1

data class ChildDevice(
    val id: String,
    val name: String,
    val address: String,
    val version: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ParentScreen(this) }
    }
}

@Composable
private fun ParentScreen(context: Context) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<ChildDevice>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Нажмите «Найти компьютеры», чтобы обнаружить Kontrol Kids в вашей Wi-Fi сети.") }
    var selected by remember { mutableStateOf<ChildDevice?>(null) }

    fun scan() {
        if (scanning) return
        scanning = true
        devices = emptyList()
        selected = null
        message = "Поиск устройств в локальной сети…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { discoverDevices(context) }
            devices = result
            scanning = false
            message = if (result.isEmpty()) {
                "Компьютеры не найдены. Проверьте, что Kontrol Kids запущен, поиск разрешён в его настройках, а оба устройства подключены к одной Wi-Fi сети."
            } else {
                "Найдено устройств: ${result.size}. Выберите компьютер для просмотра сведений."
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF91C8FF),
            secondary = Color(0xFF75E0C1),
            background = Color(0xFF07111F),
            surface = Color(0xFF14263A)
        )
    ) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.linearGradient(listOf(Color(0xFF07111F), Color(0xFF10243A), Color(0xFF17213B)))
            ).padding(20.dp)
        ) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.Wifi, null, tint = Color(0xFF91C8FF), modifier = Modifier.size(34.dp))
                    Column(Modifier.weight(1f)) {
                        Text("KONTROL PARENT", color = Color(0xFF91C8FF), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text("Родительский контроль", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    }
                    Surface(color = Color(0x332D4560), shape = RoundedCornerShape(14.dp)) {
                        Text("LAN", color = Color(0xFF75E0C1), modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), fontWeight = FontWeight.Bold)
                    }
                }

                Surface(
                    color = Color(0x332D4560),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x334F7295), RoundedCornerShape(22.dp))
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Поиск устройств", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        Text("Найдите компьютер ребёнка с запущенным Kontrol Kids в той же локальной сети.", color = Color(0xFFB8C7D9), fontSize = 14.sp)
                        Button(onClick = { scan() }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
                            if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.Refresh, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (scanning) "Идёт поиск…" else "Найти компьютеры")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (scanning) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else if (devices.isEmpty()) {
                                Icon(Icons.Default.WifiOff, null, tint = Color(0xFF91A6BC), modifier = Modifier.size(16.dp))
                            } else {
                                Icon(Icons.Default.Wifi, null, tint = Color(0xFF75E0C1), modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(message, color = Color(0xFF91A6BC), fontSize = 12.sp)
                        }
                    }
                }

                Text("НАЙДЕННЫЕ КОМПЬЮТЕРЫ", color = Color(0xFF91C8FF), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                if (devices.isEmpty() && !scanning) {
                    Surface(color = Color(0x1AFFFFFF), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Computer, null, tint = Color(0xFF7188A1), modifier = Modifier.size(38.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("Пока нет подключённых устройств", color = Color(0xFFB8C7D9), fontWeight = FontWeight.Medium)
                        }
                    }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    items(devices, key = { it.id }) { device ->
                        Surface(
                            onClick = { selected = device },
                            color = if (selected?.id == device.id) Color(0x554B83B5) else Color(0x332D4560),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x334F7295), RoundedCornerShape(18.dp))
                        ) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Computer, null, tint = Color(0xFF91C8FF), modifier = Modifier.size(32.dp))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(device.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(device.address, color = Color(0xFFB8C7D9), fontSize = 12.sp)
                                    Text("Kontrol Kids ${device.version}", color = Color(0xFF75E0C1), fontSize = 11.sp)
                                }
                                Text("Найден", color = Color(0xFF75E0C1), fontSize = 11.sp)
                            }
                        }
                    }
                }
                selected?.let { device ->
                    Surface(color = Color(0x332D4560), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Выбран компьютер: ${device.name}", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("Это обнаружение устройства. Подключение, статистика и отправка команд будут добавлены следующим этапом.", color = Color(0xFFB8C7D9), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private suspend fun discoverDevices(context: Context): List<ChildDevice> = withContext(Dispatchers.IO) {
    val found = linkedMapOf<String, ChildDevice>()
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    val lock = wifi.createMulticastLock("KontrolParentDiscovery").apply { setReferenceCounted(false) }
    try {
        lock.acquire()
        DatagramSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.broadcast = true
            socket.soTimeout = 350
            socket.bind(InetSocketAddress(0))

            val nonce = UUID.randomUUID().toString()
            // The request is a LAN discovery probe only. It carries no personal data or control command.
            val request = JSONObject().apply {
                put("type", "kontrol_discover")
                put("action", "kontrol_discover")
                put("command", "kontrol_discover")
                put("message", "kontrol_discover")
                put("kind", "kontrol_discover")
                put("protocol", PROTOCOL_VERSION)
                put("protocol_version", PROTOCOL_VERSION)
                put("nonce", nonce)
                put("scan_nonce", nonce)
            }.toString().toByteArray(Charsets.UTF_8)
            val dhcp: DhcpInfo? = runCatching { wifi.dhcpInfo }.getOrNull()
            val calculatedBroadcast = dhcp?.let {
                val broadcast = (it.ipAddress and it.netmask) or it.netmask.inv()
                InetAddress.getByAddress(byteArrayOf(
                    (broadcast and 0xff).toByte(),
                    (broadcast shr 8 and 0xff).toByte(),
                    (broadcast shr 16 and 0xff).toByte(),
                    (broadcast shr 24 and 0xff).toByte()
                )).hostAddress
            }
            val targets = (listOfNotNull(calculatedBroadcast, "255.255.255.255", "192.168.0.255", "192.168.1.255")).distinct()
            targets.forEach { host ->
                runCatching {
                    socket.send(DatagramPacket(request, request.size, InetAddress.getByName(host), DISCOVERY_PORT))
                }
            }

            val deadline = System.currentTimeMillis() + 3200
            val buffer = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.soTimeout = (deadline - System.currentTimeMillis()).coerceAtLeast(100).toInt()
                    socket.receive(packet)
                    val json = runCatching {
                        JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
                    }.getOrNull() ?: continue

                    val type = json.optString("type", json.optString("message_type", ""))
                    val id = json.optString("installation_id", json.optString("device_id", json.optString("id", "")))
                    val name = json.optString("computer_name", json.optString("device_name", json.optString("name", "")))
                    val version = json.optString("app_version", json.optString("version", ""))
                    val responseNonce = json.optString("nonce", json.optString("scan_nonce", nonce))
                    val looksLikeKontrol = type.contains("kontrol", true) || id.isNotBlank() || name.isNotBlank()
                    if (!looksLikeKontrol || responseNonce != nonce || id.isBlank() || name.isBlank()) continue
                    val address = packet.address.hostAddress ?: continue
                    found[id] = ChildDevice(id, name, address, version.ifBlank { "неизвестна" })
                } catch (_: SocketTimeoutException) {
                    break
                }
            }
        }
    } catch (_: Exception) {
        // Network unavailable, Wi-Fi disabled, or permission denied: show an empty result.
    } finally {
        runCatching { if (lock.isHeld) lock.release() }
    }
    found.values.toList()
}
