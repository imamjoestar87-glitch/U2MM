package com.im4m.u2mm.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Bridges the read-only Xbox ISO reader, NFSU2 ZDIR index and safe archive patcher.
 * Output is staged in the app work directory under generated-mod/NFSUNDER.
 * The ISO and the live game overlay are never written by this engine.
 */
class Nfsu2ArchiveModEngine(
    private val openIso: () -> RandomAccessFile,
    private val gameDirectory: File,
    private val workDirectory: File
) {
    constructor(isoFile: File, gameDirectory: File, workDirectory: File) :
        this({ RandomAccessFile(isoFile, "r") }, gameDirectory, workDirectory)
    data class PatchResult(
        val discPath: String,
        val archiveName: String,
        val replacements: Int,
        val outputFile: File
    )

    @Throws(IOException::class)
    fun patchFile(
        discPath: String,
        replacements: List<SameLengthArchivePatcher.Replacement>
    ): PatchResult {
        try { openIso().use { if (it.length() <= 0L) throw IOException("ISO game kosong") } }
        catch (error: Exception) { if (error is IOException) throw error else throw IOException("ISO game tidak bisa dibaca", error) }
        if (!gameDirectory.isDirectory) throw IOException("Folder Underground2 belum dipilih")
        if (replacements.isEmpty()) throw IOException("Tidak ada perubahan yang diminta")

        val normalizedPath = discPath.replace('/', '\\').trim('\\')
        if (normalizedPath.isBlank() || normalizedPath.split('\\').any { it.isBlank() || it == "." || it == ".." }) {
            throw IOException("Path file disc tidak valid")
        }

        if (!workDirectory.exists() && !workDirectory.mkdirs()) {
            throw IOException("Tidak bisa membuat folder kerja")
        }

        val reader = XdvdfsReader(openIso)
        val zdirEntry = reader.findFile("NFSUNDER/ZDIR.BIN")
        val zdirFile = File(workDirectory, "ZDIR.BIN")
        copyIsoRange(zdirEntry.offset, zdirEntry.size, zdirFile)

        val record = ZdirReader(zdirFile).find(normalizedPath)
        if (record.archiveIndex > 9L) throw IOException("Nomor arsip ZZDATA tidak dikenal")
        val archiveName = "ZZDATA${record.archiveIndex}.BIN"
        val archivePath = "NFSUNDER/$archiveName"
        val archiveEntry = reader.findFile(archivePath)

        val byteOffset = record.archiveSector * 2048L
        if (record.size <= 0L || byteOffset < 0L ||
            byteOffset > archiveEntry.size || record.size > archiveEntry.size - byteOffset) {
            throw IOException("Rentang file di dalam $archiveName tidak valid")
        }

        val sourceCopy = File(workDirectory, "source-$archiveName")
        copyIsoRange(archiveEntry.offset, archiveEntry.size, sourceCopy)

        val outputDirectory = File(workDirectory, "generated-mod/NFSUNDER")
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            throw IOException("Tidak bisa membuat folder overlay NFSUNDER")
        }
        val output = File(outputDirectory, archiveName)
        if (output.exists()) {
            throw IOException("$archiveName sudah ada di staging. Pindahkan atau hapus hasil sebelumnya terlebih dahulu.")
        }

        val result = SameLengthArchivePatcher().patch(
            sourceArchive = sourceCopy,
            outputArchive = output,
            targetOffset = byteOffset,
            targetLength = record.size,
            replacements = replacements
        )
        return PatchResult(normalizedPath, archiveName, result.replacements, result.output)
    }

    private fun copyIsoRange(offset: Long, length: Long, destination: File) {
        if (offset < 0L || length <= 0L) throw IOException("Rentang ISO tidak valid")
        val parent = destination.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Tidak bisa membuat folder kerja")
        }
        val temp = File(destination.parentFile, destination.name + ".tmp")
        try {
            openIso().use { input ->
                if (offset > input.length() || length > input.length() - offset) {
                    throw IOException("Data yang diminta berada di luar ISO")
                }
                input.seek(offset)
                temp.outputStream().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var remaining = length
                    while (remaining > 0L) {
                        val amount = minOf(buffer.size.toLong(), remaining).toInt()
                        val count = input.read(buffer, 0, amount)
                        if (count <= 0) throw IOException("ISO terpotong saat dibaca")
                        output.write(buffer, 0, count)
                        remaining -= count.toLong()
                    }
                }
            }
            if (destination.exists() && !destination.delete()) throw IOException("Tidak bisa mengganti file kerja")
            if (!temp.renameTo(destination)) throw IOException("Gagal menyimpan file kerja")
        } catch (error: Exception) {
            temp.delete()
            if (error is IOException) throw error
            throw IOException("Gagal menyalin data ISO: ${error.message}", error)
        }
    }
}
