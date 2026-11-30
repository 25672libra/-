package app.yuliang.android.capture

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Phase 3B 扩展权限（无障碍、新到短信广播、悬浮窗）自检与系统设置跳转辅助工具。
 */
object CapturePermissionHelper {

    fun accessibilityComponentName(context: Context): ComponentName =
        ComponentName(context.applicationContext, YuliangAccessibilityService::class.java)

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val flat = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        if (flat.isBlank()) return false
        val target = accessibilityComponentName(context).flattenToString()
        val shortTarget = accessibilityComponentName(context).flattenToShortString()
        return flat.split(':').any { entry ->
            entry.equals(target, ignoreCase = true) || entry.equals(shortTarget, ignoreCase = true)
        }
    }

    fun createAccessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun hasReceiveSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECEIVE_SMS,
        ) == PackageManager.PERMISSION_GRANTED

    fun canDrawOverlays(context: Context): Boolean =
        runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false) ||
            isOverlayAppOpAllowed(context)

    fun isOverlayAppOpAllowed(context: Context): Boolean =
        overlayAppOpMode(context) == AppOpsManager.MODE_ALLOWED

    @Suppress("DEPRECATION")
    fun overlayAppOpMode(context: Context): Int = runCatching {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return@runCatching -1
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                Process.myUid(),
                context.packageName,
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                Process.myUid(),
                context.packageName,
            )
        }
    }.getOrDefault(-1)

    fun createOverlaySettingsIntent(context: Context): Intent {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (intent.resolveActivity(context.packageManager) != null) {
            intent
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
