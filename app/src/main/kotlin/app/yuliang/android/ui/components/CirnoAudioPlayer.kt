package app.yuliang.android.ui.components

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import app.yuliang.android.R

/**
 * 纯本地「⑨ 彩蛋」轻量化音频播放器，仅在主动触发彩蛋时播放内置 raw 音效。
 */
object CirnoAudioPlayer {
    private val lock = Any()
    private var activePlayer: MediaPlayer? = null

    fun playBaka(context: Context) {
        val appContext = context.applicationContext ?: context
        val player = runCatching { MediaPlayer() }.getOrNull() ?: return
        val prepared = runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            val afd = appContext.resources.openRawResourceFd(R.raw.cirno_baka) ?: return@runCatching false
            afd.use {
                player.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            true
        }.getOrDefault(false)

        if (!prepared) {
            safeRelease(player)
            return
        }

        player.setOnPreparedListener { mp ->
            val shouldStart = synchronized(lock) { activePlayer === mp }
            if (shouldStart) {
                val started = runCatching { mp.start() }.isSuccess
                if (!started) {
                    releaseIfCurrent(mp)
                }
            } else {
                safeRelease(mp)
            }
        }
        player.setOnCompletionListener { mp ->
            releaseIfCurrent(mp)
        }
        player.setOnErrorListener { mp, _, _ ->
            releaseIfCurrent(mp)
            true
        }

        val previous = synchronized(lock) {
            val prev = activePlayer
            activePlayer = player
            prev
        }
        if (previous != null) {
            safeRelease(previous)
        }

        val asyncOk = runCatching { player.prepareAsync() }.isSuccess
        if (!asyncOk) {
            releaseIfCurrent(player)
        }
    }

    private fun releaseIfCurrent(target: MediaPlayer) {
        val removed = synchronized(lock) {
            if (activePlayer === target) {
                activePlayer = null
                true
            } else {
                false
            }
        }
        if (removed) {
            safeRelease(target)
        }
    }

    private fun safeRelease(player: MediaPlayer) {
        runCatching {
            if (player.isPlaying) {
                player.stop()
            }
        }
        runCatching { player.reset() }
        runCatching { player.release() }
    }
}
