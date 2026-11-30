package app.yuliang.android.capture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import app.yuliang.core.capture.DeviceBrand
import app.yuliang.core.capture.KeepAliveActionType
import app.yuliang.core.capture.KeepAliveBrandGuide

/**
 * 分品牌后台保活跳转与电池优化只读检测工具（纯本地，零新增权限）：
 * - 通过 PowerManager.isIgnoringBatteryOptimizations 只读判断电池优化白名单状态；
 * - 优先尝试厂商官方自启动/省电设置页，若不可达或被拒绝则自动平滑降级至应用详情页。
 */
object KeepAliveIntentHelper {

    fun detectCurrentBrand(): DeviceBrand =
        KeepAliveBrandGuide.detectBrand(
            manufacturer = android.os.Build.MANUFACTURER.orEmpty(),
            brand = android.os.Build.BRAND.orEmpty(),
        )

    fun isIgnoringBatteryOptimizations(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(PowerManager::class.java) ?: return@runCatching false
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)

    fun openKeepAliveAction(
        context: Context,
        brand: DeviceBrand,
        actionType: KeepAliveActionType,
    ): Boolean {
        val candidates = buildCandidateIntents(context, brand, actionType)
        for (intent in candidates) {
            val started = runCatching {
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (started) return true
        }
        return runCatching {
            context.startActivity(createAppDetailsIntent(context))
            true
        }.getOrDefault(false)
    }

    internal fun buildCandidateIntents(
        context: Context,
        brand: DeviceBrand,
        actionType: KeepAliveActionType,
    ): List<Intent> = when (actionType) {
        KeepAliveActionType.AUTO_START -> buildAutoStartIntents(brand) + createAppDetailsIntent(context)
        KeepAliveActionType.BATTERY_OPTIMIZATION -> buildBatteryIntents(context, brand) + createAppDetailsIntent(context)
        KeepAliveActionType.NOTIFICATION_CHANNELS -> listOf(
            createCaptureChannelSettingsIntent(context),
            createAppNotificationSettingsIntent(context),
            createAppDetailsIntent(context),
        )
        KeepAliveActionType.APP_DETAILS -> listOf(createAppDetailsIntent(context))
        KeepAliveActionType.RECENT_LOCK -> emptyList()
    }

    private fun buildAutoStartIntents(brand: DeviceBrand): List<Intent> {
        val components: List<Pair<String, String>> = when (brand) {
            DeviceBrand.XIAOMI -> listOf(
                "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
                "com.miui.securitycenter" to "com.miui.permcenter.permissions.PermissionsEditorActivity",
            )
            DeviceBrand.HUAWEI -> listOf(
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
            )
            DeviceBrand.HONOR -> listOf(
                "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            )
            DeviceBrand.OPPO -> listOf(
                "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
                "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity",
                "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            )
            DeviceBrand.VIVO -> listOf(
                "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            )
            DeviceBrand.OTHER -> emptyList()
        }
        return components.map { (pkg, cls) ->
            Intent().apply {
                component = ComponentName(pkg, cls)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    private fun buildBatteryIntents(context: Context, brand: DeviceBrand): List<Intent> {
        val list = mutableListOf<Intent>()
        if (brand == DeviceBrand.XIAOMI) {
            list.add(
                Intent().apply {
                    component = ComponentName(
                        "com.miui.powerkeeper",
                        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                    )
                    putExtra("package_name", context.packageName)
                    putExtra("package_label", "余量 Yuliang")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }
        list.add(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        return list
    }

    fun createCaptureChannelSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, CaptureNotificationBanner.CHANNEL_ID)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun createAppNotificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun createAppDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
