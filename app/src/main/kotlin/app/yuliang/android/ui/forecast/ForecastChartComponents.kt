package app.yuliang.android.ui.forecast

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yuliang.android.ui.components.YuliangDecelerateEasing
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.forecast.ForecastEvent
import app.yuliang.core.forecast.ForecastResult
import app.yuliang.core.money.Money
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 对齐设计图的平滑双曲线现金流走势图：
 * - 单调三次样条（无过冲）+ 基准曲线垂直渐变面积填充
 * - 基准谷底空心标记点 + 深色悬浮「¥xxx 触底」提示气泡
 * - 模拟虚线（含赤字区柔和渐变与谷底红点）
 * - ¥0 警戒基准线及关键节点 X 轴标注
 */
@Composable
internal fun ForecastDualCurveChart(
    baseline: ForecastResult,
    simulated: ForecastResult?,
    showCash: Boolean,
    topIncomeEvent: ForecastEvent?,
    baselineColor: Color,
    simColor: Color,
    deficitFillColor: Color,
    zeroLineColor: Color,
    gridColor: Color,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val textMeasurer = rememberTextMeasurer()

    val baseValues = remember(baseline, showCash) {
        baseline.days.map { if (showCash) it.cashMinor else it.freeMinor }
    }
    val simValues = remember(simulated, showCash) {
        simulated?.days?.map { if (showCash) it.cashMinor else it.freeMinor }
    }
    val dataVals = remember(baseValues, simValues) {
        baseValues + simValues.orEmpty()
    }
    val displayMin = dataVals.minOrNull() ?: 0L
    val displayMax = dataVals.maxOrNull() ?: 0L
    val axisMin = minOf(displayMin, 0L)
    val axisMax = maxOf(displayMax, 0L)
    val rawSpan = (axisMax - axisMin).coerceAtLeast(100L)
    // 顶部与底部适当留白，让曲线与谷底气泡更舒展
    val paddedMax = axisMax + (rawSpan * 0.14).toLong()
    val paddedMin = if (axisMin < 0L) axisMin - (rawSpan * 0.10).toLong() else axisMin
    val span = (paddedMax - paddedMin).coerceAtLeast(100L)

    val baseLow = if (showCash) baseline.lowCash else baseline.lowFree
    val baseLowIdx = remember(baseline, baseLow, baseValues) {
        val byDate = baseline.days.indexOfFirst { it.date == baseLow.date }
        if (byDate >= 0) byDate else baseValues.indices.minByOrNull { baseValues[it] } ?: 0
    }
    val simLow = simulated?.let { if (showCash) it.lowCash else it.lowFree }
    val simLowIdx = remember(simulated, simLow, simValues) {
        if (simulated == null || simLow == null || simValues.isNullOrEmpty()) {
            -1
        } else {
            val byDate = simulated.days.indexOfFirst { it.date == simLow.date }
            if (byDate >= 0) byDate else simValues.indices.minByOrNull { simValues[it] } ?: 0
        }
    }

    val animationsEnabled = YuliangTheme.animationsEnabled
    val revealProgress = remember(baseline.start, baseline.end, simulated != null, showCash) {
        Animatable(if (animationsEnabled) 0f else 1f)
    }
    LaunchedEffect(baseline.start, baseline.end, simulated != null, showCash, animationsEnabled) {
        if (!animationsEnabled) {
            revealProgress.snapTo(1f)
        } else {
            revealProgress.snapTo(0f)
            revealProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 420, easing = YuliangDecelerateEasing),
            )
        }
    }

    val valleyLabelText = remember(baseLow) { "${formatCompactYuan(baseLow.amountMinor)} 触底" }
    val valleyTextStyle = typography.micro.copy(
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (colors.isDark) colors.textPrimary else colors.onPrimaryAction,
    )
    val zeroLabelStyle = typography.micro.copy(
        fontSize = 10.sp,
        color = colors.textMuted,
    )

    val tooltipBgColor = if (colors.isDark) colors.surfaceElevated else colors.primaryAction
    val tooltipBorderColor = if (colors.isDark) colors.outlineStrong else Color.Transparent
    val valleyDotColor = if (baseLow.amountMinor < 0L) colors.statusDanger else baselineColor

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(182.dp),
        ) {
            val padX = 8.dp.toPx()
            val topPad = 36.dp.toPx()
            val bottomPad = 14.dp.toPx()
            val usableW = (size.width - padX * 2f).coerceAtLeast(10f)
            val usableH = (size.height - topPad - bottomPad).coerceAtLeast(10f)

            fun xFor(index: Int, count: Int): Float =
                if (count <= 1) padX else padX + (index.toFloat() / (count - 1).toFloat()) * usableW

            fun yFor(v: Long): Float =
                topPad + ((paddedMax - v).toFloat() / span.toFloat()) * usableH

            val zeroY = yFor(0L).coerceIn(topPad, size.height - bottomPad)

            // 柔和水平辅助线
            listOf(0.20f, 0.55f).forEach { frac ->
                val gy = topPad + usableH * frac
                if (abs(gy - zeroY) > 14.dp.toPx()) {
                    drawLine(
                        color = gridColor.copy(alpha = 0.65f),
                        start = Offset(padX, gy),
                        end = Offset(size.width - padX, gy),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f)),
                    )
                }
            }

            // ¥0 警戒基准线
            drawLine(
                color = zeroLineColor.copy(alpha = 0.55f),
                start = Offset(padX, zeroY),
                end = Offset(size.width - padX, zeroY),
                strokeWidth = 1.1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )

            // ¥0 警戒基准右对齐微标
            val zeroLabelLayout = textMeasurer.measure(text = "¥0 警戒基准", style = zeroLabelStyle)
            val zeroLabelX = (size.width - padX - zeroLabelLayout.size.width).coerceAtLeast(padX)
            val zeroLabelY = (zeroY - zeroLabelLayout.size.height - 3.dp.toPx()).coerceAtLeast(topPad)
            drawText(
                textLayoutResult = zeroLabelLayout,
                topLeft = Offset(zeroLabelX, zeroLabelY),
            )

            val basePoints = baseValues.mapIndexed { idx, v -> Offset(xFor(idx, baseValues.size), yFor(v)) }
            val simPoints = simValues?.mapIndexed { idx, v -> Offset(xFor(idx, simValues.size), yFor(v)) }

            clipRect(right = size.width * revealProgress.value.coerceIn(0f, 1f)) {
                // 1. 基准曲线垂直渐变填充
                if (basePoints.size >= 2) {
                    val basePath = buildMonotoneCubicPath(basePoints)
                    val areaPath = Path().apply {
                        addPath(basePath)
                        lineTo(basePoints.last().x, zeroY)
                        lineTo(basePoints.first().x, zeroY)
                        close()
                    }
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                baselineColor.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                                baselineColor.copy(alpha = 0.02f),
                            ),
                            startY = topPad,
                            endY = zeroY.coerceAtLeast(topPad + 1f),
                        ),
                    )
                    drawPath(
                        path = basePath,
                        color = baselineColor,
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                // 2. 模拟曲线与赤字区渐变填充
                if (simPoints != null && simPoints.size >= 2) {
                    val simPath = buildMonotoneCubicPath(simPoints)
                    if (axisMin < 0L && zeroY < size.height - bottomPad) {
                        val deficitArea = Path().apply {
                            addPath(simPath)
                            lineTo(simPoints.last().x, zeroY)
                            lineTo(simPoints.first().x, zeroY)
                            close()
                        }
                        clipRect(top = zeroY, bottom = size.height) {
                            drawPath(
                                path = deficitArea,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        deficitFillColor.copy(alpha = if (colors.isDark) 0.55f else 0.85f),
                                        Color.Transparent,
                                    ),
                                    startY = zeroY,
                                    endY = size.height,
                                ),
                            )
                        }
                    }

                    drawPath(
                        path = simPath,
                        color = simColor,
                        style = Stroke(
                            width = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)),
                        ),
                    )

                    // 模拟谷底实心红/蓝标记点
                    if (simLowIdx in simPoints.indices) {
                        val sp = simPoints[simLowIdx]
                        drawCircle(color = colors.surface, radius = 5.5.dp.toPx(), center = sp)
                        drawCircle(color = simColor, radius = 3.8.dp.toPx(), center = sp)
                    }
                }

                // 3. 起点蓝点 & 基准谷底空心圈 + 深色悬浮气泡
                if (basePoints.isNotEmpty()) {
                    val startPt = basePoints.first()
                    drawCircle(color = colors.surface, radius = 4.5.dp.toPx(), center = startPt)
                    drawCircle(color = colors.statusInfo, radius = 3.dp.toPx(), center = startPt)
                }

                if (baseLowIdx in basePoints.indices) {
                    val valleyPt = basePoints[baseLowIdx]
                    drawCircle(color = colors.surface, radius = 5.5.dp.toPx(), center = valleyPt)
                    drawCircle(
                        color = valleyDotColor,
                        radius = 4.5.dp.toPx(),
                        center = valleyPt,
                        style = Stroke(width = 2.2.dp.toPx()),
                    )

                    val textLayout = textMeasurer.measure(text = valleyLabelText, style = valleyTextStyle)
                    val pillPadH = 9.dp.toPx()
                    val pillPadV = 5.dp.toPx()
                    val dotRadius = 3.dp.toPx()
                    val dotGap = 5.dp.toPx()
                    val pillW = pillPadH * 2f + dotRadius * 2f + dotGap + textLayout.size.width
                    val pillH = pillPadV * 2f + textLayout.size.height

                    val pillX = (valleyPt.x - pillW / 2f).coerceIn(
                        padX,
                        (size.width - padX - pillW).coerceAtLeast(padX),
                    )
                    val preferredY = valleyPt.y - pillH - 13.dp.toPx()
                    val pillY = preferredY.coerceAtLeast(2.dp.toPx())

                    // 连接小指示杆
                    val anchorX = valleyPt.x.coerceIn(pillX + 12.dp.toPx(), pillX + pillW - 12.dp.toPx())
                    if (valleyPt.y - (pillY + pillH) > 4.dp.toPx()) {
                        drawLine(
                            color = tooltipBgColor,
                            start = Offset(anchorX, pillY + pillH - 1f),
                            end = Offset(anchorX, pillY + pillH + 5.dp.toPx()),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }

                    drawRoundRect(
                        color = tooltipBgColor,
                        topLeft = Offset(pillX, pillY),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(pillH / 2f, pillH / 2f),
                    )
                    if (tooltipBorderColor != Color.Transparent) {
                        drawRoundRect(
                            color = tooltipBorderColor,
                            topLeft = Offset(pillX, pillY),
                            size = Size(pillW, pillH),
                            cornerRadius = CornerRadius(pillH / 2f, pillH / 2f),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }

                    val dotCx = pillX + pillPadH + dotRadius
                    val dotCy = pillY + pillH / 2f
                    drawCircle(color = valleyDotColor, radius = dotRadius, center = Offset(dotCx, dotCy))
                    drawText(
                        textLayoutResult = textLayout,
                        topLeft = Offset(
                            dotCx + dotRadius + dotGap,
                            pillY + (pillH - textLayout.size.height) / 2f,
                        ),
                    )
                }
            }
        }

        // 底部关键日期节点（对齐设计图：今天 / 谷底 / 预期入账或期末）
        val valleyDateSlash = formatMonthDaySlash(baseLow.date)
        val startDateSlash = formatMonthDaySlash(baseline.start)
        val incomeDateSlash = topIncomeEvent?.date?.let { formatMonthDaySlash(it) }
        val endDateSlash = formatMonthDaySlash(baseline.end)
        val midDateSlash = baseline.days.getOrNull(baseline.days.size / 3)?.date?.let { formatMonthDaySlash(it) }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "$startDateSlash（今天）",
                style = typography.micro,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
            if (midDateSlash != null && midDateSlash != startDateSlash && midDateSlash != valleyDateSlash && midDateSlash != incomeDateSlash) {
                Text(
                    text = midDateSlash,
                    style = typography.micro,
                    color = colors.textMuted,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (valleyDateSlash != startDateSlash || simulated != null) {
                Text(
                    text = "$valleyDateSlash 谷底",
                    style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                    color = if (baseLow.amountMinor < 0L) colors.statusDanger else colors.statusSafe,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (topIncomeEvent != null && incomeDateSlash != null && incomeDateSlash != startDateSlash) {
                val shortName = topIncomeEvent.name.take(4)
                Text(
                    text = "$incomeDateSlash $shortName",
                    style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.statusInfo,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = endDateSlash,
                    style = typography.micro,
                    color = colors.textMuted,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * Fritsch-Carlson 单调三次 Hermite 样条：确保平滑连线且在平段/跳变处绝不产生越界过冲。
 */
private fun buildMonotoneCubicPath(points: List<Offset>): Path {
    val path = Path()
    val n = points.size
    if (n == 0) return path
    path.moveTo(points[0].x, points[0].y)
    if (n == 1) return path
    if (n == 2) {
        path.lineTo(points[1].x, points[1].y)
        return path
    }

    val dx = FloatArray(n - 1)
    val m = FloatArray(n - 1)
    for (i in 0 until n - 1) {
        dx[i] = (points[i + 1].x - points[i].x).coerceAtLeast(1e-4f)
        m[i] = (points[i + 1].y - points[i].y) / dx[i]
    }

    val tangents = FloatArray(n)
    tangents[0] = m[0]
    tangents[n - 1] = m[n - 2]
    for (i in 1 until n - 1) {
        tangents[i] = if (m[i - 1] * m[i] <= 0f) {
            0f
        } else {
            (m[i - 1] + m[i]) * 0.5f
        }
    }

    for (i in 0 until n - 1) {
        if (abs(m[i]) < 1e-6f) {
            tangents[i] = 0f
            tangents[i + 1] = 0f
        } else {
            val a = tangents[i] / m[i]
            val b = tangents[i + 1] / m[i]
            val h = hypot(a, b)
            if (h > 3f) {
                val scale = 3f / h
                tangents[i] = scale * a * m[i]
                tangents[i + 1] = scale * b * m[i]
            }
        }
    }

    for (i in 0 until n - 1) {
        val step = dx[i] / 3f
        val c1x = points[i].x + step
        val c1y = points[i].y + tangents[i] * step
        val c2x = points[i + 1].x - step
        val c2y = points[i + 1].y - tangents[i + 1] * step
        path.cubicTo(c1x, c1y, c2x, c2y, points[i + 1].x, points[i + 1].y)
    }
    return path
}

internal fun formatMonthDaySlash(iso: String): String =
    if (iso.length >= 10) iso.substring(5, 10).replace('-', '/') else iso

internal fun formatMonthDayZh(iso: String): String {
    if (iso.length < 10) return iso
    val m = iso.substring(5, 7).toIntOrNull() ?: return iso
    val d = iso.substring(8, 10).toIntOrNull() ?: return iso
    return "${m}月${d}日"
}

internal fun formatCompactYuan(amountMinor: Long, showPlus: Boolean = false): String {
    val raw = Money.formatYuan(amountMinor, withSymbol = true, showPlus = showPlus)
    return if (raw.endsWith(".00")) raw.dropLast(3) else raw
}
