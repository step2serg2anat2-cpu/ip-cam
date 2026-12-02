package com.example.ipcamtv.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.example.ipcamtv.settings.CameraSettings

enum class ConnectionState { CONNECTING, PLAYING, ERROR }

/** Движок Media3 ExoPlayer: подключение к RTSP, состояние, автопереподключение. */
@OptIn(UnstableApi::class)
class RtspPlayerManager(
    context: Context,
    private val onState: (ConnectionState, String) -> Unit,
    private val onVideoSize: (width: Int, height: Int, pixelRatio: Float) -> Unit,
) : CameraPlayer {
    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(1000, 3000, 250, 500)
                .build()
        )
        .build()

    private val handler = Handler(Looper.getMainLooper())
    private var settings: CameraSettings? = null
    private var retryCount = 0
    private var released = false

    override var muted: Boolean = false
        set(value) {
            field = value
            player.volume = if (value) 0f else 1f
        }

    private val retryRunnable = Runnable { settings?.let { open(it) } }

    init {
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                onVideoSize(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
            }

            override fun onRenderedFirstFrame() {
                retryCount = 0
                onState(ConnectionState.PLAYING, "Подключено")
            }

            override fun onPlayerError(error: PlaybackException) {
                val reason = error.cause?.message ?: error.message ?: "неизвестная ошибка"
                val delaySec = minOf(2 * (retryCount + 1), 10)
                retryCount++
                val hint = if (retryCount >= 3) {
                    "\nЕсли ошибка повторяется — в настройках камеры выберите плеер VLC"
                } else ""
                onState(
                    ConnectionState.ERROR,
                    "Ошибка (${error.errorCodeName}): $reason\nПовтор через $delaySec с$hint"
                )
                handler.removeCallbacks(retryRunnable)
                handler.postDelayed(retryRunnable, delaySec * 1000L)
            }
        })
    }

    override fun attach(view: TextureView) {
        player.setVideoTextureView(view)
    }

    override fun start(s: CameraSettings) {
        if (released) return
        settings = s
        retryCount = 0
        handler.removeCallbacks(retryRunnable)
        open(s)
    }

    override fun reconnect() {
        settings?.let { start(it) }
    }

    private fun open(s: CameraSettings) {
        val uri = s.toRtspUri()
        if (uri == null) {
            onState(ConnectionState.ERROR, "Камера не настроена")
            return
        }
        onState(ConnectionState.CONNECTING, "Подключение к ${s.toDisplayUrl()} …")
        val source = RtspMediaSource.Factory()
            .setForceUseRtpTcp(s.useTcp)
            .setTimeoutMs(8000)
            .createMediaSource(MediaItem.fromUri(uri))
        player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
    }

    override fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        player.release()
    }
}
