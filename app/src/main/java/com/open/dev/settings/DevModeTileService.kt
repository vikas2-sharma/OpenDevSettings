package com.open.dev.settings

import android.app.PendingIntent
import android.content.Intent
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/**
 * Quick Settings tile that toggles Developer Mode (all three Settings.Global keys together):
 * - development_settings_enabled
 * - adb_enabled
 * - adb_wifi_enabled
 */
class DevModeTileService : TileService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            updateTileState()
        }
    }

    override fun onTileAdded() {
        super.onTileAdded()
        updateTileState()
    }

    override fun onStartListening() {
        super.onStartListening()
        registerSettingsObservers()
        updateTileState()
    }

    override fun onStopListening() {
        unregisterSettingsObservers()
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (!DevSettingsManager.hasWriteSecureSettings(this)) {
            Toast.makeText(
                this,
                R.string.toast_permission_required,
                Toast.LENGTH_LONG
            ).show()
            openMainActivity()
            return
        }

        val toggleAction = {
            val result = DevSettingsManager.toggleDeveloperMode(this)
            updateTileState()
            if (!result.isRequiredSuccess) {
                Toast.makeText(this, result.summary(), Toast.LENGTH_LONG).show()
            }
        }

        // Require unlock before toggling ADB / Developer Mode from the lock screen.
        if (isLocked) {
            unlockAndRun(toggleAction)
        } else {
            toggleAction()
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val snapshot = DevSettingsManager.readSnapshot(this)

        tile.icon = Icon.createWithResource(this, R.drawable.ic_dev_tile)
        tile.label = getString(R.string.tile_label)

        if (!snapshot.hasWriteSecureSettings) {
            tile.state = Tile.STATE_UNAVAILABLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(R.string.tile_subtitle_grant_permission)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                tile.stateDescription = getString(R.string.tile_subtitle_grant_permission)
            }
        } else {
            val subtitle = when (snapshot.overallMode) {
                OverallMode.ENABLED -> getString(
                    R.string.tile_subtitle_on,
                    snapshot.enabledCount,
                    snapshot.applicableCount
                )
                OverallMode.DISABLED -> getString(
                    R.string.tile_subtitle_off,
                    snapshot.enabledCount,
                    snapshot.applicableCount
                )
                OverallMode.PARTIAL -> getString(
                    R.string.tile_subtitle_partial,
                    snapshot.requiredEnabledCount,
                    snapshot.requiredCount
                )
            }

            tile.state = if (snapshot.overallMode == OverallMode.ENABLED) {
                Tile.STATE_ACTIVE
            } else {
                Tile.STATE_INACTIVE
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = subtitle
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                tile.stateDescription = subtitle
            }
        }

        tile.updateTile()
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun registerSettingsObservers() {
        val resolver = contentResolver
        try {
            DevSettingKey.entries.forEach { setting ->
                val uri = Settings.Global.getUriFor(setting.key)
                if (uri != null) {
                    resolver.registerContentObserver(uri, false, settingsObserver)
                }
            }
        } catch (_: Throwable) {
            // Safe fallback: onStartListening() still refreshes state each time shade opens.
        }
    }

    private fun unregisterSettingsObservers() {
        try {
            contentResolver.unregisterContentObserver(settingsObserver)
        } catch (_: Throwable) {
            // Ignore if not registered.
        }
    }
}
