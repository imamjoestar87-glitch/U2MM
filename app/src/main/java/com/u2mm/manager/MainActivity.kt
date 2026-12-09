
package com.u2mm.manager

import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import com.u2mm.manager.data.ModItem
import com.u2mm.manager.data.ModRepository
import com.u2mm.manager.data.ZipImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DarkBackground = Color(0xFF101310)
private val PanelColor = Color(0xFF1B211C)
private val NeonGreen = Color(0xFF9DFF57)
private val MutedText = Color(0xFF9AA49A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("u2mm_settings", MODE_PRIVATE)
        val repository = ModRepository(this)
        val importer = ZipImporter(this)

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
                            val mod = withContext(Dispatchers.IO) {
                                importer.importZip(uri)
                            }
                            withContext(Dispatchers.IO) {
                                repository.addMod(
                                    mod.name,
                                    mod.directoryName
                                )
                            }
                            mods = withContext(Dispatchers.IO) {
                                repository.getMods()
                            }
                            message = "ZIP berhasil diimpor!"
                        } catch (e: Exception) {
                            message = e.message ?: "Import gagal."
                        } finally {
                            importing = false
                        }
                    }
                }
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
                        repository.setEnabled(mod.id, enabled)
                        mods = repository.getMods()
                    },
                    onDeleteMod = { mod ->
                        repository.deleteMod(mod.id)
                        mods = repository.getMods()
                    }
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
    onDeleteMod: (ModItem) -> Unit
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
                        "Folder selection only. Game files are not modified.",
                        color = MutedText,
                        fontSize = 11.sp
                    )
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
                Text(if (importing) "Importing..." else "Import ZIP Mod")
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
                        mod.directoryName,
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
                                onCheckedChange = { onToggleMod(mod, it) }
                            )
                        }
                        TextButton(onClick = { onDeleteMod(mod) }) {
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
