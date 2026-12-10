package com.im4m.u2mm.data

import java.io.File
import java.io.IOException

/**
 * Menjaga status di library sama dengan isi folder game:
 * status "Enabled" baru disimpan setelah file benar-benar terpasang.
 * Semua fungsi memblokir; panggil dari thread IO.
 */
class ModController(
    private val gameDir: File,
    private val library: File,
    private val mods: () -> List<ModItem>,
    private val saveEnabled: (String, Boolean) -> Boolean,
    private val remove: (String) -> Boolean
) {
    private val installer = ModInstaller(gameDir)

    fun setEnabled(mod: ModItem, enabled: Boolean): String = synchronized(LOCK) {
        val result = rebuild(mod.id, enabled)
        saveEnabled(mod.id, enabled)
        buildString {
            append(if (enabled) "${mod.name} dipasang." else "${mod.name} dilepas.")
            if (result.conflicts.isNotEmpty()) {
                append(" ${result.conflicts.size} file bentrok, mod yang diimpor belakangan menang.")
            }
            append("\nTutup game sepenuhnya lalu buka lagi.")
        }
    }

    fun delete(mod: ModItem): String = synchronized(LOCK) {
        if (mod.enabled) rebuild(mod.id, false)
        if (!remove(mod.id)) throw IOException("Gagal menghapus ${mod.name}")
        "${mod.name} dihapus."
    }

    private fun rebuild(id: String, enabled: Boolean): ModInstaller.Result {
        if (!gameDir.isDirectory) {
            throw IOException("Folder Underground2 belum ada. Jalankan game sekali dulu.")
        }
        val current = mods()
        val before = current.filter { it.enabled }.map { folder(it) }
        val after = current.filter { if (it.id == id) enabled else it.enabled }.map { folder(it) }
        return try {
            installer.apply(after)
        } catch (e: IOException) {
            runCatching { installer.apply(before) } // kembalikan keadaan sebelumnya
            throw e
        }
    }

    private fun folder(mod: ModItem) = File(library, mod.directoryName)

    private companion object {
        val LOCK = Any()
    }
}
