package com.example.ipcamtv.player

import android.view.TextureView
import com.example.ipcamtv.settings.CameraSettings

/** Общий интерфейс видеодвижков (Media3 / VLC). Видео выводится в TextureView. */
interface CameraPlayer {
    /** Без звука (для мультиэкрана). Задаётся до start(). */
    var muted: Boolean

    fun attach(view: TextureView)
    fun start(s: CameraSettings)
    fun reconnect()
    fun release()
}
