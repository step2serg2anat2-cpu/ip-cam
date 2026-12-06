package com.example.ipcamtv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.ipcamtv.settings.SettingsRepository

/** Стартовая страница: список камер, мультиэкран, добавление и редактирование камер. */
class StartActivity : AppCompatActivity() {
    private lateinit var repo: SettingsRepository
    private lateinit var cameraList: LinearLayout
    private lateinit var tvEmpty: TextView
    private lateinit var btnContinue: Button
    private lateinit var btnAdd: Button
    private lateinit var btnMulti: Button
    private lateinit var btnMultiConfig: Button
    private var initialFocusDone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_start)
        repo = SettingsRepository(this)

        cameraList = findViewById(R.id.cameraList)
        tvEmpty = findViewById(R.id.tvEmpty)
        btnContinue = findViewById(R.id.btnContinue)
        btnAdd = findViewById(R.id.btnAdd)
        btnMulti = findViewById(R.id.btnMulti)
        btnMultiConfig = findViewById(R.id.btnMultiConfig)

        btnAdd.setOnClickListener { openEditor(null) }
        findViewById<Button>(R.id.btnFind).setOnClickListener {
            startActivity(Intent(this, ScanActivity::class.java))
        }
        btnContinue.setOnClickListener {
            repo.get(repo.lastCameraId)?.let { openCamera(it.id) }
        }
        btnMulti.setOnClickListener {
            startActivity(Intent(this, MultiViewActivity::class.java))
        }
        btnMultiConfig.setOnClickListener {
            MultiViewConfig.show(this, repo) { /* настройки уже сохранены */ }
        }

        findViewById<CheckBox>(R.id.cbAutoOpen).apply {
            isChecked = repo.autoOpenLast
            setOnCheckedChangeListener { _, checked -> repo.autoOpenLast = checked }
        }
        findViewById<CheckBox>(R.id.cbPanImage).apply {
            isChecked = repo.panMovesImage
            setOnCheckedChangeListener { _, checked -> repo.panMovesImage = checked }
        }

        // Автозапуск последней камеры — только при свежем запуске приложения.
        if (savedInstanceState == null && repo.autoOpenLast) {
            repo.get(repo.lastCameraId)?.let { openCamera(it.id) }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val cameras = repo.list()
        cameraList.removeAllViews()
        for (camera in cameras) {
            val row = layoutInflater.inflate(R.layout.item_camera, cameraList, false)
            row.findViewById<TextView>(R.id.tvName).text = camera.title
            row.findViewById<TextView>(R.id.tvUrl).text = camera.toDisplayUrl()
            val card = row.findViewById<View>(R.id.cardOpen)
            card.setOnClickListener { openCamera(camera.id) }
            card.setOnLongClickListener { openEditor(camera.id); true }
            row.findViewById<Button>(R.id.btnEdit).setOnClickListener { openEditor(camera.id) }
            cameraList.addView(row)
        }
        tvEmpty.visibility = if (cameras.isEmpty()) View.VISIBLE else View.GONE

        val multiVisibility = if (repo.allMultiItems().size >= 2) View.VISIBLE else View.GONE
        btnMulti.visibility = multiVisibility
        btnMultiConfig.visibility = multiVisibility

        val last = cameras.firstOrNull { it.id == repo.lastCameraId }
        if (last != null) {
            btnContinue.text = getString(R.string.btn_continue, last.title)
            btnContinue.visibility = View.VISIBLE
        } else {
            btnContinue.visibility = View.GONE
        }

        if (!initialFocusDone) {
            initialFocusDone = true
            val first: View = when {
                last != null -> btnContinue
                cameras.isNotEmpty() -> cameraList.getChildAt(0).findViewById(R.id.cardOpen)
                else -> btnAdd
            }
            first.requestFocus()
        }
    }

    private fun openCamera(id: String) {
        repo.lastCameraId = id
        startActivity(Intent(this, MainActivity::class.java).putExtra(Extras.CAMERA_ID, id))
    }

    private fun openEditor(id: String?) {
        val intent = Intent(this, CameraEditActivity::class.java)
        if (id != null) intent.putExtra(Extras.CAMERA_ID, id)
        startActivity(intent)
    }
}
