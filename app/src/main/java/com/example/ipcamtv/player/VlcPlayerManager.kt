package com.example.ipcamtv.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import android.view.View
import com.example.ipcamtv.settings.CameraSettings
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IVLCVout

/**
 * Движок LibVLC. Терпимее к «капризным» камерам, чем Media3.
 *
 * Видео растягивается на всю поверхность TextureView, а кадрирование, масштаб и пропорции
 * считает ViewportController. Для этого ему нужен размер кадра. Он берётся из трёх источников:
 * вручную (поле «Размер кадра»), из события VLC и из опроса дорожки видео.
 */
class VlcPlayerManager(
    context: Context,
    private val onState: (ConnectionState, String) -> Unit,
    private val onVideoSize: (width: Int, height: Int, pixelRatio: Float) -> Unit,
) : CameraPlayer {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var libVlc: LibVLC? = null
    private var player: MediaPlayer? = null
    private var view: TextureView? = null
    private var settings: CameraSettings? = null
    private var manualSize: Pair<Int, Int>? = null
    private var retryCount = 0
    private var released = false
    private var sizeKnown = false
    private var pollCount = 0

    override var muted: Boolean = false

    private val retryRunnable = Runnable { settings?.let { open(it) } }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (released || sizeKnown) return
            val mp = player ?: return
            val size = queryVideoSize(mp)
            if (size != null) {
                reportSize(size[0], size[1], size[2], size[3])
                return
            }
            pollCount++
            if (pollCount < 40) {
                handler.postDelayed(this, 400)
            } else {
                onState(
                    ConnectionState.CONNECTING,
                    "Размер кадра VLC не определён: укажите «Размер кадра» в настройках камеры"
                )
            }
        }
    }

    private val layoutListener =
        View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) applyWindow()
        }

    private val videoLayoutListener =
        IVLCVout.OnNewVideoLayoutListener { _, width, height, visibleWidth, visibleHeight, sarNum, sarDen ->
            val w = if (visibleWidth > 0) visibleWidth else width
            val h = if (visibleHeight > 0) visibleHeight else height
            handler.post {
                if (!released && manualSize == null && w > 0 && h > 0) reportSize(w, h, sarNum, sarDen)
            }
        }

    override fun attach(view: TextureView) {
        this.view?.removeOnLayoutChangeListener(layoutListener)
        this.view = view
        view.addOnLayoutChangeListener(layoutListener)
    }

    override fun start(s: CameraSettings) {
        if (released) return
        settings = s
        manualSize = s.parsedFrameSize()
        retryCount = 0
        handler.removeCallbacks(retryRunnable)
        open(s)
    }

    override fun reconnect() {
        settings?.let { start(it) }
    }

    private fun ensurePlayer(): MediaPlayer? {
        player?.let { return it }
        val v = view ?: return null
        val lib = LibVLC(appContext, ArrayList<String>())
        val mp = MediaPlayer(lib)
        mp.setEventListener(MediaPlayer.EventListener { event ->
            val type = event.type
            handler.post { onEvent(type) }
        })
        val out = mp.getVLCVout()
        out.setVideoView(v)
        out.attachViews(videoLayoutListener)
        libVlc = lib
        player = mp
        return mp
    }

    private fun onEvent(type: Int) {
        if (released) return
        when (type) {
            MediaPlayer.Event.Playing -> {
                retryCount = 0
                onState(ConnectionState.PLAYING, "Подключено")
                if (!sizeKnown) startPolling()
            }
            MediaPlayer.Event.Vout -> if (!sizeKnown) startPolling()
            MediaPlayer.Event.EncounteredError -> fail("ошибка потока (VLC)")
            MediaPlayer.Event.EndReached -> fail("поток завершён")
        }
    }

    private fun fail(reason: String) {
        val delaySec = minOf(2 * (retryCount + 1), 10)
        retryCount++
        onState(ConnectionState.ERROR, "Ошибка: $reason\nПовтор через $delaySec с")
        handler.removeCallbacks(retryRunnable)
        handler.postDelayed(retryRunnable, delaySec * 1000L)
    }

    private fun open(s: CameraSettings) {
        val mp = ensurePlayer()
        if (mp == null) {
            onState(ConnectionState.ERROR, "Нет поверхности для видео")
            return
        }
        val uri = s.toRtspUri()
        val lib = libVlc
        if (uri == null || lib == null) {
            onState(ConnectionState.ERROR, "Камера не настроена")
            return
        }
        onState(ConnectionState.CONNECTING, "Подключение к ${s.toDisplayUrl()} (VLC) …")
        mp.stop()
        val media = Media(lib, uri)
        media.addOption(":network-caching=300")
        if (s.useTcp) media.addOption(":rtsp-tcp")
        if (muted) media.addOption(":no-audio")
        mp.setMedia(media)
        media.release()
        applyWindow()
        mp.play()
        manualSize?.let { (w, h) ->
            handler.post { if (!released) reportSize(w, h, 1, 1) }
        }
    }

    /** Размер кадра известен: сообщаем его и растягиваем видео на всё окно. */
    private fun reportSize(width: Int, height: Int, sarNum: Int, sarDen: Int) {
        val ratio = if (sarNum > 0 && sarDen > 0) sarNum.toFloat() / sarDen else 1f
        sizeKnown = true
        onVideoSize(width, height, ratio)
        applyWindow()
    }

    private fun startPolling() {
        pollCount = 0
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, 500)
    }

    /** Читает размер из текущей видеодорожки VLC (через рефлексию, API зависит от версии). */
    private fun queryVideoSize(mp: MediaPlayer): IntArray? {
        return try {
            val track = MediaPlayer::class.java.getMethod("getCurrentVideoTrack").invoke(mp)
                ?: return null
            val c = track.javaClass
            val w = c.getField("width").getInt(track)
            val h = c.getField("height").getInt(track)
            if (w <= 0 || h <= 0) return null
            val sarNum = try { c.getField("sarNum").getInt(track) } catch (e: Exception) { 1 }
            val sarDen = try { c.getField("sarDen").getInt(track) } catch (e: Exception) { 1 }
            intArrayOf(w, h, sarNum, sarDen)
        } catch (e: Exception) {
            null
        }
    }

    /** Окно VLC = размер TextureView. Когда размер кадра известен, видео растягивается на всё окно. */
    private fun applyWindow() {
        val v = view ?: return
        val mp = player ?: return
        val w = v.width
        val h = v.height
        if (w <= 0 || h <= 0) return
        mp.getVLCVout().setWindowSize(w, h)
        if (sizeKnown) {
            mp.setAspectRatio("$w:$h")
            mp.setScale(0f)
        }
    }

    override fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        view?.removeOnLayoutChangeListener(layoutListener)
        val mp = player
        if (mp != null) {
            try {
                mp.stop()
                mp.getVLCVout().detachViews()
                mp.setEventListener(null)
                mp.release()
            } catch (e: Exception) {
                // освобождаем всё, что удалось
            }
        }
        try {
            libVlc?.release()
        } catch (e: Exception) {
            // ignore
        }
        player = null
        libVlc = null
        view = null
    }
}
