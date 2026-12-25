package com.open.dev.settings

/**
 * Global settings managed as a single Developer Mode unit.
 *
 * All keys live in `android.provider.Settings.Global`.
 * [DEVELOPMENT_SETTINGS] and [ADB_ENABLED] are required for overall state;
 * [ADB_WIFI_ENABLED] is optional so Wi-Fi state never blocks enabling or disabling
 * Developer options and USB debugging.
 */
enum class DevSettingKey(
    val key: String,
    val label: String,
    val description: String,
    val minApi: Int,
    val isRequired: Boolean = true
) {
    DEVELOPMENT_SETTINGS(
        key = "development_settings_enabled",
        label = "Developer options",
        description = "Shows Developer options in System settings",
        minApi = 17,
        isRequired = true
    ),
    ADB_ENABLED(
        key = "adb_enabled",
        label = "USB debugging",
        description = "Enables ADB daemon over USB",
        minApi = 17,
        isRequired = true
    ),
    ADB_WIFI_ENABLED(
        key = "adb_wifi_enabled",
        label = "Wireless debugging",
        description = "Optional · ADB over Wi-Fi (Android 11+)",
        minApi = 30,
        isRequired = false
    );

    companion object {
        /**
         * Returns the ordered list of settings to write for the requested target state.
         *
         * When enabling, enable Developer Options first so dependent ADB toggles are valid.
         * When disabling, turn off dependent ADB toggles before hiding Developer Options.
         *
         * The optional [ADB_WIFI_ENABLED] key is skipped when Wi-Fi is off, except when
         * disabling and the setting is currently ON (best-effort cleanup).
         */
        fun orderedKeysFor(
            enable: Boolean,
            sdkInt: Int,
            wifiConnected: Boolean = true,
            currentWifiEnabled: Boolean = false
        ): List<DevSettingKey> {
            val supported = entries.filter { setting ->
                if (sdkInt < setting.minApi) return@filter false
                if (setting == ADB_WIFI_ENABLED && !wifiConnected) {
                    return@filter !enable && currentWifiEnabled
                }
                true
            }
            return if (enable) supported else supported.reversed()
        }
    }
}

data class SettingStatus(
    val setting: DevSettingKey,
    val rawValue: String?,
    val isSupported: Boolean,
    val readError: String? = null
) {
    val isEnabled: Boolean
        get() = isSupported && readError == null && rawValue == "1"

    val displayValue: String
        get() = when {
            !isSupported -> "N/A (API ${setting.minApi}+)"
            readError != null -> "Error"
            rawValue == "1" -> "ON (1)"
            rawValue == "0" -> "OFF (0)"
            rawValue == null -> "Unset (0)"
            else -> rawValue
        }
}

enum class OverallMode {
    ENABLED,
    DISABLED,
    PARTIAL
}

data class WriteResult(
    val targetEnabled: Boolean,
    val succeededKeys: List<DevSettingKey>,
    val failedRequiredKeys: Map<DevSettingKey, String>,
    val failedOptionalKeys: Map<DevSettingKey, String> = emptyMap(),
    val skippedOptionalKeys: Map<DevSettingKey, String> = emptyMap(),
    val timestampMillis: Long
) {
    val isRequiredSuccess: Boolean
        get() = failedRequiredKeys.isEmpty()

    val isFullSuccess: Boolean
        get() = failedRequiredKeys.isEmpty() && failedOptionalKeys.isEmpty()

    fun summary(): String {
        val action = if (targetEnabled) "Enable" else "Disable"
        val parts = mutableListOf<String>()

        if (failedRequiredKeys.isEmpty()) {
            parts += "$action succeeded (${succeededKeys.size} updated)"
        } else {
            val detail = failedRequiredKeys.entries.joinToString("; ") { (k, err) -> "${k.key}: $err" }
            parts += "$action failed (${succeededKeys.size} ok, ${failedRequiredKeys.size} required failed — $detail)"
        }

        if (skippedOptionalKeys.isNotEmpty()) {
            parts += skippedOptionalKeys.entries.joinToString("; ") { (k, reason) ->
                "${k.key} skipped ($reason)"
            }
        }

        if (failedOptionalKeys.isNotEmpty()) {
            parts += failedOptionalKeys.entries.joinToString("; ") { (k, err) ->
                "${k.key} optional error ($err)"
            }
        }

        return parts.joinToString(" · ")
    }
}

data class DevModeSnapshot(
    val hasWriteSecureSettings: Boolean,
    val statuses: List<SettingStatus>,
    val lastWriteResult: WriteResult? = null
) {
    val applicableStatuses: List<SettingStatus>
        get() = statuses.filter { it.isSupported }

    val requiredStatuses: List<SettingStatus>
        get() = applicableStatuses.filter { it.setting.isRequired }

    val enabledCount: Int
        get() = applicableStatuses.count { it.isEnabled }

    val applicableCount: Int
        get() = applicableStatuses.size

    val requiredEnabledCount: Int
        get() = requiredStatuses.count { it.isEnabled }

    val requiredCount: Int
        get() = requiredStatuses.size

    val isWifiDebugEnabled: Boolean
        get() = statuses.firstOrNull { it.setting == DevSettingKey.ADB_WIFI_ENABLED }?.isEnabled == true

    /**
     * Overall mode depends only on required settings (development_settings_enabled & adb_enabled).
     * Wireless debugging (adb_wifi_enabled) is optional and does not restrict state transitions.
     */
    val overallMode: OverallMode
        get() = evaluateOverallMode(requiredStatuses)

    val nextToggleTarget: Boolean
        get() = overallMode != OverallMode.ENABLED

    companion object {
        fun evaluateOverallMode(statuses: List<SettingStatus>): OverallMode {
            val required = statuses.filter { it.setting.isRequired }
            val evaluated = if (required.isNotEmpty()) required else statuses
            if (evaluated.isEmpty()) return OverallMode.DISABLED
            val enabled = evaluated.count { it.isEnabled }
            return when {
                enabled == evaluated.size -> OverallMode.ENABLED
                enabled == 0 -> OverallMode.DISABLED
                else -> OverallMode.PARTIAL
            }
        }
    }
}

enum class CheckStatus {
    PASS,
    WARN,
    FAIL
}

data class CompatibilityCheck(
    val title: String,
    val detail: String,
    val status: CheckStatus
)

object CompatibilityEvaluator {
    fun evaluate(
        sdkInt: Int,
        targetSdkInt: Int,
        hasWriteSecureSettings: Boolean,
        isTileServiceSupported: Boolean,
        hasWifiConnected: Boolean
    ): List<CompatibilityCheck> {
        val checks = mutableListOf<CompatibilityCheck>()

        checks += CompatibilityCheck(
            title = "Target SDK (Android 16)",
            detail = when {
                sdkInt >= 36 -> "Android 16+ (API $sdkInt) matches targetSdk $targetSdkInt"
                sdkInt >= 24 -> "Compatible: device API $sdkInt (minSdk 24), app targets API $targetSdkInt"
                else -> "Unsupported: requires Android 7.0 (API 24) or higher"
            },
            status = if (sdkInt >= 24) CheckStatus.PASS else CheckStatus.FAIL
        )

        checks += CompatibilityCheck(
            title = "WRITE_SECURE_SETTINGS",
            detail = if (hasWriteSecureSettings) {
                "Granted via ADB — can update Settings.Global keys"
            } else {
                "Not granted — run the ADB command below"
            },
            status = if (hasWriteSecureSettings) CheckStatus.PASS else CheckStatus.FAIL
        )

        checks += CompatibilityCheck(
            title = "Quick Settings Tile API",
            detail = if (isTileServiceSupported) {
                val addPrompt = if (sdkInt >= 33) "one-tap add supported (API 33+)" else "add manually from QS editor"
                "TileService available (API 24+); $addPrompt"
            } else {
                "Requires Android 7.0 (API 24) or higher"
            },
            status = if (isTileServiceSupported) CheckStatus.PASS else CheckStatus.FAIL
        )

        checks += CompatibilityCheck(
            title = "Wireless Debugging (optional)",
            detail = when {
                sdkInt < 30 -> "Optional · Unsupported below Android 11 (API 30); Developer options & USB debugging still toggle"
                hasWifiConnected -> "Optional · Supported (API 30+) and Wi-Fi is connected"
                else -> "Optional · Wi-Fi is off; Developer options & USB debugging still toggle normally"
            },
            status = when {
                sdkInt < 30 -> CheckStatus.WARN
                hasWifiConnected -> CheckStatus.PASS
                else -> CheckStatus.WARN
            }
        )

        return checks
    }
}
