package com.example.ipcamtv.player

import com.example.ipcamtv.settings.CameraSettings
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Быстрая проверка доступности камеры: TCP-соединение + RTSP DESCRIBE без авторизации. */
object RtspProbe {
    fun probe(s: CameraSettings): String {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(s.host.trim(), s.port), 4000)
                socket.soTimeout = 4000
                val request = "DESCRIBE ${s.toDisplayUrl()} RTSP/1.0\r\n" +
                    "CSeq: 1\r\nAccept: application/sdp\r\nUser-Agent: IpCamTv\r\n\r\n"
                socket.getOutputStream().apply {
                    write(request.toByteArray())
                    flush()
                }
                val line = BufferedReader(InputStreamReader(socket.getInputStream())).readLine()
                    ?: return "Камера закрыла соединение без ответа"
                when (line.split(" ").getOrNull(1)?.toIntOrNull()) {
                    200 -> "OK: камера отвечает, поток доступен"
                    401 -> "Камера доступна, требуется авторизация. Логин и пароль проверятся при запуске видео"
                    403 -> "Камера отвечает, но доступ запрещён (403)"
                    404 -> "Камера доступна, но путь потока не найден (404). Проверьте путь"
                    else -> "Ответ камеры: $line"
                }
            }
        } catch (e: SocketTimeoutException) {
            "Таймаут: камера не отвечает. Проверьте IP и порт"
        } catch (e: UnknownHostException) {
            "Неверный адрес: ${s.host}"
        } catch (e: IOException) {
            "Не удалось подключиться: ${e.message}"
        }
    }
}
