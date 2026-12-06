package com.example.ipcamtv.player

import android.util.Base64
import com.example.ipcamtv.settings.CameraSettings
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

data class RtspResponse(val statusLine: String, val code: Int?, val authenticate: List<String>)

data class AutoDetectResult(val path: String?, val message: String, val needsAuth: Boolean = false)

/** Проверка камеры по RTSP DESCRIBE (с Basic/Digest-авторизацией) и автоподбор пути. */
object RtspProbe {
    private const val TIMEOUT_MS = 3000
    private val PARAM = Regex("""(\w+)=(?:"([^"]*)"|([^,\s]*))""")

    /** Типовые пути потоков IP-камер, в порядке популярности. */
    val PATH_CANDIDATES: List<String> = listOf(
        "", "live", "stream1", "stream2", "stream", "live/ch0", "live/ch1",
        "live/ch00_0", "live/ch00_1", "h264", "11", "12", "1", "0", "ch0", "ch1",
        "onvif1", "onvif2", "Streaming/Channels/101", "Streaming/Channels/102",
        "ISAPI/Streaming/channels/101", "cam/realmonitor?channel=1&subtype=0",
        "cam/realmonitor?channel=1&subtype=1", "h264/ch1/main/av_stream",
        "h264/ch1/sub/av_stream", "av0_0", "av0_1", "tcp/av0_0", "ch01.264",
        "media/video1", "video1", "videoMain", "videoSub", "profile1", "profile2",
        "MediaInput/h264", "mpeg4/media.amp", "axis-media/media.amp",
        "PSIA/Streaming/channels/1", "cam1/h264", "cam1/mpeg4", "live1.sdp",
        "live.sdp", "stream.sdp", "ipcam.sdp", "ucast/11", "unicast", "stream0",
        "main", "sub", "main_stream", "sub_stream",
    )

    /** DESCRIBE для пути; при ответе 401 и заданных логине/пароле повторяет запрос с авторизацией. */
    fun describe(s: CameraSettings, path: String): RtspResponse {
        val url = s.copy(path = path).toDisplayUrl()
        val first = exchange(s, url, null)
        if (first.code == 401 && s.username.isNotEmpty()) {
            val auth = first.authenticate
                .sortedByDescending { it.startsWith("Digest", ignoreCase = true) }
                .firstNotNullOfOrNull { buildAuth(it, s.username, s.password, url) }
            if (auth != null) return exchange(s, url, auth)
        }
        return first
    }

    /** Проверка настроек камеры (кнопка «Проверить»). */
    fun probe(s: CameraSettings): String {
        return try {
            val r = describe(s, s.path)
            when (r.code) {
                200 -> "OK: камера отвечает, поток доступен"
                401 ->
                    if (s.username.isEmpty()) "Камера доступна, требуется логин и пароль"
                    else "Камера отвечает 401: логин или пароль не подходят"
                403 -> "Камера отвечает, но доступ запрещён (403)"
                404 -> "Камера доступна, но путь потока не найден (404). Попробуйте «Автоподбор пути»"
                else -> "Ответ камеры: ${r.statusLine}"
            }
        } catch (e: SocketTimeoutException) {
            "Таймаут: камера не отвечает. Проверьте IP и порт"
        } catch (e: UnknownHostException) {
            "Неверный адрес: ${s.host}"
        } catch (e: IOException) {
            "Не удалось подключиться: ${e.message}"
        }
    }

    /** Перебирает типовые пути и возвращает первый, на который камера отвечает 200. */
    fun autoDetect(
        s: CameraSettings,
        cancel: AtomicBoolean,
        progress: (index: Int, total: Int, path: String, status: String) -> Unit,
    ): AutoDetectResult {
        val total = PATH_CANDIDATES.size
        var reachable = false
        var unauthorized = 0
        for ((i, path) in PATH_CANDIDATES.withIndex()) {
            if (cancel.get()) return AutoDetectResult(null, "Остановлено")
            val label = if (path.isEmpty()) "(пустой путь)" else path
            val r = try {
                describe(s, path)
            } catch (e: IOException) {
                if (!reachable) {
                    return AutoDetectResult(
                        null,
                        "Камера не отвечает на ${s.host.trim()}:${s.port}: ${e.message ?: "ошибка соединения"}"
                    )
                }
                progress(i + 1, total, label, "ошибка соединения")
                continue
            }
            reachable = true
            when (r.code) {
                200 -> return AutoDetectResult(
                    path,
                    if (path.isEmpty()) "Найден рабочий вариант: пустой путь" else "Найден путь: $path"
                )
                401 -> {
                    unauthorized++
                    progress(i + 1, total, label, "401")
                }
                404 -> progress(i + 1, total, label, "404")
                else -> progress(i + 1, total, label, r.statusLine)
            }
        }
        val message = when {
            unauthorized > 0 && s.username.isEmpty() ->
                "Камера требует логин и пароль (ответ 401). Введите их и повторите."
            unauthorized > 0 ->
                "Камера отвечает 401: логин или пароль не подходят."
            else ->
                "Рабочий путь не найден среди $total типовых. Он указан в документации камеры."
        }
        return AutoDetectResult(null, message, unauthorized > 0 && s.username.isEmpty())
    }

    private fun exchange(s: CameraSettings, url: String, auth: String?): RtspResponse {
        return Socket().use { socket ->
            socket.connect(InetSocketAddress(s.host.trim(), s.port), TIMEOUT_MS)
            socket.soTimeout = TIMEOUT_MS
            val request = buildString {
                append("DESCRIBE ").append(url).append(" RTSP/1.0\r\n")
                append("CSeq: ").append(if (auth == null) 1 else 2).append("\r\n")
                append("Accept: application/sdp\r\n")
                append("User-Agent: IpCamTv\r\n")
                if (auth != null) append("Authorization: ").append(auth).append("\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(request.toByteArray())
                flush()
            }
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val status = reader.readLine() ?: throw IOException("камера закрыла соединение без ответа")
            val challenges = mutableListOf<String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("WWW-Authenticate:", ignoreCase = true)) {
                    challenges.add(line.substringAfter(':').trim())
                }
            }
            val code = status.split(" ").getOrNull(1)?.toIntOrNull()
            RtspResponse(status, code, challenges)
        }
    }

    private fun buildAuth(challenge: String, user: String, pass: String, uri: String): String? {
        return when {
            challenge.startsWith("Basic", ignoreCase = true) ->
                "Basic " + Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP)
            challenge.startsWith("Digest", ignoreCase = true) -> {
                val params = PARAM.findAll(challenge.substringAfter(' ')).associate { m ->
                    m.groupValues[1].lowercase() to m.groupValues[2].ifEmpty { m.groupValues[3] }
                }
                val realm = params["realm"] ?: return null
                val nonce = params["nonce"] ?: return null
                val ha1 = md5("$user:$realm:$pass")
                val ha2 = md5("DESCRIBE:$uri")
                val response = md5("$ha1:$nonce:$ha2")
                "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\""
            }
            else -> null
        }
    }

    private fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
