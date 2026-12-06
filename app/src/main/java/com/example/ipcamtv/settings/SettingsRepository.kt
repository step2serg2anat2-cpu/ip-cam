package com.example.ipcamtv.settings

import android.content.Context
import com.example.ipcamtv.render.Lens
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/**
 * Список камер и общие настройки приложения.
 * Пароли камер хранятся только в зашифрованном виде (Android Keystore).
 */
class SettingsRepository(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("camera_settings", Context.MODE_PRIVATE)

    // ---------- камеры ----------

    fun list(): List<CameraSettings> {
        migrateLegacy()
        return read()
    }

    fun get(id: String?): CameraSettings? =
        if (id.isNullOrEmpty()) null else list().firstOrNull { it.id == id }

    /** Сохраняет камеру (новая получает id) и возвращает сохранённый вариант. */
    fun save(camera: CameraSettings): CameraSettings {
        val saved = if (camera.id.isEmpty()) camera.copy(id = UUID.randomUUID().toString()) else camera
        val items = list().toMutableList()
        val index = items.indexOfFirst { it.id == saved.id }
        if (index >= 0) items[index] = saved else items.add(saved)
        write(items)
        return saved
    }

    fun delete(id: String) {
        write(list().filter { it.id != id })
        prefs.edit().remove(lensKey(id)).apply()
        if (lastCameraId == id) lastCameraId = null
        multiItems = multiItems?.filter { !it.startsWith("$id|") }
    }

    // ---------- объектив ----------

    fun lensOf(id: String): Lens =
        runCatching { Lens.valueOf(prefs.getString(lensKey(id), Lens.TOP.name)!!) }
            .getOrDefault(Lens.TOP)

    fun setLens(id: String, lens: Lens) {
        prefs.edit().putString(lensKey(id), lens.name).apply()
    }

    /** Какой объектив показывать: у камеры с одним объективом — весь кадр. */
    fun effectiveLens(camera: CameraSettings): Lens =
        if (camera.lensCount == 1) Lens.FULL
        else lensOf(camera.id).let { if (it == Lens.FULL) Lens.TOP else it }

    // ---------- общее состояние ----------

    var lastCameraId: String?
        get() = prefs.getString(K_LAST, null)
        set(value) = prefs.edit().putString(K_LAST, value).apply()

    var autoOpenLast: Boolean
        get() = prefs.getBoolean(K_AUTO_OPEN, false)
        set(value) = prefs.edit().putBoolean(K_AUTO_OPEN, value).apply()

    /** true: стрелка двигает изображение в свою сторону; false: двигает область просмотра. */
    var panMovesImage: Boolean
        get() = prefs.getBoolean(K_PAN_IMAGE, false)
        set(value) = prefs.edit().putBoolean(K_PAN_IMAGE, value).apply()

    // ---------- мультиэкран ----------

    /** Выбранные объективы мультиэкрана («id|ОБЪЕКТИВ»); null или пусто — все. */
    var multiItems: List<String>?
        get() = prefs.getString(K_MULTI_ITEMS, null)?.split(',')?.filter { it.isNotEmpty() }
        set(value) = prefs.edit().putString(K_MULTI_ITEMS, value?.joinToString(",")).apply()

    /** Все возможные плитки: у камеры с одним объективом — одна, с двумя — две. */
    fun allMultiItems(): List<MultiItem> = list().flatMap { c ->
        if (c.lensCount == 1) listOf(MultiItem(c, Lens.FULL))
        else listOf(MultiItem(c, Lens.TOP), MultiItem(c, Lens.BOTTOM))
    }

    /** Плитки мультиэкрана с учётом выбора пользователя. */
    fun selectedMultiItems(): List<MultiItem> {
        val all = allMultiItems()
        val saved = multiItems
        if (saved.isNullOrEmpty()) return all
        return all.filter { it.key in saved }.ifEmpty { all }
    }

    /** Число колонок мультиэкрана: 0 — автоматически, 1…4. */
    var multiColumns: Int
        get() = prefs.getInt(K_MULTI_COLS, 0)
        set(value) = prefs.edit().putInt(K_MULTI_COLS, value).apply()

    // ---------- внутреннее ----------

    private fun lensKey(id: String) = "lens_$id"

    private fun write(items: List<CameraSettings>) {
        val array = JSONArray()
        items.forEach { c ->
            array.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("host", c.host)
                    .put("port", c.port)
                    .put("path", c.path)
                    .put("user", c.username)
                    .put("pass", if (c.password.isEmpty()) "" else KeystoreCipher.encrypt(c.password))
                    .put("tcp", c.useTcp)
                    .put("engine", c.engine.name)
                    .put("lenses", c.lensCount)
                    .put("mpath", c.multiPath)
                    .put("fsize", c.frameSize)
            )
        }
        prefs.edit().putString(K_CAMERAS, array.toString()).apply()
    }

    private fun read(): List<CameraSettings> {
        val raw = prefs.getString(K_CAMERAS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                CameraSettings(
                    id = o.getString("id"),
                    name = o.optString("name"),
                    host = o.optString("host"),
                    port = o.optInt("port", 554),
                    path = o.optString("path"),
                    username = o.optString("user"),
                    password = KeystoreCipher.decrypt(o.optString("pass")) ?: "",
                    useTcp = o.optBoolean("tcp", true),
                    engine = runCatching { PlayerEngine.valueOf(o.optString("engine", "MEDIA3")) }
                        .getOrDefault(PlayerEngine.MEDIA3),
                    lensCount = if (o.optInt("lenses", 2) == 1) 1 else 2,
                    multiPath = o.optString("mpath"),
                    frameSize = o.optString("fsize"),
                )
            }
        } catch (e: JSONException) {
            emptyList()
        }
    }

    /** Переносит единственную камеру из версии 1.0 в список. */
    private fun migrateLegacy() {
        if (prefs.contains(K_CAMERAS)) return
        val host = prefs.getString("host", "") ?: ""
        if (host.isBlank()) return
        val legacy = CameraSettings(
            id = UUID.randomUUID().toString(),
            name = "Камера 1",
            host = host,
            port = prefs.getInt("port", 554),
            path = prefs.getString("path", "") ?: "",
            username = prefs.getString("user", "") ?: "",
            password = prefs.getString("pass_enc", "")?.let { KeystoreCipher.decrypt(it) } ?: "",
            useTcp = prefs.getBoolean("tcp", true),
        )
        write(listOf(legacy))
        val oldLens = runCatching { Lens.valueOf(prefs.getString("lens", Lens.TOP.name)!!) }
            .getOrDefault(Lens.TOP)
        setLens(legacy.id, oldLens)
        lastCameraId = legacy.id
        prefs.edit()
            .remove("host").remove("port").remove("path").remove("user")
            .remove("pass_enc").remove("tcp").remove("lens")
            .apply()
    }

    private companion object {
        const val K_CAMERAS = "cameras_json"
        const val K_LAST = "last_camera_id"
        const val K_AUTO_OPEN = "auto_open_last"
        const val K_PAN_IMAGE = "pan_moves_image"
        const val K_MULTI_ITEMS = "multi_items"
        const val K_MULTI_COLS = "multi_columns"
    }
}
