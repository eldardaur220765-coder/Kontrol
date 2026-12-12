package com.kontrol.parent

import android.content.Context
import android.net.DhcpInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID

private const val DISCOVERY_PORT = 43821
private const val CONTROL_PORT = 43822
private const val PROTOCOL_VERSION = 1
private const val PREFERENCES_NAME = "kontrol_parent_connections"

private val BackgroundTop = Color(0xFF07111F)
private val BackgroundBottom = Color(0xFF17213B)
private val Panel = Color(0xDD172A40)
private val PanelBorder = Color(0x444F7295)
private val Accent = Color(0xFF91C8FF)
private val Mint = Color(0xFF75E0C1)
private val Muted = Color(0xFFB8C7D9)
private val Warning = Color(0xFFFFD18B)

data class ChildDevice(
    val id: String,
    val name: String,
    val address: String,
    val version: String
)

data class InstalledApp(
    val id: String,
    val name: String,
    val processName: String,
    val publisher: String,
    val version: String
)

data class AppUsage(
    val processName: String,
    val usedSeconds: Int
)

data class RemoteStatus(
    val dateKey: String,
    val totalUsageSeconds: Int,
    val overallLimitMinutes: Int,
    val appUsage: List<AppUsage>,
    val appLimits: Map<String, Int>
)

private data class RemoteSnapshot(
    val apps: List<InstalledApp>,
    val status: RemoteStatus
)

private enum class ParentPage {
    DEVICES, OVERVIEW, PROGRAMS, STATS
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ParentScreen(this) }
    }
}

@Composable
private fun ParentScreen(context: Context) {
    val scope = rememberCoroutineScope()
    val preferences = remember { context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE) }

    var devices by remember { mutableStateOf<List<ChildDevice>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var scanMessage by remember {
        mutableStateOf("Нажмите «Найти компьютеры», чтобы обнаружить Kontrol Kids в вашей Wi-Fi сети.")
    }
    var selected by remember { mutableStateOf<ChildDevice?>(null) }
    var page by remember { mutableStateOf(ParentPage.DEVICES) }

    var pairingCode by remember { mutableStateOf("") }
    var parentToken by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var connectionMessage by remember { mutableStateOf("") }

    var installedApps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var appLimits by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var appUsage by remember { mutableStateOf<List<AppUsage>>(emptyList()) }
    var totalUsageSeconds by remember { mutableIntStateOf(0) }
    var overallLimitMinutes by remember { mutableIntStateOf(180) }
    var overallLimitText by remember { mutableStateOf("180") }
    var statusDate by remember { mutableStateOf("") }
    var searchText by remember { mutableStateOf("") }

    var editingApp by remember { mutableStateOf<InstalledApp?>(null) }
    var editingLimitText by remember { mutableStateOf("60") }

    fun refreshDevice(device: ChildDevice, token: String) {
        if (token.isBlank()) return
        scope.launch {
            busy = true
            connectionMessage = "Получение списка программ и статистики…"
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    loadRemoteSnapshot(device.address, token)
                }
                installedApps = snapshot.apps
                appLimits = snapshot.status.appLimits
                appUsage = snapshot.status.appUsage
                totalUsageSeconds = snapshot.status.totalUsageSeconds
                overallLimitMinutes = snapshot.status.overallLimitMinutes
                overallLimitText = snapshot.status.overallLimitMinutes.toString()
                statusDate = snapshot.status.dateKey
                connectionMessage = "Подключено. Найдено программ: ${snapshot.apps.size}."
            } catch (error: Exception) {
                connectionMessage = "Не удалось получить данные: ${error.message ?: "ошибка сети"}"
            } finally {
                busy = false
            }
        }
    }

    fun scan() {
        if (scanning) return
        scanning = true
        devices = emptyList()
        selected = null
        parentToken = ""
        page = ParentPage.DEVICES
        scanMessage = "Поиск устройств в локальной сети…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { discoverDevices(context) }
            devices = result
            scanning = false
            scanMessage = if (result.isEmpty()) {
                "Компьютеры не найдены. Проверьте, что Kontrol Kids запущен, поиск включён и оба устройства находятся в одной Wi-Fi сети."
            } else {
                "Найдено компьютеров: ${result.size}. Выберите нужный ПК."
            }
        }
    }

    fun pairSelectedDevice() {
        val device = selected ?: return
        if (pairingCode.length != 6 || pairingCode.any { !it.isDigit() }) {
            connectionMessage = "Введите шестизначный код из окна Kontrol Kids на компьютере."
            return
        }
        scope.launch {
            busy = true
            connectionMessage = "Проверка кода сопряжения…"
            try {
                val response = withContext(Dispatchers.IO) {
                    sendKidsRequest(
                        device.address,
                        JSONObject().put("type", "pair").put("code", pairingCode)
                    )
                }
                if (response.optString("type") != "paired" || !response.optBoolean("success")) {
                    throw IllegalStateException(pairingError(response.optString("error")))
                }
                val token = response.optString("token")
                if (token.isBlank()) throw IllegalStateException("Компьютер не вернул ключ подключения.")
                preferences.edit().putString("token_${device.id}", token).apply()
                parentToken = token
                pairingCode = ""
                connectionMessage = "Компьютер подключён. Загружаю список установленных программ…"
                refreshDevice(device, token)
            } catch (error: Exception) {
                connectionMessage = error.message ?: "Не удалось подключиться к компьютеру."
            } finally {
                busy = false
            }
        }
    }

    fun submitLimits(newOverall: Int, newAppLimits: Map<String, Int>) {
        val device = selected ?: return
        val token = parentToken
        if (token.isBlank()) {
            connectionMessage = "Сначала подключите компьютер с помощью кода сопряжения."
            return
        }
        if (newOverall !in 0..1440 || newAppLimits.values.any { it !in 1..1440 }) {
            connectionMessage = "Лимиты должны находиться в диапазоне от 1 до 1440 минут. Для общего лимита 0 означает «без ограничения»."
            return
        }

        scope.launch {
            busy = true
            connectionMessage = "Отправка лимитов на компьютер…"
            try {
                withContext(Dispatchers.IO) {
                    val items = JSONArray()
                    newAppLimits.forEach { (processName, minutes) ->
                        items.put(
                            JSONObject()
                                .put("processName", processName)
                                .put("limitMinutes", minutes)
                        )
                    }
                    val request = JSONObject()
                        .put("type", "set_limits")
                        .put("token", token)
                        .put("overallLimitMinutes", newOverall)
                        .put("appLimits", items)
                    val response = sendKidsRequest(device.address, request)
                    if (response.optString("type") != "limits_saved" || !response.optBoolean("success")) {
                        throw IllegalStateException(pairingError(response.optString("error")))
                    }
                }
                appLimits = newAppLimits
                overallLimitMinutes = newOverall
                overallLimitText = newOverall.toString()
                connectionMessage = "Лимиты успешно сохранены на компьютере."
                refreshDevice(device, token)
            } catch (error: Exception) {
                connectionMessage = "Не удалось применить лимиты: ${error.message ?: "ошибка сети"}"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(selected?.id) {
        val device = selected ?: return@LaunchedEffect
        val savedToken = preferences.getString("token_${device.id}", "").orEmpty()
        parentToken = savedToken
        if (savedToken.isNotBlank()) {
            refreshDevice(device, savedToken)
        } else {
            installedApps = emptyList()
            appLimits = emptyMap()
            appUsage = emptyList()
            connectionMessage = "Компьютер обнаружен. Для подключения введите код из Kontrol Kids."
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            secondary = Mint,
            background = BackgroundTop,
            surface = Color(0xFF14263A),
            onPrimary = Color(0xFF07111F),
            onSurface = Color.White
        )
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(listOf(BackgroundTop, Color(0xFF10243A), BackgroundBottom)))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (selected == null || page == ParentPage.DEVICES) {
                    ParentBrand()
                    DevicesContent(
                        modifier = Modifier.weight(1f),
                        devices = devices,
                        scanning = scanning,
                        message = scanMessage,
                        onScan = { scan() },
                        onSelect = {
                            selected = it
                            page = ParentPage.OVERVIEW
                            pairingCode = ""
                            connectionMessage = ""
                        }
                    )
                } else {
                    val device = selected!!
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                selected = null
                                parentToken = ""
                                page = ParentPage.DEVICES
                                connectionMessage = ""
                            }
                        ) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "К списку устройств", tint = Accent)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                device.name,
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text("${device.address} · Kontrol Kids ${device.version}", color = Muted, fontSize = 11.sp)
                        }
                        Surface(color = if (parentToken.isBlank()) Color(0x443D5368) else Color(0x332D705E), shape = RoundedCornerShape(20.dp)) {
                            Text(
                                if (parentToken.isBlank()) "Не подключён" else "Подключён",
                                color = if (parentToken.isBlank()) Warning else Mint,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (parentToken.isBlank()) {
                        PairingContent(
                            modifier = Modifier.weight(1f),
                            code = pairingCode,
                            onCodeChange = { pairingCode = it.filter(Char::isDigit).take(6) },
                            onPair = { pairSelectedDevice() },
                            busy = busy,
                            message = connectionMessage
                        )
                    } else {
                        ConnectionStatus(
                            message = connectionMessage,
                            busy = busy,
                            onRefresh = { refreshDevice(device, parentToken) }
                        )
                        when (page) {
                            ParentPage.OVERVIEW -> OverviewContent(
                                modifier = Modifier.weight(1f),
                                totalUsageSeconds = totalUsageSeconds,
                                overallLimitMinutes = overallLimitMinutes,
                                overallLimitText = overallLimitText,
                                onOverallLimitChange = { overallLimitText = it },
                                onSaveOverall = {
                                    val value = overallLimitText.toIntOrNull()
                                    if (value == null || value !in 0..1440) {
                                        connectionMessage = "Введите число от 0 до 1440 минут."
                                    } else {
                                        submitLimits(value, appLimits)
                                    }
                                },
                                statusDate = statusDate,
                                message = connectionMessage
                            )
                            ParentPage.PROGRAMS -> ProgramsContent(
                                modifier = Modifier.weight(1f),
                                apps = installedApps,
                                appLimits = appLimits,
                                searchText = searchText,
                                onSearchChange = { searchText = it },
                                onSelectApp = { app ->
                                    editingApp = app
                                    editingLimitText = (appLimits[app.processName] ?: 60).toString()
                                },
                                message = connectionMessage,
                                onRefresh = { refreshDevice(device, parentToken) }
                            )
                            ParentPage.STATS -> StatsContent(
                                modifier = Modifier.weight(1f),
                                appUsage = appUsage,
                                apps = installedApps,
                                totalUsageSeconds = totalUsageSeconds,
                                overallLimitMinutes = overallLimitMinutes
                            )
                            else -> Unit
                        }

                        NavigationBar(containerColor = Color(0xCC0D1A2A), tonalElevation = 0.dp) {
                            NavigationBarItem(
                                selected = page == ParentPage.OVERVIEW,
                                onClick = { page = ParentPage.OVERVIEW },
                                icon = { Icon(Icons.Default.Home, contentDescription = null) },
                                label = { Text("Обзор") },
                                colors = navigationColors()
                            )
                            NavigationBarItem(
                                selected = page == ParentPage.PROGRAMS,
                                onClick = { page = ParentPage.PROGRAMS },
                                icon = { Icon(Icons.Default.Apps, contentDescription = null) },
                                label = { Text("Программы") },
                                colors = navigationColors()
                            )
                            NavigationBarItem(
                                selected = page == ParentPage.STATS,
                                onClick = { page = ParentPage.STATS },
                                icon = { Icon(Icons.Default.BarChart, contentDescription = null) },
                                label = { Text("Статистика") },
                                colors = navigationColors()
                            )
                        }
                    }
                }
            }
        }

        editingApp?.let { app ->
            AlertDialog(
                onDismissRequest = { editingApp = null },
                title = { Text(app.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Процесс Windows: ${app.processName}", color = Muted, fontSize = 12.sp)
                        if (app.publisher.isNotBlank()) {
                            Text("Издатель: ${app.publisher}", color = Muted, fontSize = 12.sp)
                        }
                        OutlinedTextField(
                            value = editingLimitText,
                            onValueChange = { editingLimitText = it.filter(Char::isDigit).take(4) },
                            label = { Text("Дневной лимит, минут") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val minutes = editingLimitText.toIntOrNull()
                        if (minutes == null || minutes !in 1..1440) {
                            connectionMessage = "Лимит приложения должен быть от 1 до 1440 минут."
                        } else {
                            val updated = appLimits + (app.processName to minutes)
                            submitLimits(overallLimitMinutes, updated)
                            editingApp = null
                        }
                    }) { Text("Сохранить лимит") }
                },
                dismissButton = {
                    Row {
                        if (appLimits.containsKey(app.processName)) {
                            TextButton(onClick = {
                                val updated = appLimits - app.processName
                                submitLimits(overallLimitMinutes, updated)
                                editingApp = null
                            }) { Text("Снять лимит", color = Color(0xFFE58D8D)) }
                        }
                        TextButton(onClick = { editingApp = null }) { Text("Отмена") }
                    }
                },
                containerColor = Color(0xFF172A40),
                titleContentColor = Color.White,
                textContentColor = Muted
            )
        }
    }
}

@Composable
private fun ParentBrand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(color = Color(0x332C6471), shape = RoundedCornerShape(15.dp)) {
            Icon(Icons.Default.Wifi, contentDescription = null, tint = Accent, modifier = Modifier.padding(11.dp).size(28.dp))
        }
        Column(Modifier.weight(1f)) {
            Text("KONTROL PARENT", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Text("Родительский контроль", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Surface(color = Color(0x332D4560), shape = RoundedCornerShape(14.dp)) {
            Text("LAN", color = Mint, modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DevicesContent(
    modifier: Modifier,
    devices: List<ChildDevice>,
    scanning: Boolean,
    message: String,
    onScan: () -> Unit,
    onSelect: (ChildDevice) -> Unit
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            color = Panel,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth().border(1.dp, PanelBorder, RoundedCornerShape(22.dp))
        ) {
            Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("Поиск устройств", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Найдите компьютер ребёнка с запущенным Kontrol Kids в той же локальной сети.",
                    color = Muted,
                    fontSize = 13.sp
                )
                Button(onClick = onScan, enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
                    if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (scanning) "Идёт поиск…" else "Найти компьютеры")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (scanning) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    else Icon(
                        if (devices.isEmpty()) Icons.Default.WifiOff else Icons.Default.Wifi,
                        contentDescription = null,
                        tint = if (devices.isEmpty()) Muted else Mint,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(message, color = Muted, fontSize = 11.sp)
                }
            }
        }

        Text("НАЙДЕННЫЕ КОМПЬЮТЕРЫ", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        if (devices.isEmpty() && !scanning) {
            Surface(color = Color(0x1AFFFFFF), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Computer, contentDescription = null, tint = Color(0xFF7188A1), modifier = Modifier.size(38.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Пока нет найденных устройств", color = Muted, fontWeight = FontWeight.Medium)
                }
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
            items(devices, key = { it.id }) { device ->
                Surface(
                    onClick = { onSelect(device) },
                    color = Panel,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().border(1.dp, PanelBorder, RoundedCornerShape(18.dp))
                ) {
                    Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Computer, contentDescription = null, tint = Accent, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(device.address, color = Muted, fontSize = 12.sp)
                            Text("Kontrol Kids ${device.version}", color = Mint, fontSize = 11.sp)
                        }
                        Text("Найден", color = Mint, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PairingContent(
    modifier: Modifier,
    code: String,
    onCodeChange: (String) -> Unit,
    onPair: () -> Unit,
    busy: Boolean,
    message: String
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            color = Panel,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth().border(1.dp, PanelBorder, RoundedCornerShape(22.dp))
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Подключение родительского устройства", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Откройте настройки Kontrol Kids на компьютере и найдите шестизначный код подключения родителя.",
                    color = Muted,
                    fontSize = 13.sp
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = onCodeChange,
                    label = { Text("Код подключения") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(onClick = onPair, enabled = !busy && code.length == 6, modifier = Modifier.fillMaxWidth()) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text("Подключить компьютер")
                }
                Text(message, color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ConnectionStatus(message: String, busy: Boolean, onRefresh: () -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.Wifi, contentDescription = null, tint = Mint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(message.ifBlank { "Компьютер подключён." }, color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = onRefresh, enabled = !busy) {
                Icon(Icons.Default.Refresh, contentDescription = "Обновить данные", tint = Accent)
            }
        }
    }
}

@Composable
private fun OverviewContent(
    modifier: Modifier,
    totalUsageSeconds: Int,
    overallLimitMinutes: Int,
    overallLimitText: String,
    onOverallLimitChange: (String) -> Unit,
    onSaveOverall: () -> Unit,
    statusDate: String,
    message: String
) {
    val remainingSeconds = if (overallLimitMinutes > 0) {
        (overallLimitMinutes * 60 - totalUsageSeconds).coerceAtLeast(0)
    } else null

    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Surface(
                color = Color(0x332D705E),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x4475E0C1), RoundedCornerShape(20.dp))
            ) {
                Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("ДО БЛОКИРОВКИ КОМПЬЮТЕРА", color = Mint, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text(
                        remainingSeconds?.let(::formatDuration) ?: "Без лимита",
                        color = Color.White,
                        fontSize = 31.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        if (remainingSeconds == null) "Общий лимит ПК не установлен" else "Использовано: ${formatDuration(totalUsageSeconds)}",
                        color = Muted,
                        fontSize = 11.sp
                    )
                    if (statusDate.isNotBlank()) Text("Данные за $statusDate", color = Muted, fontSize = 10.sp)
                }
            }
        }
        item {
            Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().border(1.dp, PanelBorder, RoundedCornerShape(18.dp))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Общий дневной лимит компьютера", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text("Сколько времени компьютер может использоваться за день. 0 — без ограничения.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = overallLimitText,
                        onValueChange = { onOverallLimitChange(it.filter(Char::isDigit).take(4)) },
                        label = { Text("Минут в день") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(onClick = onSaveOverall, modifier = Modifier.fillMaxWidth()) {
                        Text("Применить лимит на ПК")
                    }
                }
            }
        }
        if (message.isNotBlank()) {
            item { Text(message, color = Muted, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun ProgramsContent(
    modifier: Modifier,
    apps: List<InstalledApp>,
    appLimits: Map<String, Int>,
    searchText: String,
    onSearchChange: (String) -> Unit,
    onSelectApp: (InstalledApp) -> Unit,
    message: String,
    onRefresh: () -> Unit
) {
    val filteredApps = remember(apps, searchText) {
        apps.filter {
            searchText.isBlank() ||
                it.name.contains(searchText, true) ||
                it.processName.contains(searchText, true) ||
                it.publisher.contains(searchText, true)
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Установленные программы", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("Список получен с компьютера · ${apps.size} программ", color = Muted, fontSize = 11.sp)
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "Обновить список", tint = Accent)
            }
        }
        OutlinedTextField(
            value = searchText,
            onValueChange = onSearchChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            placeholder = { Text("Поиск программы") }
        )
        if (filteredApps.isEmpty()) {
            Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Apps, contentDescription = null, tint = Accent, modifier = Modifier.size(34.dp))
                    Text(
                        if (apps.isEmpty()) "Компьютер не передал список программ" else "Ничего не найдено",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Проверьте, что Kontrol Kids запущен и разрешён в брандмауэре Windows для частной сети.",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filteredApps, key = { it.id }) { app ->
                    val limit = appLimits[app.processName]
                    Surface(
                        onClick = { onSelectApp(app) },
                        color = Panel,
                        shape = RoundedCornerShape(15.dp),
                        modifier = Modifier.fillMaxWidth().border(1.dp, PanelBorder, RoundedCornerShape(15.dp))
                    ) {
                        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Apps, contentDescription = null, tint = Accent, modifier = Modifier.size(25.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(app.processName, color = Muted, fontSize = 10.sp)
                                if (app.publisher.isNotBlank()) {
                                    Text(app.publisher, color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(if (limit == null) "Без лимита" else "$limit мин/день", color = if (limit == null) Muted else Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text(if (limit == null) "Назначить" else "Изменить", color = Accent, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = Muted, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun StatsContent(
    modifier: Modifier,
    appUsage: List<AppUsage>,
    apps: List<InstalledApp>,
    totalUsageSeconds: Int,
    overallLimitMinutes: Int
) {
    val nameByProcess = remember(apps) { apps.associate { it.processName.lowercase() to it.name } }
    val sorted = remember(appUsage) { appUsage.sortedByDescending { it.usedSeconds } }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Статистика использования", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Использование компьютера сегодня", color = Muted, fontSize = 12.sp)
                Text(formatDuration(totalUsageSeconds), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (overallLimitMinutes > 0) "Из ${overallLimitMinutes} минут дневного лимита" else "Общий лимит не установлен",
                    color = Muted,
                    fontSize = 11.sp
                )
            }
        }
        Text("По приложениям", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        if (sorted.isEmpty()) {
            Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Text("Данные об использовании появятся после работы за компьютером.", color = Muted, modifier = Modifier.padding(18.dp), fontSize = 12.sp)
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sorted, key = { it.processName.lowercase() }) { item ->
                    Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(nameByProcess[item.processName.lowercase()] ?: item.processName, color = Color.White, fontWeight = FontWeight.Medium)
                                Text(item.processName, color = Muted, fontSize = 10.sp)
                            }
                            Text(formatDuration(item.usedSeconds), color = Mint, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun navigationColors() = NavigationBarItemDefaults.colors(
    selectedIconColor = Mint,
    selectedTextColor = Mint,
    unselectedIconColor = Muted,
    unselectedTextColor = Muted,
    indicatorColor = Color(0x334B83B5)
)

private fun pairingError(error: String): String = when (error) {
    "invalid_pairing_code" -> "Неверный код. Сверьте его с кодом в настройках Kontrol Kids."
    "unauthorized" -> "Сопряжение не подтверждено. Подключите устройство повторно."
    "pairing_code_required" -> "Компьютер не получил код подключения."
    "invalid_limits" -> "Компьютер отклонил некорректные лимиты."
    else -> error.ifBlank { "Неизвестная ошибка компьютера." }
}

private fun loadRemoteSnapshot(address: String, token: String): RemoteSnapshot {
    val appsResponse = sendKidsRequest(
        address,
        JSONObject().put("type", "get_installed_apps").put("token", token)
    )
    if (appsResponse.optString("type") == "error") throw IllegalStateException(pairingError(appsResponse.optString("error")))

    val statusResponse = sendKidsRequest(
        address,
        JSONObject().put("type", "get_status").put("token", token)
    )
    if (statusResponse.optString("type") == "error") throw IllegalStateException(pairingError(statusResponse.optString("error")))

    val appsJson = appsResponse.optJSONArray("apps") ?: JSONArray()
    val apps = buildList {
        for (index in 0 until appsJson.length()) {
            val item = appsJson.optJSONObject(index) ?: continue
            val processName = item.optString("processName").trim()
            val name = item.optString("name").trim()
            if (processName.isBlank() || name.isBlank()) continue
            add(
                InstalledApp(
                    id = item.optString("id", processName),
                    name = name,
                    processName = processName,
                    publisher = item.optString("publisher"),
                    version = item.optString("version")
                )
            )
        }
    }

    val usageJson = statusResponse.optJSONArray("appUsage") ?: JSONArray()
    val usage = buildList {
        for (index in 0 until usageJson.length()) {
            val item = usageJson.optJSONObject(index) ?: continue
            val processName = item.optString("processName").trim()
            if (processName.isNotBlank()) add(AppUsage(processName, item.optInt("usedSeconds", 0).coerceAtLeast(0)))
        }
    }

    val limitsJson = statusResponse.optJSONArray("appLimits") ?: JSONArray()
    val limits = buildMap {
        for (index in 0 until limitsJson.length()) {
            val item = limitsJson.optJSONObject(index) ?: continue
            val processName = item.optString("processName").trim()
            val minutes = item.optInt("limitMinutes", 0)
            if (processName.isNotBlank() && minutes in 1..1440) put(processName, minutes)
        }
    }

    val status = RemoteStatus(
        dateKey = statusResponse.optString("dateKey"),
        totalUsageSeconds = statusResponse.optInt("totalUsageSeconds", 0).coerceAtLeast(0),
        overallLimitMinutes = statusResponse.optInt("overallLimitMinutes", 0).coerceIn(0, 1440),
        appUsage = usage,
        appLimits = limits
    )
    return RemoteSnapshot(apps, status)
}

private fun sendKidsRequest(address: String, request: JSONObject): JSONObject {
    Socket().use { socket ->
        socket.connect(InetSocketAddress(address, CONTROL_PORT), 4000)
        socket.soTimeout = 7000
        socket.getOutputStream().apply {
            write((request.toString() + "\n").toByteArray(Charsets.UTF_8))
            flush()
        }

        val input = socket.getInputStream()
        val response = ByteArrayOutputStream()
        while (response.size() < 4 * 1024 * 1024) {
            val value = input.read()
            if (value < 0 || value == 10) break
            if (value != 13) response.write(value)
        }
        if (response.size() == 0) throw IllegalStateException("Компьютер не ответил. Проверьте брандмауэр Windows.")
        return JSONObject(response.toString(Charsets.UTF_8.name()))
    }
}

private fun formatDuration(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val remainder = safe % 60
    return if (hours > 0) "%d ч %02d мин".format(hours, minutes) else "%d мин %02d сек".format(minutes, remainder)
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
                InetAddress.getByAddress(
                    byteArrayOf(
                        (broadcast and 0xff).toByte(),
                        (broadcast shr 8 and 0xff).toByte(),
                        (broadcast shr 16 and 0xff).toByte(),
                        (broadcast shr 24 and 0xff).toByte()
                    )
                ).hostAddress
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
