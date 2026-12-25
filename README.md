# OpenDevSettings (Dev Mode Tile)

Minimal Android app targeting **Android 16 (API 36)** with package name `com.open.dev.settings`. It provides a Quick Settings tile (`TileService`) and a compact status/compatibility screen to toggle Developer Mode as a single unit.

## Managed `Settings.Global` Keys

| Setting Key | Description | Required | Enable Order | Disable Order | Minimum API |
| --- | --- | :---: | :---: | :---: | :---: |
| `development_settings_enabled` | Developer options | Yes | 1 | 3 | API 17 |
| `adb_enabled` | USB debugging | Yes | 2 | 2 | API 17 |
| `adb_wifi_enabled` | Wireless debugging | No (optional) | 3 | 1 | API 30 (Android 11+) |

> Note: The Android `Settings.Global` key is spelled `development_settings_enabled` (with an `a`).

- Overall Developer Mode state and toggle direction depend **only** on the two required keys (`development_settings_enabled` and `adb_enabled`).
- **When Wi-Fi is on**, enabling writes `1` to all three (`development_settings_enabled` → `adb_enabled` → `adb_wifi_enabled`), and disabling writes `0` in reverse order (`adb_wifi_enabled` → `adb_enabled` → `development_settings_enabled`).
- **When Wi-Fi is off**, `adb_wifi_enabled` is treated as optional and skipped (except best-effort disable if it is still `1`), so `development_settings_enabled` and `adb_enabled` always toggle normally.
- Tapping the tile when only one required setting is on (`PARTIAL 1/2 req`) enables both required settings (plus Wireless debugging if Wi-Fi is connected).
- When the device is locked, the tile prompts to unlock before toggling Developer Mode / ADB.

## Setup (Grant Permission via ADB)

`android.permission.WRITE_SECURE_SETTINGS` is a protected permission and cannot be requested through a runtime permission dialog. Grant it once via ADB after installing the app:

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant com.open.dev.settings android.permission.WRITE_SECURE_SETTINGS
```

To revoke the permission later for testing:

```bash
adb shell pm revoke com.open.dev.settings android.permission.WRITE_SECURE_SETTINGS
```

### OEM Notes
- On some OEM builds (e.g., Xiaomi/HyperOS), you may need to enable an extra developer security toggle (such as *USB debugging (Security settings)*) before `pm grant` succeeds.
- Disabling `adb_enabled` / `adb_wifi_enabled` disconnects any active ADB session immediately.
- Wireless debugging (`adb_wifi_enabled`) requires Android 11+ (API 30+) and an active Wi-Fi connection (with prior network approval).

## Build & Test

```bash
./gradlew testDebugUnitTest assembleDebug
```

## Signed Release Build

Release signing is configured in `app/build.gradle.kts` and reads credentials from an untracked `keystore.properties` file at the project root (see `keystore.properties.example`). Both `keystore/` and `keystore.properties` are excluded in `.gitignore`.

```bash
./gradlew assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`.

Install and grant permission via ADB:

```bash
adb install app/build/outputs/apk/release/app-release.apk
adb shell pm grant com.open.dev.settings android.permission.WRITE_SECURE_SETTINGS
```

Requirements:
- JDK 17 or 21
- Android SDK Platform 36 (`platforms;android-36`)
- `minSdk = 24`, `compileSdk = 36`, `targetSdk = 36`
