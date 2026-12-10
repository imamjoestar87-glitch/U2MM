package com.im4m.u2mm.data

import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException

/** Resolves a local Android Storage Access Framework tree URI to a real directory. */
object GameDirectoryResolver {
    @Throws(IOException::class)
    fun resolve(treeUri: Uri): File {
        val documentId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (error: Exception) {
            throw IOException("Folder harus dipilih dari penyimpanan lokal Android", error)
        }

        val separator = documentId.indexOf(':')
        if (separator <= 0 || separator == documentId.lastIndex) {
            throw IOException("Lokasi folder game tidak dikenali")
        }

        val volume = documentId.substring(0, separator)
        val relative = documentId.substring(separator + 1)
        val segments = relative.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) {
            throw IOException("Path folder game tidak valid")
        }
        if (!segments.last().equals("Underground2", ignoreCase = true)) {
            throw IOException("Pilih folder Underground2 milik game")
        }

        val volumeRoot = if (volume.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory()
        } else {
            File("/storage", volume)
        }
        val directory = segments.fold(volumeRoot) { parent, child -> File(parent, child) }.canonicalFile
        val root = volumeRoot.canonicalFile
        if (directory != root && !directory.path.startsWith(root.path + File.separator)) {
            throw IOException("Path folder game keluar dari penyimpanan")
        }
        if (!directory.isDirectory) throw IOException("Folder Underground2 tidak ditemukan")
        return directory
    }
}
