package com.eldar.parentcontrol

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
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.launch
import android.content.Context

private val Context.dataStore by preferencesDataStore(name = "parent_control")
private val PIN_HASH = stringPreferencesKey("pin_hash")
private val PIN_SALT = stringPreferencesKey("pin_salt")
private val SETUP_DONE = stringPreferencesKey("setup_done")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ParentControlTheme {
                ParentControlApp(
                    readPin = { dataStore.data.first()[PIN_HASH] to dataStore.data.first()[PIN_SALT] },
                    savePin = { pin ->
                        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                        val hash = hashPin(pin, salt)
                        dataStore.edit {
                            it[PIN_HASH] = hash
                            it[PIN_SALT] = salt.joinToString("") { b -> "%02x".format(b) }
                            it[SETUP_DONE] = "true"
                        }
                    },
                    verifyPin = { pin ->
                        val prefs = dataStore.data.first()
                        val expected = prefs[PIN_HASH]
                        val saltHex = prefs[PIN_SALT]
                        expected != null && saltHex != null && hashPin(pin, saltHex.hexToBytes()) == expected
                    }
                )
            }
        }
    }
}

private fun hashPin(pin: String, salt: ByteArray): String {
    val spec = PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
    val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(spec).encoded
    spec.clearPassword()
    return bytes.joinToString("") { "%02x".format(it) }
}

private fun String.hexToBytes(): ByteArray =
    chunked(2).map { it.toInt(16).toByte() }.toByteArray()

@Composable
private fun ParentControlApp(
    readPin: suspend () -> Pair<String?, String?>,
    savePin: suspend (String) -> Unit,
    verifyPin: suspend (String) -> Boolean
) {
    var hasPin by remember { mutableStateOf<Boolean?>(null) }
    var unlocked by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        hasPin = readPin().first != null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF07111F), Color(0xFF10243A), Color(0xFF17213B))
                )
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        when (hasPin) {
            null -> CircularProgressIndicator(color = Color(0xFF9CCBFF))
            false -> PinSetupScreen(
                error = error,
                onCreate = { first, second ->
                    if (first.length < 4 || first.length > 8 || first.any { !it.isDigit() }) {
                        error = "PIN должен содержать от 4 до 8 цифр"
                    } else if (first != second) {
                        error = "PIN-коды не совпадают"
                    } else {
                        error = null
                        kotlinx.coroutines.GlobalScope.launch {
                            savePin(first)
                            hasPin = true
                            unlocked = true
                        }
                    }
                }
            )
            true -> if (!unlocked) {
                PinLoginScreen(error = error) { pin ->
                    kotlinx.coroutines.GlobalScope.launch {
                        if (verifyPin(pin)) {
                            error = null
                            unlocked = true
                        } else error = "Неверный PIN-код"
                    }
                }
            } else {
                DashboardScreen()
            }
        }
    }
}

@Composable
private fun PinSetupScreen(error: String?, onCreate: (String, String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    GlassCard {
        Icon(Icons.Default.Security, null, tint = Color(0xFF9CCBFF), modifier = Modifier.size(42.dp))
        Text("Настройка ParentControl", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Создайте родительский PIN-код. Он понадобится для доступа к настройкам контроля.", color = Color(0xFFB8C7D9))
        OutlinedTextField(
            value = pin, onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pin = it },
            label = { Text("Придумайте PIN-код") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = confirm, onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirm = it },
            label = { Text("Повторите PIN-код") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        if (error != null) Text(error, color = Color(0xFFFF8B8B))
        Button(onClick = { onCreate(pin, confirm) }, modifier = Modifier.fillMaxWidth()) {
            Text("Создать PIN")
        }
        Text("Родительский PIN не следует сообщать ребёнку.", color = Color(0xFF8196AE), fontSize = 12.sp)
    }
}

@Composable
private fun PinLoginScreen(error: String?, onUnlock: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    GlassCard {
        Icon(Icons.Default.Lock, null, tint = Color(0xFF9CCBFF), modifier = Modifier.size(42.dp))
        Text("Родительский доступ", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Введите PIN-код, чтобы открыть настройки.", color = Color(0xFFB8C7D9))
        OutlinedTextField(
            value = pin, onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pin = it },
            label = { Text("PIN-код") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        if (error != null) Text(error, color = Color(0xFFFF8B8B))
        Button(onClick = { onUnlock(pin) }, modifier = Modifier.fillMaxWidth()) {
            Text("Войти")
        }
    }
}

@Composable
private fun DashboardScreen() {
    var selected by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Text("PARENTCONTROL", color = Color(0xFF9CCBFF), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Панель управления", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(18.dp))
        NavigationBar(containerColor = Color(0x5530445D)) {
            NavigationBarItem(selected == 0, { selected = 0 }, icon = { Icon(Icons.Default.Security, null) }, label = { Text("Обзор") })
            NavigationBarItem(selected == 1, { selected = 1 }, icon = { Icon(Icons.Default.Apps, null) }, label = { Text("Приложения") })
            NavigationBarItem(selected == 2, { selected = 2 }, icon = { Icon(Icons.Default.BarChart, null) }, label = { Text("Статистика") })
            NavigationBarItem(selected == 3, { selected = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Настройки") })
        }
        Spacer(Modifier.height(16.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            when (selected) {
                0 -> {
                    GlassCard {
                        Text("Защита настроена", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        Text("Добро пожаловать в ParentControl.", color = Color(0xFFB8C7D9))
                        Text("Следующий этап — настройка правил и системных разрешений Android.", color = Color(0xFFB8C7D9))
                    }
                    Spacer(Modifier.height(14.dp))
                    GlassCard {
                        Text("Быстрые разделы", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("• Управление приложениями и играми", color = Color(0xFFB8C7D9))
                        Text("• Лимиты экранного времени", color = Color(0xFFB8C7D9))
                        Text("• Статистика использования", color = Color(0xFFB8C7D9))
                    }
                }
                1 -> GlassCard {
                    Text("Приложения и игры", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("Здесь появится список установленных приложений и управление разрешениями.", color = Color(0xFFB8C7D9))
                }
                2 -> GlassCard {
                    Text("Статистика использования", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("Общее время использования телефона и время в каждом приложении.", color = Color(0xFFB8C7D9))
                    Text("Для сбора статистики потребуется разрешение «Доступ к истории использования».", color = Color(0xFFB8C7D9))
                }
                else -> GlassCard {
                    Text("Настройки", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("Безопасность PIN-кода и параметры приложения.", color = Color(0xFFB8C7D9))
                }
            }
        }
    }
}

@Composable
private fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(24.dp))
            .background(Color(0x332D4560), RoundedCornerShape(24.dp))
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content
    )
}

@Composable
private fun ParentControlTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF9CCBFF),
            onPrimary = Color(0xFF08213A),
            surface = Color(0xFF15283D),
            onSurface = Color.White
        ),
        content = content
    )
}
