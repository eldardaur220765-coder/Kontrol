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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID

private const val DISCOVERY_PORT = 43821
private const val INVENTORY_PORT = 43822
private const val PROTOCOL_VERSION = 1
private const val PREFERENCES_NAME = "kontrol_parent_drafts"

private val BackgroundTop = Color(0xFF07111F)
private val BackgroundBottom = Color(0xFF17213B)
private val Panel = Color(0xDD172A40)
private val PanelBorder = Color(0x444F7295)
private val Accent = Color(0xFF91C8FF)
private val Mint = Color(0xFF75E0C1)
private val Muted = Color(0xFFB8C7D9)

data class ChildDevice(
    val id: String,
    val name: String,
    val address: String,
    val version: String
)

data class InstalledPcApp(
    val id: String,
    val name: String,
    val processName: String,
    val publisher: String,
    val version: String
)

data class AppLimitDraft(
    val processName: String,
    val limitMinutes: Int,
    val displayName: String
)

private data class ParentDraft(
    val overallLimitMinutes: Int = 180,
    val appLimits: List<AppLimitDraft> = emptyList()
)

private data class InventoryResult(
    val apps: List<InstalledPcApp>,
    val error: String? = null
)

private enum class ParentPage { DEVICES, OVERVIEW, LIMITS, STATS }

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
    var message by remember {
        mutableStateOf("Нажмите «Найти компьютеры», чтобы обнаружить Kontrol Kids в вашей Wi-Fi сети.")
    }
    var selected by remember { mutableStateOf<ChildDevice?>(null) }
    var page by remember { mutableStateOf(ParentPage.DEVICES) }
    var overallLimitText by remember { mutableStateOf("180") }
    var appLimits by remember { mutableStateOf<List<AppLimitDraft>>(emptyList()) }
    var statusMessage by remember { mutableStateOf("") }
    var inventory by remember { mutableStateOf<List<InstalledPcApp>>(emptyList()) }
    var inventoryLoading by remember { mutableStateOf(false) }
    var inventoryError by remember { mutableStateOf<String?>(null) }
    var inventoryQuery by remember { mutableStateOf("") }
    var selectedApp by remember { mutableStateOf<InstalledPcApp?>(null) }
    var appLimitText by remember { mutableStateOf("60") }

    LaunchedEffect(selected?.id) {
        val device = selected ?: return@LaunchedEffect
        val draft = withContext(Dispatchers.IO) { loadDraft(context, device.id) }
        overallLimitText = draft.overallLimitMinutes.toString()
        appLimits = draft.appLimits

        inventoryLoading = true
        inventoryError = null
        inventory = emptyList()
        val result = withContext(Dispatchers.IO) { fetchInstalledApps(device) }
        if (selected?.id == device.id) {
            inventory = result.apps
            inventoryError = result.error
            inventoryLoading = false
        }
    }

    fun persistCurrentDraft(
        messageOnSuccess: String,
        appsSnapshot: List<AppLimitDraft> = appLimits
    ) {
        val device = selected ?: return
        val overall = overallLimitText.toIntOrNull()
        if (overall == null || overall !in 0..1440) {
            statusMessage = "Введите общий лимит от 0 до 1440 минут. Ноль отключает лимит."
            return
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                persistDraft(context, device.id, ParentDraft(overall, appsSnapshot))
            }
            statusMessage = messageOnSuccess
        }
    }

    fun scan() {
        if (scanning) return
        scanning = true
        devices = emptyList()
        selected = null
        page = ParentPage.DEVICES
        message = "Поиск устройств в локальной сети…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { discoverDevices(context) }
            devices = result
            scanning = false
            message = if (result.isEmpty()) {
                "Компьютеры не найдены. Проверьте, что Kontrol Kids запущен, поиск разрешён в его настройках, а оба устройства подключены к одной Wi-Fi сети."
            } else {
                "Найдено устройств: ${result.size}. Выберите компьютер для просмотра программ."
            }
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
                        message = message,
                        onScan = { scan() },
                        onSelect = {
                            selected = it
                            page = ParentPage.OVERVIEW
                            statusMessage = ""
                        }
                    )
                } else {
                    val device = selected!!
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            selected = null
                            page = ParentPage.DEVICES
                            statusMessage = ""
                        }) {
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
                        Surface(color = Color(0x332D705E), shape = RoundedCornerShape(20.dp)) {
                            Text("Найден", color = Mint, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 11.sp)
                        }
                    }

                    ConnectionNotice(
                        inventoryError = inventoryError,
                        inventoryLoading = inventoryLoading,
                        appCount = inventory.size
                    )

                    when (page) {
                        ParentPage.OVERVIEW -> OverviewContent(
                            modifier = Modifier.weight(1f),
                            overallLimitText = overallLimitText,
                            onOverallLimitChange = { overallLimitText = it },
                            onSaveOverall = {
                                persistCurrentDraft("Общий лимит сохранён на телефоне. Он ещё не отправлен на ПК.")
                            },
                            statusMessage = statusMessage
                        )
                        ParentPage.LIMITS -> LimitsContent(
                            modifier = Modifier.weight(1f),
                            inventory = inventory,
                            inventoryLoading = inventoryLoading,
                            inventoryError = inventoryError,
                            query = inventoryQuery,
                            onQueryChange = { inventoryQuery = it },
                            appLimits = appLimits,
                            onPickApp = { app ->
                                selectedApp = app
                                val existing = appLimits.firstOrNull { it.processName.equals(app.processName, true) }
                                appLimitText = existing?.limitMinutes?.toString() ?: "60"
                            },
                            onRemove = { item ->
                                val next = appLimits.filterNot { it.processName.equals(item.processName, true) }
                                appLimits = next
                                persistCurrentDraft("Лимит удалён из черновика на телефоне. На ПК он пока не изменён.", next)
                            },
                            statusMessage = statusMessage
                        )
                        ParentPage.STATS -> StatsContent(Modifier.weight(1f))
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
                            selected = page == ParentPage.LIMITS,
                            onClick = { page = ParentPage.LIMITS },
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

        selectedApp?.let { app ->
            val canSetLimit = app.processName.isNotBlank()
            AlertDialog(
                onDismissRequest = { selectedApp = null },
                title = { Text(app.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (canSetLimit) "Укажите дневной лимит для этой программы." else
                                "Программа обнаружена, но Windows не смогла определить её EXE-процесс. Для неё пока нельзя включить ограничение.",
                            color = Muted,
                            fontSize = 13.sp
                        )
                        if (canSetLimit) {
                            Text("Процесс: ${app.processName}.exe", color = Accent, fontSize = 12.sp)
                            OutlinedTextField(
                                value = appLimitText,
                                onValueChange = { appLimitText = it.filter(Char::isDigit).take(4) },
                                label = { Text("Минут в день") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = canSetLimit,
                        onClick = {
                            val minutes = appLimitText.toIntOrNull()
                            if (minutes == null || minutes !in 1..1440) {
                                statusMessage = "Лимит приложения должен быть от 1 до 1440 минут."
                            } else {
                                val newItem = AppLimitDraft(app.processName, minutes, app.name)
                                val next = appLimits.filterNot { it.processName.equals(app.processName, true) } + newItem
                                appLimits = next
                                persistCurrentDraft("Лимит для «${app.name}» сохранён на телефоне. На ПК он пока не применён.", next)
                                selectedApp = null
                            }
                        }
                    ) { Text("Сохранить лимит") }
                },
                dismissButton = { TextButton(onClick = { selectedApp = null }) { Text("Отмена") } },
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
                Text("Найдите компьютер ребёнка с запущенным Kontrol Kids в той же локальной сети.", color = Muted, fontSize = 13.sp)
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
private fun ConnectionNotice(
    inventoryError: String?,
    inventoryLoading: Boolean,
    appCount: Int
) {
    val title = when {
        inventoryLoading -> "Загружаем список программ компьютера…"
        inventoryError != null -> "Список программ пока недоступен"
        else -> "Найдено программ: $appCount"
    }
    val color = if (inventoryError != null) Color(0xFFFFD18B) else Mint
    Surface(
        color = if (inventoryError != null) Color(0xFF382D1C) else Color(0x332D705E),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, if (inventoryError != null) Color(0xFF72552D) else Color(0x4475E0C1), RoundedCornerShape(14.dp))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = color, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(
                inventoryError ?: if (inventoryLoading) "Получаем перечень установленных программ с Windows Kids." else
                    "Список получен с компьютера. Лимиты пока сохраняются как черновики на этом телефоне и ещё не передаются в Kids.",
                color = Muted,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun OverviewContent(
    modifier: Modifier,
    overallLimitText: String,
    onOverallLimitChange: (String) -> Unit,
    onSaveOverall: () -> Unit,
    statusMessage: String
) {
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Surface(
                color = Color(0x332D705E),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x4475E0C1), RoundedCornerShape(20.dp))
            ) {
                Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("ДО БЛОКИРОВКИ КОМПЬЮТЕРА", color = Mint, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text("Нет данных", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    Text("Обратный отсчёт появится после подключения Kids", color = Muted, fontSize = 11.sp)
                }
            }
        }
        item {
            Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().border(1.dp, PanelBorder, RoundedCornerShape(18.dp))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Общий лимит компьютера", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text("Сколько минут в день компьютер может использоваться. 0 — без общего лимита.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = overallLimitText,
                        onValueChange = { onOverallLimitChange(it.filter(Char::isDigit).take(4)) },
                        label = { Text("Минут в день") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(onClick = onSaveOverall, modifier = Modifier.fillMaxWidth()) {
                        Text("Сохранить лимит")
                    }
                }
            }
        }
        item { DraftStatusCard(statusMessage) }
    }
}

@Composable
private fun LimitsContent(
    modifier: Modifier,
    inventory: List<InstalledPcApp>,
    inventoryLoading: Boolean,
    inventoryError: String?,
    query: String,
    onQueryChange: (String) -> Unit,
    appLimits: List<AppLimitDraft>,
    onPickApp: (InstalledPcApp) -> Unit,
    onRemove: (AppLimitDraft) -> Unit,
    statusMessage: String
) {
    val filtered = remember(inventory, query) {
        if (query.isBlank()) inventory
        else inventory.filter {
            it.name.contains(query, true) ||
                it.processName.contains(query, true) ||
                it.publisher.contains(query, true)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text("Установленные программы", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text("Выберите программу с компьютера и задайте дневной лимит.", color = Muted, fontSize = 11.sp)
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            label = { Text("Поиск программ") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        when {
            inventoryLoading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Mint)
            }
            inventoryError != null -> Surface(color = Color(0xFF382D1C), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Text(inventoryError, color = Color(0xFFFFD18B), modifier = Modifier.padding(14.dp), fontSize = 12.sp)
            }
            filtered.isEmpty() -> Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (inventory.isEmpty()) "Windows не вернула список установленных программ." else "По запросу ничего не найдено.",
                    color = Muted,
                    modifier = Modifier.padding(16.dp),
                    fontSize = 12.sp
                )
            }
            else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { app ->
                    val existing = appLimits.firstOrNull { it.processName.isNotBlank() && it.processName.equals(app.processName, true) }
                    Surface(
                        onClick = { onPickApp(app) },
                        color = Panel,
                        shape = RoundedCornerShape(15.dp),
                        modifier = Modifier.fillMaxWidth().border(1.dp, PanelBorder, RoundedCornerShape(15.dp))
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Apps, contentDescription = null, tint = Accent, modifier = Modifier.size(25.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (app.processName.isNotBlank()) "${app.processName}.exe" else "EXE не определён",
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                                if (app.publisher.isNotBlank()) Text(app.publisher, color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                if (existing != null) {
                                    Text("${existing.limitMinutes} мин", color = Mint, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    Text("Лимит задан", color = Mint, fontSize = 9.sp)
                                } else {
                                    Text(if (app.processName.isNotBlank()) "Без лимита" else "Недоступно", color = Muted, fontSize = 10.sp)
                                    Icon(Icons.Default.Add, contentDescription = "Назначить лимит", tint = Accent, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        DraftStatusCard(statusMessage)
    }
}

@Composable
private fun StatsContent(modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Статистика использования", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Icon(Icons.Default.BarChart, contentDescription = null, tint = Accent, modifier = Modifier.size(42.dp))
                Text("Статистика пока недоступна", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    "Для передачи времени по приложениям Kontrol Kids должен начать отправлять статистику на телефон. Это будет добавлено отдельным этапом.",
                    color = Muted,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun DraftStatusCard(message: String) {
    Surface(color = Color(0x332D4560), shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            message.ifBlank { "Лимиты пока хранятся на телефоне и ещё не синхронизированы с компьютером." },
            color = Muted,
            fontSize = 11.sp,
            modifier = Modifier.padding(12.dp)
        )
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

private fun loadDraft(context: Context, deviceId: String): ParentDraft {
    return runCatching {
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val raw = preferences.getString("device_$deviceId", null) ?: return ParentDraft()
        val root = JSONObject(raw)
        val appsJson = root.optJSONArray("appLimits") ?: JSONArray()
        val apps = buildList {
            for (index in 0 until appsJson.length()) {
                val item = appsJson.optJSONObject(index) ?: continue
                val name = item.optString("processName").trim()
                val displayName = item.optString("displayName", name).trim()
                val minutes = item.optInt("limitMinutes", 0)
                if (name.isNotBlank() && minutes in 1..1440)
                    add(AppLimitDraft(name, minutes, displayName.ifBlank { name }))
            }
        }
        ParentDraft(root.optInt("overallLimitMinutes", 180).coerceIn(0, 1440), apps)
    }.getOrElse { ParentDraft() }
}

private fun persistDraft(context: Context, deviceId: String, draft: ParentDraft) {
    val appsJson = JSONArray()
    draft.appLimits.forEach { item ->
        appsJson.put(
            JSONObject()
                .put("processName", item.processName)
                .put("displayName", item.displayName)
                .put("limitMinutes", item.limitMinutes)
        )
    }
    val root = JSONObject()
        .put("overallLimitMinutes", draft.overallLimitMinutes.coerceIn(0, 1440))
        .put("appLimits", appsJson)
    context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString("device_$deviceId", root.toString())
        .apply()
}

private fun fetchInstalledApps(device: ChildDevice): InventoryResult {
    return try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(device.address, INVENTORY_PORT), 3500)
            socket.soTimeout = 7000
            val request = JSONObject()
                .put("type", "get_installed_apps")
                .put("protocolVersion", PROTOCOL_VERSION)
                .toString()
            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            writer.write(request)
            writer.write("\n")
            writer.flush()
            val response = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8)).readLine()
                ?: throw IllegalStateException("Компьютер закрыл соединение без ответа.")
            val root = JSONObject(response)
                if (root.optString("type") != "installed_apps")
                    throw IllegalStateException("Компьютер вернул неизвестный ответ.")
                val array = root.optJSONArray("apps") ?: JSONArray()
                val items = buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val name = item.optString("name").trim()
                        val id = item.optString("id").trim()
                        if (name.isBlank() || id.isBlank()) continue
                        add(
                            InstalledPcApp(
                                id = id,
                                name = name,
                                processName = item.optString("processName").trim(),
                                publisher = item.optString("publisher").trim(),
                                version = item.optString("version").trim()
                            )
                        )
                    }
                }
            InventoryResult(items)
        }
    } catch (e: Exception) {
        val explanation = when (e) {
            is java.net.ConnectException -> "Не удалось подключиться к Kids на порту 43822. Установите новую версию Windows Kids 0.2.0 и разрешите её в брандмауэре Windows для частной сети."
            is java.net.SocketTimeoutException -> "Windows Kids не ответил вовремя. Проверьте, что новая версия запущена и оба устройства в одной локальной сети."
            else -> "Не удалось получить список программ: ${e.message ?: e.javaClass.simpleName}"
        }
        InventoryResult(emptyList(), explanation)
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
