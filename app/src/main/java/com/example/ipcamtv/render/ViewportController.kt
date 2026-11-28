package com.example.ipcamtv.render

import android.animation.ValueAnimator
import android.graphics.Matrix
import android.view.TextureView
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min

/**
 * Кадрирование и масштабирование.
 *
 * Видео рисуется в TextureView, растянутом на весь экран; здесь считается матрица,
 * которая вырезает выбранную половину кадра, вписывает её в экран с сохранением
 * пропорций и применяет цифровой зум и сдвиг. Один RTSP-поток, второго подключения нет.
 */
class ViewportController(
    private val view: TextureView,
    private val mask: ViewportMaskDrawable,
    private val onChanged: () -> Unit,
) {
    companion object {
        const val MAX_ZOOM = 8f
        private const val ZOOM_STEP = 1.3f
        private const val PAN_STEP = 0.08f // доля экрана за одно нажатие
        private const val ANIM_MS = 150L
    }

    var lens: Lens = Lens.TOP
        private set

    val targetZoom: Float get() = tgtZoom
    val isZoomed: Boolean get() = tgtZoom > 1.001f

    private var aspect = 0f // соотношение сторон всего кадра
    private var curZoom = 1f
    private var curPanX = 0f
    private var curPanY = 0f
    private var tgtZoom = 1f
    private var tgtPanX = 0f
    private var tgtPanY = 0f
    private var animator: ValueAnimator? = null

    fun setVideoSize(width: Int, height: Int, pixelRatio: Float) {
        if (width <= 0 || height <= 0) return
        aspect = width * pixelRatio / height
        clampTargets()
        apply()
    }

    fun onViewSizeChanged() {
        clampTargets()
        apply()
    }

    fun selectLens(newLens: Lens, notify: Boolean = true) {
        lens = newLens
        clampTargets()
        apply()
        if (notify) onChanged()
    }

    fun zoomIn() = setZoom(tgtZoom * ZOOM_STEP)
    fun zoomOut() = setZoom(tgtZoom / ZOOM_STEP)

    fun reset() {
        tgtZoom = 1f
        tgtPanX = 0f
        tgtPanY = 0f
        animate()
        onChanged()
    }

    /**
     * Сдвиг по нажатию стрелки. imageFollows = true: изображение едет в сторону стрелки,
     * false: стрелка двигает «область просмотра» (изображение едет в обратную сторону).
     */
    fun panStep(dirX: Int, dirY: Int, boost: Float, imageFollows: Boolean) {
        val sign = if (imageFollows) 1f else -1f
        tgtPanX += sign * dirX * PAN_STEP * view.width * boost
        tgtPanY += sign * dirY * PAN_STEP * view.height * boost
        clampTargets()
        animate()
    }

    /** Щипок: масштаб относительно точки между пальцами, без анимации. */
    fun pinch(factor: Float, focusX: Float, focusY: Float) {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f || aspect <= 0f) return
        animator?.cancel()
        val z0 = curZoom
        val z1 = (z0 * factor).coerceIn(1f, MAX_ZOOM)
        val k = z1 / z0
        tgtZoom = z1
        tgtPanX = (focusX - w / 2f) * (1f - k) + curPanX * k
        tgtPanY = (focusY - h / 2f) * (1f - k) + curPanY * k
        if (tgtZoom <= 1.001f) {
            tgtZoom = 1f
            tgtPanX = 0f
            tgtPanY = 0f
        }
        clampTargets()
        curZoom = tgtZoom
        curPanX = tgtPanX
        curPanY = tgtPanY
        apply()
        onChanged()
    }

    /** Перетаскивание пальцем: изображение идёт за пальцем, без анимации. */
    fun dragBy(dx: Float, dy: Float) {
        animator?.cancel()
        tgtZoom = curZoom
        tgtPanX = curPanX + dx
        tgtPanY = curPanY + dy
        clampTargets()
        curPanX = tgtPanX
        curPanY = tgtPanY
        apply()
    }

    private fun setZoom(z: Float) {
        tgtZoom = z.coerceIn(1f, MAX_ZOOM)
        if (tgtZoom <= 1.001f) {
            tgtZoom = 1f
            tgtPanX = 0f
            tgtPanY = 0f
        }
        clampTargets()
        animate()
        onChanged()
    }

    private fun animate() {
        animator?.cancel()
        val z0 = curZoom
        val x0 = curPanX
        val y0 = curPanY
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ANIM_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                curZoom = z0 + (tgtZoom - z0) * t
                curPanX = x0 + (tgtPanX - x0) * t
                curPanY = y0 + (tgtPanY - y0) * t
                apply()
            }
            start()
        }
    }

    /** Размер выбранной половины, вписанной в экран при масштабе 1×. */
    private fun fitSize(w: Float, h: Float): Pair<Float, Float> {
        val frameAspect = aspect / (lens.bottom - lens.top)
        return if (frameAspect > w / h) w to (w / frameAspect) else (h * frameAspect) to h
    }

    /** Максимальный сдвиг: изображение не уходит за край экрана, пока оно больше экрана. */
    private fun panLimits(z: Float): Pair<Float, Float> {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f || aspect <= 0f) return 0f to 0f
        val (fw, fh) = fitSize(w, h)
        return max(0f, (fw * z - w) / 2f) to max(0f, (fh * z - h) / 2f)
    }

    private fun clampTargets() {
        val (lx, ly) = panLimits(tgtZoom)
        tgtPanX = tgtPanX.coerceIn(-lx, lx)
        tgtPanY = tgtPanY.coerceIn(-ly, ly)
    }

    private fun apply() {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f || aspect <= 0f) return

        val (fw, fh) = fitSize(w, h)
        val (lx, ly) = panLimits(curZoom)
        val px = curPanX.coerceIn(-lx, lx)
        val py = curPanY.coerceIn(-ly, ly)

        val dw = fw * curZoom
        val dh = fh * curZoom
        val x0 = w / 2f + px - dw / 2f
        val y0 = h / 2f + py - dh / 2f

        // Текстура изначально растянута на весь вид: v -> y = v * h.
        val srcH = lens.bottom - lens.top
        val sx = dw / w
        val sy = dh / (srcH * h)
        val m = Matrix()
        m.setScale(sx, sy)
        m.postTranslate(x0, y0 - sy * lens.top * h)
        view.setTransform(m)

        mask.setHole(max(0f, x0), max(0f, y0), min(w, x0 + dw), min(h, y0 + dh))
    }
}
