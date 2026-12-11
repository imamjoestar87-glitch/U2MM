package com.im4m.u2mm.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Pasang/lepas model mobil pengganti CIVIC lewat salinan arsip di Underground2/mods/NFSUNDER.
 * Data game asli (folder NFSUNDER atau ISO Xbox) hanya dibaca.
 * Semua fungsi memblokir; panggil dari thread IO.
 */
class CarInstaller(private val gameDir: File, private val searchRoots: List<File>) {

    /** Satu arsip game: letaknya di data asli dan posisi (byte) model Civic di dalamnya. */
    private class Archive(val name: String, val file: File, val start: Long, val length: Long, val places: MutableList<Long>)

    private val overlay = File(gameDir, "mods/NFSUNDER")

    fun install(modZip: InputStream, progress: (String) -> Unit): String = synchronized(LOCK) {
        if (!gameDir.isDirectory) throw IOException("Folder Underground2 belum ada. Jalankan game sekali dulu.")
        progress("Membaca ZIP mod...")
        val pcGeometry = readModGeometry(modZip)
        progress("Mencari data game...")
        val (archives, civic) = findGame()
        progress("Mengubah model ke format Xbox...")
        val model = M4Converter.convert(pcGeometry, civic)
        if (sha(model) != TESTED) throw IOException(
            "Hasil konversi beda dengan versi yang sudah dites di game. ZIP mod-nya mungkin versi lain."
        )
        // periksa semua arsip dulu sebelum menulis apa pun
        for (a in archives) {
            val target = File(overlay, a.name)
            if (target.exists() && !isOurs(target, a)) throw IOException("Sudah ada mod lain di $target, tidak ditimpa.")
        }
        for (a in archives) write(a, model, progress)
        "M4 Razor terpasang menggantikan Civic.\nTutup game sepenuhnya lalu buka lagi."
    }

    fun remove(progress: (String) -> Unit): String = synchronized(LOCK) {
        progress("Mencari data game...")
        var removed = 0
        for (a in findGame().first) {
            val target = File(overlay, a.name)
            if (!target.exists()) continue
            if (!isOurs(target, a)) throw IOException("$target bukan pasangan U2MM, tidak dihapus.")
            if (!target.delete()) throw IOException("Gagal menghapus $target")
            removed++
        }
        if (removed == 0) "Tidak ada mobil mod yang terpasang."
        else "Civic asli kembali.\nTutup game sepenuhnya lalu buka lagi."
    }

    private fun isOurs(target: File, a: Archive) =
        a.places.all { sha(read(target, it, SLOT_SIZE)) in KNOWN }

    private fun write(a: Archive, model: ByteArray, progress: (String) -> Unit) {
        val target = File(overlay, a.name)
        if (!overlay.isDirectory && !overlay.mkdirs()) throw IOException("Tidak bisa membuat $overlay")
        val temp = File(target.path + ".u2mm-tmp")
        try {
            if (target.exists()) {
                if (!target.renameTo(temp)) throw IOException("Tidak bisa mengubah $target")
            } else {
                if (overlay.usableSpace < a.length + 50_000_000) {
                    throw IOException("Memori HP kurang, butuh sekitar ${a.length / 1_000_000 + 50} MB")
                }
                copy(a, temp, progress)
            }
            RandomAccessFile(temp, "rw").use { out ->
                for (place in a.places) {
                    out.seek(place)
                    out.write(model)
                }
            }
            if (!temp.renameTo(target)) throw IOException("Gagal memasang ${a.name}")
        } finally {
            temp.delete()
        }
    }

    private fun copy(a: Archive, to: File, progress: (String) -> Unit) {
        RandomAccessFile(a.file, "r").use { source ->
            source.seek(a.start)
            to.outputStream().use { out ->
                val buffer = ByteArray(1 shl 20)
                var left = a.length
                var shown = -1L
                while (left > 0) {
                    val count = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (count < 0) throw IOException("File sumber terpotong")
                    out.write(buffer, 0, count)
                    left -= count
                    val percent = (a.length - left) * 100 / a.length
                    if (percent != shown) {
                        shown = percent
                        progress("Menyalin ${a.name}: $percent%")
                    }
                }
            }
        }
    }

    private fun readModGeometry(zip: InputStream): ByteArray {
        ZipInputStream(zip).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val name = entry.name.replace('\\', '/').uppercase()
                if (!entry.isDirectory && name.endsWith("M4RAZOR/GEOMETRY.BIN")) {
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(65536)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        if (out.size() > 32 * 1024 * 1024) throw IOException("GEOMETRY.BIN terlalu besar")
                    }
                    return out.toByteArray()
                }
            }
        }
        throw IOException("ZIP ini tidak berisi M4RAZOR/GEOMETRY.BIN")
    }

    // --- data game -------------------------------------------------------

    private fun findGame(): Pair<List<Archive>, ByteArray> {
        var reason = "tidak ada ISO atau folder berisi ZDIR.BIN"
        val skip = File(gameDir, "mods")
        for (root in searchRoots) {
            for (file in root.walkTopDown().onEnter { it != skip }.onFail { _, _ -> }) {
                if (!file.isFile) continue
                val folderSource = file.name.equals("ZDIR.BIN", ignoreCase = true)
                val isoSource = file.name.endsWith(".iso", ignoreCase = true) && file.length() > 1_000_000_000
                if (!folderSource && !isoSource) continue
                try {
                    return if (folderSource) fromFolder(file) else fromIso(file)
                } catch (e: Exception) {
                    reason = "${file.name}: ${e.message}"
                }
            }
        }
        throw IOException("Data game tidak ketemu ($reason)")
    }

    private fun fromFolder(zdir: File): Pair<List<Archive>, ByteArray> {
        val files = zdir.parentFile!!.listFiles().orEmpty().associateBy { it.name.uppercase() }
        return slots(zdir.readBytes()) { name ->
            val file = files[name] ?: throw IOException("$name tidak ada")
            Triple(file, 0L, file.length())
        }
    }

    private fun fromIso(iso: File): Pair<List<Archive>, ByteArray> {
        val entries = HashMap<String, Pair<Long, Long>>() // nama -> posisi, ukuran
        RandomAccessFile(iso, "r").use { f ->
            val base = findPartition(f)
            val root = le(read(f, base + 32 * 2048 + 20, 8))
            val top = directory(f, base, root.getInt(0).toUInt().toLong(), root.getInt(4))
            val game = top["NFSUNDER"] ?: throw IOException("tidak ada folder NFSUNDER")
            for ((name, e) in directory(f, base, (game.first - base) / 2048, game.second.toInt())) {
                entries[name] = e
            }
        }
        val zdir = entries["ZDIR.BIN"] ?: throw IOException("tidak ada ZDIR.BIN")
        return slots(read(iso, zdir.first, zdir.second.toInt())) { name ->
            val e = entries[name] ?: throw IOException("$name tidak ada")
            Triple(iso, e.first, e.second)
        }
    }

    private fun findPartition(f: RandomAccessFile): Long {
        val length = f.length()
        fun matches(base: Long) = base + 33 * 2048 <= length && read(f, base + 32 * 2048, MAGIC.size).contentEquals(MAGIC)
        PARTITIONS.firstOrNull { matches(it) }?.let { return it }
        // letak tak biasa: periksa setiap awal sektor
        val buffer = ByteArray(1 shl 20)
        var at = 0L
        while (at < length) {
            val count = minOf(buffer.size.toLong(), length - at).toInt()
            f.seek(at)
            f.readFully(buffer, 0, count)
            var sector = 0
            while (sector + MAGIC.size <= count) {
                if (MAGIC.indices.all { buffer[sector + it] == MAGIC[it] } && at + sector >= 32 * 2048) {
                    return at + sector - 32 * 2048
                }
                sector += 2048
            }
            at += count
        }
        throw IOException("bukan ISO Xbox")
    }

    /** Isi satu direktori XDVDFS: nama (huruf besar) -> posisi byte di ISO dan ukuran. */
    private fun directory(f: RandomAccessFile, base: Long, sector: Long, size: Int): Map<String, Pair<Long, Long>> {
        if (size <= 0 || size > 1 shl 24) throw IOException("direktori ISO rusak")
        val table = read(f, base + sector * 2048, size)
        val b = le(table)
        val result = HashMap<String, Pair<Long, Long>>()
        val pending = ArrayList<Int>().apply { add(0) }
        val seen = HashSet<Int>()
        while (pending.isNotEmpty()) {
            val at = pending.removeAt(pending.size - 1) * 4
            if (!seen.add(at) || at + 14 > table.size) continue
            val left = b.getShort(at).toInt() and 0xFFFF
            if (left == 0xFFFF) continue
            val right = b.getShort(at + 2).toInt() and 0xFFFF
            if (left != 0) pending.add(left)
            if (right != 0) pending.add(right)
            val nameLength = table[at + 13].toInt() and 0xFF
            if (at + 14 + nameLength > table.size) continue
            val name = String(table, at + 14, nameLength, Charsets.ISO_8859_1).uppercase()
            result[name] = Pair(
                base + b.getInt(at + 4).toUInt().toLong() * 2048,
                b.getInt(at + 8).toUInt().toLong()
            )
        }
        return result
    }

    /** Cari semua record ZDIR milik model Civic dan pastikan isinya persis yang sudah diteliti. */
    private fun slots(zdir: ByteArray, locate: (String) -> Triple<File, Long, Long>): Pair<List<Archive>, ByteArray> {
        val wanted = bStringHash("CARS\\CIVIC\\GEOMETRY.BIN")
        val b = le(zdir)
        val archives = LinkedHashMap<String, Archive>()
        var civic: ByteArray? = null
        for (r in 0 until zdir.size / 24) {
            if (b.getInt(r * 24) != wanted) continue
            val name = "ZZDATA${b.getInt(r * 24 + 4)}.BIN"
            val place = b.getInt(r * 24 + 8).toUInt().toLong() * 2048
            if (b.getInt(r * 24 + 16) != SLOT_SIZE) throw IOException("ukuran CIVIC beda")
            val (file, start, length) = locate(name)
            if (place + SLOT_SIZE > length) throw IOException("$name terpotong")
            val data = read(file, start + place, SLOT_SIZE)
            if (sha(data) != ORIGINAL) throw IOException("isi CIVIC beda dengan versi yang didukung")
            civic = data
            archives.getOrPut(name) { Archive(name, file, start, length, ArrayList()) }.places += place
        }
        return Pair(archives.values.toList(), civic ?: throw IOException("CIVIC tidak ada di ZDIR"))
    }

    private fun bStringHash(text: String): Int {
        var value = -1
        for (c in text) value = value * 33 + c.code
        return value
    }

    private fun le(data: ByteArray): ByteBuffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

    private fun read(f: RandomAccessFile, at: Long, size: Int): ByteArray {
        val data = ByteArray(size)
        f.seek(at)
        f.readFully(data)
        return data
    }

    private fun read(file: File, at: Long, size: Int) = RandomAccessFile(file, "r").use { read(it, at, size) }

    private fun sha(data: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private companion object {
        val LOCK = Any()
        const val SLOT_SIZE = 7_894_944
        val MAGIC = "MICROSOFT*XBOX*MEDIA".toByteArray(Charsets.US_ASCII)
        val PARTITIONS = longArrayOf(0L, 0x18300000L, 0xFD90000L, 0x2080000L)
        const val ORIGINAL = "dc776593742d93f983e093541e05a3f8b5508b257ddc7e1574de339c54a0f311"
        const val TESTED = "553883eb9d687e0860aac43c64b990e07fb61b014c53684260ba6660970a59be"
        // semua model yang pernah dipasang U2MM atau skrip tes, boleh diganti/dihapus
        val KNOWN = setOf(
            ORIGINAL, TESTED,
            "dd3fee5cf758caebf8571a4dd6537b5c271e94583555cff73230f3f381d0dec8",
            "abd6cf6fe5ca58d796e1bb684826ac78dacb9fb1dc6fea77ff57871bd737d761",
            "6b939c634737f3c4ace40e08c39602f6dbcbe578d5312aa29624df758fc13b44"
        )
    }
}
