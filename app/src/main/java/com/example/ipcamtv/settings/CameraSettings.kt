package com.example.ipcamtv.settings

import android.net.Uri

/** Параметры подключения к камере. Ничего не зашито в коде — всё задаёт пользователь. */
data class CameraSettings(
    val id: String = "",
    val name: String = "",
    val host: String = "",
    val port: Int = 554,
    val path: String = "",
    val username: String = "",
    val password: String = "",
    val useTcp: Boolean = true,
) {
    val isConfigured: Boolean get() = host.isNotBlank()

    /** Название для списка: имя камеры или, если не задано, её адрес. */
    val title: String get() = name.ifBlank { host.trim() }

    private fun cleanPath() = path.trim().trimStart('/')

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
