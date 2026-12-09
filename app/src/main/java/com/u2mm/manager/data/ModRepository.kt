
package com.u2mm.manager.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ModRepository(context: Context) {

    private val appContext = context.applicationContext

    private val prefs = appContext.getSharedPreferences(
        "u2mm_mods",
        Context.MODE_PRIVATE
    )

    private val modsDirectory = File(
        appContext.filesDir,
        "mods"
    ).apply {
        if (!exists()) mkdirs()
    }

    fun getMods(): List<ModItem> {
        val json = prefs.getString("mod_list", "[]") ?: "[]"
        val result = mutableListOf<ModItem>()

        try {
            val array = JSONArray(json)

            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)

                result.add(
                    ModItem(
                        id = item.getString("id"),
                        name = item.getString("name"),
                        directoryName = item.getString("directoryName"),
                        enabled = item.optBoolean("enabled", false),
                        importedAt = item.optLong("importedAt", 0L)
                    )
                )
            }
        } catch (_: Exception) {
            return emptyList()
        }

        return result
    }

    fun addMod(
        name: String,
        directoryName: String
    ): ModItem {
        val mod = ModItem(
            id = UUID.randomUUID().toString(),
            name = name,
            directoryName = directoryName
        )

        val updated = getMods() + mod
        saveMods(updated)

        return mod
    }

    fun setEnabled(
        id: String,
        enabled: Boolean
    ): Boolean {
        val mods = getMods()
        val index = mods.indexOfFirst { it.id == id }

        if (index == -1) return false

        val updated = mods.toMutableList()
        updated[index] = updated[index].copy(
            enabled = enabled
        )

        saveMods(updated)
        return true
    }

    fun deleteMod(id: String): Boolean {
        val mods = getMods()
        val mod = mods.find { it.id == id } ?: return false

        val safeName = File(mod.directoryName).name

        if (safeName != mod.directoryName) return false

        val directory = File(modsDirectory, safeName)

        if (directory.exists()) {
            directory.deleteRecursively()
        }

        saveMods(mods.filterNot { it.id == id })
        return true
    }

    private fun saveMods(mods: List<ModItem>) {
        val array = JSONArray()

        mods.forEach { mod ->
            val item = JSONObject().apply {
                put("id", mod.id)
                put("name", mod.name)
                put("directoryName", mod.directoryName)
                put("enabled", mod.enabled)
                put("importedAt", mod.importedAt)
            }

            array.put(item)
        }

        prefs.edit()
            .putString("mod_list", array.toString())
            .apply()
    }
}
