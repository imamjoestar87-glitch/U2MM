
package com.u2mm.manager.data

import android.content.Context
import android.net.Uri
import java.io.IOException
import java.util.zip.ZipInputStream

data class ModAnalysis(
    val entries: List<String>,
    val installerScripts: List<String>,
    val binaryFiles: List<String>,
    val textureFiles: List<String>,
    val soundFiles: List<String>,
    val configFiles: List<String>,
    val requiresUnlimiter: Boolean,
    val isPcMod: Boolean
)

class ModAnalyzer(context: Context) {

    private val appContext = context.applicationContext

    companion object {
        private const val MAX_ENTRIES = 2000
        private const val MAX_TOTAL_SIZE = 500L * 1024L * 1024L
        private const val BUFFER_SIZE = 8192
    }

    fun analyzeZip(uri: Uri): ModAnalysis {
        val entries = mutableListOf<String>()
        val scripts = mutableListOf<String>()
        val binaries = mutableListOf<String>()
        val textures = mutableListOf<String>()
        val sounds = mutableListOf<String>()
        val configs = mutableListOf<String>()

        var totalBytes = 0L

        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Cannot open ZIP")

        input.use { stream ->
            ZipInputStream(stream).use { zip ->

                var entry = zip.nextEntry

                while (entry != null) {
                    if (entries.size >= MAX_ENTRIES) {
                        throw IOException("Too many ZIP entries")
                    }

                    val name = entry.name.replace('\\', '/')
                    val normalized = name.trimEnd('/')

                    if (
                        normalized.isBlank() ||
                        normalized.startsWith("/") ||
                        normalized.split("/").any {
                            it == ".." || it == "." || it.isEmpty()
                        } ||
                        Regex("^[A-Za-z]:").containsMatchIn(normalized)
                    ) {
                        throw IOException("Unsafe ZIP entry")
                    }

                    if (!entry.isDirectory) {
                        entries.add(normalized)

                        val lower = normalized.lowercase()

                        when {
                            lower.endsWith(".end") -> scripts.add(normalized)
                            lower.endsWith(".bin") -> binaries.add(normalized)
                            lower.endsWith(".dds") -> textures.add(normalized)
                            lower.endsWith(".gin") -> sounds.add(normalized)
                            lower.endsWith(".ini") -> configs.add(normalized)
                        }

                        val buffer = ByteArray(BUFFER_SIZE)

                        while (true) {
                            val count = zip.read(buffer)
                            if (count == -1) break

                            totalBytes += count

                            if (totalBytes > MAX_TOTAL_SIZE) {
                                throw IOException("ZIP exceeds 500 MB limit")
                            }
                        }
                    }

                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }

        val allNames = entries.joinToString(" ")
            .lowercase()

        val requiresUnlimiter =
            allNames.contains("unlimiter") ||
            allNames.contains("unlimiterdata")

        val isPcMod =
            scripts.isNotEmpty() ||
            allNames.contains("cartoolkit") ||
            allNames.contains("carsounddata")

        return ModAnalysis(
            entries = entries,
            installerScripts = scripts,
            binaryFiles = binaries,
            textureFiles = textures,
            soundFiles = sounds,
            configFiles = configs,
            requiresUnlimiter = requiresUnlimiter,
            isPcMod = isPcMod
        )
    }
}
