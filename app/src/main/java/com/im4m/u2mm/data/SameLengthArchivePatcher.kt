package com.im4m.u2mm.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Creates a new archive copy and replaces byte sequences only inside a ZDIR file range.
 * The source ISO/archive is never opened for writing. Replacement lengths must match.
 */
class SameLengthArchivePatcher {
    data class Replacement(val original: ByteArray, val replacement: ByteArray) {
        init {
            require(original.isNotEmpty()) { "Pola pencarian tidak boleh kosong" }
            require(original.size == replacement.size) {
                "Panjang byte pengganti harus sama dengan teks asli"
            }
        }
    }

    data class Result(val output: File, val replacements: Int)

    @Throws(IOException::class)
    fun patch(
        sourceArchive: File,
        outputArchive: File,
        targetOffset: Long,
        targetLength: Long,
        replacements: List<Replacement>
    ): Result {
        if (!sourceArchive.isFile || !sourceArchive.canRead()) {
            throw IOException("Arsip sumber tidak dapat dibaca")
        }
        if (sourceArchive.canonicalFile == outputArchive.canonicalFile) {
            throw IOException("Arsip sumber tidak boleh ditimpa")
        }
        if (targetOffset < 0L || targetLength <= 0L ||
            targetOffset > sourceArchive.length() ||
            targetLength > sourceArchive.length() - targetOffset) {
            throw IOException("Rentang file target berada di luar arsip")
        }
        if (replacements.isEmpty()) throw IOException("Tidak ada perubahan yang diminta")

        val parent = outputArchive.absoluteFile.parentFile
            ?: throw IOException("Folder output tidak valid")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Tidak bisa membuat folder output")
        val temp = File(parent, outputArchive.name + ".u2mm-tmp")
        if (temp.exists() && !temp.delete()) throw IOException("Tidak bisa membersihkan file sementara")

        var totalReplacements = 0
        try {
            sourceArchive.inputStream().use { input ->
                temp.outputStream().use { output -> input.copyTo(output, 1024 * 1024) }
            }

            RandomAccessFile(temp, "rw").use { output ->
                val range = ByteArray(targetLength.toIntChecked())
                output.seek(targetOffset)
                output.readFully(range)

                for (rule in replacements) {
                    var index = 0
                    while (index <= range.size - rule.original.size) {
                        var match = true
                        for (j in rule.original.indices) {
                            if (range[index + j] != rule.original[j]) {
                                match = false
                                break
                            }
                        }
                        if (match) {
                            rule.replacement.copyInto(range, index)
                            totalReplacements++
                            index += rule.original.size
                        } else {
                            index++
                        }
                    }
                }

                if (totalReplacements == 0) throw IOException("Pola teks tidak ditemukan; output dibatalkan")
                output.seek(targetOffset)
                output.write(range)
                output.fd.sync()
            }

            if (outputArchive.exists() && !outputArchive.delete()) {
                throw IOException("Tidak bisa mengganti arsip output")
            }
            if (!temp.renameTo(outputArchive)) throw IOException("Gagal memindahkan arsip hasil")
            return Result(outputArchive, totalReplacements)
        } catch (error: Exception) {
            temp.delete()
            if (error is IOException) throw error
            throw IOException("Patch arsip gagal: ${error.message}", error)
        }
    }

    private fun Long.toIntChecked(): Int {
        if (this > Int.MAX_VALUE.toLong()) {
            throw IOException("Rentang file terlalu besar untuk patch satu tahap")
        }
        return toInt()
    }
}
