package com.eldar.parentcontrol

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom

internal val Context.dataStore by preferencesDataStore(name = "parent_control")
private val PIN_HASH = stringPreferencesKey("pin_hash")
private val PIN_SALT = stringPreferencesKey("pin_salt")

private val Accent = Color(0xFF8EE6D2)
private val Muted = Color(0xFFADBED2)
private val Panel = Color(0xAA16283D)
private val Background = listOf(Color(0xFF07111F), Color(0xFF10243A), Color(0xFF17213B))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { KontrolParentTheme { KontrolParentApp(applicationContext) } }
    }
}

private fun hashPin(pin: String, salt: ByteArray): String {
    val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 180_000, 256)
    return try {
        javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded.toHex()
    } finally {
        spec.clearPassword()
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
private fun String.hexToBytes(): ByteArray =
    chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun constantTimeEquals(a: String, b: String): Boolean =
    MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

@Composable
private fun KontrolParentApp(context: Context) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var hasPin by remember { mutableStateOf(false) }
    var unlocked by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) unlocked = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        val prefs = context.dataStore.data.first()
        hasPin = prefs[PIN_HASH] != null && prefs[PIN_SALT] != null
        loading = false
    }

    Box(
        modifier = Modifier.fillMaxSize()
            .background(Brush.linearGradient(Background))
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            loading -> CircularProgressIndicator(color = Accent)
            !hasPin -> ParentPinSetupScreen(error) { first, second ->
                when {
                    first.length !in 4..8 || first.any { !it.isDigit() } ->
                        error = "PIN должен содержать от 4 до 8 цифр."
                    first != second -> error = "PIN-коды не совпадают."
                    else -> scope.launch {
                        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                        context.dataStore.edit { prefs ->
                            prefs[PIN_HASH] = hashPin(first, salt)
                            prefs[PIN_SALT] = salt.toHex()
                        }
                        hasPin = true
                        unlocked = true
                        error = null
                    }
                }
            }
            !unlocked -> ParentPinLoginScreen(error) { pin ->
                scope.launch {
                    val prefs = context.dataStore.data.first()
                    val expected = prefs[PIN_HASH]
                    val salt = prefs[PIN_SALT]
                    val valid = expected != null && salt != null &&
                        constantTimeEquals(hashPin(pin, salt.hexToBytes()), expected)
                    if (valid) {
                        error = null
                        unlocked = true
                    } else error = "Неверный PIN-код."
                }
            }
            else -> ParentDashboard(context) { unlocked = false }
        }
    }
}

@Composable
private fun ParentPinSetupScreen(error: String?, onCreate: (String, String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    GlassCard {
        Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(44.dp))
        Text("Kontrol Parent", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text(
            "Создайте родительский PIN-код. Он будет защищать настройки и доступ к подключённым компьютерам.",
            color = Muted
        )
        PinInput(pin, { pin = it }, "Новый PIN-код")
        PinInput(confirm, { confirm = it }, "Повторите PIN-код")
        if (error != null) Text(error, color = Color(0xFFFF9B9B))
        Button(onClick = { onCreate(pin, confirm) }, modifier = Modifier.fillMaxWidth()) {
            Text("Создать PIN")
        }
        Text("PIN хранится на этом телефоне в виде криптографического хеша.", color = Color(0xFF8196AE), fontSize = 11.sp)
    }
}

@Composable
private fun ParentPinLoginScreen(error: String?, onUnlock: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    GlassCard {
        Icon(Icons.Default.Lock, null, tint = Accent, modifier = Modifier.size(44.dp))
        Text("Родительский доступ", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Введите PIN-код, чтобы открыть Kontrol Parent.", color = Muted)
        PinInput(pin, { pin = it }, "PIN-код")
        if (error != null) Text(error, color = Color(0xFFFF9B9B))
        Button(onClick = { onUnlock(pin) }, modifier = Modifier.fillMaxWidth()) { Text("Войти") }
    }
}

@Composable
private fun PinInput(value: String, onValueChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) onValueChange(it) },
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ParentDashboard(context: Context, onLogout: () -> Unit) {
    var selectedTab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("KONTROL PARENT", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("Родительская панель", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("Управление детскими компьютерами в вашей сети", color = Muted, fontSize = 12.sp)
            }
            Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(18.dp))
        NavigationBar(containerColor = Color(0x6630445D)) {
            NavigationBarItem(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                icon = { Icon(Icons.Default.Computer, null) },
                label = { Text("Компьютеры") }
            )
            NavigationBarItem(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                icon = { Icon(Icons.Default.Settings, null) },
                label = { Text("Настройки") }
            )
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (selectedTab) {
                0 -> DeviceDiscoveryScreen(context)
                else -> ParentSettingsScreen(onLogout)
            }
        }
        Text(
            "Локальное управление · Kontrol Parent 0.2.1",
            color = Color(0xFF71869F),
            fontSize = 10.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)
        )
    }
}

@Composable
private fun DeviceDiscoveryScreen(context: Context) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<FoundDevice>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Поиск ещё не запускался.") }
    var error by remember { mutableStateOf<String?>(null) }
    var scannedAt by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Wifi, null, tint = Accent, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("Поиск в локальной сети", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Будут найдены компьютеры с запущенным Kontrol Kids в той же Wi-Fi сети.",
                        color = Muted,
                        fontSize = 12.sp
                    )
                }
            }
            Button(
                onClick = {
                    scanning = true
                    error = null
                    devices = emptyList()
                    status = "Ищем компьютеры в вашей сети…"
                    scope.launch {
                        try {
                            devices = LanDiscovery.scan(context)
                            status = if (devices.isEmpty()) {
                                "Компьютеры Kontrol Kids пока не ответили."
                            } else {
                                "Найдено компьютеров: " + devices.size + "."
                            }
                            scannedAt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                                .format(java.util.Date())
                        } catch (e: Exception) {
                            error = e.message ?: "Не удалось выполнить поиск."
                            status = "Поиск завершился с ошибкой."
                        } finally {
                            scanning = false
                        }
                    }
                },
                enabled = !scanning,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (scanning) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF08213A))
                    Spacer(Modifier.width(10.dp))
                    Text("Идёт поиск…")
                } else {
                    Icon(Icons.Default.Search, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (scannedAt == null) "Найти компьютеры" else "Повторить поиск")
                }
            }
            if (scanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            } else {
                Text(status, color = Muted, fontSize = 12.sp)
            }
            if (scannedAt != null) Text("Последний поиск: " + scannedAt, color = Color(0xFF8196AE), fontSize = 10.sp)
            if (error != null) Text(error!!, color = Color(0xFFFFA29A), fontSize = 12.sp)
        }

        if (devices.isNotEmpty()) {
            Text("Найденные устройства", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            devices.forEach { device -> DeviceCard(device) }
        } else if (!scanning) {
            GlassCard {
                Icon(Icons.Default.Computer, null, tint = Muted, modifier = Modifier.size(36.dp))
                Text("Здесь появятся детские компьютеры", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    "Подключите телефон и компьютер к одной локальной сети. На компьютере должен быть запущен Kontrol Kids с включённым обнаружением.",
                    color = Muted,
                    fontSize = 12.sp
                )
            }
        }

        GlassCard {
            Text("Как работает обнаружение", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("1. Телефон отправляет короткий запрос в пределах локальной сети.", color = Muted, fontSize = 12.sp)
            Text("2. Kontrol Kids на компьютере отвечает именем ПК и версией приложения.", color = Muted, fontSize = 12.sp)
            Text("3. Интернет и внешние серверы для поиска не используются.", color = Muted, fontSize = 12.sp)
            Text("Поиск не подключает телефон к компьютеру и не меняет его настройки.", color = Accent, fontSize = 12.sp)
        }
    }
}

@Composable
private fun DeviceCard(device: FoundDevice) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Computer, null, tint = Accent, modifier = Modifier.size(32.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(device.deviceName, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("Kontrol Kids · " + device.appVersion, color = Muted, fontSize = 11.sp)
            }
            Surface(color = Color(0x332EC9A5), shape = RoundedCornerShape(50)) {
                Text("Найден", color = Accent, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
            }
        }
        HorizontalDivider(color = Color(0x22FFFFFF))
        Text("IP-адрес: " + device.ip, color = Muted, fontSize = 12.sp)
        Text("Протокол: " + device.protocolVersion, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun ParentSettingsScreen(onLogout: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Text("Родительский телефон", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text("Kontrol Parent защищён PIN-кодом. При сворачивании приложения родительская сессия закрывается.", color = Muted, fontSize = 12.sp)
            Button(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Lock, null)
                Spacer(Modifier.width(8.dp))
                Text("Заблокировать родительский доступ")
            }
        }
        GlassCard {
            Text("Подключение", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                "Поиск работает только в одной локальной сети. Сопряжение и удалённые команды будут доступны после обновления сетевого модуля Kontrol Kids на Windows.",
                color = Muted,
                fontSize = 12.sp
            )
        }
        GlassCard {
            Text("Приватность", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                "Приложение выполняет поиск только после нажатия кнопки. Список найденных компьютеров не отправляется во внешние сервисы.",
                color = Muted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(24.dp))
            .background(Panel, RoundedCornerShape(24.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content
    )
}

@Composable
private fun KontrolParentTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Color(0xFF08213A),
            surface = Color(0xFF15283D),
            onSurface = Color.White
        ),
        content = content
    )
}
