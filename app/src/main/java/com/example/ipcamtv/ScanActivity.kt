package com.example.ipcamtv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.ipcamtv.discovery.CameraScanner
import com.example.ipcamtv.player.RtspProbe
import com.example.ipcamtv.settings.CameraSettings
import com.example.ipcamtv.settings.SettingsRepository
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Автопоиск камер в сети с автозаполнением адреса, порта, имени и пути потока. */
class ScanActivity : AppCompatActivity() {
    private data class Found(val host: String, val port: Int, val name: String, val onvif: Boolean, val rtspOpen: Boolean)

    private class Row(val found: Found, val status: TextView, val button: Button) {
        var path: String? = null
        var needsAuth = false
        var added = false
    }

    private lateinit var repo: SettingsRepository
    private lateinit var tvStatus: TextView
    private lateinit var btnScan: Button
    private lateinit var foundList: LinearLayout
    private lateinit var tvNothing: TextView

    private val rows = mutableMapOf<String, Row>()
    private var cancel = AtomicBoolean(false)
    private var running = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scan)
        repo = SettingsRepository(this)
        tvStatus = findViewById(R.id.tvScanStatus)
        btnScan = findViewById(R.id.btnScan)
        foundList = findViewById(R.id.foundList)
        tvNothing = findViewById(R.id.tvNothing)

        btnScan.setOnClickListener {
            if (running) cancel.set(true) else startScan()
        }
        startScan()
    }

    override fun onDestroy() {
        cancel.set(true)
        super.onDestroy()
    }

    /** Выполняет действие в потоке интерфейса, если этот поиск ещё актуален. */
    private fun post(flag: AtomicBoolean, action: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed && flag === cancel) action()
        }
    }

    private fun startScan() {
        cancel.set(true)
        val flag = AtomicBoolean(false)
        cancel = flag
        running = true
        rows.clear()
        foundList.removeAllViews()
        tvNothing.visibility = View.GONE
        btnScan.setText(R.string.btn_scan_stop)
        tvStatus.text = "Поиск камер (ONVIF)…"
        val appContext = applicationContext

        thread(name = "camera-scan") {
            val onvif = CameraScanner.onvifDiscover(appContext, flag)
            post(flag) { tvStatus.text = "Проверка адресов сети…" }

            val own = CameraScanner.localIpv4()
            val rtsp = if (own != null && !flag.get()) {
                CameraScanner.scanRtspPorts(own, flag) { done, total ->
                    post(flag) { tvStatus.text = "Проверка адресов сети: $done/$total" }
                }
            } else {
                emptyMap()
            }
            if (own == null) {
                post(flag) { tvStatus.text = "Не удалось определить адрес в сети. Подключитесь к Wi-Fi или Ethernet." }
            }

            val hosts = (onvif.keys + rtsp.keys).distinct().sortedBy { host ->
                host.split('.').joinToString("") { it.padStart(3, '0') }
            }
            val items = hosts.map { host ->
                Found(host, rtsp[host] ?: 554, onvif[host].orEmpty(), host in onvif, rtsp.containsKey(host))
            }
            items.forEach { found -> post(flag) { addRow(found) } }

            // Автоподбор пути потока для каждой найденной камеры.
            for (found in items) {
                if (flag.get()) break
                if (!found.rtspOpen) {
                    post(flag) {
                        setStatus(found.host, "RTSP-порт (554, 8554) не найден. Включите RTSP в камере или укажите порт вручную.")
                        enableAdd(found.host)
                    }
                    continue
                }
                post(flag) { setStatus(found.host, "Определяю путь потока…") }
                val settings = CameraSettings(host = found.host, port = found.port)
                val result = RtspProbe.autoDetect(settings, flag) { index, total, path, _ ->
                    post(flag) {
                        val label = if (path.isEmpty()) "(пустой)" else path
                        setStatus(found.host, "Определяю путь: $index/$total  $label")
                    }
                }
                post(flag) {
                    rows[found.host]?.let { row ->
                        row.path = result.path
                        row.needsAuth = result.needsAuth
                    }
                    setStatus(found.host, result.message)
                    enableAdd(found.host)
                }
            }

            post(flag) {
                running = false
                btnScan.setText(R.string.btn_scan_again)
                val count = rows.size
                tvStatus.text = when {
                    flag.get() -> "Остановлено. Найдено: $count"
                    count == 0 -> "Готово."
                    else -> "Готово. Найдено: $count"
                }
                tvNothing.visibility = if (count == 0 && !flag.get()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun addRow(found: Found) {
        val view = layoutInflater.inflate(R.layout.item_found, foundList, false)
        val title = found.name.ifBlank { "Камера ${found.host}" }
        view.findViewById<TextView>(R.id.tvFoundName).text = title
        view.findViewById<TextView>(R.id.tvFoundInfo).text =
            "${found.host}:${found.port}" + if (found.onvif) " · ONVIF" else ""
        val status = view.findViewById<TextView>(R.id.tvFoundStatus)
        val button = view.findViewById<Button>(R.id.btnAddFound)
        val row = Row(found, status, button)

        val already = repo.list().any { it.host.trim() == found.host }
        if (already) {
            row.added = true
            status.text = "Камера уже добавлена"
            button.setText(R.string.btn_found_added)
            button.isEnabled = false
        } else {
            status.text = "Ожидание…"
            button.isEnabled = false
            button.setOnClickListener { addFound(row) }
        }
        rows[found.host] = row
        foundList.addView(view)
        if (foundList.childCount == 1) {
            tvNothing.visibility = View.GONE
        }
    }

    private fun setStatus(host: String, text: String) {
        val row = rows[host] ?: return
        if (!row.added) row.status.text = text
    }

    private fun enableAdd(host: String) {
        val row = rows[host] ?: return
        if (!row.added) row.button.isEnabled = true
    }

    private fun addFound(row: Row) {
        val found = row.found
        val saved = repo.save(
            CameraSettings(
                name = found.name.ifBlank { "Камера ${found.host}" },
                host = found.host,
                port = found.port,
                path = row.path.orEmpty(),
            )
        )
        row.added = true
        row.button.setText(R.string.btn_found_added)
        row.button.isEnabled = false
        row.status.text = "Камера добавлена"
        if (row.needsAuth || row.path == null) {
            Toast.makeText(this, "Укажите недостающие настройки камеры", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, CameraEditActivity::class.java).putExtra(Extras.CAMERA_ID, saved.id))
        } else {
            Toast.makeText(this, "Камера добавлена", Toast.LENGTH_SHORT).show()
        }
    }
}
