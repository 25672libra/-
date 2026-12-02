package app.yuliang.android.ui.export

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import app.yuliang.core.export.AiAnalysisBundle
import java.io.File
import java.io.OutputStream

/**
 * 纯本地 AI 财务分析报告交接辅助工具：
 * - 一键复制完整 Markdown 报告与提示词；
 * - 调起 Android 系统分享给 ChatGPT / Claude / Gemini / DeepSeek 等主流 AI 应用（支持纯文本、.md 单文件及 .md + .csv 多文件）；
 * - 超过 Binder 安全阈值时自动降级为 .md 文件分享，避免 TransactionTooLargeException；
 * - 支持通过 SAF OutputStream 保存本地 .md / .csv 文件。
 */
object AiAnalysisShareHelper {

    const val MAX_DIRECT_SHARE_TEXT_BYTES: Int = 180_000
    private const val SHARE_DIR_NAME = "shared_ai_exports"

    fun copyMarkdownToClipboard(
        context: Context,
        bundle: AiAnalysisBundle,
    ): Result<Unit> = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: error("系统剪贴板服务不可用")
        clipboard.setPrimaryClip(ClipData.newPlainText("余量 AI 财务分析包", bundle.markdownReport))
    }

    fun prepareShareFiles(
        context: Context,
        bundle: AiAnalysisBundle,
        includeCsv: Boolean,
    ): List<File> {
        val dir = File(context.cacheDir, SHARE_DIR_NAME).apply { mkdirs() }
        dir.listFiles()?.forEach { old -> runCatching { old.delete() } }

        val files = ArrayList<File>(2)
        val mdFile = File(dir, bundle.suggestedMdFileName)
        mdFile.writeText(bundle.markdownReport, Charsets.UTF_8)
        files += mdFile

        if (includeCsv) {
            val csvFile = File(dir, bundle.suggestedCsvFileName)
            csvFile.writeText(bundle.csvTransactions, Charsets.UTF_8)
            files += csvFile
        }
        return files
    }

    /**
     * 优先通过纯文本直传（主流 AI 手机端最便捷的接收方式）；
     * 若 Markdown 报告超过 Binder 安全字节上限，自动降级为 .md 文件分享并返回 false。
     */
    fun shareTextToAi(
        context: Context,
        bundle: AiAnalysisBundle,
    ): Result<Boolean> = runCatching {
        val byteLen = bundle.markdownReport.toByteArray(Charsets.UTF_8).size
        if (byteLen > MAX_DIRECT_SHARE_TEXT_BYTES) {
            shareMarkdownFile(context, bundle).getOrThrow()
            return@runCatching false
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "余量财务分析包（${bundle.startIso} ~ ${bundle.endIso}）")
            putExtra(Intent.EXTRA_TEXT, bundle.markdownReport)
        }
        val chooser = Intent.createChooser(shareIntent, "分享给 AI 助手").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    }

    fun shareMarkdownFile(
        context: Context,
        bundle: AiAnalysisBundle,
    ): Result<Unit> = runCatching {
        val mdFile = prepareShareFiles(context, bundle, includeCsv = false).first()
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            mdFile,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            // 使用 text/plain 以确保 ChatGPT / Claude / Gemini / DeepSeek 等主流 AI 应用出现在系统分享面板中
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "余量财务分析报告（${bundle.startIso} ~ ${bundle.endIso}）")
            clipData = ClipData.newRawUri("余量 AI 财务分析报告", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "分享报告文件给 AI").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }

    fun shareBundleFiles(
        context: Context,
        bundle: AiAnalysisBundle,
    ): Result<Unit> = runCatching {
        val files = prepareShareFiles(context, bundle, includeCsv = true)
        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList<Uri>(files.size)
        for (file in files) {
            uris += FileProvider.getUriForFile(context, authority, file)
        }
        val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "余量财务分析包与明细（${bundle.startIso} ~ ${bundle.endIso}）")
            if (uris.isNotEmpty()) {
                val clip = ClipData.newRawUri("余量 AI 财务分析文件", uris[0])
                for (i in 1 until uris.size) {
                    clip.addItem(ClipData.Item(uris[i]))
                }
                clipData = clip
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "分享 .md + .csv 给 AI").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }

    fun writeUtf8ToStream(
        outputStream: OutputStream,
        content: String,
    ): Result<Int> = runCatching {
        val bytes = content.toByteArray(Charsets.UTF_8)
        outputStream.use { stream ->
            stream.write(bytes)
            stream.flush()
        }
        bytes.size
    }
}
