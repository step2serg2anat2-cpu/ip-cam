package com.example.ipcamtv.settings

import com.example.ipcamtv.render.Lens

/** Плитка мультиэкрана: камера и показываемый объектив. */
data class MultiItem(val camera: CameraSettings, val lens: Lens) {
    val key: String get() = "${camera.id}|${lens.name}"

    val label: String
        get() = if (lens == Lens.FULL) camera.title
        else "${camera.title} · Объектив ${lens.number} (${lens.title})"
}
