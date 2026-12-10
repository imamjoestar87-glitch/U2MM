package com.im4m.u2mm

import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.im4m.u2mm.data.GameDirectoryResolver
import com.im4m.u2mm.data.ModController
import com.im4m.u2mm.data.ModRepository
import com.im4m.u2mm.data.Nfsu2ArchiveModEngine
import com.im4m.u2mm.data.SameLengthArchivePatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID

@Composable
fun ArchivePatchCard(
    gameFolder: String?,
    storageAllowed: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isoUri by remember { mutableStateOf<Uri?>(null) }
    var isoName by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("ISO dibaca langsung; tidak disalin penuh ke penyimpanan internal.") }

    val isoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            isoUri = uri
            isoName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                ?: "Xbox ISO"
            status = "ISO dipilih: ${isoName}"
        }
    }

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = PanelColor),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(Modifier.fillMaxWidth().then(Modifier), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.fillMaxWidth().then(Modifier).let { it }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ARCHIVE PATCH TEST", color = NeonGreen, fontSize = 12.sp)
                Text("Career → U2MODS", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text("Uji baca XDVDFS, ZDIR, dan patch arsip ZZDATA dari ISO Xbox.", color = MutedText, fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = { isoPicker.launch(arrayOf("application/octet-stream", "application/x-iso9660-image", "*/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                androidx.compose.material3.Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (isoName == null) "Pilih ISO Xbox" else "Ganti ISO: ${isoName}")
            }
            Button(
                onClick = {
                    val selectedIso = isoUri
                    val selectedGame = gameFolder
                    if (selectedIso == null || selectedGame.isNullOrBlank()) {
                        status = "Pilih ISO dan folder Underground2 terlebih dahulu."
                        return@Button
                    }
                    if (!storageAllowed) {
                        status = "Izinkan akses file di Home sebelum memasang hasil patch."
                        return@Button
                    }
                    scope.launch {
                        busy = true
                        status = "Membaca ISO dan membuat arsip hasil patch..."
                        try {
                            val resultText = withContext(Dispatchers.IO) {
                                val gameDir = GameDirectoryResolver.resolve(Uri.parse(selectedGame))
                                val library = File(context.filesDir, "mods").apply { mkdirs() }
                                val token = "archive-test-${UUID.randomUUID()}"
                                val workDir = File(library, token)
                                val openIso = {
                                    val descriptor = context.contentResolver.openFileDescriptor(selectedIso, "r")
                                        ?: throw IOException("Tidak bisa membuka ISO yang dipilih")
                                    object : RandomAccessFile(descriptor.fileDescriptor, "r") {
                                        override fun close() {
                                            try { super.close() } finally { descriptor.close() }
                                        }
                                    }
                                }
                                val patch = Nfsu2ArchiveModEngine(openIso, gameDir, workDir).patchFile(
                                    "LANGUAGES\\\\ENGLISH.BIN",
                                    listOf(
                                        SameLengthArchivePatcher.Replacement(
                                            "Career".toByteArray(Charsets.US_ASCII),
                                            "U2MODS".toByteArray(Charsets.US_ASCII)
                                        ),
                                        SameLengthArchivePatcher.Replacement(
                                            "CAREER".toByteArray(Charsets.US_ASCII),
                                            "U2MODS".toByteArray(Charsets.US_ASCII)
                                        )
                                    )
                                )
                                val repository = ModRepository(context)
                                val mod = repository.addMod("Career → U2MODS (Archive Test)", token)
                                try {
                                    val controller = ModController(
                                        gameDir,
                                        library,
                                        repository::getMods,
                                        repository::setEnabled,
                                        repository::deleteMod
                                    )
                                    val installed = controller.setEnabled(mod, true)
                                    "${patch.replacements} penggantian teks ditemukan. ${patch.archiveName} berhasil dipasang sebagai mod uji. $installed"
                                } catch (error: Exception) {
                                    repository.deleteMod(mod.id)
                                    workDir.deleteRecursively()
                                    throw error
                                }
                            }
                            status = resultText
                        } catch (error: Exception) {
                            status = error.message ?: "Patch gagal."
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && isoUri != null && gameFolder != null && storageAllowed,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = Color.Black)
            ) {
                if (busy) CircularProgressIndicator(modifier = Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                else androidx.compose.material3.Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (busy) "Memproses ISO..." else "Jalankan Career → U2MODS")
            }
            Text(status, color = MutedText, fontSize = 11.sp)
            if (!storageAllowed) {
                Text("Akses file belum diizinkan. Aktifkan dari kartu Game Status di Home.", color = MutedText, fontSize = 11.sp)
            }
        }
    }
}
