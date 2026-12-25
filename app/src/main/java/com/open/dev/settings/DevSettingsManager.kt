package com.open.dev.settings

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

/**
 * Reads and updates Developer Mode global settings and keeps the Quick Settings tile in sync.
 */
object DevSettingsManager {

    const val PERMISSION_WRITE_SECURE_SETTINGS = Manifest.permission.WRITE_SECURE_SETTINGS

    private const val PREFS_NAME = "dev_mode_prefs"
    private const val KEY_LAST_SUMMARY = "last_summary"
    private const val KEY_LAST_SUCCESS = "last_success"
    private const val KEY_LAST_TARGET = "last_target"
    private const val KEY_LAST_TIME = "last_time"

    fun adbGrantCommand(packageName: String = BuildConfig.APPLICATION_ID): String =
        "adb shell pm grant $packageName $PERMISSION_WRITE_SECURE_SETTINGS"

    fun adbRevokeCommand(packageName: String = BuildConfig.APPLICATION_ID): String =
        "adb shell pm revoke $packageName $PERMISSION_WRITE_SECURE_SETTINGS"

    fun hasWriteSecureSettings(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            PERMISSION_WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isWifiConnected(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } catch (_: SecurityException) {
            false
        }
    }

    fun readSnapshot(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): DevModeSnapshot {
        val resolver = context.contentResolver
        val statuses = DevSettingKey.entries.map { setting ->
            val supported = sdkInt >= setting.minApi
            if (!supported) {
                SettingStatus(setting = setting, rawValue = null, isSupported = false)
            } else {
                try {
                    val value = Settings.Global.getString(resolver, setting.key)
                    SettingStatus(setting = setting, rawValue = value, isSupported = true)
                } catch (t: Throwable) {
                    SettingStatus(
                        setting = setting,
                        rawValue = null,
                        isSupported = true,
                        readError = t.message ?: t.javaClass.simpleName
                    )
                }
            }
        }
        return DevModeSnapshot(
            hasWriteSecureSettings = hasWriteSecureSettings(context),
            statuses = statuses,
            lastWriteResult = readLastResult(context)
        )
    }

    /**
     * Enables or disables Developer Mode settings in a safe order.
     *
     * Required settings (`development_settings_enabled` and `adb_enabled`) are always updated
     * regardless of Wi-Fi connectivity. `adb_wifi_enabled` is treated as optional best-effort:
     * skipped when Wi-Fi is off (except best-effort disable if it is currently ON), and any
     * failure on it never blocks or fails the required settings.
     */
    fun setDeveloperMode(
        context: Context,
        enable: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
        wifiConnected: Boolean = isWifiConnected(context)
    ): WriteResult {
        val now = System.currentTimeMillis()
        val currentSnapshot = readSnapshot(context, sdkInt)
        val keysToWrite = DevSettingKey.orderedKeysFor(
            enable = enable,
            sdkInt = sdkInt,
            wifiConnected = wifiConnected,
            currentWifiEnabled = currentSnapshot.isWifiDebugEnabled
        )

        val skippedOptional = linkedMapOf<DevSettingKey, String>()
        if (sdkInt >= DevSettingKey.ADB_WIFI_ENABLED.minApi &&
            DevSettingKey.ADB_WIFI_ENABLED !in keysToWrite &&
            !wifiConnected
        ) {
            skippedOptional[DevSettingKey.ADB_WIFI_ENABLED] = "Wi-Fi off"
        }

        if (!currentSnapshot.hasWriteSecureSettings) {
            val missingRequired = keysToWrite
                .filter { it.isRequired }
                .associateWith { "WRITE_SECURE_SETTINGS not granted" }
            val result = WriteResult(
                targetEnabled = enable,
                succeededKeys = emptyList(),
                failedRequiredKeys = missingRequired,
                skippedOptionalKeys = skippedOptional,
                timestampMillis = now
            )
            saveLastResult(context, result)
            return result
        }

        val resolver = context.contentResolver
        val intValue = if (enable) 1 else 0
        val succeeded = mutableListOf<DevSettingKey>()
        val failedRequired = linkedMapOf<DevSettingKey, String>()
        val failedOptional = linkedMapOf<DevSettingKey, String>()

        for (setting in keysToWrite) {
            val targetFailures = if (setting.isRequired) failedRequired else failedOptional
            try {
                val wrote = Settings.Global.putInt(resolver, setting.key, intValue)
                if (wrote) {
                    succeeded += setting
                } else {
                    targetFailures[setting] = "putInt returned false"
                }
            } catch (e: SecurityException) {
                targetFailures[setting] = e.message ?: "SecurityException"
            } catch (e: IllegalArgumentException) {
                targetFailures[setting] = e.message ?: "IllegalArgumentException"
            } catch (t: Throwable) {
                targetFailures[setting] = t.message ?: t.javaClass.simpleName
            }
        }

        val result = WriteResult(
            targetEnabled = enable,
            succeededKeys = succeeded,
            failedRequiredKeys = failedRequired,
            failedOptionalKeys = failedOptional,
            skippedOptionalKeys = skippedOptional,
            timestampMillis = now
        )
        saveLastResult(context, result)
        requestTileRefresh(context)
        return result
    }

    fun toggleDeveloperMode(context: Context): WriteResult {
        val snapshot = readSnapshot(context)
        return setDeveloperMode(context, enable = snapshot.nextToggleTarget)
    }

    fun requestTileRefresh(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(
                    context,
                    ComponentName(context, DevModeTileService::class.java)
                )
            } catch (_: Throwable) {
                // Tile may not be added yet; ignore safely.
            }
        }
    }

    private fun saveLastResult(context: Context, result: WriteResult) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_SUMMARY, result.summary())
            .putBoolean(KEY_LAST_SUCCESS, result.isRequiredSuccess)
            .putBoolean(KEY_LAST_TARGET, result.targetEnabled)
            .putLong(KEY_LAST_TIME, result.timestampMillis)
            .apply()
    }

    private fun readLastResult(context: Context): WriteResult? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val time = prefs.getLong(KEY_LAST_TIME, 0L)
        if (time == 0L) return null
        val summary = prefs.getString(KEY_LAST_SUMMARY, null) ?: return null
        val success = prefs.getBoolean(KEY_LAST_SUCCESS, false)
        val target = prefs.getBoolean(KEY_LAST_TARGET, false)
        return if (success) {
            WriteResult(
                targetEnabled = target,
                succeededKeys = DevSettingKey.orderedKeysFor(target, Build.VERSION.SDK_INT),
                failedRequiredKeys = emptyMap(),
                timestampMillis = time
            )
        } else {
            WriteResult(
                targetEnabled = target,
                succeededKeys = emptyList(),
                failedRequiredKeys = mapOf(DevSettingKey.DEVELOPMENT_SETTINGS to summary),
                timestampMillis = time
            )
        }
    }

    fun readLastSummary(context: Context): Pair<String, Long>? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val time = prefs.getLong(KEY_LAST_TIME, 0L)
        val summary = prefs.getString(KEY_LAST_SUMMARY, null) ?: return null
        return if (time > 0L) summary to time else null
    }
}
