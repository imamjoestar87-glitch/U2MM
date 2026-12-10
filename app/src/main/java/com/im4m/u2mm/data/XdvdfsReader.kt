package com.im4m.u2mm.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Read-only reader for the XDVDFS filesystem used by Xbox ISO images.
 * All offsets returned by this class are absolute byte offsets in the ISO.
 */
class XdvdfsReader(private val openIso: () -> RandomAccessFile) {
    constructor(iso: File) : this({ RandomAccessFile(iso, "r") })
    data class DiscEntry(
        val path: String,
        val offset: Long,
        val size: Long,
        val isDirectory: Boolean
    )

    data class DiscLayout(
        val partitionOffset: Long,
        val rootSector: Long,
        val rootSize: Long
    )

    companion object {
        private val MAGIC = "MICROSOFT*XBOX*MEDIA".toByteArray(Charsets.US_ASCII)
        private const val SECTOR_SIZE = 2048L
        private val PARTITIONS = longArrayOf(0L, 0x18300000L, 0xFD90000L, 0x2080000L)
        private const val MAX_DIRECTORY_BYTES = 64L * 1024L * 1024L
        private const val MAX_ENTRIES = 250_000
    }

    @Throws(IOException::class)
    fun readLayout(): DiscLayout = openIso().use { file ->
        val length = file.length()
        for (base in PARTITIONS) {
            val descriptorOffset = base + 32L * SECTOR_SIZE
            if (descriptorOffset + 28L > length) continue
            file.seek(descriptorOffset)
            val magic = ByteArray(MAGIC.size)
            file.readFully(magic)
            if (!magic.contentEquals(MAGIC)) continue

            val rootSector = readUInt32(file)
            val rootSize = readUInt32(file)
            if (rootSize <= 0L || rootSize > MAX_DIRECTORY_BYTES) {
                throw IOException("Ukuran root XDVDFS tidak valid: $rootSize")
            }
            val rootOffset = base + rootSector * SECTOR_SIZE
            if (rootOffset < base || rootOffset + rootSize > length) {
                throw IOException("Root XDVDFS berada di luar ISO")
            }
            return@use DiscLayout(base, rootSector, rootSize)
        }
        throw IOException("Filesystem XDVDFS tidak ditemukan; pastikan ISO Xbox yang benar")
    }

    @Throws(IOException::class)
    fun listEntries(): List<DiscEntry> = openIso().use { file ->
        val layout = readLayout()
        val result = ArrayList<DiscEntry>()
        val visitedDirectories = HashSet<String>()

        fun walk(sector: Long, size: Long, prefix: String, depth: Int) {
            if (depth > 64) throw IOException("Struktur direktori XDVDFS terlalu dalam")
            if (size <= 0L || size > MAX_DIRECTORY_BYTES) {
                throw IOException("Ukuran tabel direktori tidak valid")
            }
            val directoryKey = "$sector:$size:$prefix"
            if (!visitedDirectories.add(directoryKey)) return

            val absolute = layout.partitionOffset + sector * SECTOR_SIZE
            if (absolute < layout.partitionOffset || absolute + size > file.length()) {
                throw IOException("Tabel direktori berada di luar ISO")
            }
            val table = ByteArray(size.toInt())
            file.seek(absolute)
            file.readFully(table)

            val pending = ArrayDeque<Int>()
            val seenNodes = HashSet<Int>()
            pending.add(0)

            while (pending.isNotEmpty()) {
                val nodeOffset = pending.removeLast() * 4
                if (!seenNodes.add(nodeOffset)) continue
                if (nodeOffset < 0 || nodeOffset + 14 > table.size) continue

                val left = u16(table, nodeOffset)
                val right = u16(table, nodeOffset + 2)
                val startSector = u32(table, nodeOffset + 4)
                val entrySize = u32(table, nodeOffset + 8)
                val attributes = table[nodeOffset + 12].toInt() and 0xFF
                val nameLength = table[nodeOffset + 13].toInt() and 0xFF
                if (nameLength == 0 || nodeOffset + 14 + nameLength > table.size) continue

                if (left != 0xFFFF) pending.add(left)
                if (right != 0xFFFF) pending.add(right)

                val name = String(table, nodeOffset + 14, nameLength, Charsets.ISO_8859_1)
                if (name.isBlank() || name == "." || name == ".." ||
                    name.contains('/') || name.contains('\\')) continue

                val path = if (prefix.isEmpty()) name else "$prefix/$name"
                val isDirectory = attributes and 0x10 != 0
                if (isDirectory) {
                    result.add(DiscEntry(path, -1L, entrySize, true))
                    if (entrySize > 0L) walk(startSector, entrySize, path, depth + 1)
                } else {
                    val offset = layout.partitionOffset + startSector * SECTOR_SIZE
                    if (offset < layout.partitionOffset || offset + entrySize > file.length()) {
                        throw IOException("File $path berada di luar ISO")
                    }
                    result.add(DiscEntry(path, offset, entrySize, false))
                }

                if (result.size > MAX_ENTRIES) throw IOException("Terlalu banyak entri XDVDFS")
            }
        }

        walk(layout.rootSector, layout.rootSize, "", 0)
        result
    }

    @Throws(IOException::class)
    fun findFile(path: String): DiscEntry {
        val normalized = normalizeDiscPath(path)
        return listEntries().firstOrNull {
            !it.isDirectory && it.path.equals(normalized, ignoreCase = true)
        } ?: throw IOException("File tidak ditemukan di ISO: $normalized")
    }

    private fun normalizeDiscPath(path: String): String {
        val normalized = path.replace('\\', '/').trim('/')
        if (normalized.isBlank() || normalized.split('/').any { it == "." || it == ".." }) {
            throw IOException("Path disc tidak valid")
        }
        return normalized
    }

    private fun readUInt32(file: RandomAccessFile): Long {
        val b = ByteArray(4)
        file.readFully(b)
        return u32(b, 0)
    }

    private fun u16(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, p: Int): Long =
        (b[p].toLong() and 0xFF) or
            ((b[p + 1].toLong() and 0xFF) shl 8) or
            ((b[p + 2].toLong() and 0xFF) shl 16) or
            ((b[p + 3].toLong() and 0xFF) shl 24)
}
