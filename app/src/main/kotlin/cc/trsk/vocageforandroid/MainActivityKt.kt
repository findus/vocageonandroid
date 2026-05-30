package cc.trsk.vocageforandroid

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import cc.trsk.vocageforandroid.ui.DeckDetails
import cc.trsk.vocageforandroid.ui.VocaViewModel
import kotlinx.coroutines.launch

@Composable
fun FileSelectionScreen(viewModel: VocaViewModel = viewModel()) {
    val context = LocalContext.current
    val recentFiles by viewModel.recentFiles.collectAsState()

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) viewModel.loadFile(context, uri)
    }

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(title = { Text("Vocage") })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { launcher.launch(arrayOf("*/*")) },
                icon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                text = { Text("Open file") }
            )
        }
    ) { padding ->
        if (recentFiles.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("Open a vocabulary file to get started", textAlign = TextAlign.Center)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(recentFiles) { file ->
                    ListItem(
                        headlineContent = { Text(file.name) },
                        modifier = Modifier.clickable { viewModel.loadFile(context, file.uri) }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
fun LearningScreen(viewModel: VocaViewModel = viewModel()) {
    val context = LocalContext.current
    val card by viewModel.currentCard.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val deckStats by viewModel.deckStats.collectAsState()
    val showSaveDialog by viewModel.showSaveDialog.collectAsState()
    val selectedDeckDetails by viewModel.selectedDeckDetails.collectAsState()

    val rotation = remember { Animatable(0f) }
    var rotated by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun flip() {
        scope.launch {
            rotation.animateTo(if (rotated) 0f else 180f, animationSpec = tween(400))
            rotated = !rotated
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissSaveDialog() },
            title = { Text("Save changes?") },
            text = { Text("Do you want to save your progress before closing?") },
            confirmButton = {
                TextButton(onClick = { viewModel.saveAndClose(context) }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.closeWithoutSaving() }) { Text("Discard") }
            }
        )
    }

    selectedDeckDetails?.let { details ->
        DeckDetailsDialog(details, viewModel)
    }

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Learning") },
                navigationIcon = {
                    IconButton(onClick = { viewModel.requestExit() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.openSettings() }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Deck stats bar
            if (deckStats.isNotEmpty()) {
                DeckStatsBar(deckStats, onDeckClick = { viewModel.showDeckDetails(it) })
                Spacer(Modifier.height(16.dp))
            }

            // Card
            card?.let { vocaCard ->
                val displayFields = if (settings.reverseLanguage) vocaCard.fields.reversed() else vocaCard.fields

                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clickable { flip() }
                        .graphicsLayer { rotationY = rotation.value },
                    contentAlignment = Alignment.Center
                ) {
                    if (rotation.value <= 90f) {
                        // Front
                        Text(
                            text = displayFields.getOrElse(0) { "" },
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        // Back (flip text to be readable)
                        Box(Modifier.graphicsLayer { rotationY = 180f }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                displayFields.drop(1).forEach { field ->
                                    Text(
                                        text = field,
                                        fontSize = 22.sp,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Buttons
            Row(
                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Button(
                    onClick = {
                        rotated = false
                        scope.launch { rotation.snapTo(0f) }
                        viewModel.demote()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Again")
                }
                Button(
                    onClick = {
                        rotated = false
                        scope.launch { rotation.snapTo(0f) }
                        viewModel.promote()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Good")
                }
            }
        }
    }
}

@Composable
fun DeckStatsBar(stats: List<Int>, onDeckClick: (Int) -> Unit) {
    val total = stats.sum().takeIf { it > 0 } ?: 1
    Row(
        Modifier.fillMaxWidth().height(24.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        stats.forEachIndexed { index, count ->
            if (count > 0) {
                val fraction = count.toFloat() / total
                Box(
                    Modifier
                        .weight(fraction)
                        .fillMaxHeight()
                        .clickable { onDeckClick(index) },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("$count", fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DeckDetailsDialog(details: DeckDetails, viewModel: VocaViewModel) {
    AlertDialog(
        onDismissRequest = { viewModel.dismissDeckDetails() },
        title = { Text("Deck ${details.deckIndex + 1} (${details.cards.size} cards)") },
        text = {
            LazyColumn {
                items(details.cards) { card ->
                    Text(card.fields.firstOrNull() ?: "", Modifier.padding(vertical = 2.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.dismissDeckDetails() }) { Text("Close") }
        }
    )
}

@Composable
fun SettingsScreen(viewModel: VocaViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsState()

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = { viewModel.backFromSettings() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ListItem(
                headlineContent = { Text("Reverse language order") },
                supportingContent = { Text("Show translation first") },
                trailingContent = {
                    Switch(checked = settings.reverseLanguage, onCheckedChange = { viewModel.toggleLanguageOrder() })
                }
            )
            HorizontalDivider()
            ListItem(
                headlineContent = { Text("Due only") },
                supportingContent = { Text("Only show cards that are due for review") },
                trailingContent = {
                    Switch(checked = settings.dueOnly, onCheckedChange = { viewModel.toggleDueOnly() })
                }
            )
            HorizontalDivider()
            ListItem(
                headlineContent = { Text("Ordered mode") },
                supportingContent = { Text("Go through cards in order instead of randomly") },
                trailingContent = {
                    Switch(checked = settings.orderedMode, onCheckedChange = { viewModel.toggleOrderedMode() })
                }
            )
        }
    }
}
