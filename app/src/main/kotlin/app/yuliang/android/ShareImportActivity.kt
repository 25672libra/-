package app.yuliang.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * 接收外部应用（微信/文件管理器等）通过 ACTION_SEND 分享进来的 CSV / XLSX 账单文件。
 * 为避免跨 Activity 生命周期后临时 Uri 授权失效，本页在有界（<= 20 MiB）读取后缓存至应用私有目录并转交 MainActivity。
 */
class ShareImportActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val forward = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

        if (intent?.action == Intent.ACTION_SEND && streamUri != null) {
            runCatching {
                cacheSharedUri(streamUri)
            }.onSuccess { cachedFile ->
                forward.putExtra(EXTRA_SHARED_IMPORT_PATH, cachedFile.absolutePath)
            }.onFailure { err ->
                forward.putExtra(
                    EXTRA_SHARED_IMPORT_ERROR,
                    err.message ?: "无法读取分享的账单文件",
                )
            }
        } else {
            forward.putExtra(EXTRA_SHARED_IMPORT_ERROR, "未获取到有效的账单文件")
        }

        startActivity(forward)
        finish()
    }

    private fun cacheSharedUri(uri: Uri): File {
        val dir = File(cacheDir, SHARED_CACHE_DIR).apply { mkdirs() }
        // 清理残留临时导入文件，避免缓存持续膨胀
        dir.listFiles()?.forEach { old ->
            runCatching { old.delete() }
        }

        val displayName = resolveDisplayName(uri)
        val ext = when {
            displayName.endsWith(".xlsx", ignoreCase = true) -> ".xlsx"
            displayName.endsWith(".csv", ignoreCase = true) -> ".csv"
            else -> ".bin"
        }

        val bytes = contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                total += read
                if (total > MAX_SHARED_BYTES) {
                    throw IllegalArgumentException("分享文件超过 20 MiB 限制")
                }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: throw IllegalStateException("无法打开分享文件输入流")

        if (bytes.isEmpty()) {
            throw IllegalArgumentException("分享的账单文件为空")
        }

        val target = File(dir, "share_${UUID.randomUUID()}$ext")
        target.writeBytes(bytes)
        return target
    }

    private fun resolveDisplayName(uri: Uri): String {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) {
                    val name = c.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment.orEmpty()
    }

    companion object {
        const val EXTRA_SHARED_IMPORT_PATH = "app.yuliang.android.EXTRA_SHARED_IMPORT_PATH"
        const val EXTRA_SHARED_IMPORT_ERROR = "app.yuliang.android.EXTRA_SHARED_IMPORT_ERROR"
        private const val SHARED_CACHE_DIR = "shared_imports"
        const val MAX_SHARED_BYTES = 20 * 1024 * 1024
    }
}
