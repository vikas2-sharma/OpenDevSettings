package com.open.dev.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevModeStateTest {

    @Test
    fun settingKeysMatchAndroidGlobalNamesAndRequirementFlags() {
        assertEquals(
            listOf(
                "development_settings_enabled",
                "adb_enabled",
                "adb_wifi_enabled"
            ),
            DevSettingKey.entries.map { it.key }
        )
        assertTrue(DevSettingKey.DEVELOPMENT_SETTINGS.isRequired)
        assertTrue(DevSettingKey.ADB_ENABLED.isRequired)
        assertFalse(DevSettingKey.ADB_WIFI_ENABLED.isRequired)
    }

    @Test
    fun orderedKeysOnApi36WithWifiEnableMasterBeforeAdb() {
        val keys = DevSettingKey.orderedKeysFor(enable = true, sdkInt = 36, wifiConnected = true)
        assertEquals(
            listOf(
                DevSettingKey.DEVELOPMENT_SETTINGS,
                DevSettingKey.ADB_ENABLED,
                DevSettingKey.ADB_WIFI_ENABLED
            ),
            keys
        )
    }

    @Test
    fun orderedKeysOnApi36WithWifiDisableAdbBeforeMaster() {
        val keys = DevSettingKey.orderedKeysFor(enable = false, sdkInt = 36, wifiConnected = true)
        assertEquals(
            listOf(
                DevSettingKey.ADB_WIFI_ENABLED,
                DevSettingKey.ADB_ENABLED,
                DevSettingKey.DEVELOPMENT_SETTINGS
            ),
            keys
        )
    }

    @Test
    fun orderedKeysWithoutWifiSkipsOptionalWirelessDebuggingExceptStaleDisable() {
        val enableWithoutWifi = DevSettingKey.orderedKeysFor(
            enable = true,
            sdkInt = 36,
            wifiConnected = false
        )
        assertEquals(
            listOf(DevSettingKey.DEVELOPMENT_SETTINGS, DevSettingKey.ADB_ENABLED),
            enableWithoutWifi
        )

        val disableWithoutWifiAlreadyOff = DevSettingKey.orderedKeysFor(
            enable = false,
            sdkInt = 36,
            wifiConnected = false,
            currentWifiEnabled = false
        )
        assertEquals(
            listOf(DevSettingKey.ADB_ENABLED, DevSettingKey.DEVELOPMENT_SETTINGS),
            disableWithoutWifiAlreadyOff
        )

        val disableWithoutWifiStaleOn = DevSettingKey.orderedKeysFor(
            enable = false,
            sdkInt = 36,
            wifiConnected = false,
            currentWifiEnabled = true
        )
        assertEquals(
            listOf(
                DevSettingKey.ADB_WIFI_ENABLED,
                DevSettingKey.ADB_ENABLED,
                DevSettingKey.DEVELOPMENT_SETTINGS
            ),
            disableWithoutWifiStaleOn
        )
    }

    @Test
    fun orderedKeysBelowApi30SkipWirelessDebugging() {
        val keys = DevSettingKey.orderedKeysFor(enable = true, sdkInt = 29, wifiConnected = true)
        assertEquals(
            listOf(
                DevSettingKey.DEVELOPMENT_SETTINGS,
                DevSettingKey.ADB_ENABLED
            ),
            keys
        )
    }

    @Test
    fun overallModeIgnoresOptionalWirelessDebuggingSetting() {
        val requiredOnWifiOff = listOf(
            SettingStatus(DevSettingKey.DEVELOPMENT_SETTINGS, "1", isSupported = true),
            SettingStatus(DevSettingKey.ADB_ENABLED, "1", isSupported = true),
            SettingStatus(DevSettingKey.ADB_WIFI_ENABLED, "0", isSupported = true)
        )
        val enabledNoWifiSnapshot = DevModeSnapshot(
            hasWriteSecureSettings = true,
            statuses = requiredOnWifiOff
        )
        assertEquals(OverallMode.ENABLED, enabledNoWifiSnapshot.overallMode)
        assertEquals(2, enabledNoWifiSnapshot.requiredEnabledCount)
        assertEquals(2, enabledNoWifiSnapshot.requiredCount)
        assertEquals(2, enabledNoWifiSnapshot.enabledCount)
        assertEquals(3, enabledNoWifiSnapshot.applicableCount)
        assertFalse(enabledNoWifiSnapshot.nextToggleTarget)

        val requiredOffWifiOn = listOf(
            SettingStatus(DevSettingKey.DEVELOPMENT_SETTINGS, "0", isSupported = true),
            SettingStatus(DevSettingKey.ADB_ENABLED, "0", isSupported = true),
            SettingStatus(DevSettingKey.ADB_WIFI_ENABLED, "1", isSupported = true)
        )
        val disabledStaleWifiSnapshot = DevModeSnapshot(
            hasWriteSecureSettings = true,
            statuses = requiredOffWifiOn
        )
        assertEquals(OverallMode.DISABLED, disabledStaleWifiSnapshot.overallMode)
        assertEquals(0, disabledStaleWifiSnapshot.requiredEnabledCount)
        assertTrue(disabledStaleWifiSnapshot.nextToggleTarget)

        val partialRequired = listOf(
            SettingStatus(DevSettingKey.DEVELOPMENT_SETTINGS, "1", isSupported = true),
            SettingStatus(DevSettingKey.ADB_ENABLED, "0", isSupported = true),
            SettingStatus(DevSettingKey.ADB_WIFI_ENABLED, "1", isSupported = true)
        )
        val partialSnapshot = DevModeSnapshot(
            hasWriteSecureSettings = true,
            statuses = partialRequired
        )
        assertEquals(OverallMode.PARTIAL, partialSnapshot.overallMode)
        assertEquals(1, partialSnapshot.requiredEnabledCount)
        assertEquals(2, partialSnapshot.requiredCount)
        assertTrue(partialSnapshot.nextToggleTarget)
    }

    @Test
    fun compatibilityChecksReflectPermissionAndWifiState() {
        val missingPerm = CompatibilityEvaluator.evaluate(
            sdkInt = 36,
            targetSdkInt = 36,
            hasWriteSecureSettings = false,
            isTileServiceSupported = true,
            hasWifiConnected = false
        )
        assertEquals(CheckStatus.PASS, missingPerm[0].status)
        assertEquals(CheckStatus.FAIL, missingPerm[1].status)
        assertEquals(CheckStatus.PASS, missingPerm[2].status)
        assertEquals(CheckStatus.WARN, missingPerm[3].status)
        assertTrue(missingPerm[3].detail.contains("Optional"))

        val ready = CompatibilityEvaluator.evaluate(
            sdkInt = 36,
            targetSdkInt = 36,
            hasWriteSecureSettings = true,
            isTileServiceSupported = true,
            hasWifiConnected = true
        )
        assertTrue(ready.all { it.status == CheckStatus.PASS })

        val olderApi = CompatibilityEvaluator.evaluate(
            sdkInt = 29,
            targetSdkInt = 36,
            hasWriteSecureSettings = true,
            isTileServiceSupported = true,
            hasWifiConnected = true
        )
        assertEquals(CheckStatus.WARN, olderApi[3].status)
    }

    @Test
    fun writeResultDistinguishesRequiredFromOptionalFailures() {
        val skippedOptional = WriteResult(
            targetEnabled = false,
            succeededKeys = listOf(DevSettingKey.ADB_ENABLED, DevSettingKey.DEVELOPMENT_SETTINGS),
            failedRequiredKeys = emptyMap(),
            skippedOptionalKeys = mapOf(DevSettingKey.ADB_WIFI_ENABLED to "Wi-Fi off"),
            timestampMillis = 100L
        )
        assertTrue(skippedOptional.isRequiredSuccess)
        assertTrue(skippedOptional.isFullSuccess)
        assertTrue(skippedOptional.summary().contains("Disable succeeded (2 updated)"))
        assertTrue(skippedOptional.summary().contains("adb_wifi_enabled skipped (Wi-Fi off)"))

        val optionalFailure = WriteResult(
            targetEnabled = false,
            succeededKeys = listOf(DevSettingKey.ADB_ENABLED, DevSettingKey.DEVELOPMENT_SETTINGS),
            failedRequiredKeys = emptyMap(),
            failedOptionalKeys = mapOf(DevSettingKey.ADB_WIFI_ENABLED to "SecurityException"),
            timestampMillis = 200L
        )
        assertTrue(optionalFailure.isRequiredSuccess)
        assertFalse(optionalFailure.isFullSuccess)
        assertTrue(optionalFailure.summary().contains("adb_wifi_enabled optional error (SecurityException)"))

        val requiredFailure = WriteResult(
            targetEnabled = false,
            succeededKeys = listOf(DevSettingKey.DEVELOPMENT_SETTINGS),
            failedRequiredKeys = mapOf(DevSettingKey.ADB_ENABLED to "SecurityException"),
            timestampMillis = 300L
        )
        assertFalse(requiredFailure.isRequiredSuccess)
        assertFalse(requiredFailure.isFullSuccess)
        assertTrue(requiredFailure.summary().contains("adb_enabled: SecurityException"))
    }
}
