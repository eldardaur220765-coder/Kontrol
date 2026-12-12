package com.eldar.parentcontrol

import android.accessibilityservice.AccessibilityService
import android.content.pm.ApplicationInfo
import android.app.KeyguardManager
import android.os.Handler
import android.os.PowerManager
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Optional, user-enabled service for enforcing locally configured app blocks
 * and per-app daily limits. It does not collect or upload an activity history.
 */
class AppBlockingService : AccessibilityService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var blockedPackages: Set<String> = emptySet()

    @Volatile
    private var dailyLimits: Map<String, Int> = emptyMap()

    private var currentPackage: String? = null
    private var lastSampleElapsed = 0L
    private var lastHomeActionElapsed = -2_000L

    private val usagePrefs by lazy {
        getSharedPreferences("runtime_usage", MODE_PRIVATE)
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            recordCurrentUsage()
            currentPackage?.let(::enforcePolicy)
            handler.postDelayed(this, 5_000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceScope.launch {
            applicationContext.dataStore.data
                .catch { emit(emptyPreferences()) }
                .collect { prefs ->
                    blockedPackages = prefs[BLOCKED_PACKAGES_KEY]
                        ?.lineSequence()
                        ?.filter { it.isNotBlank() }
                        ?.toSet()
                        ?: emptySet()

                    dailyLimits = prefs[APP_LIMITS_KEY]
                        ?.lineSequence()
                        ?.mapNotNull { line ->
                            val separator = line.lastIndexOf('=')
                            if (separator <= 0) return@mapNotNull null
                            val packageName = line.substring(0, separator)
                            val minutes = line.substring(separator + 1).toIntOrNull() ?: return@mapNotNull null
                            packageName to minutes.coerceIn(0, 1440)
                        }
                        ?.toMap()
                        ?: emptyMap()
                }
        }
        handler.post(heartbeat)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) return

        val foregroundPackage = event.packageName?.toString() ?: return
        if (foregroundPackage == packageName) return

        if (foregroundPackage != currentPackage) {
            recordCurrentUsage()
            currentPackage = foregroundPackage
            lastSampleElapsed = SystemClock.elapsedRealtime()
        }
        enforcePolicy(foregroundPackage)
    }

    private fun enforcePolicy(packageName: String) {
        if (packageName == this.packageName || isProtectedSystemPackage(packageName)) return
        ensureUsageDay()
        if (packageName in blockedPackages) {
            returnToHome()
            return
        }

        val limitMinutes = dailyLimits[packageName] ?: 0
        if (limitMinutes <= 0) return

        val todayMillis = usagePrefs.getLong(packageName, 0L)
        if (todayMillis >= limitMinutes * 60_000L) {
            returnToHome()
        }
    }

    private fun isProtectedSystemPackage(targetPackage: String): Boolean {
        return try {
            val info = packageManager.getApplicationInfo(targetPackage, 0)
            val protectedFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            (info.flags and protectedFlags) != 0
        } catch (_: Exception) {
            // Fail open: unknown/uninstalled packages are never blocked.
            true
        }
    }

    private fun ensureUsageDay() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (usagePrefs.getString("usage_day", null) != today) {
            usagePrefs.edit().clear().putString("usage_day", today).apply()
        }
    }

    private fun recordCurrentUsage() {
        val foregroundPackage = currentPackage ?: return
        val now = SystemClock.elapsedRealtime()
        if (lastSampleElapsed <= 0L) {
            lastSampleElapsed = now
            return
        }
        ensureUsageDay()

        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val keyguardManager = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!powerManager.isInteractive || keyguardManager.isKeyguardLocked) {
            lastSampleElapsed = now
            return
        }

        val elapsed = (now - lastSampleElapsed).coerceIn(0L, 7_500L)
        if (elapsed == 0L) return

        val total = usagePrefs.getLong(foregroundPackage, 0L) + elapsed
        usagePrefs.edit().putLong(foregroundPackage, total).apply()
        lastSampleElapsed = now

        val limitMinutes = dailyLimits[foregroundPackage] ?: 0
        if (limitMinutes > 0 && total >= limitMinutes * 60_000L) {
            returnToHome()
        }
    }

    private fun returnToHome() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHomeActionElapsed >= 1_000L) {
            lastHomeActionElapsed = now
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        super.onDestroy()
    }
}
