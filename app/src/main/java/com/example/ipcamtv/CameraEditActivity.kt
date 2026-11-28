package com.example.ipcamtv

import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.ipcamtv.player.RtspProbe
import com.example.ipcamtv.settings.CameraSettings
import com.example.ipcamtv.settings.SettingsRepository
import kotlin.concurrent.thread

/** Добавление, редактирование и удаление камеры. */
class CameraEditActivity : AppCompatActivity() {
    private lateinit var repo: SettingsRepository
    private var existing: CameraSettings? = null

    private lateinit var etName: EditText
    private lateinit var etHost: EditText
    private lateinit var etPort: EditText
    private lateinit var etPath: EditText
    private lateinit var etUser: EditText
    private lateinit var etPassword: EditText
    private lateinit var cbTcp: CheckBox
    private lateinit var btnTest: Button
    private lateinit var tvResult: TextView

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
        cbTcp = findViewById(R.id.cbTcp)
        btnTest = findViewById(R.id.btnTest)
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
            cbTcp.isChecked = s.useTcp
        }

        btnTest.setOnClickListener { readForm()?.let { runTest(it) } }
        findViewById<Button>(R.id.btnSave).setOnClickListener {
            readForm()?.let {
                repo.save(it)
                finish()
            }
        }
        findViewById<Button>(R.id.btnCancel).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnDelete).apply {
            if (existing == null) visibility = android.view.View.GONE
            else setOnClickListener { confirmDelete(existing!!) }
        }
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
}
