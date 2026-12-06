package com.example.ipcamtv

import android.content.DialogInterface
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.ipcamtv.settings.SettingsRepository

/** Настройка мультиэкрана: какие объективы каких камер показывать и сколько колонок. */
object MultiViewConfig {
    fun show(activity: AppCompatActivity, repo: SettingsRepository, onDone: () -> Unit) {
        val items = repo.allMultiItems()
        if (items.isEmpty()) {
            Toast.makeText(activity, "Сначала добавьте камеры", Toast.LENGTH_SHORT).show()
            return
        }
        val saved = repo.multiItems
        val checked = BooleanArray(items.size) {
            saved.isNullOrEmpty() || items[it].key in saved
        }
        val labels = items.map { it.label }.toTypedArray()
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Что показывать на мультиэкране")
            .setMultiChoiceItems(labels, checked) { _, index, isChecked -> checked[index] = isChecked }
            .setPositiveButton("Далее") { _, _ ->
                repo.multiItems = items.filterIndexed { i, _ -> checked[i] }.map { it.key }
                chooseColumns(activity, repo, onDone)
            }
            .setNeutralButton("Выбрать всё", null)
            .setNegativeButton("Отмена", null)
            .create()
        dialog.show()
        // «Выбрать всё» не закрывает окно.
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            val list = dialog.listView
            for (i in checked.indices) {
                checked[i] = true
                list.setItemChecked(i, true)
            }
        }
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
