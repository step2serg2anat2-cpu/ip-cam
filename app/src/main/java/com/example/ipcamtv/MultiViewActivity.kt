package com.example.ipcamtv

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.ipcamtv.player.CameraPlayer
import com.example.ipcamtv.player.ConnectionState
import com.example.ipcamtv.player.PlayerFactory
import com.example.ipcamtv.render.ViewportController
import com.example.ipcamtv.render.ViewportMaskDrawable
import com.example.ipcamtv.settings.CameraSettings
import com.example.ipcamtv.settings.SettingsRepository

/**
 * Мультиэкран: несколько потоков одновременно. Нажатие (или OK на плитке) открывает
 * полноэкранный просмотр этой камеры. Menu — настройка (камеры и число колонок).
 */
class MultiViewActivity : AppCompatActivity() {
    private class Tile(
        val camera: CameraSettings,
        val texture: TextureView,
        val viewport: ViewportController,
        val status: TextView,
    ) {
        var player: CameraPlayer? = null
    }

    private lateinit var repo: SettingsRepository
    private val tiles = mutableListOf<Tile>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = SettingsRepository(this)
        val all = repo.list()
        val ids = repo.multiCameraIds
        val chosen = if (ids.isNullOrEmpty()) all else all.filter { it.id in ids }.ifEmpty { all }
        if (chosen.isEmpty()) {
            Toast.makeText(this, "Нет камер", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        setContentView(R.layout.activity_multi)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildGrid(chosen)
    }

    override fun onStart() {
        super.onStart()
        tiles.forEach { startTile(it) }
    }

    override fun onStop() {
        super.onStop()
        tiles.forEach {
            it.player?.release()
            it.player = null
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS) {
            MultiViewConfig.show(this, repo) { recreate() }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun buildGrid(cameras: List<CameraSettings>) {
        val grid = findViewById<LinearLayout>(R.id.grid)
        val n = cameras.size
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val cols = (repo.multiColumns.takeIf { it in 1..4 } ?: autoColumns(n, landscape))
            .coerceIn(1, n)
        val rows = (n + cols - 1) / cols
        var index = 0
        repeat(rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                )
            }
            repeat(cols) {
                if (index < n) {
                    row.addView(createTile(cameras[index], row))
                    index++
                } else {
                    row.addView(
                        View(this),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    )
                }
            }
            grid.addView(row)
        }
    }

    private fun autoColumns(n: Int, landscape: Boolean): Int = when {
        landscape -> if (n <= 1) 1 else if (n <= 4) 2 else 3
        else -> if (n <= 2) 1 else if (n <= 6) 2 else 3
    }

    private fun createTile(camera: CameraSettings, parent: LinearLayout): View {
        val view = layoutInflater.inflate(R.layout.item_tile, parent, false)
        view.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)

        val texture = view.findViewById<TextureView>(R.id.tileTexture)
        val container = view.findViewById<FrameLayout>(R.id.tileVideo)
        val status = view.findViewById<TextView>(R.id.tileStatus)
        view.findViewById<TextView>(R.id.tileTitle).text = camera.title
        status.text = "Подключение…"

        val mask = ViewportMaskDrawable()
        container.foreground = mask
        val viewport = ViewportController(texture, mask) { }
        texture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            viewport.onViewSizeChanged()
        }
        viewport.selectLens(repo.effectiveLens(camera), notify = false)

        view.setOnClickListener {
            repo.lastCameraId = camera.id
            startActivity(Intent(this, MainActivity::class.java).putExtra(Extras.CAMERA_ID, camera.id))
        }
        tiles.add(Tile(camera, texture, viewport, status))
        return view
    }

    private fun startTile(tile: Tile) {
        val player = PlayerFactory.create(
            this,
            tile.camera.engine,
            onState = { state, _ ->
                when (state) {
                    ConnectionState.PLAYING -> tile.status.visibility = View.GONE
                    ConnectionState.CONNECTING -> {
                        tile.status.text = "Подключение…"
                        tile.status.visibility = View.VISIBLE
                    }
                    ConnectionState.ERROR -> {
                        tile.status.text = "Нет связи"
                        tile.status.visibility = View.VISIBLE
                    }
                }
            },
            onVideoSize = { w, h, ratio -> tile.viewport.setVideoSize(w, h, ratio) },
        )
        player.muted = true
        tile.player = player
        player.attach(tile.texture)
        player.start(tile.camera.forMultiView())
    }
}
