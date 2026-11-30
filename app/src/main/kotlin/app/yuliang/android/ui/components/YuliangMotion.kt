package app.yuliang.android.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.yuliang.android.ui.theme.YuliangTheme
import kotlinx.coroutines.delay

/**
 * 统一快启慢停减速曲线：与主机屏幕刷新同步，切页和入场轻巧跟手、无拖沓感。
 */
val YuliangDecelerateEasing = CubicBezierEasing(0.17f, 0.8f, 0.18f, 1f)

/**
 * 纯 GPU 绘制层阶梯入场动效：
 * - 仅在绘制阶段改变 translationY 与 alpha，不触发重组或重新测量；
 * - 遵循「显示动画」总开关（关闭时直接跳过动画定格终值）。
 */
fun Modifier.yuliangCardEntrance(index: Int): Modifier = composed {
    val animationsEnabled = YuliangTheme.animationsEnabled
    if (!animationsEnabled) return@composed this

    val progress = remember { Animatable(0f) }
    LaunchedEffect(animationsEnabled) {
        val staggerMs = (index.coerceIn(0, 4) * 32).toLong()
        if (staggerMs > 0L) delay(staggerMs)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 280, easing = YuliangDecelerateEasing),
        )
    }

    this.graphicsLayer {
        val p = progress.value
        translationY = (1f - p) * 12.dp.toPx()
        alpha = 0.25f + 0.75f * p
    }
}
