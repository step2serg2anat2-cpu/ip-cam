package com.example.ipcamtv

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.ipcamtv.player.CameraPlayer
import com.example.ipcamtv.player.ConnectionState
import com.example.ipcamtv.player.PlayerFactory
import com.example.ipcamtv.render.Lens
import com.example.ipcamtv.render.ViewportController
import com.example.ipcamtv.render.ViewportMaskDrawable
import com.example.ipcamtv.settings.CameraSettings
import com.example.ipcamtv.settings.SettingsRepository
import java.util.Locale
import kotlin.math.abs

/** Просмотр одной камеры: пульт, жесты, виртуальные кнопки. */
class MainActivity : AppCompatActivity() {
    private lateinit var textureView: TextureView
    private lateinit var videoContainer: FrameLayout
    private lateinit var statusText: TextView
    private lateinit var badgeText: TextView
    private lateinit var controlPanel: View
    private lateinit var btnLens1: Button
    private lateinit var btnLens2: Button
    private lateinit var repo: SettingsRepository
    private lateinit var viewport: ViewportController
    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestureDetector: GestureDetector
    private var manager: CameraPlayer? = null

    private var cameraId = ""
    private var cameraName = ""
    private var lensCount = 2
    private var panelAutoHide = true

    private val dual: Boolean get() = lensCount == 2

    private val handler = Handler(Looper.getMainLooper())
    private val hideStatus = Runnable { statusText.visibility = View.GONE }
    private val hideBadge = Runnable { badgeText.visibility = View.GONE }
    private val hidePanel = Runnable { setPanelVisible(false) }

    private val panelVisible: Boolean get() = controlPanel.visibility == View.VISIBLE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(Extras.CAMERA_ID)
        if (id == null) {
            finish()
            return
        }
        cameraId = id
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        textureView = findViewById(R.id.textureView)
        videoContainer = findViewById(R.id.videoContainer)
        statusText = findViewById(R.id.statusText)
        badgeText = findViewById(R.id.badgeText)
        controlPanel = findViewById(R.id.controlPanel)
        btnLens1 = findViewById(R.id.btnLens1)
        btnLens2 = findViewById(R.id.btnLens2)
        repo = SettingsRepository(this)
        repo.lastCameraId = cameraId

        val mask = ViewportMaskDrawable()
        videoContainer.foreground = mask
        viewport = ViewportController(textureView, mask) { onViewportChanged() }
        textureView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            viewport.onViewSizeChanged()
        }

        setupButtons()
        setupGestures()
        // Если открыли с мультиэкрана — показываем выбранный там объектив.
        intent.getStringExtra(Extras.LENS)
            ?.let { name -> runCatching { Lens.valueOf(name) }.getOrNull() }
            ?.takeIf { it != Lens.FULL }
            ?.let { repo.setLens(cameraId, it) }
        applyCamera(repo.get(cameraId))

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    panelVisible -> setPanelVisible(false)
                    viewport.isZoomed -> viewport.reset()
                    else -> finish() // возврат на стартовую страницу
                }
            }
        })
    }

    override fun onStart() {
        super.onStart()
        if (!::viewport.isInitialized) return
        val camera = repo.get(cameraId)
        if (camera == null) { // камеру удалили в редакторе
            finish()
            return
        }
        applyCamera(camera)
        val m = PlayerFactory.create(
            this,
            camera.engine,
            onState = { state, message -> onConnectionState(state, message) },
            onVideoSize = { w, h, ratio -> viewport.setVideoSize(w, h, ratio) },
        )
        manager = m
        m.attach(textureView)
        m.start(camera)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacksAndMessages(null)
        manager?.release()
        manager = null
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

    /** Применяет настройки объективов камеры (один объектив или два). */
    private fun applyCamera(camera: CameraSettings?) {
        cameraName = camera?.title ?: ""
        lensCount = camera?.lensCount ?: 2
        val lens = if (camera != null) repo.effectiveLens(camera) else Lens.TOP
        viewport.selectLens(lens, notify = false)
        val lensVisibility = if (dual) View.VISIBLE else View.GONE
        btnLens1.visibility = lensVisibility
        btnLens2.visibility = lensVisibility
        refreshLensButtons()
    }

    // ---------- кнопки панели ----------

    private fun setupButtons() {
        findViewById<Button>(R.id.btnList).setOnClickListener { finish() }
        btnLens1.setOnClickListener { setLens(Lens.TOP) }
        btnLens2.setOnClickListener { setLens(Lens.BOTTOM) }
        findViewById<Button>(R.id.btnZoomIn).setOnClickListener { viewport.zoomIn() }
        findViewById<Button>(R.id.btnZoomOut).setOnClickListener { viewport.zoomOut() }
        findViewById<Button>(R.id.btnReset).setOnClickListener { viewport.reset() }
        findViewById<Button>(R.id.btnReconnect).setOnClickListener { manager?.reconnect() }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { openEditor() }
    }

    // ---------- жесты ----------

    private fun setupGestures() {
        scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    viewport.pinch(detector.scaleFactor, detector.focusX, detector.focusY)
                    return true
                }
            }
        )
        val swipeMinPx = 60f * resources.displayMetrics.density
        gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    setPanelVisible(!panelVisible, autoHide = false, focus = false)
                    return true
                }

                override fun onScroll(
                    e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float
                ): Boolean {
                    if (scaleDetector.isInProgress || e2.pointerCount > 1) return false
                    if (!viewport.isZoomed) return false
                    viewport.dragBy(-distanceX, -distanceY)
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float
                ): Boolean {
                    if (e1 == null || viewport.isZoomed || !dual) return false
                    val dx = e2.x - e1.x
                    val dy = e2.y - e1.y
                    if (abs(dy) > abs(dx) && abs(dy) > swipeMinPx) {
                        // Свайп вверх показывает нижний объектив, вниз — верхний.
                        setLens(if (dy < 0) Lens.BOTTOM else Lens.TOP)
                        return true
                    }
                    return false
                }
            }
        )
        videoContainer.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            true
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (panelVisible && ev.actionMasked == MotionEvent.ACTION_DOWN) schedulePanelHide()
        return super.dispatchTouchEvent(ev)
    }

    // ---------- пульт ----------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (panelVisible && event.action == KeyEvent.ACTION_DOWN) schedulePanelHide()
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Быстрые клавиши работают всегда.
        when (keyCode) {
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1,
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                setLens(Lens.TOP); return true
            }
            KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2,
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                setLens(Lens.BOTTOM); return true
            }
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD, KeyEvent.KEYCODE_ZOOM_IN,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                viewport.zoomIn(); return true
            }
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT, KeyEvent.KEYCODE_ZOOM_OUT,
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                viewport.zoomOut(); return true
            }
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> {
                viewport.reset(); return true
            }
            KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_R -> {
                manager?.reconnect(); return true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                openEditor(); return true
            }
        }

        // Пока открыта панель, стрелки и OK работают как обычная навигация по кнопкам.
        if (panelVisible) return super.onKeyDown(keyCode, event)

        val boost = if (event.repeatCount > 8) 2f else 1f
        val imageFollows = repo.panMovesImage
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                setPanelVisible(true); true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (viewport.isZoomed) viewport.panStep(0, -1, boost, imageFollows)
                else setLens(Lens.TOP)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (viewport.isZoomed) viewport.panStep(0, 1, boost, imageFollows)
                else setLens(Lens.BOTTOM)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (viewport.isZoomed) viewport.panStep(-1, 0, boost, imageFollows)
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (viewport.isZoomed) viewport.panStep(1, 0, boost, imageFollows)
                else viewport.zoomIn()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    // ---------- интерфейс ----------

    /** У камеры с одним объективом переключать нечего. */
    private fun setLens(lens: Lens) {
        if (!dual) return
        viewport.selectLens(lens)
        repo.setLens(cameraId, lens)
    }

    private fun onViewportChanged() {
        refreshLensButtons()
        showBadge()
    }

    private fun refreshLensButtons() {
        btnLens1.isSelected = viewport.lens == Lens.TOP
        btnLens2.isSelected = viewport.lens == Lens.BOTTOM
    }

    private fun showBadge() {
        val zoom = String.format(Locale.getDefault(), "%.1f", viewport.targetZoom)
        val lensPart = if (dual) "Объектив ${viewport.lens.number} (${viewport.lens.title}) · " else ""
        badgeText.text = "$cameraName\n$lensPart$zoom×"
        badgeText.visibility = View.VISIBLE
        handler.removeCallbacks(hideBadge)
        if (!panelVisible) handler.postDelayed(hideBadge, 3000)
    }

    /**
     * autoHide: панель скрывается сама через 6 с без нажатий (при открытии с пульта).
     * Открытая двойным тапом панель остаётся, пока её не скроют тем же двойным тапом.
     */
    private fun setPanelVisible(visible: Boolean, autoHide: Boolean = true, focus: Boolean = true) {
        handler.removeCallbacks(hidePanel)
        controlPanel.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            panelAutoHide = autoHide
            schedulePanelHide()
            if (focus) {
                val target: View = when {
                    !dual -> findViewById(R.id.btnZoomIn)
                    viewport.lens == Lens.TOP -> btnLens1
                    else -> btnLens2
                }
                target.requestFocus()
            }
        }
        showBadge()
    }

    private fun schedulePanelHide() {
        handler.removeCallbacks(hidePanel)
        if (panelAutoHide) handler.postDelayed(hidePanel, 6000)
    }

    private fun openEditor() {
        startActivity(Intent(this, CameraEditActivity::class.java).putExtra(Extras.CAMERA_ID, cameraId))
    }

    private fun onConnectionState(state: ConnectionState, message: String) {
        showStatus(message, sticky = state != ConnectionState.PLAYING)
    }

    private fun showStatus(text: String, sticky: Boolean) {
        handler.removeCallbacks(hideStatus)
        statusText.text = text
        statusText.visibility = View.VISIBLE
        if (!sticky) handler.postDelayed(hideStatus, 3000)
    }
}
