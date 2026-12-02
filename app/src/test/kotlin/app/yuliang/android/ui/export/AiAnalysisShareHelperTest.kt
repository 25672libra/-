package app.yuliang.android.ui.export

import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.core.export.AiAnalysisBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AiAnalysisShareHelperTest {

    private fun sampleBundle(): AiAnalysisBundle = AiAnalysisBundle(
        startIso = "2026-11-01",
        endIso = "2026-11-30",
        rangeLabel = "本账期",
        markdownReport = "# 测试报告\n总余额 ¥1000.00",
        csvTransactions = "\uFEFF日期,类型\n2026-11-01,支出\n",
        transactionCountInRange = 1,
        markdownCharCount = 19,
        suggestedMdFileName = "yuliang-ai-report-2026-11-30.md",
        suggestedCsvFileName = "yuliang-transactions-2026-11-01_2026-11-30.csv",
    )

    @Test
    fun copyMarkdownToClipboardWritesFullReport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bundle = sampleBundle()

        val result = AiAnalysisShareHelper.copyMarkdownToClipboard(context, bundle)
        assertTrue(result.isSuccess)

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals(bundle.markdownReport, clipText)
    }

    @Test
    fun prepareShareFilesCleansOldFilesAndWritesUtf8Content() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.cacheDir, "shared_ai_exports").apply { mkdirs() }
        val stale = File(dir, "stale.md").apply { writeText("old") }
        assertTrue(stale.exists())

        val bundle = sampleBundle()
        val files = AiAnalysisShareHelper.prepareShareFiles(context, bundle, includeCsv = true)

        assertFalse(stale.exists())
        assertEquals(2, files.size)
        assertEquals(bundle.markdownReport, files[0].readText(Charsets.UTF_8))
        assertEquals(bundle.csvTransactions, files[1].readText(Charsets.UTF_8))
    }

    @Test
    fun writeUtf8ToStreamWritesExpectedBytes() {
        val out = ByteArrayOutputStream()
        val content = "测试 UTF-8 内容 ¥123.45"
        val res = AiAnalysisShareHelper.writeUtf8ToStream(out, content)
        assertTrue(res.isSuccess)
        assertEquals(content.toByteArray(Charsets.UTF_8).size, res.getOrThrow())
        assertEquals(content, out.toString(Charsets.UTF_8))
    }
}
