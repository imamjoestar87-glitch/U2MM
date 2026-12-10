package com.im4m.u2mm.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Reads the verified 24-byte little-endian NFS Underground 2 ZDIR records. */
class ZdirReader(private val zdir: File) {
    data class Record(
        val hash: Long,
        val archiveIndex: Long,
        val archiveSector: Long,
        val globalSector: Long,
        val size: Long,
        val checksum: Long
    )

    companion object {
        const val RECORD_SIZE = 24L
        private const val MAX_RECORDS = 2_000_000L
    }

    @Throws(IOException::class)
    fun find(path: String): Record {
        val wanted = bStringHash(normalizePath(path))
        RandomAccessFile(zdir, "r").use { file ->
            val count = file.length() / RECORD_SIZE
            if (file.length() % RECORD_SIZE != 0L || count == 0L || count > MAX_RECORDS) {
                throw IOException("ZDIR.BIN memiliki ukuran atau jumlah record tidak valid")
            }

            // File yang sudah dianalisis memiliki record terurut berdasarkan hash.
            var low = 0L
            var high = count - 1L
            while (low <= high) {
                val mid = low + (high - low) / 2L
                file.seek(mid * RECORD_SIZE)
                val hash = readUInt32(file)
                when {
                    hash < wanted -> low = mid + 1L
                    hash > wanted -> high = mid - 1L
                    else -> {
                        file.seek(mid * RECORD_SIZE)
                        val record = Record(
                            hash = readUInt32(file),
                            archiveIndex = readUInt32(file),
                            archiveSector = readUInt32(file),
                            globalSector = readUInt32(file),
                            size = readUInt32(file),
                            checksum = readUInt32(file)
                        )
                        return record
                    }
                }
            }
        }
        throw IOException("Path tidak ditemukan di ZDIR: $path")
    }

    fun bStringHash(path: String): Long {
        var value = 0xFFFFFFFFL
        for (byte in path.toByteArray(Charsets.UTF_8)) {
            value = (value * 33L + (byte.toLong() and 0xFFL)) and 0xFFFFFFFFL
        }
        return value
    }

    private fun normalizePath(path: String): String {
        val normalized = path.replace('/', '\\').trim('\\').uppercase()
        if (normalized.isBlank() || normalized.split('\\').any { it.isBlank() || it == "." || it == ".." }) {
            throw IOException("Path ZDIR tidak valid")
        }
        return normalized
    }

    private fun readUInt32(file: RandomAccessFile): Long {
        val b = ByteArray(4)
        file.readFully(b)
        return (b[0].toLong() and 0xFF) or
            ((b[1].toLong() and 0xFF) shl 8) or
            ((b[2].toLong() and 0xFF) shl 16) or
            ((b[3].toLong() and 0xFF) shl 24)
    }
}
