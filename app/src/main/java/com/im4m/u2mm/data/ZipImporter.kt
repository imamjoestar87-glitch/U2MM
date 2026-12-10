
package com.im4m.u2mm.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipInputStream

class ZipImporter(context: Context) {

    private val appContext = context.applicationContext

    private val modsDirectory = File(
        appContext.filesDir,
        "mods"
    ).apply {
        if (!exists()) mkdirs()
    }

    companion object {
        private const val MAX_FILES = 2000
        private const val MAX_TOTAL_SIZE = 500L * 1024L * 1024L
        private const val BUFFER_SIZE = 8192
    }

    fun importZip(uri: Uri): ModItem {
        val id = UUID.randomUUID().toString()
        val directoryName = "mod_$id"
        val destination = File(modsDirectory, directoryName)

        var extractedFiles = 0
        var totalBytes = 0L

        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("Cannot open ZIP file")

            input.use { stream ->
                ZipInputStream(stream).use { zip ->
                    var entry = zip.nextEntry

                    while (entry != null) {
                        if (++extractedFiles > MAX_FILES) {
                            throw IOException("Too many files in ZIP")
                        }

                        val name = entry.name.replace('\\', '/')

                        if (
                            name.startsWith("/") ||
                            name.removeSuffix("/").split("/").any {
                                it == ".." || it.isEmpty()
                            }
                        ) {
                            throw IOException("Unsafe ZIP entry")
                        }

                        val outputFile = File(destination, name)
                            .canonicalFile

                        if (
                            !outputFile.path.startsWith(
                                destination.canonicalPath + File.separator
                            )
                        ) {
                            throw IOException("Invalid ZIP path")
                        }

                        if (entry.isDirectory) {
                            if (!outputFile.mkdirs() && !outputFile.isDirectory) {
                                throw IOException("Cannot create directory")
                            }
                        } else {
                            outputFile.parentFile?.let {
                                if (!it.exists() && !it.mkdirs()) {
                                    throw IOException("Cannot create directory")
                                }
                            }

                            outputFile.outputStream().use { output ->
                                val buffer = ByteArray(BUFFER_SIZE)

                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count == -1) break

                                    totalBytes += count

                                    if (totalBytes > MAX_TOTAL_SIZE) {
                                        throw IOException("ZIP exceeds 500 MB limit")
                                    }

                                    output.write(buffer, 0, count)
                                }
                            }
                        }

                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }

            val displayName = "Imported Mod"

            return ModItem(
                id = id,
                name = displayName,
                directoryName = directoryName
            )

        } catch (error: Exception) {
            destination.deleteRecursively()
            throw IOException(
                "Import failed: ${error.message}",
                error
            )
        }
    }
}
