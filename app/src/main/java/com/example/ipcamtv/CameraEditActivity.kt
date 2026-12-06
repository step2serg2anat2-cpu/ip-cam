package com.example.ipcamtv

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioButton
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.ipcamtv.player.RtspProbe
import com.example.ipcamtv.settings.CameraSettings
import com.example.ipcamtv.settings.PlayerEngine
import com.example.ipcamtv.settings.SettingsRepository
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Добавление, редактирование и удаление камеры; проверка соединения и автоподбор пути. */
class CameraEditActivity : AppCompatActivity() {
    private lateinit var repo: SettingsRepository
    private var existing: CameraSettings? = null

    private lateinit var etName: EditText
    private lateinit var etHost: EditText
    private lateinit var etPort: EditText
    private lateinit var etPath: EditText
    private lateinit var etUser: EditText
    private lateinit var etPassword: EditText
    private lateinit var etMultiPath: EditText
    private lateinit var etFrameSize: EditText
    private lateinit var cbTcp: CheckBox
    private lateinit var rbVlc: RadioButton
    private lateinit var rbMedia3: RadioButton
    private lateinit var rbLensOne: RadioButton
    private lateinit var rbLensTwo: RadioButton
    private lateinit var btnTest: Button
    private lateinit var btnAutoPath: Button
    private lateinit var tvResult: TextView

    private var autoCancel: AtomicBoolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_camera_edit)
        repo = SettingsRepository(this)
        existing = repo.get(intent.getStringExtra(Extras.CAMERA_ID))

        etName = findViewById(R.id.etName)
        etHost = findViewById(R.id.etHost)
        etPort = findViewById(R.id.etPort)
        etPath = findViewById(R.id.etPath)
        etUser = findViewById(R.id.etUser)
        etPassword = findViewById(R.id.etPassword)
        etMultiPath = findViewById(R.id.etMultiPath)
        etFrameSize = findViewById(R.id.etFrameSize)
        cbTcp = findViewById(R.id.cbTcp)
        rbMedia3 = findViewById(R.id.rbMedia3)
        rbVlc = findViewById(R.id.rbVlc)
        rbLensOne = findViewById(R.id.rbLensOne)
        rbLensTwo = findViewById(R.id.rbLensTwo)
        btnTest = findViewById(R.id.btnTest)
        btnAutoPath = findViewById(R.id.btnAutoPath)
        tvResult = findViewById(R.id.tvResult)

        findViewById<TextView>(R.id.tvTitle).setText(
            if (existing == null) R.string.edit_title_new else R.string.edit_title
        )

        if (savedInstanceState == null) {
            val s = existing ?: CameraSettings()
            etName.setText(s.name)
            etHost.setText(s.host)
            etPort.setText(s.port.toString())
            etPath.setText(s.path)
            etUser.setText(s.username)
            etPassword.setText(s.password)
            etMultiPath.setText(s.multiPath)
            etFrameSize.setText(s.frameSize)
            cbTcp.isChecked = s.useTcp
            if (s.engine == PlayerEngine.VLC) rbVlc.isChecked = true else rbMedia3.isChecked = true
            if (s.lensCount == 1) rbLensOne.isChecked = true else rbLensTwo.isChecked = true
        }

        btnTest.setOnClickListener { readForm()?.let { runTest(it) } }
        btnAutoPath.setOnClickListener {
            val running = autoCancel
            if (running != null) running.set(true) else readForm()?.let { runAutoDetect(it) }
        }
        findViewById<Button>(R.id.btnSave).setOnClickListener {
            readForm()?.let {
                repo.save(it)
                finish()
            }
        }
        findViewById<Button>(R.id.btnCancel).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnDelete).apply {
            val camera = existing
            if (camera == null) visibility = View.GONE
            else setOnClickListener { confirmDelete(camera) }
        }
    }

    override fun onDestroy() {
        autoCancel?.set(true)
        super.onDestroy()
    }

    private fun confirmDelete(camera: CameraSettings) {
        AlertDialog.Builder(this)
            .setMessage("Удалить камеру «${camera.title}»?")
            .setPositiveButton("Удалить") { _, _ ->
                repo.delete(camera.id)
                finish()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun readForm(): CameraSettings? {
        val host = etHost.text.toString().trim()
        if (host.isEmpty()) {
            etHost.error = "Укажите IP-адрес"
            etHost.requestFocus()
            return null
        }
        val port = etPort.text.toString().trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            etPort.error = "Порт от 1 до 65535"
            etPort.requestFocus()
            return null
        }
        return CameraSettings(
            id = existing?.id ?: "",
            name = etName.text.toString().trim(),
            host = host,
            port = port,
            path = etPath.text.toString().trim(),
            username = etUser.text.toString().trim(),
            password = etPassword.text.toString(),
            useTcp = cbTcp.isChecked,
            engine = if (rbVlc.isChecked) PlayerEngine.VLC else PlayerEngine.MEDIA3,
            lensCount = if (rbLensOne.isChecked) 1 else 2,
            multiPath = etMultiPath.text.toString().trim(),
            frameSize = etFrameSize.text.toString().trim(),
        )
    }

    private fun runTest(s: CameraSettings) {
        btnTest.isEnabled = false
        tvResult.text = "Проверка…"
        thread(name = "rtsp-probe") {
            val result = RtspProbe.probe(s)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                tvResult.text = result
                btnTest.isEnabled = true
            }
        }
    }

    /** Автоподбор пути: перебирает типовые пути и подставляет найденный. */
    private fun runAutoDetect(s: CameraSettings) {
        val cancel = AtomicBoolean(false)
        autoCancel = cancel
        btnAutoPath.setText(R.string.btn_stop)
        btnTest.isEnabled = false
        tvResult.text = "Подбор пути…"
        thread(name = "rtsp-autodetect") {
            val result = RtspProbe.autoDetect(s, cancel) { index, total, path, status ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && !cancel.get()) {
                        tvResult.text = "Проверка $index/$total: $path → $status"
                    }
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                autoCancel = null
                btnAutoPath.setText(R.string.btn_auto_path)
                btnTest.isEnabled = true
                val found = result.path
                if (found != null) etPath.setText(found)
                tvResult.text = result.message
            }
        }
    }
}
