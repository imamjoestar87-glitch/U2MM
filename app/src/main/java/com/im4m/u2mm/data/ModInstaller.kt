package com.im4m.u2mm.data

import java.io.File
import java.io.IOException

/**
 * Pasang/lepas mod ke folder overlay game (Underground2/mods).
 *
 * Game membaca file di folder itu sebagai pengganti file disc dengan path yang sama,
 * mis. mods/NFSUNDER/... menggantikan NFSUNDER/... pada disc Xbox.
 * Hanya file yang dipasang oleh U2MM (tercatat di manifest) yang boleh diganti/dihapus.
 */
class ModInstaller(gameDir: File) {
    private val overlay = File(gameDir, "mods")
    private val manifest = File(overlay, ".u2mm-files")

    /** [conflicts]: file yang diisi lebih dari satu mod; mod yang urutannya lebih akhir menang. */
    data class Result(val installed: Int, val conflicts: List<String>)

    /**
     * Susun ulang overlay dari mod yang aktif (folder hasil ekstrak ZIP), sesuai urutan.
     * Daftar kosong = lepas semua mod. Game harus ditutup lalu dibuka lagi setelahnya.
     */
    @Throws(IOException::class)
    fun apply(enabledMods: List<File>): Result {
        val wanted = LinkedHashMap<String, Pair<String, File>>() // kunci huruf kecil
        val conflicts = LinkedHashSet<String>()
        for (mod in enabledMods) {
            val files = discFiles(mod)
            if (files.isEmpty()) throw IOException(
                "${mod.name}: tidak ada folder NFSUNDER/B3, bukan mod format Xbox yang didukung"
            )
            for ((path, source) in files) {
                val key = path.lowercase()
                if (key in wanted) conflicts += path
                wanted[key] = path to source
            }
        }

        val old = readManifest()
        val oldKeys = old.map { it.lowercase() }.toSet()
        // periksa semuanya dulu, supaya tidak berhenti di tengah jalan
        val foreign = wanted.filter { (key, v) -> key !in oldKeys && File(overlay, v.first).exists() }
        if (foreign.isNotEmpty()) throw IOException(
            "File ini sudah ada di Underground2/mods dan bukan dipasang U2MM: " +
                foreign.values.joinToString { it.first }
        )

        if (!overlay.isDirectory && !overlay.mkdirs()) throw IOException("Tidak bisa membuat $overlay")
        // catat lama + baru sebelum menyalin: kalau proses terputus, sisanya tetap bisa dibersihkan
        writeManifest(old + wanted.values.map { it.first })
        old.forEach { delete(it) }
        for ((path, source) in wanted.values) {
            val target = File(overlay, path)
            target.parentFile?.mkdirs()
            val temp = File(target.path + ".u2mm-tmp")
            source.copyTo(temp, overwrite = true)
            if (!temp.renameTo(target)) throw IOException("Gagal memasang $path")
        }
        writeManifest(wanted.values.map { it.first })
        return Result(wanted.size, conflicts.toList())
    }

    /** Apakah susunan file mod ini bisa dipasang (bukan jaminan cocok di dalam game). */
    fun supports(mod: File): Boolean = discFiles(mod).isNotEmpty()

    /** Cari folder NFSUNDER/B3, boleh terbungkus folder tambahan di dalam ZIP. */
    private fun discFiles(mod: File): List<Pair<String, File>> {
        val root = mod.walkTopDown().maxDepth(4)
            .filter { it.isDirectory && discFolders(it).isNotEmpty() }
            .minByOrNull { it.toRelativeString(mod).length }
            ?: return emptyList()
        return discFolders(root).flatMap { folder ->
            folder.walkTopDown().filter { it.isFile }
                .map { it.toRelativeString(root).replace(File.separatorChar, '/') to it }
                .toList()
        }
    }

    private fun discFolders(dir: File): List<File> = dir.listFiles().orEmpty()
        .filter { it.isDirectory && it.name.uppercase() in DISC_FOLDERS }

    private fun readManifest(): List<String> =
        if (manifest.isFile) manifest.readLines()
            .filter { line -> line.isNotBlank() && line.split('/').none { it == ".." } }
        else emptyList()

    private fun writeManifest(paths: List<String>) {
        manifest.writeText(paths.distinctBy { it.lowercase() }.joinToString("\n"))
    }

    private fun delete(path: String) {
        val file = File(overlay, path)
        File(file.path + ".u2mm-tmp").delete()
        if (file.isFile && !file.delete()) throw IOException("Gagal menghapus $path")
        var dir = file.parentFile
        while (dir != null && dir != overlay && dir.delete()) dir = dir.parentFile // hanya yang kosong
    }

    private companion object {
        val DISC_FOLDERS = setOf("NFSUNDER", "B3")
    }
}
