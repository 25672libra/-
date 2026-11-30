package app.yuliang.android.ui.assets

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import app.yuliang.android.ui.theme.YuliangColors
import app.yuliang.core.money.Money
import app.yuliang.core.stats.AssetInsightTone
import app.yuliang.core.stats.AssetReport
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * 纯本地资产报告长图生成与系统分享辅助工具：
 * 所有色彩均由 YuliangColors 语义 Token 转换而来，临时文件写入 cache/shared_reports 并自动清理旧图。
 */
object AssetReportShareHelper {

    fun shareReportCard(
        context: Context,
        report: AssetReport,
        scopeLabel: String,
        colors: YuliangColors,
    ): Result<Unit> = runCatching {
        val bitmap = renderBitmap(report, scopeLabel, colors)
        val outFile: File
        try {
            val dir = File(context.cacheDir, "shared_reports").apply { mkdirs() }
            dir.listFiles()?.forEach { old -> runCatching { old.delete() } }
            outFile = File(dir, "yuliang_asset_report_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    "导出资产报告图片失败"
                }
            }
        } finally {
            bitmap.recycle()
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "余量 · $scopeLabel 资产报告")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "分享资产报告").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun renderBitmap(
        report: AssetReport,
        scopeLabel: String,
        colors: YuliangColors,
    ): Bitmap {
        val width = 1080
        val height = 1480
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawColor(colors.background.toArgb())

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.surface.toArgb()
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.outlineSubtle.toArgb()
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.textPrimary.toArgb()
            textSize = 48f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val sectionTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.textPrimary.toArgb()
            textSize = 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.textSecondary.toArgb()
            textSize = 28f
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.textMuted.toArgb()
            textSize = 24f
        }

        val pad = 56f
        // 顶部标题与区间
        canvas.drawText("余量 · 资产报告", pad, 96f, titlePaint)
        canvas.drawText("$scopeLabel · ${report.startIso} 至 ${report.endIso}", pad, 146f, labelPaint)

        // 卡片 1：资产分析
        val card1Rect = RectF(pad, 186f, width - pad, 930f)
        canvas.drawRoundRect(card1Rect, 32f, 32f, cardPaint)
        canvas.drawRoundRect(card1Rect, 32f, 32f, borderPaint)

        val c1X = pad + 40f
        canvas.drawText("资产分析", c1X, 250f, sectionTitlePaint)
        canvas.drawText("${report.spanDays} 天净资产变化", c1X, 298f, labelPaint)

        val positive = report.periodBalanceChangeMinor >= 0L
        val trendColor = if (positive) colors.statusSafe.toArgb() else colors.statusDanger.toArgb()
        val bigAmountPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trendColor
            textSize = 60f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val changeText = Money.formatYuan(report.periodBalanceChangeMinor, withSymbol = true, showPlus = true)
        canvas.drawText(changeText, c1X, 372f, bigAmountPaint)

        val ratioPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trendColor
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val ratioText = report.periodChangeRatio?.let { r ->
            val pct = r * 100.0
            val prefix = if (pct > 0) "+" else ""
            String.format(Locale.CHINA, "%s%.2f%%", prefix, pct)
        } ?: "期初 ¥0.00"
        canvas.drawText(
            "$ratioText   ·   期末净资产 ${Money.formatYuan(report.endingBalanceMinor, withSymbol = true)}",
            c1X,
            422f,
            ratioPaint,
        )

        // 折线区域
        val chartLeft = c1X + 8f
        val chartRight = width - pad - 48f
        val chartTop = 472f
        val chartBottom = 716f

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.chartGrid.toArgb()
            strokeWidth = 2f
        }
        canvas.drawLine(chartLeft, chartBottom, chartRight, chartBottom, gridPaint)

        val pts = report.dailyPoints
        if (pts.isNotEmpty()) {
            val minVal = report.minBalanceMinor
            val maxVal = report.maxBalanceMinor
            val spanVal = (maxVal - minVal).takeIf { it > 0L } ?: 1L
            val path = Path()
            val chartW = (chartRight - chartLeft).coerceAtLeast(1f)
            val chartH = (chartBottom - chartTop).coerceAtLeast(1f)

            pts.forEachIndexed { idx, pt ->
                val x = if (pts.size == 1) {
                    (chartLeft + chartRight) / 2f
                } else {
                    chartLeft + (idx.toFloat() / (pts.size - 1).toFloat()) * chartW
                }
                val normY = if (maxVal == minVal) 0.5f else (pt.balanceMinor - minVal).toFloat() / spanVal.toFloat()
                val y = chartBottom - normY * (chartH - 24f) - 12f
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                if (idx == pts.lastIndex) {
                    val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = trendColor }
                    canvas.drawCircle(x, y, 8f, dotPaint)
                }
            }
            if (pts.size > 1) {
                val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = trendColor
                    style = Paint.Style.STROKE
                    strokeWidth = 6f
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawPath(path, linePaint)
            }
            canvas.drawText(report.startIso.substring(5), chartLeft, chartBottom + 36f, mutedPaint)
            val endLabel = report.endIso.substring(5)
            val endLabelW = mutedPaint.measureText(endLabel)
            canvas.drawText(endLabel, chartRight - endLabelW, chartBottom + 36f, mutedPaint)
        }

        // 洞察盒
        val insightBg = when (report.insightTone) {
            AssetInsightTone.POSITIVE -> colors.statusSafeSoft.toArgb()
            AssetInsightTone.NEGATIVE -> colors.statusDangerSoft.toArgb()
            AssetInsightTone.NEUTRAL -> colors.surfaceVariant.toArgb()
        }
        val insightBorder = when (report.insightTone) {
            AssetInsightTone.POSITIVE -> colors.statusSafeBorder.toArgb()
            AssetInsightTone.NEGATIVE -> colors.statusDangerBorder.toArgb()
            AssetInsightTone.NEUTRAL -> colors.outlineSubtle.toArgb()
        }
        val insightRect = RectF(c1X, 792f, width - pad - 40f, 892f)
        canvas.drawRoundRect(insightRect, 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = insightBg })
        canvas.drawRoundRect(
            insightRect,
            20f,
            20f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = insightBorder
                style = Paint.Style.STROKE
                strokeWidth = 2f
            },
        )
        canvas.drawText(report.insightMessage, c1X + 24f, 852f, labelPaint)

        // 卡片 2：收支分析汇总
        val card2Rect = RectF(pad, 966f, width - pad, 1344f)
        canvas.drawRoundRect(card2Rect, 32f, 32f, cardPaint)
        canvas.drawRoundRect(card2Rect, 32f, 32f, borderPaint)

        canvas.drawText("收支分析", c1X, 1030f, sectionTitlePaint)
        canvas.drawText("${report.spanDays} 天收支净结余 · 共 ${report.periodPnlTxCount} 笔", c1X, 1078f, labelPaint)

        val pnlPositive = report.periodPnlMinor >= 0L
        val pnlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (pnlPositive) colors.statusSafe.toArgb() else colors.statusDanger.toArgb()
            textSize = 54f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(
            Money.formatYuan(report.periodPnlMinor, withSymbol = true, showPlus = true),
            c1X,
            1152f,
            pnlPaint,
        )

        val cal = report.calendarMonth
        canvas.drawText(
            "${cal.yearMonth} 月度净结余：${Money.formatYuan(cal.monthNetPnlMinor, withSymbol = true, showPlus = true)}（${cal.monthTxCount} 笔）",
            c1X,
            1224f,
            labelPaint,
        )
        canvas.drawText(
            "净流入天数：${cal.positiveDays} 天   ·   净流出天数：${cal.negativeDays} 天",
            c1X,
            1274f,
            mutedPaint,
        )

        // 底部页脚
        val footerText = "余量 · 纯离线本地个人财务账本"
        val footerW = mutedPaint.measureText(footerText)
        canvas.drawText(footerText, (width - footerW) / 2f, 1418f, mutedPaint)

        return bitmap
    }
}
