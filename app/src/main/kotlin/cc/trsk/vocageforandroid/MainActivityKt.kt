package cc.trsk.vocageforandroid

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import cc.trsk.vocageforandroid.ui.DeckDetails
import cc.trsk.vocageforandroid.ui.VocaViewModel
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun FileSelectionScreen(viewModel: VocaViewModel = viewModel()) {
    val context = LocalContext.current
    val recentFiles by viewModel.recentFiles.collectAsState()

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            viewModel.registerFile(context, uri)
        }
    }

    val staleFile by viewModel.staleFile.collectAsState()
    val relinkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val old = staleFile
        if (uri != null && old != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            viewModel.relinkFile(context, old.uri, uri)
        } else {
            viewModel.dismissStaleFile()
        }
    }

    staleFile?.let { file ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissStaleFile() },
            title = { Text("File link expired") },
            text = {
                Text(
                    "\"${file.name}\" can't be opened anymore. Your cloud app (e.g. Nextcloud) " +
                    "probably changed its internal file ID after an update or resync. " +
                    "The file itself is fine — pick it again to restore the link."
                )
            },
            confirmButton = {
                TextButton(onClick = { relinkLauncher.launch(arrayOf("*/*")) }) { Text("Pick again") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { viewModel.forgetStaleFile(context, file.uri) }) { Text("Remove") }
                    TextButton(onClick = { viewModel.dismissStaleFile() }) { Text("Cancel") }
                }
            }
        )
    }

    val fileMetadata by viewModel.fileMetadata.collectAsState()
    fileMetadata?.let { FileMetadataDialog(it, onDismiss = { viewModel.dismissMetadata() }) }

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
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(recentFiles, key = { it.uri.toString() }) { file ->
                    FileOverviewTile(
                        file = file,
                        onOpen = { viewModel.loadFile(context, file.uri) },
                        onDelete = { viewModel.removeRecentFile(context, file.uri) },
                        onLongPress = { viewModel.showMetadata(context, file) }
                    )
                }
            }
        }
    }
}

@Composable
fun LearningScreen(viewModel: VocaViewModel = viewModel()) {
    val context = LocalContext.current
    val card by viewModel.currentCard.collectAsState()
    val session by viewModel.currentSession.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val deckStats by viewModel.deckStats.collectAsState()
    val dueCount by viewModel.dueCount.collectAsState()
    val showSaveDialog by viewModel.showSaveDialog.collectAsState()
    val selectedDeckDetails by viewModel.selectedDeckDetails.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.message.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val flipRotation = remember { Animatable(0f) }
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    var rotated by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val swipeThreshold = 300f
    val rightAlpha = (offsetX.value / swipeThreshold).coerceIn(0f, 1f)
    val leftAlpha = (-offsetX.value / swipeThreshold).coerceIn(0f, 1f)
    val downAlpha = if (offsetY.value > 0 && abs(offsetY.value) > abs(offsetX.value))
        (offsetY.value / swipeThreshold).coerceIn(0f, 1f) else 0f
    val cardTilt = (offsetX.value / 25f).coerceIn(-20f, 20f)

    fun resetCard() {
        rotated = false
        scope.launch { flipRotation.snapTo(0f) }
        scope.launch { offsetX.snapTo(0f) }
        scope.launch { offsetY.snapTo(0f) }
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

    selectedDeckDetails?.let { details -> DeckDetailsDialog(details, viewModel) }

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
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 32.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            card?.let { vocaCard ->
                // Resolve display columns from session showColumns
                val showCols = session?.showColumns?.takeIf { it.size >= 2 }
                val delimiter = session?.listDelimiter

                fun fieldLines(colIndex: Int): List<String> {
                    val field = vocaCard.fields.getOrElse(colIndex) { "" }
                    return if (!delimiter.isNullOrEmpty() && field.contains(delimiter))
                        field.split(delimiter).map { it.trim() }.filter { it.isNotEmpty() }
                    else listOf(field)
                }

                val frontIndices = if (settings.reverseLanguage)
                    showCols?.getOrNull(1) ?: (1 until vocaCard.fields.size).toList()
                else
                    showCols?.getOrNull(0) ?: listOf(0)

                val backIndices = if (settings.reverseLanguage)
                    showCols?.getOrNull(0) ?: listOf(0)
                else
                    showCols?.getOrNull(1) ?: (1 until vocaCard.fields.size).toList()

                val frontLines = frontIndices.flatMap { fieldLines(it) }
                val backLines = backIndices.flatMap { fieldLines(it) }

                Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text("KEEP", color = Color(0xFFFFA000).copy(alpha = leftAlpha),
                        fontSize = 28.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.CenterStart))
                    Text("PASS", color = Color(0xFF43A047).copy(alpha = rightAlpha),
                        fontSize = 28.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.CenterEnd))
                    Text("DEMOTE", color = Color(0xFFE53935).copy(alpha = downAlpha),
                        fontSize = 28.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.BottomCenter))

                    Card(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(3f / 2f)
                            .graphicsLayer {
                                translationX = offsetX.value
                                translationY = offsetY.value
                                rotationZ = if (rotated) -cardTilt else cardTilt
                                rotationY = flipRotation.value
                            }
                            .pointerInput(vocaCard) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var totalDrag = androidx.compose.ui.geometry.Offset.Zero
                                    var isDragging = false

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.find { it.id == down.id } ?: break
                                        val delta = change.positionChange()
                                        totalDrag += delta
                                        if (!isDragging && (abs(totalDrag.x) > viewConfiguration.touchSlop || abs(totalDrag.y) > viewConfiguration.touchSlop))
                                            isDragging = true
                                        if (isDragging) {
                                            change.consume()
                                            val dx = if (rotated) -delta.x else delta.x
                                            scope.launch { offsetX.snapTo(offsetX.value + dx) }
                                            scope.launch { offsetY.snapTo((offsetY.value + delta.y).coerceAtLeast(0f)) }
                                        }
                                        if (!change.pressed) break
                                    }

                                    if (!isDragging) {
                                        scope.launch {
                                            flipRotation.animateTo(if (rotated) 0f else 180f, tween(400))
                                            rotated = !rotated
                                        }
                                    } else {
                                        val isDownSwipe = offsetY.value > swipeThreshold && abs(offsetY.value) > abs(offsetX.value)
                                        scope.launch {
                                            when {
                                                isDownSwipe -> {
offsetY.animateTo(2000f, tween(300))
                                                    resetCard(); viewModel.demote(context)
                                                }
                                                offsetX.value > swipeThreshold -> {
offsetX.animateTo(2000f, tween(300))
                                                    resetCard(); viewModel.promote(context)
                                                }
                                                offsetX.value < -swipeThreshold -> {
offsetX.animateTo(-2000f, tween(300))
                                                    resetCard(); viewModel.keepOnDeck(context)
                                                }
                                                else -> {
                                                    launch { offsetX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) }
                                                    launch { offsetY.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) }
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = with(MaterialTheme.colorScheme.surfaceContainerLow) {
                                when {
                                    downAlpha > 0f -> copy(red = (red + downAlpha * 0.15f).coerceAtMost(1f))
                                    rightAlpha > 0f -> copy(green = (green + rightAlpha * 0.15f).coerceAtMost(1f))
                                    leftAlpha > 0f -> copy(
                                        red = (red + leftAlpha * 0.10f).coerceAtMost(1f),
                                        green = (green + leftAlpha * 0.06f).coerceAtMost(1f)
                                    )
                                    else -> this
                                }
                            }
                        )
                    ) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            if (flipRotation.value <= 90f) {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    frontLines.forEach { line ->
                                        Text(line, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center, softWrap = true,
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
                                    }
                                }
                            } else {
                                Box(Modifier.graphicsLayer { rotationY = 180f }.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                        backLines.forEach { line ->
                                            Text(line, fontSize = 22.sp, textAlign = TextAlign.Center,
                                                softWrap = true,
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                if (settings.dueOnly) "$dueCount cards due" else "∞ Endless mode",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            if (deckStats.isNotEmpty()) {
                DeckStatsBar(deckStats, activeDeck = card?.deck, onDeckClick = { viewModel.showDeckDetails(it) })
                Spacer(Modifier.height(8.dp))
            }
            Text(
                "Tap to flip · ← keep · → pass · ↓ demote",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
fun DeckStatsBar(stats: List<Int>, activeDeck: Int? = null, onDeckClick: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(24.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        stats.forEachIndexed { index, count ->
            val isActive = index == activeDeck
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(
                        color = if (isActive) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                        shape = MaterialTheme.shapes.extraSmall
                    )
                    .clickable(enabled = count > 0) { onDeckClick(index) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "D${index + 1}: $count",
                    fontSize = 10.sp,
                    color = when {
                        isActive -> MaterialTheme.colorScheme.surface
                        count > 0 -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    }
                )
            }
        }
    }
}

@Composable
fun FileMetadataDialog(meta: cc.trsk.vocageforandroid.ui.FileMetadata, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val allText = buildString {
        appendLine("Path: ${meta.path ?: "unknown"}")
        meta.pathSource?.let { appendLine("Path source: $it") }
        meta.error?.let { appendLine("Error: $it") }
        meta.entries.forEach { (k, v) -> appendLine("$k: $v") }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(meta.name) },
        text = {
            if (meta.loading) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                SelectionContainer {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MetadataRow("Path", meta.path ?: "unknown")
                        meta.pathSource?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        meta.error?.let {
                            Text("Provider error: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        HorizontalDivider()
                        meta.entries.forEach { (k, v) -> MetadataRow(k, v) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            if (!meta.loading) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(allText)) }) { Text("Copy") }
            }
        }
    )
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}

@Composable
fun FileOverviewTile(
    file: cc.trsk.vocageforandroid.ui.RecentFile,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current
    val deleteButtonWidth = 72.dp
    val deleteButtonWidthPx = with(LocalDensity.current) { deleteButtonWidth.toPx() }
    val fullSwipeThreshold = deleteButtonWidthPx * 2.5f
    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    fun snapBack() { scope.launch { offsetX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) } }
    fun snapReveal() { scope.launch { offsetX.animateTo(-deleteButtonWidthPx, spring(stiffness = Spring.StiffnessMedium)) } }
    fun dismiss() { scope.launch { offsetX.animateTo(-2000f, tween(220)); onDelete() } }

    val total = file.deckStats.sum().takeIf { it > 0 } ?: 1

    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(deleteButtonWidth)
                .matchParentSize()
                .background(MaterialTheme.colorScheme.error, MaterialTheme.shapes.medium)
                .clickable { dismiss() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.onError)
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(file.uri) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var totalDrag = androidx.compose.ui.geometry.Offset.Zero
                        var isDragging = false
                        var longPressed = false
                        val longPressAt = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                        var lastTime = down.uptimeMillis
                        while (true) {
                            val event = if (!isDragging && !longPressed) {
                                withTimeoutOrNull((longPressAt - lastTime).coerceAtLeast(0L)) { awaitPointerEvent() }
                            } else {
                                awaitPointerEvent()
                            }
                            if (event == null) {
                                // Held without moving past the long-press timeout.
                                longPressed = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongPress()
                                continue
                            }
                            val change = event.changes.find { it.id == down.id } ?: break
                            lastTime = change.uptimeMillis
                            if (longPressed) {
                                change.consume()
                                if (!change.pressed) break
                                continue
                            }
                            val delta = change.positionChange()
                            totalDrag += delta
                            if (!isDragging && abs(totalDrag.x) > viewConfiguration.touchSlop) isDragging = true
                            if (isDragging) {
                                change.consume()
                                scope.launch { offsetX.snapTo((offsetX.value + delta.x).coerceIn(-fullSwipeThreshold * 1.2f, 0f)) }
                            }
                            if (!change.pressed) break
                        }
                        if (longPressed) { if (offsetX.value < 0f) snapBack() }
                        else if (!isDragging) { if (offsetX.value < 0f) snapBack() else onOpen() }
                        else when {
                            offsetX.value < -fullSwipeThreshold -> dismiss()
                            offsetX.value < -deleteButtonWidthPx / 2f -> snapReveal()
                            else -> snapBack()
                        }
                    }
                },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (file.reachable == false) "${file.name} ⚠️" else file.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    val dueLabel = when {
                        file.dueCount > 0 -> "${file.dueCount} due"
                        file.nextDueEpochSeconds != null -> {
                            val secsUntil = file.nextDueEpochSeconds - System.currentTimeMillis() / 1000
                            val hoursUntil = secsUntil / 3600
                            val daysUntil = hoursUntil / 24
                            when {
                                daysUntil >= 1 -> "in ${daysUntil}d"
                                hoursUntil >= 1 -> "in ${hoursUntil}h"
                                else -> "soon"
                            }
                        }
                        else -> null
                    }
                    if (dueLabel != null) {
                        Text(
                            dueLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (file.dueCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (file.deckStats.isNotEmpty() && total > 0) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.extraSmall),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        file.deckStats.forEachIndexed { index, count ->
                            if (count > 0) {
                                val hue = (index.toFloat() / (file.deckStats.size - 1).coerceAtLeast(1)) * 120f
                                Box(
                                    Modifier
                                        .weight(count.toFloat())
                                        .fillMaxHeight()
                                        .background(Color.hsv(hue, 0.6f, 0.75f))
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SwipeToRevealDeleteItem(name: String, onOpen: () -> Unit, onDelete: () -> Unit) {
    val deleteButtonWidth = 80.dp
    val deleteButtonWidthPx = with(LocalDensity.current) { deleteButtonWidth.toPx() }
    val fullSwipeThreshold = deleteButtonWidthPx * 2.5f

    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    fun snapBack() { scope.launch { offsetX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) } }
    fun snapReveal() { scope.launch { offsetX.animateTo(-deleteButtonWidthPx, spring(stiffness = Spring.StiffnessMedium)) } }
    fun dismiss() { scope.launch { offsetX.animateTo(-2000f, tween(220)); onDelete() } }

    Box(Modifier.fillMaxWidth()) {
        // Delete button — always behind the item
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(deleteButtonWidth)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.error)
                .clickable { dismiss() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.onError)
        }

        // Foreground row
        ListItem(
            headlineContent = { Text(name) },
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .background(MaterialTheme.colorScheme.surface)
                .pointerInput(name) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var totalDrag = androidx.compose.ui.geometry.Offset.Zero
                        var isDragging = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.find { it.id == down.id } ?: break
                            val delta = change.positionChange()
                            totalDrag += delta

                            if (!isDragging && abs(totalDrag.x) > viewConfiguration.touchSlop) {
                                isDragging = true
                            }
                            if (isDragging) {
                                change.consume()
                                val newX = (offsetX.value + delta.x).coerceIn(-fullSwipeThreshold * 1.2f, 0f)
                                scope.launch { offsetX.snapTo(newX) }
                            }
                            if (!change.pressed) break
                        }

                        if (!isDragging) {
                            if (offsetX.value < 0f) snapBack() else onOpen()
                        } else {
                            when {
                                offsetX.value < -fullSwipeThreshold -> dismiss()
                                offsetX.value < -deleteButtonWidthPx / 2f -> snapReveal()
                                else -> snapBack()
                            }
                        }
                    }
                }
        )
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
            HorizontalDivider()
            ListItem(
                headlineContent = { Text("Seen only") },
                supportingContent = { Text("Only show cards that have been presented at least once") },
                trailingContent = {
                    Switch(checked = settings.seenOnly, onCheckedChange = { viewModel.toggleSeenOnly() })
                }
            )
        }
    }
}
