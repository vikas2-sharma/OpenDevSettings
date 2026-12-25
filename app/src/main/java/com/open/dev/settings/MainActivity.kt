package com.open.dev.settings

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.open.dev.settings.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            renderState()
            DevSettingsManager.requestTileRefresh(this@MainActivity)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyWindowInsets()
        setupStaticContent()
        setupClickListeners()
    }

    override fun onStart() {
        super.onStart()
        registerSettingsObservers()
        renderState()
    }

    override fun onResume() {
        super.onResume()
        renderState()
        DevSettingsManager.requestTileRefresh(this)
    }

    override fun onStop() {
        unregisterSettingsObservers()
        super.onStop()
    }

    private fun applyWindowInsets() {
        val basePaddingLeft = binding.contentContainer.paddingLeft
        val basePaddingTop = binding.contentContainer.paddingTop
        val basePaddingRight = binding.contentContainer.paddingRight
        val basePaddingBottom = binding.contentContainer.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScrollView) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.contentContainer.updatePadding(
                left = basePaddingLeft + bars.left,
                top = basePaddingTop + bars.top,
                right = basePaddingRight + bars.right,
                bottom = basePaddingBottom + bars.bottom
            )
            insets
        }
    }

    private fun setupStaticContent() {
        val targetSdk = applicationInfo.targetSdkVersion
        binding.tvHeaderSubtitle.text = getString(
            R.string.subtitle_target_info,
            BuildConfig.APPLICATION_ID,
            targetSdk
        )
        binding.tvAdbCommand.text = DevSettingsManager.adbGrantCommand()

        val minSdk = applicationInfo.minSdkVersion
        binding.tvDeviceInfo.text = getString(
            R.string.device_info_line,
            Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            Build.MODEL,
            Build.VERSION.RELEASE,
            Build.VERSION.SDK_INT,
            minSdk,
            targetSdk
        )

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            binding.btnAddTile.visibility = View.GONE
            binding.tvTileExplanation.text = getString(R.string.tile_manual_instructions)
        }
    }

    private fun setupClickListeners() {
        binding.btnRefreshTop.setOnClickListener {
            renderState()
            DevSettingsManager.requestTileRefresh(this)
        }

        binding.btnToggleDevMode.setOnClickListener {
            val result = DevSettingsManager.toggleDeveloperMode(this)
            if (!result.isRequiredSuccess) {
                Toast.makeText(this, result.summary(), Toast.LENGTH_LONG).show()
            }
            renderState()
        }

        binding.btnCopyCommand.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(
                    "ADB Grant Command",
                    DevSettingsManager.adbGrantCommand()
                )
            )
            Toast.makeText(this, R.string.toast_command_copied, Toast.LENGTH_SHORT).show()
        }

        binding.btnAddTile.setOnClickListener {
            requestAddQuickSettingsTile()
        }

        binding.btnOpenDevOptions.setOnClickListener {
            openDeveloperOptions()
        }
    }

    private fun renderState() {
        val snapshot = DevSettingsManager.readSnapshot(this)
        renderPermissionBadge(snapshot.hasWriteSecureSettings)
        renderOverallMode(snapshot)
        renderSettingRows(snapshot.statuses)
        renderLastAction()
        renderCompatibilityChecks(snapshot.hasWriteSecureSettings)
    }

    private fun renderPermissionBadge(granted: Boolean) {
        binding.tvPermissionBadge.text = getString(
            if (granted) R.string.permission_granted else R.string.permission_missing
        )
        applyBadgeColors(
            binding.tvPermissionBadge,
            textColorRes = if (granted) R.color.status_pass else R.color.status_fail,
            bgColorRes = if (granted) R.color.status_pass_bg else R.color.status_fail_bg
        )
    }

    private fun renderOverallMode(snapshot: DevModeSnapshot) {
        val (text, fgRes, bgRes) = when (snapshot.overallMode) {
            OverallMode.ENABLED -> Triple(
                getString(R.string.mode_enabled, snapshot.enabledCount, snapshot.applicableCount),
                R.color.status_pass,
                R.color.status_pass_bg
            )
            OverallMode.DISABLED -> Triple(
                getString(R.string.mode_disabled, snapshot.enabledCount, snapshot.applicableCount),
                R.color.status_neutral,
                R.color.status_neutral_bg
            )
            OverallMode.PARTIAL -> Triple(
                getString(
                    R.string.mode_partial,
                    snapshot.requiredEnabledCount,
                    snapshot.requiredCount
                ),
                R.color.status_warn,
                R.color.status_warn_bg
            )
        }
        binding.tvOverallStatus.text = text
        applyBadgeColors(binding.tvOverallStatus, fgRes, bgRes)

        binding.btnToggleDevMode.isEnabled = snapshot.hasWriteSecureSettings
        binding.btnToggleDevMode.text = getString(
            if (snapshot.nextToggleTarget) R.string.btn_enable_all else R.string.btn_disable_all
        )
    }

    private fun renderSettingRows(statuses: List<SettingStatus>) {
        val inflater = LayoutInflater.from(this)
        binding.settingsRowsContainer.removeAllViews()

        statuses.forEach { status ->
            val row = inflater.inflate(R.layout.item_setting_row, binding.settingsRowsContainer, false)
            row.findViewById<TextView>(R.id.tvSettingLabel).text = if (status.setting.isRequired) {
                status.setting.label
            } else {
                getString(R.string.setting_label_optional, status.setting.label)
            }
            row.findViewById<TextView>(R.id.tvSettingKey).text = status.setting.key

            val valueBadge = row.findViewById<TextView>(R.id.tvSettingValue)
            valueBadge.text = status.displayValue

            val (fgRes, bgRes) = when {
                !status.isSupported -> R.color.status_neutral to R.color.status_neutral_bg
                status.readError != null -> R.color.status_fail to R.color.status_fail_bg
                status.isEnabled -> R.color.status_pass to R.color.status_pass_bg
                else -> R.color.status_neutral to R.color.status_neutral_bg
            }
            applyBadgeColors(valueBadge, fgRes, bgRes)

            binding.settingsRowsContainer.addView(row)
        }
    }

    private fun renderLastAction() {
        val last = DevSettingsManager.readLastSummary(this)
        binding.tvLastAction.text = if (last != null) {
            val formattedTime = timeFormat.format(Date(last.second))
            getString(R.string.last_action_format, formattedTime, last.first)
        } else {
            getString(R.string.last_action_none)
        }
    }

    private fun renderCompatibilityChecks(hasWriteSecureSettings: Boolean) {
        val checks = CompatibilityEvaluator.evaluate(
            sdkInt = Build.VERSION.SDK_INT,
            targetSdkInt = applicationInfo.targetSdkVersion,
            hasWriteSecureSettings = hasWriteSecureSettings,
            isTileServiceSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N,
            hasWifiConnected = DevSettingsManager.isWifiConnected(this)
        )

        val inflater = LayoutInflater.from(this)
        binding.compatibilityRowsContainer.removeAllViews()

        checks.forEach { check ->
            val row = inflater.inflate(
                R.layout.item_compat_row,
                binding.compatibilityRowsContainer,
                false
            )
            val icon = row.findViewById<ImageView>(R.id.ivCompatIcon)
            val (drawableRes, tintRes) = when (check.status) {
                CheckStatus.PASS -> R.drawable.ic_check_circle to R.color.status_pass
                CheckStatus.WARN -> R.drawable.ic_warning to R.color.status_warn
                CheckStatus.FAIL -> R.drawable.ic_cancel_circle to R.color.status_fail
            }
            icon.setImageResource(drawableRes)
            icon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, tintRes))

            row.findViewById<TextView>(R.id.tvCompatTitle).text = check.title
            row.findViewById<TextView>(R.id.tvCompatDetail).text = check.detail
            binding.compatibilityRowsContainer.addView(row)
        }
    }

    private fun applyBadgeColors(textView: TextView, textColorRes: Int, bgColorRes: Int) {
        textView.setTextColor(ContextCompat.getColor(this, textColorRes))
        textView.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, bgColorRes)
        )
    }

    private fun requestAddQuickSettingsTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, R.string.tile_manual_instructions, Toast.LENGTH_LONG).show()
            return
        }

        val statusBarManager = getSystemService(StatusBarManager::class.java) ?: return
        val componentName = ComponentName(this, DevModeTileService::class.java)
        statusBarManager.requestAddTileService(
            componentName,
            getString(R.string.tile_label),
            Icon.createWithResource(this, R.drawable.ic_dev_tile),
            mainExecutor
        ) { resultCode ->
            val message = when (resultCode) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    getString(R.string.tile_added)
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    getString(R.string.tile_already_added)
                else -> getString(R.string.tile_add_not_added, resultCode)
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openDeveloperOptions() {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        try {
            startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.toast_dev_options_unavailable, Toast.LENGTH_SHORT).show()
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
            // Safe fallback: onResume() refreshes state.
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
