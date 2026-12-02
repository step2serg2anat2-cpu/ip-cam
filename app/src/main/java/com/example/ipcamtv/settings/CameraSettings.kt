package com.example.ipcamtv.settings

import android.net.Uri

/** Параметры камеры. Ничего не зашито в коде — всё задаёт пользователь. */
data class CameraSettings(
    val id: String = "",
    val name: String = "",
    val host: String = "",
    val port: Int = 554,
    val path: String = "",
    val username: String = "",
    val password: String = "",
    val useTcp: Boolean = true,
    val engine: PlayerEngine = PlayerEngine.MEDIA3,
    /** 1 — кадр целиком; 2 — два объектива в одном кадре (верхний и нижний). */
    val lensCount: Int = 2,
    /** Путь дополнительного (лёгкого) потока для мультиэкрана; пусто — основной путь. */
    val multiPath: String = "",
) {
    val isConfigured: Boolean get() = host.isNotBlank()

    /** Название для списка: имя камеры или, если не задано, её адрес. */
    val title: String get() = name.ifBlank { host.trim() }

    private fun cleanPath() = path.trim().trimStart('/')

    /** Вариант настроек для мультиэкрана. */
    fun forMultiView(): CameraSettings =
        if (multiPath.isNotBlank()) copy(path = multiPath) else this

    /** URL для отображения и проверки — без логина и пароля. */
    fun toDisplayUrl(): String = "rtsp://${host.trim()}:$port/${cleanPath()}"

    /** URL для плеера — с логином и паролем (percent-encoded). */
    fun toRtspUri(): Uri? {
        if (!isConfigured) return null
        val credentials = when {
            username.isEmpty() -> ""
            password.isEmpty() -> Uri.encode(username) + "@"
            else -> Uri.encode(username) + ":" + Uri.encode(password) + "@"
        }
        return Uri.parse("rtsp://$credentials${host.trim()}:$port/${cleanPath()}")
    }
}
