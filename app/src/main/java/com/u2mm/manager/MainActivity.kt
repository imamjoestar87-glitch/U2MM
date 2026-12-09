
package com.u2mm.manager

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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

private val DarkBackground = Color(0xFF101310)
private val PanelColor = Color(0xFF1B211C)
private val NeonGreen = Color(0xFF9DFF57)
private val MutedText = Color(0xFF9AA49A)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("u2mm_settings", MODE_PRIVATE)

        setContent {
            var gameFolder by remember {
                mutableStateOf(
                    prefs.getString("game_folder", null)
                )
            }

            val folderPicker = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree()
            ) { uri: Uri? ->
                if (uri != null) {
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )

                        gameFolder = uri.toString()
                        prefs.edit()
                            .putString("game_folder", uri.toString())
                            .apply()
                    } catch (e: SecurityException) {
                        gameFolder = null
                    }
                }
            }

            U2MMTheme {
                DashboardScreen(
                    gameFolder = gameFolder,
                    onSelectFolder = {
                        folderPicker.launch(null)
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
    onSelectFolder: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = DarkBackground,
        bottomBar = {
            NavigationBar(
                containerColor = PanelColor
            ) {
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
                gameFolder = gameFolder,
                onSelectFolder = onSelectFolder,
                modifier = Modifier.padding(padding)
            )

            1 -> PlaceholderScreen(
                title = "Mod Library",
                description = "Your installed mods will appear here.",
                modifier = Modifier.padding(padding)
            )

            2 -> PlaceholderScreen(
                title = "Settings",
                description = "U2MM configuration and preferences.",
                modifier = Modifier.padding(padding)
            )
        }
    }
}

@Composable
fun HomeScreen(
    gameFolder: String?,
    onSelectFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Column {
                Text(
                    text = "U2MM",
                    color = NeonGreen,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Black
                )

                Text(
                    text = "UNDERGROUND 2 MOD MANAGER",
                    color = MutedText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = PanelColor
                ),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "GAME STATUS",
                        color = MutedText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = "Need for Speed Underground 2",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Circle,
                            contentDescription = null,
                            tint = if (gameFolder != null) NeonGreen else Color.Gray,
                            modifier = Modifier.size(10.dp)
                        )

                        Spacer(Modifier.width(8.dp))

                        Text(
                            text = if (gameFolder != null)
                                "Folder selected"
                            else
                                "Game folder not selected",
                            color = MutedText,
                            fontSize = 13.sp
                        )
                    }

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
                        text = "Folder selection only. U2MM will not modify game files.",
                        color = MutedText,
                        fontSize = 11.sp
                    )
                }
            }
        }

        item {
            Text(
                text = "QUICK OVERVIEW",
                color = MutedText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(10.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OverviewCard(
                    title = "Installed Mods",
                    value = "0",
                    modifier = Modifier.weight(1f)
                )

                OverviewCard(
                    title = "Enabled Mods",
                    value = "0",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = PanelColor
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp)
                ) {
                    Text(
                        text = "MOD MANAGER",
                        color = NeonGreen,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(8.dp))

                    Text(
                        text = "Import, organize, and manage your Underground 2 mods from one place.",
                        color = MutedText,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
fun OverviewCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = PanelColor
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = value,
                color = NeonGreen,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black
            )

            Text(
                text = title,
                color = MutedText,
                fontSize = 11.sp
            )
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
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.Construction,
            contentDescription = null,
            tint = NeonGreen,
            modifier = Modifier.size(48.dp)
        )

        Spacer(Modifier.height(16.dp))

        Text(
            text = title,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = description,
            color = MutedText
        )
    }
}
