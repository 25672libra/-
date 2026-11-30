package app.yuliang.android.capture

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.yuliang.core.capture.DeviceBrand
import app.yuliang.core.capture.KeepAliveActionType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationListenerHealthTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        YuliangNotificationListenerService.resetStateForTesting()
        NotificationPermissionHelper.resetThrottleForTesting()
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", "")
    }

    @After
    fun tearDown() {
        YuliangNotificationListenerService.resetStateForTesting()
        NotificationPermissionHelper.resetThrottleForTesting()
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", "")
    }

    @Test
    fun inspectHealthDistinguishesNotGrantedDisconnectedAndConnected() {
        assertEquals(ListenerHealthStatus.NOT_GRANTED, NotificationPermissionHelper.inspectListenerHealth(context))

        grantListenerPermission()
        assertEquals(
            ListenerHealthStatus.GRANTED_BUT_DISCONNECTED,
            NotificationPermissionHelper.inspectListenerHealth(context),
        )

        YuliangNotificationListenerService.markConnectedForTesting(1_000L)
        assertEquals(ListenerHealthStatus.CONNECTED, NotificationPermissionHelper.inspectListenerHealth(context))
        assertTrue(YuliangNotificationListenerService.liveState.value.connected)

        YuliangNotificationListenerService.markDisconnectedForTesting(2_000L)
        assertEquals(
            ListenerHealthStatus.GRANTED_BUT_DISCONNECTED,
            NotificationPermissionHelper.inspectListenerHealth(context),
        )
    }

    @Test
    fun rebindThrottleAndAutoHealRespectCooldownAndCaptureSwitch() {
        // 1. 未授权时不允许重绑
        assertFalse(NotificationPermissionHelper.requestRebindWithThrottle(context, force = false, nowElapsedMillis = 10_000L))
        assertEquals(0, YuliangNotificationListenerService.liveState.value.rebindAttempts)

        // 2. 已授权且开关开启但处于假死态 -> autoHeal 自动触发 1 次重绑
        grantListenerPermission()
        assertFalse(NotificationPermissionHelper.autoHealListenerIfNeeded(context, captureEnabled = false))
        assertTrue(NotificationPermissionHelper.autoHealListenerIfNeeded(context, captureEnabled = true))
        assertEquals(1, YuliangNotificationListenerService.liveState.value.rebindAttempts)

        // 3. 冷却期内（15s 内）非强制触发被节流拦截；超过 15s 或 force=true 可再次触发
        NotificationPermissionHelper.resetThrottleForTesting()
        YuliangNotificationListenerService.resetStateForTesting()
        assertTrue(NotificationPermissionHelper.requestRebindWithThrottle(context, force = false, nowElapsedMillis = 20_000L))
        assertFalse(NotificationPermissionHelper.requestRebindWithThrottle(context, force = false, nowElapsedMillis = 25_000L))
        assertTrue(NotificationPermissionHelper.requestRebindWithThrottle(context, force = true, nowElapsedMillis = 26_000L))
        assertTrue(NotificationPermissionHelper.requestRebindWithThrottle(context, force = false, nowElapsedMillis = 42_000L))
        assertEquals(3, YuliangNotificationListenerService.liveState.value.rebindAttempts)

        // 4. 已真实连接时 autoHeal 不重复触发
        YuliangNotificationListenerService.markConnectedForTesting(50_000L)
        assertFalse(NotificationPermissionHelper.autoHealListenerIfNeeded(context, captureEnabled = true))
    }

    @Test
    fun keepAliveIntentHelperProvidesBrandIntentsAndAppDetailsFallback() {
        for (brand in listOf(DeviceBrand.XIAOMI, DeviceBrand.HUAWEI, DeviceBrand.HONOR, DeviceBrand.OPPO, DeviceBrand.VIVO)) {
            val autoStartIntents = KeepAliveIntentHelper.buildCandidateIntents(context, brand, KeepAliveActionType.AUTO_START)
            assertTrue(autoStartIntents.size >= 2)
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, autoStartIntents.last().action)

            val batteryIntents = KeepAliveIntentHelper.buildCandidateIntents(context, brand, KeepAliveActionType.BATTERY_OPTIMIZATION)
            assertTrue(batteryIntents.any { it.action == Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS })
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, batteryIntents.last().action)
        }

        val channelIntents = KeepAliveIntentHelper.buildCandidateIntents(
            context,
            DeviceBrand.XIAOMI,
            KeepAliveActionType.NOTIFICATION_CHANNELS,
        )
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channelIntents.first().action)
        assertEquals(
            CaptureNotificationBanner.CHANNEL_ID,
            channelIntents.first().getStringExtra(Settings.EXTRA_CHANNEL_ID),
        )
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, channelIntents.last().action)
    }

    private fun grantListenerPermission() {
        val cn: ComponentName = NotificationPermissionHelper.listenerComponentName(context)
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", cn.flattenToString())
    }
}
