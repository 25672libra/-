package app.yuliang.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yuliang.android.R
import app.yuliang.android.ui.theme.YuliangTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class CirnoMood {
    STRONG,
    CALM,
    FROZEN,
}

/**
 * 极淡六角冰晶几何暗纹（用于「雾之湖·琪露诺」皮肤卡片角落点缀，不遮挡数据）。
 */
@Composable
fun CirnoIceCrystalWatermark(
    modifier: Modifier = Modifier,
    size: Dp = 84.dp,
    tint: Color = YuliangTheme.colors.statusSafe,
    alpha: Float = 0.075f,
) {
    val lineColor = tint.copy(alpha = alpha)
    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width * 0.56f
        val cy = this.size.height * 0.56f
        val armLen = this.size.minDimension * 0.44f
        val strokeMain = 2.dp.toPx()
        val strokeBranch = 1.4.dp.toPx()

        for (i in 0 until 6) {
            val angle = i * (PI / 3.0) - PI / 6.0
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            val end = Offset(cx + dx * armLen, cy + dy * armLen)
            drawLine(
                color = lineColor,
                start = Offset(cx, cy),
                end = end,
                strokeWidth = strokeMain,
                cap = StrokeCap.Round,
            )

            // 两侧冰晶小分叉
            val branchOrigin = Offset(cx + dx * armLen * 0.58f, cy + dy * armLen * 0.58f)
            val branchLen = armLen * 0.28f
            for (sign in listOf(-1.0, 1.0)) {
                val bAngle = angle + sign * (PI / 4.0)
                val bEnd = Offset(
                    branchOrigin.x + cos(bAngle).toFloat() * branchLen,
                    branchOrigin.y + sin(bAngle).toFloat() * branchLen,
                )
                drawLine(
                    color = lineColor,
                    start = branchOrigin,
                    end = bEnd,
                    strokeWidth = strokeBranch,
                    cap = StrokeCap.Round,
                )
            }
        }
        drawCircle(
            color = lineColor,
            radius = armLen * 0.18f,
            center = Offset(cx, cy),
        )
    }
}

/**
 * 圆形 Q 版琪露诺表情贴纸头像（强/稳、冷静、冻住三种神态）。
 */
@Composable
fun CirnoStickerAvatar(
    mood: CirnoMood,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
    borderColor: Color = YuliangTheme.colors.statusSafeBorder,
) {
    val resId = when (mood) {
        CirnoMood.STRONG -> R.drawable.cirno_sticker_strong
        CirnoMood.CALM -> R.drawable.cirno_sticker_calm
        CirnoMood.FROZEN -> R.drawable.cirno_sticker_frozen
    }
    Image(
        painter = painterResource(id = resId),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(YuliangTheme.colors.statusSafeSoft)
            .border(1.dp, borderColor, CircleShape),
    )
}

/**
 * 单行紧凑琪露诺状态看板条（用于首页双环节奏卡底部等高频状态位）。
 */
@Composable
fun CirnoCompanionBanner(
    mood: CirnoMood,
    message: String,
    accentColor: Color,
    softColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    Surface(
        shape = RoundedCornerShape(YuliangTheme.radius.sm),
        color = softColor,
        border = BorderStroke(YuliangTheme.spacing.hairline, borderColor),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CirnoStickerAvatar(
                mood = mood,
                size = 32.dp,
                borderColor = borderColor,
            )
            Text(
                text = message,
                style = typography.caption,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "⑨",
                    style = typography.micro,
                    color = accentColor,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 极简 ⑨ 冰晶小徽标（用于首页顶栏每月 9 号/启用态与悬浮确认卡头部）。
 */
@Composable
fun CirnoNineBadge(
    modifier: Modifier = Modifier,
    text: String = "❄️ ⑨",
) {
    val colors = YuliangTheme.colors
    MicroTag(
        text = text,
        containerColor = colors.statusInfoSoft,
        contentColor = colors.statusInfo,
        modifier = modifier,
    )
}
