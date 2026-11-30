package app.yuliang.core.capture

enum class DeviceBrand(val shortLabel: String) {
    XIAOMI("小米/澎湃"),
    HUAWEI("华为/鸿蒙"),
    HONOR("荣耀/MagicOS"),
    OPPO("OPPO/一加"),
    VIVO("vivo/OriginOS"),
    OTHER("通用安卓"),
}

enum class KeepAliveActionType {
    AUTO_START,
    BATTERY_OPTIMIZATION,
    APP_DETAILS,
    NOTIFICATION_CHANNELS,
    RECENT_LOCK,
}

data class KeepAliveStep(
    val id: String,
    val title: String,
    val detail: String,
    val actionType: KeepAliveActionType,
    val actionLabel: String?,
)

data class KeepAliveProfile(
    val brand: DeviceBrand,
    val displayName: String,
    val summary: String,
    val steps: List<KeepAliveStep>,
)

/**
 * 纯 JVM 国产 ROM 分品牌后台保活与监听防假死引导规则库。
 */
object KeepAliveBrandGuide {

    fun detectBrand(manufacturer: String, brand: String = ""): DeviceBrand {
        val raw = "${manufacturer.trim()} ${brand.trim()}".lowercase()
        return when {
            raw.contains("xiaomi") || raw.contains("redmi") || raw.contains("poco") || raw.contains("blackshark") ->
                DeviceBrand.XIAOMI
            raw.contains("honor") ->
                DeviceBrand.HONOR
            raw.contains("huawei") ->
                DeviceBrand.HUAWEI
            raw.contains("oppo") || raw.contains("oneplus") || raw.contains("realme") ->
                DeviceBrand.OPPO
            raw.contains("vivo") || raw.contains("iqoo") ->
                DeviceBrand.VIVO
            else ->
                DeviceBrand.OTHER
        }
    }

    fun profileFor(brand: DeviceBrand): KeepAliveProfile = when (brand) {
        DeviceBrand.XIAOMI -> KeepAliveProfile(
            brand = DeviceBrand.XIAOMI,
            displayName = "小米 / Redmi（澎湃 OS / MIUI）",
            summary = "澎湃 OS 对侧载应用与后台通知监听管控最严格，建议按顺序完成自启动、无限制电池与后台弹出配置，可彻底避免监听假死。",
            steps = listOf(
                KeepAliveStep(
                    id = "xiaomi_autostart",
                    title = "1. 开启「自启动」",
                    detail = "若自启动未开，系统会拒绝绑定通知监听（开关显示已开但实际收不到支付推送）。",
                    actionType = KeepAliveActionType.AUTO_START,
                    actionLabel = "前往自启动",
                ),
                KeepAliveStep(
                    id = "xiaomi_battery",
                    title = "2. 省电策略设为「无限制」",
                    detail = "在应用详情 → 省电策略中选择「无限制」，避免熄屏后系统冻结监听与无障碍进程。",
                    actionType = KeepAliveActionType.BATTERY_OPTIMIZATION,
                    actionLabel = "省电/电池设置",
                ),
                KeepAliveStep(
                    id = "xiaomi_bg_popup",
                    title = "3. 开启「悬浮窗 + 后台弹出界面」",
                    detail = "在应用详情 → 权限管理中将「显示悬浮窗」与「后台弹出界面」均设为始终允许，并确保已解锁受限设置。",
                    actionType = KeepAliveActionType.APP_DETAILS,
                    actionLabel = "打开应用详情",
                ),
                KeepAliveStep(
                    id = "xiaomi_channel",
                    title = "4. 开启渠道「允许悬浮通知」",
                    detail = "进入「自动记账提醒」通知渠道开启悬浮通知，确保悬浮确认卡受限时顶部横幅仍能正常弹出。",
                    actionType = KeepAliveActionType.NOTIFICATION_CHANNELS,
                    actionLabel = "通知渠道设置",
                ),
                KeepAliveStep(
                    id = "xiaomi_lock",
                    title = "5. 近期任务锁定后台",
                    detail = "上滑呼出近期任务，长按「余量」卡片并点击小锁图标，防止一键清理误杀后台服务。",
                    actionType = KeepAliveActionType.RECENT_LOCK,
                    actionLabel = null,
                ),
            ),
        )

        DeviceBrand.HUAWEI -> KeepAliveProfile(
            brand = DeviceBrand.HUAWEI,
            displayName = "华为（HarmonyOS / EMUI）",
            summary = "华为默认启用自动应用启动管理，需切换为手动管理并放行三项后台活动权限。",
            steps = listOf(
                KeepAliveStep(
                    id = "huawei_startup",
                    title = "1. 应用启动管理改为「手动管理」",
                    detail = "关闭余量的自动管理，并同时开启「允许自启动」「允许关联启动」「允许后台活动」。",
                    actionType = KeepAliveActionType.AUTO_START,
                    actionLabel = "启动管理",
                ),
                KeepAliveStep(
                    id = "huawei_battery",
                    title = "2. 电池优化设为「不允许」",
                    detail = "在电池优化列表中找到余量并选择「不允许」，避免息屏断连。",
                    actionType = KeepAliveActionType.BATTERY_OPTIMIZATION,
                    actionLabel = "电池优化设置",
                ),
                KeepAliveStep(
                    id = "huawei_channel",
                    title = "3. 开启横幅通知与悬浮窗权限",
                    detail = "确认「自动记账提醒」渠道允许横幅展示，并在应用详情中允许悬浮窗。",
                    actionType = KeepAliveActionType.NOTIFICATION_CHANNELS,
                    actionLabel = "通知渠道设置",
                ),
                KeepAliveStep(
                    id = "huawei_lock",
                    title = "4. 多任务卡片下拉加锁",
                    detail = "进入多任务视图，将余量卡片向下拉至出现锁头图标，防止清理内存时中断监听。",
                    actionType = KeepAliveActionType.RECENT_LOCK,
                    actionLabel = null,
                ),
            ),
        )

        DeviceBrand.HONOR -> KeepAliveProfile(
            brand = DeviceBrand.HONOR,
            displayName = "荣耀（MagicOS）",
            summary = "MagicOS 需放行应用启动管理三项开关并关闭后台耗电限制，以维持通知与无障碍长连。",
            steps = listOf(
                KeepAliveStep(
                    id = "honor_startup",
                    title = "1. 应用启动管理设为「手动管理」",
                    detail = "在应用启动管理中关闭自动管理，开启「允许自启动」「允许关联启动」「允许后台活动」。",
                    actionType = KeepAliveActionType.AUTO_START,
                    actionLabel = "启动管理",
                ),
                KeepAliveStep(
                    id = "honor_battery",
                    title = "2. 电池优化设为「不优化」",
                    detail = "将余量加入电池优化白名单，防止深度休眠回收监听进程。",
                    actionType = KeepAliveActionType.BATTERY_OPTIMIZATION,
                    actionLabel = "电池优化设置",
                ),
                KeepAliveStep(
                    id = "honor_details",
                    title = "3. 检查悬浮窗与通知横幅权限",
                    detail = "在应用详情中确认悬浮窗已开启，并在通知管理中打开「自动记账提醒」横幅。",
                    actionType = KeepAliveActionType.APP_DETAILS,
                    actionLabel = "打开应用详情",
                ),
                KeepAliveStep(
                    id = "honor_lock",
                    title = "4. 多任务界面下拉锁定",
                    detail = "在最近任务界面将余量卡片下拉锁定，避免系统清理中断通知绑定。",
                    actionType = KeepAliveActionType.RECENT_LOCK,
                    actionLabel = null,
                ),
            ),
        )

        DeviceBrand.OPPO -> KeepAliveProfile(
            brand = DeviceBrand.OPPO,
            displayName = "OPPO / 一加 / 真我（ColorOS）",
            summary = "ColorOS 默认禁止后台自启与完全后台行为，开启自启动与完全后台权限后可稳定保活。",
            steps = listOf(
                KeepAliveStep(
                    id = "oppo_autostart",
                    title = "1. 开启「允许自启动」",
                    detail = "在应用管理或权限隐私中为余量开启自启动（及关联启动），覆盖安装或重启后可自动恢复监听。",
                    actionType = KeepAliveActionType.AUTO_START,
                    actionLabel = "前往自启动",
                ),
                KeepAliveStep(
                    id = "oppo_battery",
                    title = "2. 耗电管理设为「允许完全后台行为」",
                    detail = "在应用耗电管理中关闭智能耗电保护，开启完全后台行为或忽略电池优化。",
                    actionType = KeepAliveActionType.BATTERY_OPTIMIZATION,
                    actionLabel = "耗电/电池设置",
                ),
                KeepAliveStep(
                    id = "oppo_channel",
                    title = "3. 开启横幅通知与悬浮窗",
                    detail = "确保「自动记账提醒」通知渠道开启横幅提醒，应用详情内开启悬浮窗权限。",
                    actionType = KeepAliveActionType.NOTIFICATION_CHANNELS,
                    actionLabel = "通知渠道设置",
                ),
                KeepAliveStep(
                    id = "oppo_lock",
                    title = "4. 多任务卡片右上角锁定",
                    detail = "在近期任务中点击余量卡片右上角「⋮」→「锁定」，防止一键清理结束进程。",
                    actionType = KeepAliveActionType.RECENT_LOCK,
                    actionLabel = null,
                ),
            ),
        )

        DeviceBrand.VIVO -> KeepAliveProfile(
            brand = DeviceBrand.VIVO,
            displayName = "vivo / iQOO（OriginOS）",
            summary = "OriginOS 需在后台耗电管理中设为允许高耗电，并开启自启动权限。",
            steps = listOf(
                KeepAliveStep(
                    id = "vivo_autostart",
                    title = "1. 开启「自启动」权限",
                    detail = "在 i 管家或应用权限管理中开启余量的自启动权限。",
                    actionType = KeepAliveActionType.AUTO_START,
                    actionLabel = "前往自启动",
                ),
                KeepAliveStep(
                    id = "vivo_battery",
                    title = "2. 后台耗电管理设为「允许后台高耗电」",
                    detail = "避免息屏后系统清理通知监听与无障碍服务。",
                    actionType = KeepAliveActionType.BATTERY_OPTIMIZATION,
                    actionLabel = "电池设置",
                ),
                KeepAliveStep(
                    id = "vivo_lock",
                    title = "3. 多任务下滑锁定后台",
                    detail = "在最近任务界面下滑余量卡片加锁，保持常驻。",
                    actionType = KeepAliveActionType.RECENT_LOCK,
                    actionLabel = null,
                ),
            ),
        )

        DeviceBrand.OTHER -> KeepAliveProfile(
            brand = DeviceBrand.OTHER,
            displayName = "通用安卓设备",
            summary = "将余量设为不受电池优化限制并允许悬浮窗与横幅通知，即可稳定接收自动记账事件。",
            steps = listOf(
                KeepAliveStep(
                    id = "other_battery",
                    title = "1. 关闭电池优化（设为无限制）",
                    detail = "在系统电池优化设置中将余量设为「无限制 / 不优化」，避免系统 Doze 延迟通知。",
                    actionType = KeepAliveActionType.BATTERY_OPTIMIZATION,
                    actionLabel = "电池优化设置",
                ),
                KeepAliveStep(
                    id = "other_channel",
                    title = "2. 检查通知渠道横幅提醒",
                    detail = "确认「自动记账提醒」渠道重要性为高并允许弹出显示。",
                    actionType = KeepAliveActionType.NOTIFICATION_CHANNELS,
                    actionLabel = "通知渠道设置",
                ),
                KeepAliveStep(
                    id = "other_details",
                    title = "3. 检查应用详情与后台权限",
                    detail = "确认允许后台运行与悬浮窗权限，若断连可点击上方「立即自愈重绑」。",
                    actionType = KeepAliveActionType.APP_DETAILS,
                    actionLabel = "打开应用详情",
                ),
            ),
        )
    }

    fun allSelectableBrands(): List<DeviceBrand> = listOf(
        DeviceBrand.XIAOMI,
        DeviceBrand.HUAWEI,
        DeviceBrand.HONOR,
        DeviceBrand.OPPO,
        DeviceBrand.VIVO,
        DeviceBrand.OTHER,
    )
}
