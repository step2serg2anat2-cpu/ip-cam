package com.example.ipcamtv.render

/** Объектив = область общего кадра (в долях высоты кадра). FULL — кадр целиком (один объектив). */
enum class Lens(val number: Int, val title: String, val top: Float, val bottom: Float) {
    TOP(1, "верхний", 0f, 0.5f),
    BOTTOM(2, "нижний", 0.5f, 1f),
    FULL(1, "единственный", 0f, 1f),
}
