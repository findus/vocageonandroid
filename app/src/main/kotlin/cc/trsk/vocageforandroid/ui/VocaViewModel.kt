package cc.trsk.vocageforandroid.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.trsk.vocageforandroid.data.VocaCard
import cc.trsk.vocageforandroid.data.VocaData
import cc.trsk.vocageforandroid.data.VocaPersistence
import cc.trsk.vocageforandroid.data.VocaSession
import cc.trsk.vocageforandroid.widget.DueCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

sealed class VocaUiState {
    data object FileSelection : VocaUiState()
    data object Learning : VocaUiState()
    data object Settings : VocaUiState()
}

data class VocaSettings(
    val reverseLanguage: Boolean = false,
    val dueOnly: Boolean = true,
    val orderedMode: Boolean = false,
    val seenOnly: Boolean = false
)

data class DeckDetails(val deckIndex: Int, val cards: List<VocaCard>)

data class RecentFile(
    val uri: Uri,
    val name: String,
    val deckStats: List<Int> = emptyList(),
    val dueCount: Int = 0,
    val nextDueEpochSeconds: Long? = null,
    /** null = not checked yet, false = provider could not open it. */
    val reachable: Boolean? = null
)

class VocaViewModel : ViewModel() {
    private val _uiState = MutableStateFlow<VocaUiState>(VocaUiState.FileSelection)
    val uiState: StateFlow<VocaUiState> = _uiState.asStateFlow()

    private val _settings = MutableStateFlow(VocaSettings())
    val settings: StateFlow<VocaSettings> = _settings.asStateFlow()

    private val _recentFiles = MutableStateFlow<List<RecentFile>>(emptyList())
    val recentFiles: StateFlow<List<RecentFile>> = _recentFiles.asStateFlow()

    private val _currentCard = MutableStateFlow<VocaCard?>(null)
    val currentCard: StateFlow<VocaCard?> = _currentCard.asStateFlow()

    private val _currentSession = MutableStateFlow<VocaSession?>(null)
    val currentSession: StateFlow<VocaSession?> = _currentSession.asStateFlow()

    private val _deckStats = MutableStateFlow<List<Int>>(emptyList())
    val deckStats: StateFlow<List<Int>> = _deckStats.asStateFlow()

    private val _dueCount = MutableStateFlow(0)
    val dueCount: StateFlow<Int> = _dueCount.asStateFlow()

    private val _showSaveDialog = MutableStateFlow(false)
    val showSaveDialog: StateFlow<Boolean> = _showSaveDialog.asStateFlow()

    private val _selectedDeckDetails = MutableStateFlow<DeckDetails?>(null)
    val selectedDeckDetails: StateFlow<DeckDetails?> = _selectedDeckDetails.asStateFlow()

    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val message: SharedFlow<String> = _message.asSharedFlow()

    /**
     * A recent file whose stored URI no longer resolves. Cloud providers like Nextcloud
     * build document IDs from their local database row IDs, which change when the app
     * resyncs or migrates its database, so an old persisted URI can silently go stale.
     */
    private val _staleFile = MutableStateFlow<RecentFile?>(null)
    val staleFile: StateFlow<RecentFile?> = _staleFile.asStateFlow()

    private val _fileMetadata = MutableStateFlow<FileMetadata?>(null)
    val fileMetadata: StateFlow<FileMetadata?> = _fileMetadata.asStateFlow()

    fun showMetadata(context: Context, file: RecentFile) {
        _fileMetadata.value = FileMetadata(file.name, loading = true)
        viewModelScope.launch {
            _fileMetadata.value = withContext(Dispatchers.IO) { FileMetadataReader.read(context, file) }
        }
    }

    fun dismissMetadata() {
        _fileMetadata.value = null
    }

    private var currentData: VocaData? = null
    private var currentUri: Uri? = null
    private var currentCardIndex: Int = -1

    fun loadRecentFiles(context: Context) {
        val prefs = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
        val oldUris = prefs.getStringSet("recent_files", emptySet()) ?: emptySet()
        val newUris = prefs.getStringSet("recent_files_v2", emptySet())?.toMutableSet() ?: mutableSetOf()

        if (oldUris.isNotEmpty()) {
            for (uri in oldUris) {
                val alreadyMigrated = newUris.any { it.startsWith("$uri|") }
                if (!alreadyMigrated) {
                    newUris.add("$uri|${uri.substringAfterLast('/', "Unknown")}")
                }
            }
            prefs.edit().putStringSet("recent_files_v2", newUris).remove("recent_files").apply()
        }

        _recentFiles.value = newUris.map { it.toRecentFile() }.sortedWith(Comparator { a, b -> NATURAL_ORDER.compare(a.name, b.name) })

        viewModelScope.launch {
            val missing = _recentFiles.value
            for (file in missing) {
                try {
                    val result = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(file.uri)?.use { stream ->
                            val data = VocaPersistence.read(stream)
                            DueCache.store(context, file.uri, data)
                            val (dc, nd) = computeDueInfo(data)
                            Triple(computeStats(data), dc, nd)
                        }
                    }
                    if (result == null) {
                        setReachable(file.uri, false)
                        continue
                    }
                    val (stats, dueCount, nextDue) = result

                    withContext(Dispatchers.IO) {
                        val p = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
                        val existing = p.getStringSet("recent_files_v2", emptySet())?.toMutableSet() ?: mutableSetOf()
                        existing.removeAll { it.startsWith("${file.uri}|") }
                        existing.add("${file.uri}|${file.name}|${stats.joinToString(",")}|${dueCount}|${nextDue ?: ""}")
                        p.edit().putStringSet("recent_files_v2", existing).commit()
                    }

                    _recentFiles.value = _recentFiles.value.map {
                        if (it.uri == file.uri) it.copy(deckStats = stats, dueCount = dueCount, nextDueEpochSeconds = nextDue, reachable = true) else it
                    }
                } catch (e: Exception) {
                    // IO/permission errors mean the provider couldn't hand us the file (stale
                    // link, offline, revoked). Anything else is a parse problem: file is reachable.
                    setReachable(file.uri, !(e is java.io.IOException || e is SecurityException))
                }
            }
        }
    }

    private fun setReachable(uri: Uri, reachable: Boolean) {
        _recentFiles.value = _recentFiles.value.map { if (it.uri == uri) it.copy(reachable = reachable) else it }
    }

    /** Rebuilds the list from stored entries, keeping the reachability already checked this run. */
    private fun publishRecentFiles(entries: Collection<String>) {
        val known = _recentFiles.value.associate { it.uri to it.reachable }
        _recentFiles.value = entries.map { it.toRecentFile() }
            .map { it.copy(reachable = known[it.uri]) }
            .sortedWith(Comparator { a, b -> NATURAL_ORDER.compare(a.name, b.name) })
    }

    private fun computeStats(data: VocaData): List<Int> {
        val numDecks = if (data.session.decks.isNotEmpty()) {
            data.session.decks.size
        } else {
            val maxDeckUsed = data.cards.maxOfOrNull { it.deck } ?: 0
            maxOf(maxDeckUsed + 1, 6)
        }
        val stats = MutableList(numDecks) { 0 }
        data.cards.forEach { card -> if (card.deck in 0 until numDecks) stats[card.deck]++ }
        return stats
    }

    private fun computeDueInfo(data: VocaData): Pair<Int, Long?> {
        val now = LocalDateTime.now()
        val zone = java.time.ZoneId.systemDefault()
        var dueCount = 0
        var nextDue: Long? = null
        for (card in data.cards) {
            if (card.due == null || !card.due!!.isAfter(now)) {
                dueCount++
            } else {
                val epoch = card.due!!.atZone(zone).toEpochSecond()
                if (nextDue == null || epoch < nextDue) nextDue = epoch
            }
        }
        return Pair(dueCount, nextDue)
    }

    private suspend fun getFileName(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) cursor.getString(nameIndex) else null
            } else null
        } ?: uri.lastPathSegment ?: "Unknown"
    }

    private suspend fun addRecentFile(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val name = getFileName(context, uri)
        val stats = _deckStats.value.joinToString(",")
        val (dueCount, nextDue) = currentData?.let { computeDueInfo(it) } ?: Pair(0, null)
        currentData?.let { DueCache.store(context, uri, it) }
        val prefs = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
        val existing = prefs.getStringSet("recent_files_v2", emptySet())?.toMutableSet() ?: mutableSetOf()
        existing.removeAll { it.startsWith("${uri}|") }
        existing.add("${uri}|${name}|${stats}|${dueCount}|${nextDue ?: ""}")
        prefs.edit().putStringSet("recent_files_v2", existing).apply()
        publishRecentFiles(existing)
        setReachable(uri, true)
    }

    fun removeRecentFile(context: Context, uri: Uri) {
        val prefs = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
        val existing = prefs.getStringSet("recent_files_v2", emptySet())?.toMutableSet() ?: mutableSetOf()
        existing.removeAll { it.startsWith("$uri|") }
        prefs.edit().putStringSet("recent_files_v2", existing).apply()
        _recentFiles.value = _recentFiles.value.filter { it.uri != uri }
    }

    fun registerFile(context: Context, uri: Uri) {
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { VocaPersistence.read(it) }
                } ?: return@launch
                DueCache.store(context, uri, data)
                val stats = computeStats(data)
                val (dueCount, nextDue) = computeDueInfo(data)
                val name = withContext(Dispatchers.IO) { getFileName(context, uri) }
                withContext(Dispatchers.IO) {
                    val prefs = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
                    val existing = prefs.getStringSet("recent_files_v2", emptySet())?.toMutableSet() ?: mutableSetOf()
                    existing.removeAll { it.startsWith("${uri}|") }
                    existing.add("${uri}|${name}|${stats.joinToString(",")}|${dueCount}|${nextDue ?: ""}")
                    prefs.edit().putStringSet("recent_files_v2", existing).commit()
                    publishRecentFiles(existing)
                    setReachable(uri, true)
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Could not read file: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun loadFile(context: Context, uri: Uri) {
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { VocaPersistence.read(it) }
                } ?: return@launch
                currentData = data
                currentUri = uri
                _currentSession.value = data.session
                updateStats()
                addRecentFile(context, uri)
                startSession(context)
            } catch (e: Exception) {
                if (isStaleUriError(e)) {
                    setReachable(uri, false)
                    _staleFile.value = _recentFiles.value.firstOrNull { it.uri == uri }
                        ?: RecentFile(uri, uri.lastPathSegment ?: "Unknown")
                } else {
                    Toast.makeText(context, "Error loading file: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun isStaleUriError(e: Exception): Boolean =
        e is java.io.FileNotFoundException || e is SecurityException

    fun dismissStaleFile() {
        _staleFile.value = null
    }

    /** Drops a stale entry and its persisted permission, then registers the newly picked URI. */
    fun relinkFile(context: Context, oldUri: Uri, newUri: Uri) {
        _staleFile.value = null
        if (oldUri != newUri) {
            try {
                context.contentResolver.releasePersistableUriPermission(
                    oldUri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Permission was already gone along with the document.
            }
            removeRecentFile(context, oldUri)
        }
        registerFile(context, newUri)
    }

    fun forgetStaleFile(context: Context, uri: Uri) {
        _staleFile.value = null
        try {
            context.contentResolver.releasePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) { }
        removeRecentFile(context, uri)
    }

    private fun updateStats() {
        val data = currentData ?: return
        _deckStats.value = computeStats(data)
        val now = LocalDateTime.now()
        _dueCount.value = data.cards.count { it.due == null || !it.due!!.isAfter(now) }
    }

    private fun startSession(context: Context) {
        if (!pickNextCard()) {
            Toast.makeText(context, "No items due for review!", Toast.LENGTH_SHORT).show()
            _uiState.value = VocaUiState.FileSelection
        } else {
            _uiState.value = VocaUiState.Learning
        }
    }

    private fun pickNextCard(): Boolean {
        val data = currentData ?: return false
        val now = LocalDateTime.now()
        val settings = _settings.value

        val eligible = data.cards.mapIndexedNotNull { index, card ->
            val dueOk = !settings.dueOnly || card.due == null || !card.due!!.isAfter(now)
            val seenOk = !settings.seenOnly || card.due != null
            if (dueOk && seenOk) index else null
        }
        if (eligible.isEmpty()) return false

        val nextIndex = if (settings.orderedMode) {
            eligible.firstOrNull { it > currentCardIndex } ?: eligible.first()
        } else {
            eligible.random()
        }
        currentCardIndex = nextIndex
        _currentCard.value = data.cards[nextIndex]
        return true
    }

    private fun afterAction(context: Context) {
        updateStats()
        if (!pickNextCard()) {
            val data = currentData
            val uri = currentUri
            if (data != null && uri != null) {
                viewModelScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openFileDescriptor(uri, "wt")?.use { pfd ->
                                java.io.FileOutputStream(pfd.fileDescriptor).use {
                                    VocaPersistence.write(it, data)
                                }
                            }
                        }
                        addRecentFile(context, uri)
                    } catch (_: Exception) { }
                    _message.emit("All done! Progress saved.")
                    closeWithoutSaving()
                }
            } else {
                _message.tryEmit("All done!")
                _uiState.value = VocaUiState.FileSelection
            }
        }
    }

    // Swipe right: move to next higher deck
    fun promote(context: Context) {
        val data = currentData ?: return
        val card = data.cards.getOrNull(currentCardIndex) ?: return
        val session = data.session
        val maxDeck = if (session.decks.isNotEmpty()) session.decks.size - 1 else 5
        val nextDeck = (card.deck + 1).coerceAtMost(maxDeck)
        card.deck = nextDeck
        card.due = LocalDateTime.now().plusMinutes(sessionInterval(session, nextDeck))
        afterAction(context)
    }

    // Swipe left: stay on same deck, mark immediately due (try again this session)
    fun keepOnDeck(context: Context) {
        val data = currentData ?: return
        val card = data.cards.getOrNull(currentCardIndex) ?: return
        card.due = LocalDateTime.now()
        afterAction(context)
    }

    // Swipe down: move to lower deck (respects returntofirst)
    fun demote(context: Context) {
        val data = currentData ?: return
        val card = data.cards.getOrNull(currentCardIndex) ?: return
        val session = data.session
        val targetDeck = if (session.returnToFirst || card.deck == 0) 0 else card.deck - 1
        card.deck = targetDeck
        card.due = LocalDateTime.now().plusMinutes(sessionInterval(session, targetDeck))
        afterAction(context)
    }

    private fun sessionInterval(session: VocaSession, deck: Int): Long =
        session.intervals.getOrNull(deck) ?: defaultInterval(deck)

    fun toggleLanguageOrder() {
        _settings.value = _settings.value.copy(reverseLanguage = !_settings.value.reverseLanguage)
    }

    fun toggleDueOnly() {
        _settings.value = _settings.value.copy(dueOnly = !_settings.value.dueOnly)
        updateStats()
        pickNextCard()
    }

    fun toggleOrderedMode() {
        _settings.value = _settings.value.copy(orderedMode = !_settings.value.orderedMode)
    }

    fun toggleSeenOnly() {
        _settings.value = _settings.value.copy(seenOnly = !_settings.value.seenOnly)
        pickNextCard()
    }

    fun openSettings() { _uiState.value = VocaUiState.Settings }

    fun backFromSettings() {
        _uiState.value = if (currentData != null) VocaUiState.Learning else VocaUiState.FileSelection
    }

    fun requestExit() { _showSaveDialog.value = true }
    fun dismissSaveDialog() { _showSaveDialog.value = false }

    fun closeWithoutSaving() {
        _showSaveDialog.value = false
        _uiState.value = VocaUiState.FileSelection
        _currentCard.value = null
        _currentSession.value = null
        currentData = null
        currentUri = null
    }

    fun saveAndClose(context: Context) {
        val data = currentData ?: return
        val uri = currentUri ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openFileDescriptor(uri, "wt")?.use { pfd ->
                        java.io.FileOutputStream(pfd.fileDescriptor).use {
                            VocaPersistence.write(it, data)
                        }
                    }
                }
                addRecentFile(context, uri)
                closeWithoutSaving()
            } catch (e: Exception) {
                Toast.makeText(context, "Error saving: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    suspend fun saveCurrentFile(context: Context) {
        val data = currentData ?: return
        val uri = currentUri ?: return
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openFileDescriptor(uri, "wt")?.use { pfd ->
                    java.io.FileOutputStream(pfd.fileDescriptor).use {
                        VocaPersistence.write(it, data)
                    }
                }
            } catch (_: Exception) { }
        }
    }

    fun showDeckDetails(deckIndex: Int) {
        val data = currentData ?: return
        val cards = data.cards.filter { it.deck == deckIndex }
        _selectedDeckDetails.value = DeckDetails(deckIndex, cards)
    }

    fun dismissDeckDetails() { _selectedDeckDetails.value = null }
}

// Default Leitner intervals in minutes (matches original vocage)
private fun defaultInterval(deck: Int): Long = when (deck) {
    0 -> 0L
    1 -> 1440L
    2 -> 10080L
    3 -> 43200L
    4 -> 129600L
    else -> 518400L
}

private val NATURAL_ORDER = Comparator<String> { a, b ->
    val regex = Regex("(\\d+|\\D+)")
    val pa = regex.findAll(a.lowercase()).map { it.value }.toList()
    val pb = regex.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(pa.size, pb.size)) {
        val na = pa[i].toLongOrNull()
        val nb = pb[i].toLongOrNull()
        val c = if (na != null && nb != null) na.compareTo(nb) else pa[i].compareTo(pb[i])
        if (c != 0) return@Comparator c
    }
    pa.size.compareTo(pb.size)
}

private fun String.toRecentFile(): RecentFile {
    val parts = split("|", limit = 5)
    val uri = Uri.parse(parts[0])
    val name = if (parts.size > 1) parts[1] else "Unknown"
    val stats = if (parts.size > 2) parts[2].split(",").mapNotNull { it.toIntOrNull() } else emptyList()
    val dueCount = if (parts.size > 3) parts[3].toIntOrNull() ?: 0 else 0
    val nextDue = if (parts.size > 4) parts[4].toLongOrNull() else null
    return RecentFile(uri, name, stats, dueCount, nextDue)
}
