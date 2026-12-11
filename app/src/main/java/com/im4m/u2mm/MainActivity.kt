
package com.im4m.u2mm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.im4m.u2mm.data.CarInstaller
import com.im4m.u2mm.data.ModAnalysis
import com.im4m.u2mm.data.ModAnalyzer
import com.im4m.u2mm.data.ModController
import com.im4m.u2mm.data.ModInstaller
import com.im4m.u2mm.data.ModItem
import com.im4m.u2mm.data.ModRepository
import com.im4m.u2mm.data.ZipImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val DarkBackground = Color(0xFF101310)
private val PanelColor = Color(0xFF1B211C)
private val NeonGreen = Color(0xFF9DFF57)
private val MutedText = Color(0xFF9AA49A)

class MainActivity : ComponentActivity() {
    private var storageAllowed by mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        storageAllowed = hasStorageAccess()
    }

    private fun hasStorageAccess() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } else {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?.removeSuffix(".zip")
            ?.takeIf { it.isNotBlank() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("u2mm_settings", MODE_PRIVATE)
        val repository = ModRepository(this)
        val importer = ZipImporter(this)
        val analyzer = ModAnalyzer(this)
        val library = File(filesDir, "mods")
        // path tetap yang dibaca game
        val gameDir = File(Environment.getExternalStorageDirectory(), "Underground2")
        val installer = ModInstaller(gameDir)
        val cars = CarInstaller(gameDir, listOf(Environment.getExternalStorageDirectory()))
        val controller = ModController(
            gameDir, library, repository::getMods, repository::setEnabled, repository::deleteMod
        )

        setContent {
            var gameFolder by remember {
                mutableStateOf(prefs.getString("game_folder", null))
            }

            val scope = rememberCoroutineScope()

            val folderPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree()
            ) { uri ->
                if (uri != null) {
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                        gameFolder = uri.toString()
                        prefs.edit().putString("game_folder", uri.toString()).apply()
                    } catch (_: SecurityException) {
                        gameFolder = null
                    }
                }
            }

            var mods by remember { mutableStateOf(repository.getMods()) }
            var importing by remember { mutableStateOf(false) }
            var message by remember { mutableStateOf<String?>(null) }

            val zipPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    scope.launch {
                        importing = true
                        message = null
                        try {
                            message = withContext(Dispatchers.IO) {
                                // laporan gagal tidak boleh menggagalkan impor
                                val report = runCatching { analyzer.analyzeZip(uri) }.getOrNull()
                                val mod = importer.importZip(uri)
                                repository.addMod(
                                    runCatching { displayName(uri) }.getOrNull() ?: mod.name,
                                    mod.directoryName
                                )
                                importReport(
                                    report,
                                    installer.supports(File(library, mod.directoryName))
                                )
                            }
                            mods = repository.getMods()
                        } catch (e: Exception) {
                            message = e.message ?: "Import gagal."
                        } finally {
                            importing = false
                        }
                    }
                }
            }

            // satu perubahan ke folder game pada satu waktu
            fun change(action: () -> String) {
                if (importing) return
                scope.launch {
                    importing = true
                    message = try {
                        withContext(Dispatchers.IO) { action() }
                    } catch (e: Exception) {
                        e.message ?: "Gagal."
                    }
                    mods = repository.getMods()
                    importing = false
                }
            }

            val carPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    change {
                        contentResolver.openInputStream(uri)?.use { zip ->
                            cars.install(zip) { message = it }
                        } ?: "ZIP tidak bisa dibuka."
                    }
                }
            }

            val supported = remember(mods) {
                mods.filter { installer.supports(File(library, it.directoryName)) }
                    .map { it.id }.toSet()
            }

            U2MMTheme {
                DashboardScreen(
                    gameFolder = gameFolder,
                    mods = mods,
                    importing = importing,
                    message = message,
                    onDismissMessage = { message = null },
                    onSelectFolder = { folderPicker.launch(null) },
                    onImportZip = {
                        zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                    },
                    onToggleMod = { mod, enabled ->
                        if (!storageAllowed) {
                            message = "Izinkan akses file dulu di tab Home."
                        } else {
                            change { controller.setEnabled(mod, enabled) }
                        }
                    },
                    onDeleteMod = { mod ->
                        if (mod.enabled && !storageAllowed) {
                            message = "Izinkan akses file dulu supaya mod bisa dilepas dari game."
                        } else {
                            change { controller.delete(mod) }
                        }
                    },
                    supported = supported,
                    onInstallCar = {
                        if (!storageAllowed) {
                            message = "Izinkan akses file dulu di tab Home."
                        } else {
                            carPicker.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                        }
                    },
                    onRemoveCar = {
                        if (!storageAllowed) {
                            message = "Izinkan akses file dulu di tab Home."
                        } else {
                            change { cars.remove { message = it } }
                        }
                    },
                    storageAllowed = storageAllowed,
                    onRequestStorage = ::requestStorageAccess
                )
            }
        }
    }
}

@Composable
fun U2MMTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = NeonGreen,
            background = DarkBackground,
            surface = PanelColor,
            onPrimary = Color.Black,
            onBackground = Color.White,
            onSurface = Color.White
        ),
        content = content
    )
}

@Composable
fun DashboardScreen(
    gameFolder: String?,
    mods: List<ModItem>,
    importing: Boolean,
    message: String?,
    onDismissMessage: () -> Unit,
    onSelectFolder: () -> Unit,
    onImportZip: () -> Unit,
    onToggleMod: (ModItem, Boolean) -> Unit,
    onDeleteMod: (ModItem) -> Unit,
    supported: Set<String>,
    onInstallCar: () -> Unit,
    onRemoveCar: () -> Unit,
    storageAllowed: Boolean,
    onRequestStorage: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = DarkBackground,
        bottomBar = {
            NavigationBar(containerColor = PanelColor) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Home, null) },
                    label = { Text("Home") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Extension, null) },
                    label = { Text("Mods") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, null) },
                    label = { Text("Settings") }
                )
            }
        }
    ) { padding ->
        when (selectedTab) {
            0 -> HomeScreen(
                gameFolder,
                mods.size,
                mods.count { it.enabled },
                onSelectFolder,
                storageAllowed,
                onRequestStorage,
                Modifier.padding(padding)
            )
            1 -> ModLibraryScreen(
                mods,
                importing,
                message,
                onDismissMessage,
                onImportZip,
                onToggleMod,
                onDeleteMod,
                supported,
                onInstallCar,
                onRemoveCar,
                Modifier.padding(padding)
            )
            2 -> PlaceholderScreen(
                "Settings",
                "U2MM configuration and preferences.",
                Modifier.padding(padding)
            )
        }
    }
}

@Composable
fun HomeScreen(
    gameFolder: String?,
    modCount: Int,
    enabledCount: Int,
    onSelectFolder: () -> Unit,
    storageAllowed: Boolean,
    onRequestStorage: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Text(
                "U2MM",
                color = NeonGreen,
                fontSize = 32.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                "UNDERGROUND 2 MOD MANAGER",
                color = MutedText,
                fontSize = 11.sp,
                letterSpacing = 2.sp
            )
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PanelColor),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("GAME STATUS", color = MutedText, fontSize = 12.sp)
                    Text(
                        "Need for Speed Underground 2",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        if (gameFolder != null) "Folder selected" else "Game folder not selected",
                        color = MutedText
                    )
                    Button(
                        onClick = onSelectFolder,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonGreen,
                            contentColor = Color.Black
                        )
                    ) {
                        Icon(Icons.Default.FolderOpen, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Select Game Folder")
                    }
                    Text(
                        if (storageAllowed) "Akses file diizinkan. Mod dipasang ke Underground2/mods."
                        else "Mod belum bisa dipasang: akses file belum diizinkan.",
                        color = if (storageAllowed) NeonGreen else MutedText,
                        fontSize = 11.sp
                    )
                    if (!storageAllowed) {
                        OutlinedButton(onClick = onRequestStorage, modifier = Modifier.fillMaxWidth()) {
                            Text("Izinkan Akses File")
                        }
                    }
                }
            }
        }
        item {
            Text("QUICK OVERVIEW", color = MutedText, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OverviewCard("Installed Mods", modCount.toString(), Modifier.weight(1f))
                OverviewCard("Enabled Mods", enabledCount.toString(), Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun OverviewCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = PanelColor),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(value, color = NeonGreen, fontSize = 28.sp, fontWeight = FontWeight.Black)
            Text(title, color = MutedText, fontSize = 11.sp)
        }
    }
}

@Composable
fun ModLibraryScreen(
    mods: List<ModItem>,
    importing: Boolean,
    message: String?,
    onDismissMessage: () -> Unit,
    onImportZip: () -> Unit,
    onToggleMod: (ModItem, Boolean) -> Unit,
    onDeleteMod: (ModItem) -> Unit,
    supported: Set<String>,
    onInstallCar: () -> Unit,
    onRemoveCar: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("MOD LIBRARY", color = NeonGreen, fontSize = 25.sp, fontWeight = FontWeight.Black)
            Text("${mods.size} mods imported", color = MutedText, fontSize = 12.sp)
        }

        item {
            Button(
                onClick = onImportZip,
                enabled = !importing,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonGreen,
                    contentColor = Color.Black
                )
            ) {
                if (importing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.FileUpload, null)
                }
                Spacer(Modifier.width(8.dp))
                Text(if (importing) "Memproses..." else "Import ZIP Mod")
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PanelColor),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("MOBIL (EKSPERIMEN)", color = NeonGreen, fontSize = 12.sp)
                    Text("BMW M4 Razor menggantikan Civic", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        "Hanya untuk ZIP mod PC M4 Razor. Tekstur asli, nama, dan suara belum ikut.",
                        color = MutedText,
                        fontSize = 11.sp
                    )
                    Button(
                        onClick = onInstallCar,
                        enabled = !importing,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonGreen,
                            contentColor = Color.Black
                        )
                    ) { Text("Pilih ZIP & Pasang") }
                    OutlinedButton(
                        onClick = onRemoveCar,
                        enabled = !importing,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Kembalikan Civic") }
                }
            }
        }

        if (message != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = PanelColor)) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(message, Modifier.weight(1f), color = Color.White)
                        IconButton(onClick = onDismissMessage) {
                            Icon(Icons.Default.Close, null)
                        }
                    }
                }
            }
        }

        if (mods.isEmpty()) {
            item {
                Text(
                    "No mods yet. Import a ZIP file to get started.",
                    color = MutedText
                )
            }
        }

        items(mods, key = { it.id }) { mod ->
            Card(
                colors = CardDefaults.cardColors(containerColor = PanelColor),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(mod.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        if (mod.id in supported) "Struktur file Xbox, kecocokan belum teruji"
                        else "Tidak didukung: tanpa folder NFSUNDER/B3",
                        color = MutedText,
                        fontSize = 11.sp
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (mod.enabled) "Enabled" else "Disabled",
                                color = if (mod.enabled) NeonGreen else MutedText
                            )
                            Switch(
                                checked = mod.enabled,
                                enabled = !importing && (mod.enabled || mod.id in supported),
                                onCheckedChange = { onToggleMod(mod, it) }
                            )
                        }
                        TextButton(onClick = { onDeleteMod(mod) }, enabled = !importing) {
                            Icon(Icons.Default.Delete, null, tint = Color(0xFFFF7777))
                            Text("Delete", color = Color(0xFFFF7777))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaceholderScreen(
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.Construction, null, tint = NeonGreen, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(description, color = MutedText)
    }
}

private fun importReport(report: ModAnalysis?, supported: Boolean): String = buildString {
    append("ZIP berhasil diimpor. ")
    append(
        if (supported) "Struktur Xbox terdeteksi, belum tentu cocok di game."
        else "Belum bisa dipasang: tidak ada folder NFSUNDER/B3."
    )
    if (report != null) {
        append("\n${report.entries.size} file: ${report.binaryFiles.size} .bin, ")
        append("${report.textureFiles.size} .dds, ${report.soundFiles.size} .gin, ")
        append("${report.configFiles.size} .ini, ${report.installerScripts.size} .end")
        if (report.isPcMod) append("\nTerindikasi mod PC.")
        if (report.requiresUnlimiter) append("\nTerindikasi butuh NFSU2 Unlimiter.")
    }
}
