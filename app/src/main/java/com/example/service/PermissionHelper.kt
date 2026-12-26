package com.example.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

object PermissionHelper {

    fun canDrawOverlays(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun openOverlayPermissionSettings(context: Context): Boolean {
        val candidates = mutableListOf<Intent>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            candidates += Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            // Standard MIUI / Xiaomi hidden permission editor fallback
            candidates += Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity"
                )
                putExtra("extra_pkgname", context.packageName)
            }
            candidates += Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                component = ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.AppPermissionsEditorActivity"
                )
                putExtra("extra_pkgname", context.packageName)
            }
        }
        candidates += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }

        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching {
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (resolved) return true
        }
        return false
    }

    fun openAppDetailsSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openBatteryOptimizationSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            openAppDetailsSettings(context)
        }
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        if (TvPowerAccessibilityService.isConnected()) return true
        val expectedComponent = ComponentName(context, TvPowerAccessibilityService::class.java)
        val enabledServices = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        }.getOrNull().orEmpty()
        return enabledServices.split(':').any { entry ->
            entry.equals(expectedComponent.flattenToString(), ignoreCase = true) ||
                entry.equals(expectedComponent.flattenToShortString(), ignoreCase = true)
        }
    }

    fun openAccessibilitySettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            openAppDetailsSettings(context)
        }
    }

    fun primaryOverlayAdbCommand(packageName: String): String =
        "adb shell appops set $packageName SYSTEM_ALERT_WINDOW allow"

    fun accessibilityAdbCommand(packageName: String): String =
        "settings put secure enabled_accessibility_services $packageName/com.example.service.TvPowerAccessibilityService"

    fun adbCommandsForPackage(packageName: String): List<Pair<String, String>> = listOf(
        "Cấp quyền hiển thị nổi (Overlay)" to primaryOverlayAdbCommand(packageName),
        "Tắt giới hạn pin nền" to "adb shell dumpsys deviceidle whitelist +$packageName",
        "Cho phép chạy nền MIUI" to "adb shell appops set $packageName RUN_IN_BACKGROUND allow",
        "Cho phép mọi tác vụ nền" to "adb shell appops set $packageName RUN_ANY_IN_BACKGROUND allow",
        "Bật quyền tắt TV tự động (Trợ năng)" to "adb shell ${accessibilityAdbCommand(packageName)}"
    )
}
