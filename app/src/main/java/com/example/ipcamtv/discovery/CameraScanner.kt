package com.example.ipcamtv.discovery

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Поиск камер в локальной сети: ONVIF WS-Discovery и проверка RTSP-портов подсети. */
object CameraScanner {
    private val RTSP_PORTS = intArrayOf(554, 8554)
    private val XADDRS = Regex("""<[\w:]*XAddrs>([^<]+)</""")
    private val SCOPES = Regex("""<[\w:]*Scopes>([^<]*)</""")

    private const val PROBE = """<?xml version="1.0" encoding="UTF-8"?>
<e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">
<e:Header><w:MessageID>uuid:%UUID%</w:MessageID><w:To e:mustUnderstand="true">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To><w:Action e:mustUnderstand="true">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>
<e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>"""

    /** ONVIF-обнаружение: возвращает адрес камеры → имя (может быть пустым). */
    fun onvifDiscover(context: Context, cancel: AtomicBoolean, durationMs: Int = 3000): Map<String, String> {
        val found = LinkedHashMap<String, String>()
        val wifi = try {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        } catch (e: Exception) {
            null
        }
        val lock = try {
            wifi?.createMulticastLock("ipcamtv-onvif")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            null
        }
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 400
                val data = PROBE.replace("%UUID%", UUID.randomUUID().toString()).toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { socket.send(DatagramPacket(data, data.size, group, 3702)) }
                val buffer = ByteArray(16384)
                val deadline = System.currentTimeMillis() + durationMs
                while (System.currentTimeMillis() < deadline && !cancel.get()) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val xml = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val parsed = parseProbeMatch(xml, packet.address?.hostAddress)
                        if (parsed != null && !found.containsKey(parsed.first)) {
                            found[parsed.first] = parsed.second
                        }
                    } catch (e: SocketTimeoutException) {
                        // ждём дальше
                    }
                }
            }
        } catch (e: Exception) {
            // ONVIF-обнаружение не обязательно: продолжаем проверкой портов
        } finally {
            try {
                lock?.release()
            } catch (e: Exception) {
                // ignore
            }
        }
        return found
    }

    private fun parseProbeMatch(xml: String, fallbackHost: String?): Pair<String, String>? {
        val xaddr = XADDRS.find(xml)?.groupValues?.get(1)?.trim()
            ?.split(Regex("\\s+"))?.firstOrNull { it.startsWith("http") }
        val host = xaddr?.let { runCatching { URI(it).host }.getOrNull() } ?: fallbackHost
        if (host.isNullOrEmpty() || host.contains(':')) return null
        val scopes = SCOPES.find(xml)?.groupValues?.get(1).orEmpty()
        val name = scopeValue(scopes, "name") ?: scopeValue(scopes, "hardware") ?: ""
        return host to name
    }

    private fun scopeValue(scopes: String, key: String): String? =
        Regex("""onvif://www\.onvif\.org/$key/(\S+)""").find(scopes)?.groupValues?.get(1)
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }

    /** Собственный адрес устройства в локальной сети (IPv4), если есть. */
    fun localIpv4(): String? {
        return try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            val candidates = interfaces
                .filter { it.isUp && !it.isLoopback }
                .flatMap { ni ->
                    ni.interfaceAddresses.mapNotNull { ia ->
                        (ia.address as? Inet4Address)
                            ?.takeIf { it.isSiteLocalAddress }
                            ?.hostAddress
                            ?.let { ni.name to it }
                    }
                }
            (candidates.firstOrNull { it.first.startsWith("wlan") || it.first.startsWith("eth") }
                ?: candidates.firstOrNull())?.second
        } catch (e: Exception) {
            null
        }
    }

    /** Проверяет порты RTSP у всех адресов подсети /24. Возвращает адрес → открытый порт. */
    fun scanRtspPorts(
        ownIp: String,
        cancel: AtomicBoolean,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Map<String, Int> {
        val prefix = ownIp.substringBeforeLast('.')
        val result = ConcurrentHashMap<String, Int>()
        val pool = Executors.newFixedThreadPool(48)
        val done = AtomicInteger(0)
        try {
            val futures = (1..254).map { i ->
                pool.submit(Runnable {
                    val host = "$prefix.$i"
                    if (!cancel.get() && host != ownIp) {
                        for (port in RTSP_PORTS) {
                            if (tcpOpen(host, port, 600)) {
                                result[host] = port
                                break
                            }
                        }
                    }
                    val d = done.incrementAndGet()
                    if (d % 8 == 0 || d == 254) onProgress(d, 254)
                })
            }
            futures.forEach {
                try {
                    it.get()
                } catch (e: Exception) {
                    // ignore
                }
            }
        } finally {
            pool.shutdownNow()
        }
        return result
    }

    private fun tcpOpen(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            true
        } catch (e: Exception) {
            false
        }
    }
}
