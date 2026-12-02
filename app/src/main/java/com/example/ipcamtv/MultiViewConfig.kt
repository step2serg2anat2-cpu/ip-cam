package com.example.ipcamtv

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.ipcamtv.settings.SettingsRepository

/** Настройка мультиэкрана: какие камеры показывать и сколько колонок. */
object MultiViewConfig {
    fun show(activity: AppCompatActivity, repo: SettingsRepository, onDone: () -> Unit) {
        val cameras = repo.list()
        if (cameras.isEmpty()) {
            Toast.makeText(activity, "Сначала добавьте камеры", Toast.LENGTH_SHORT).show()
            return
        }
        val selected = repo.multiCameraIds
        val checked = BooleanArray(cameras.size) {
            selected.isNullOrEmpty() || cameras[it].id in selected
        }
        val names = cameras.map { it.title }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("Камеры на мультиэкране")
            .setMultiChoiceItems(names, checked) { _, index, isChecked -> checked[index] = isChecked }
            .setPositiveButton("Далее") { _, _ ->
                repo.multiCameraIds = cameras.filterIndexed { i, _ -> checked[i] }.map { it.id }
                chooseColumns(activity, repo, onDone)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun chooseColumns(activity: AppCompatActivity, repo: SettingsRepository, onDone: () -> Unit) {
        val items = arrayOf("Авто", "1 колонка", "2 колонки", "3 колонки", "4 колонки")
        AlertDialog.Builder(activity)
            .setTitle("Раскладка")
            .setSingleChoiceItems(items, repo.multiColumns.coerceIn(0, 4)) { dialog, which ->
                repo.multiColumns = which
                dialog.dismiss()
                onDone()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
