package com.eldar.parentcontrol

import android.app.AppOpsManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Process
import android.provider.Settings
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
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

internal val Context.dataStore by preferencesDataStore(name = "parent_control")
internal val BLOCKED_PACKAGES_KEY = stringPreferencesKey("blocked_packages")
internal val APP_LIMITS_KEY = stringPreferencesKey("app_limits")
private val PIN_HASH = stringPreferencesKey("pin_hash")
private val PIN_SALT = stringPreferencesKey("pin_salt")
private val SETUP_DONE = stringPreferencesKey("setup_done")

private val Accent = Color(0xFF9CCBFF)
private val Muted = Color(0xFFB8C7D9)
private val Panel = Color(0x332D4560)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { KontrolTheme { KontrolApp(this) } }
    }
}

private fun hashPin(pin: String, salt: ByteArray): String {
    val spec = PBEKeySpec(pin.toCharArray(), salt, 180_000, 256)
    return try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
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
private fun KontrolApp(context: Context) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var hasPin by remember { mutableStateOf(false) }
    var setupDone by remember { mutableStateOf(false) }
    var unlocked by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, setupDone) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && setupDone) unlocked = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        val prefs = context.dataStore.data.first()
        hasPin = prefs[PIN_HASH] != null && prefs[PIN_SALT] != null
        setupDone = prefs[SETUP_DONE] == "true"
        loading = false
    }

    Box(
        modifier = Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color(0xFF07111F), Color(0xFF10243A), Color(0xFF17213B)))
        ).padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            loading -> CircularProgressIndicator(color = Accent)
            !hasPin -> PinSetupScreen(error) { first, second ->
                if (first.length !in 4..8 || first.any { !it.isDigit() }) {
                    error = "PIN должен содержать от 4 до 8 цифр"
                } else if (first != second) {
                    error = "PIN-коды не совпадают"
                } else {
                    scope.launch {
                        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                        context.dataStore.edit { prefs ->
                            prefs[PIN_HASH] = hashPin(first, salt)
                            prefs[PIN_SALT] = salt.toHex()
                        }
                        hasPin = true
                        error = null
                    }
                }
            }
            !setupDone -> SetupWizard(
                context = context,
                onFinish = {
                    scope.launch {
                        context.dataStore.edit { it[SETUP_DONE] = "true" }
                        setupDone = true
                        unlocked = true
                    }
                }
            )
            !unlocked -> PinLoginScreen(error) { pin ->
                scope.launch {
                    val prefs = context.dataStore.data.first()
                    val expected = prefs[PIN_HASH]
                    val salt = prefs[PIN_SALT]
                    val valid = if (expected != null && salt != null) {
                        constantTimeEquals(hashPin(pin, salt.hexToBytes()), expected)
                    } else false
                    if (valid) {
                        error = null
                        unlocked = true
                    } else {
                        error = "Неверный PIN-код"
                    }
                }
            }
            else -> DashboardScreen(context)
        }
    }
}

@Composable
private fun PinSetupScreen(error: String?, onCreate: (String, String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    GlassCard {
        Icon(Icons.Default.Security, null, tint = Accent, modifier = Modifier.size(44.dp))
        Text("Настройка Kontrol", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Придумайте родительский PIN-код. Он понадобится для доступа к настройкам контроля.", color = Muted)
        PinField(pin, { pin = it }, "Придумайте PIN-код")
        PinField(confirm, { confirm = it }, "Повторите PIN-код")
        if (error != null) Text(error, color = Color(0xFFFF8B8B))
        Button(onClick = { onCreate(pin, confirm) }, modifier = Modifier.fillMaxWidth()) {
            Text("Создать PIN")
        }
        Text("PIN защищает настройки Kontrol на этом устройстве.", color = Color(0xFF8196AE), fontSize = 12.sp)
    }
}

@Composable
private fun PinField(value: String, onValueChange: (String) -> Unit, label: String) {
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
private fun PinLoginScreen(error: String?, onUnlock: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    GlassCard {
        Icon(Icons.Default.Lock, null, tint = Accent, modifier = Modifier.size(44.dp))
        Text("Родительский доступ", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Введите PIN-код, чтобы открыть настройки.", color = Muted)
        PinField(pin, { pin = it }, "PIN-код")
        if (error != null) Text(error, color = Color(0xFFFF8B8B))
        Button(onClick = { onUnlock(pin) }, modifier = Modifier.fillMaxWidth()) { Text("Войти") }
    }
}

@Composable
private fun SetupWizard(context: Context, onFinish: () -> Unit) {
    var step by remember { mutableIntStateOf(0) }
    val titles = listOf("Добро пожаловать", "Приложения и игры", "Экранное время", "Статистика", "Системный доступ", "Готово")
    val descriptions = listOf(
        "Сейчас настроим Kontrol. PIN-код уже создан. Все параметры будут храниться на этом телефоне.",
        "На вкладке «Приложения» можно блокировать отдельные приложения и задавать дневные лимиты. Для применения ограничений нужно включить службу специальных возможностей.",
        "Для ограничений приложений и дневных лимитов потребуется включить службу специальных возможностей Kontrol. Она будет отправлять выбранные приложения на главный экран и учитывать время их использования, пока включена.",
        "Kontrol покажет только общее время использования телефона и время в каждом приложении или игре — без журнала запусков и расписания активности.",
        "Для статистики Android требует отдельно включить «Доступ к истории использования». Это системное разрешение можно выдать сейчас или позже в настройках телефона.",
        "Первоначальная настройка завершена. Откройте статистику и предоставьте Usage Access, чтобы увидеть реальные данные."
    )
    GlassCard {
        Text("НАСТРОЙКА • ЭТАП ${step + 1} ИЗ ${titles.size}", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        LinearProgressIndicator(progress = { (step + 1f) / titles.size }, modifier = Modifier.fillMaxWidth(), color = Accent)
        Text(titles[step], color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text(descriptions[step], color = Muted)
        if (step == 4) {
            OutlinedButton(
                onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Открыть специальные возможности") }
            OutlinedButton(
                onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Открыть Usage Access для статистики") }
        }
        if (step == titles.lastIndex) {
            Button(onClick = onFinish, modifier = Modifier.fillMaxWidth()) { Text("Завершить настройку") }
        } else {
            Button(onClick = { step++ }, modifier = Modifier.fillMaxWidth()) { Text("Продолжить") }
            if (step == 4) TextButton(onClick = { step++ }, modifier = Modifier.fillMaxWidth()) { Text("Сделать позже") }
        }
    }
}

private data class AppUsageRow(val label: String, val packageName: String, val millis: Long)
private data class InstalledAppRow(val label: String, val packageName: String)

private fun loadInstalledApps(context: Context): List<InstalledAppRow> {
    // Only list user-installed apps. System apps (Settings, launcher, System UI,
    // keyboard, permission controller, etc.) must never be selectable for blocking.
    val protectedFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
    return context.packageManager.getInstalledApplications(0)
        .asSequence()
        .filter { it.packageName != context.packageName }
        .filter { (it.flags and protectedFlags) == 0 }
        .filter { context.packageManager.getLaunchIntentForPackage(it.packageName) != null }
        .map { InstalledAppRow(context.packageManager.getApplicationLabel(it).toString(), it.packageName) }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
        .toList()
}

private fun isBlockingServiceEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return enabled.split(':').any { item ->
        ComponentName.unflattenFromString(item)?.className == AppBlockingService::class.java.name
    }
}

private fun parseAppLimits(raw: String?): Map<String, Int> =
    raw?.lineSequence()?.mapNotNull { line ->
        val separator = line.lastIndexOf('=')
        if (separator <= 0) return@mapNotNull null
        val minutes = line.substring(separator + 1).toIntOrNull() ?: return@mapNotNull null
        line.substring(0, separator) to minutes.coerceIn(0, 1440)
    }?.toMap() ?: emptyMap()

private fun hasUsageAccess(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    @Suppress("DEPRECATION")
    val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    return mode == AppOpsManager.MODE_ALLOWED
}

private fun loadTodayTotalUsage(context: Context): Long {
    if (!hasUsageAccess(context)) return 0L
    val calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val start = calendar.timeInMillis
    val end = System.currentTimeMillis()
    val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    return manager.queryAndAggregateUsageStats(start, end).values
        .asSequence()
        .filter { it.packageName != context.packageName }
        .sumOf { it.totalTimeInForeground }
}

private fun loadTodayUsage(context: Context): List<AppUsageRow> {
    if (!hasUsageAccess(context)) return emptyList()
    val calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val start = calendar.timeInMillis
    val end = System.currentTimeMillis()
    val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val stats: Map<String, UsageStats> = manager.queryAndAggregateUsageStats(start, end)
    return stats.values.mapNotNull { stat ->
        if (stat.packageName == context.packageName || stat.totalTimeInForeground <= 0L) return@mapNotNull null
        val appInfo = try {
            context.packageManager.getApplicationInfo(stat.packageName, 0)
        } catch (_: Exception) {
            null
        } ?: return@mapNotNull null
        val launchIntent = context.packageManager.getLaunchIntentForPackage(stat.packageName)
        if (launchIntent == null) return@mapNotNull null
        val label = context.packageManager.getApplicationLabel(appInfo).toString()
        AppUsageRow(label, stat.packageName, stat.totalTimeInForeground)
    }.sortedByDescending { it.millis }
}

private fun formatDuration(millis: Long): String {
    val minutes = (millis / 60_000L).coerceAtLeast(0)
    val hours = minutes / 60
    val rest = minutes % 60
    return if (hours > 0) "${hours} ч ${rest} мин" else "${rest} мин"
}

@Composable
private fun DashboardScreen(context: Context) {
    var selected by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Text("KONTROL", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(7.dp))
        Text("Панель управления", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        NavigationBar(containerColor = Color(0x5530445D)) {
            NavigationBarItem(selected == 0, { selected = 0 }, icon = { Icon(Icons.Default.Security, null) }, label = { Text("Обзор") })
            NavigationBarItem(selected == 1, { selected = 1 }, icon = { Icon(Icons.Default.Apps, null) }, label = { Text("Приложения") })
            NavigationBarItem(selected == 2, { selected = 2 }, icon = { Icon(Icons.Default.BarChart, null) }, label = { Text("Статистика") })
            NavigationBarItem(selected == 3, { selected = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Настройки") })
        }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            when (selected) {
                0 -> {
                    GlassCard {
                        Text("Kontrol активен", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        Text("Родительские настройки защищены PIN-кодом.", color = Muted)
                        Text("Статистика показывает общее время использования и время в каждом приложении.", color = Muted)
                    }
                    Spacer(Modifier.height(12.dp))
                    GlassCard {
                        Text("Быстрый доступ", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("Приложения и игры", color = Muted)
                        Text("Экранное время", color = Muted)
                        Text("Статистика использования", color = Muted)
                    }
                }
                1 -> AppsControlScreen(context)
                2 -> UsageStatisticsScreen(context)
                else -> SettingsScreen(context)
            }
        }
    }
}

@Composable
private fun AppsControlScreen(context: Context) {
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf(emptyList<InstalledAppRow>()) }
    var blocked by remember { mutableStateOf(emptySet<String>()) }
    var limits by remember { mutableStateOf(emptyMap<String, Int>()) }
    var drafts by remember { mutableStateOf(emptyMap<String, String>()) }
    var serviceEnabled by remember { mutableStateOf(isBlockingServiceEnabled(context)) }
    var message by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                serviceEnabled = isBlockingServiceEnabled(context)
                apps = loadInstalledApps(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        apps = loadInstalledApps(context)
        val prefs = context.dataStore.data.first()
        blocked = prefs[BLOCKED_PACKAGES_KEY]?.lineSequence()?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
        limits = parseAppLimits(prefs[APP_LIMITS_KEY])
        serviceEnabled = isBlockingServiceEnabled(context)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard {
            Text("Ограничения приложений", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text(
                if (serviceEnabled) "Служба ограничений включена. Выбранные приложения будут закрываться возвратом на главный экран."
                else "Чтобы блокировки и дневные лимиты работали, включите службу Kontrol в системных настройках специальных возможностей.",
                color = Muted
            )
            Button(
                onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (serviceEnabled) "Настройки службы" else "Включить службу ограничений") }
            Text("Блокировки действуют, пока служба включена. Пользователь устройства может отключить её в системных настройках Android.", color = Color(0xFF8196AE), fontSize = 11.sp)
        }

        if (message != null) {
            Text(message!!, color = Color(0xFFFFB8A8), fontSize = 12.sp)
        }

        Text("Приложения и игры (${apps.size})", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        apps.forEach { app ->
            GlassCard {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(app.label, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(app.packageName, color = Color(0xFF8196AE), fontSize = 10.sp)
                    }
                    Switch(
                        checked = app.packageName in blocked,
                        onCheckedChange = { enabled ->
                            val updated = if (enabled) blocked + app.packageName else blocked - app.packageName
                            blocked = updated
                            scope.launch {
                                context.dataStore.edit { prefs ->
                                    prefs[BLOCKED_PACKAGES_KEY] = updated.sorted().joinToString("\n")
                                }
                            }
                        }
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = drafts[app.packageName] ?: (limits[app.packageName]?.toString() ?: ""),
                        onValueChange = { value ->
                            if (value.length <= 4 && value.all(Char::isDigit)) {
                                drafts = drafts + (app.packageName to value)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text("Лимит в минутах") },
                        placeholder = { Text("Без лимита") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    Button(onClick = {
                        val raw = drafts[app.packageName].orEmpty()
                        val minutes = raw.toIntOrNull()
                        if (minutes == null || minutes !in 1..1440) {
                            message = "Укажите лимит от 1 до 1440 минут. Для снятия лимита оставьте поле пустым и нажмите «Снять»."
                        } else {
                            val updated = limits + (app.packageName to minutes)
                            limits = updated
                            message = null
                            scope.launch {
                                context.dataStore.edit { prefs ->
                                    prefs[APP_LIMITS_KEY] = updated.toSortedMap().entries.joinToString("\n") { "${it.key}=${it.value}" }
                                }
                            }
                        }
                    }) { Text("Сохранить") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        val updated = limits - app.packageName
                        limits = updated
                        drafts = drafts - app.packageName
                        message = null
                        scope.launch {
                            context.dataStore.edit { prefs ->
                                prefs[APP_LIMITS_KEY] = updated.toSortedMap().entries.joinToString("\n") { "${it.key}=${it.value}" }
                            }
                        }
                    }) { Text("Снять лимит") }
                }
                val minutes = limits[app.packageName]
                if (minutes != null) {
                    Text("Дневной лимит: $minutes мин", color = Accent, fontSize = 12.sp)
                }
            }
        }
        if (apps.isEmpty()) {
            GlassCard { Text("Не удалось получить список приложений.", color = Muted) }
        }
    }
}

@Composable
private fun SettingsScreen(context: Context) {
    val usageAccess = hasUsageAccess(context)
    val accessibilityEnabled = isBlockingServiceEnabled(context)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard {
            Text("Системные разрешения", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Статистика использования", color = Muted)
                Text(if (usageAccess) "Включено" else "Не выдано", color = if (usageAccess) Accent else Color(0xFFFFB8A8))
            }
            Button(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) {
                Text("Настроить Usage Access")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Служба ограничений", color = Muted)
                Text(if (accessibilityEnabled) "Включена" else "Выключена", color = if (accessibilityEnabled) Accent else Color(0xFFFFB8A8))
            }
            OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) {
                Text("Настроить специальные возможности")
            }
        }
        GlassCard {
            Text("Защита PIN-кодом", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("Доступ к панели управления защищён PIN-кодом. При выходе из приложения панель снова блокируется.", color = Muted)
        }
        GlassCard {
            Text("Интернет", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("Ограничение мобильного интернета для отдельных приложений недоступно обычному APK без VPN-профиля или режима владельца устройства. В этой версии такая функция не включается.", color = Muted)
        }
    }
}

@Composable
private fun UsageStatisticsScreen(context: Context) {
    var hasAccess by remember { mutableStateOf(hasUsageAccess(context)) }
    var rows by remember { mutableStateOf(emptyList<AppUsageRow>()) }
    var totalMillis by remember { mutableStateOf(0L) }
    var refreshedAt by remember { mutableStateOf("") }

    fun refresh() {
        hasAccess = hasUsageAccess(context)
        rows = loadTodayUsage(context)
        totalMillis = loadTodayTotalUsage(context)
        refreshedAt = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard {
            Text("Использование сегодня", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            if (!hasAccess) {
                Text("Чтобы увидеть время использования приложений, разрешите Kontrol доступ к истории использования Android.", color = Muted)
                Button(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Предоставить доступ")
                }
            } else {
                Text(formatDuration(totalMillis), color = Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("Суммарное время приложений и системных компонентов на переднем плане по данным Android.", color = Muted, fontSize = 12.sp)
                OutlinedButton(onClick = { refresh() }, modifier = Modifier.fillMaxWidth()) { Text("Обновить") }
            }
        }
        if (hasAccess) {
            GlassCard {
                Text("Время по приложениям и играм", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                if (rows.isEmpty()) {
                    Text("За сегодня пока нет доступных данных. Нажмите «Обновить» позже.", color = Muted)
                } else {
                    rows.forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(row.label, color = Color.White, fontWeight = FontWeight.Medium)
                                Text(row.packageName, color = Color(0xFF8196AE), fontSize = 10.sp)
                            }
                            Text(formatDuration(row.millis), color = Accent, fontWeight = FontWeight.SemiBold)
                        }
                        HorizontalDivider(color = Color(0x22FFFFFF))
                    }
                }
                if (refreshedAt.isNotBlank()) Text("Обновлено: $refreshedAt", color = Color(0xFF8196AE), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(24.dp))
            .background(Panel, RoundedCornerShape(24.dp))
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content
    )
}

@Composable
private fun KontrolTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = Accent, onPrimary = Color(0xFF08213A), surface = Color(0xFF15283D), onSurface = Color.White),
        content = content
    )
}
