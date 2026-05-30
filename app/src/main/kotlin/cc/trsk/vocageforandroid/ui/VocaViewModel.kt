package cc.trsk.vocageforandroid.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.trsk.vocageforandroid.data.VocaCard
import cc.trsk.vocageforandroid.data.VocaData
import cc.trsk.vocageforandroid.data.VocaPersistence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    val orderedMode: Boolean = false
)

data class DeckDetails(val deckIndex: Int, val cards: List<VocaCard>)

data class RecentFile(val uri: Uri, val name: String, val deckStats: List<Int> = emptyList())

class VocaViewModel : ViewModel() {
    private val _uiState = MutableStateFlow<VocaUiState>(VocaUiState.FileSelection)
    val uiState: StateFlow<VocaUiState> = _uiState.asStateFlow()

    private val _settings = MutableStateFlow(VocaSettings())
    val settings: StateFlow<VocaSettings> = _settings.asStateFlow()

    private val _recentFiles = MutableStateFlow<List<RecentFile>>(emptyList())
    val recentFiles: StateFlow<List<RecentFile>> = _recentFiles.asStateFlow()

    private val _currentCard = MutableStateFlow<VocaCard?>(null)
    val currentCard: StateFlow<VocaCard?> = _currentCard.asStateFlow()

    private val _deckStats = MutableStateFlow<List<Int>>(emptyList())
    val deckStats: StateFlow<List<Int>> = _deckStats.asStateFlow()

    private val _showSaveDialog = MutableStateFlow(false)
    val showSaveDialog: StateFlow<Boolean> = _showSaveDialog.asStateFlow()

    private val _selectedDeckDetails = MutableStateFlow<DeckDetails?>(null)
    val selectedDeckDetails: StateFlow<DeckDetails?> = _selectedDeckDetails.asStateFlow()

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

        // Backfill stats for entries that don't have them yet
        viewModelScope.launch {
            val missing = _recentFiles.value.filter { it.deckStats.isEmpty() }
            for (file in missing) {
                try {
                    val stats = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(file.uri)?.use { stream ->
                            val data = cc.trsk.vocageforandroid.data.VocaPersistence.read(stream)
                            val numDecks = if (data.session.decks.isNotEmpty()) data.session.decks.size else 11
                            val s = MutableList(numDecks) { 0 }
                            data.cards.forEach { card -> if (card.deck in 0 until numDecks) s[card.deck]++ }
                            s.toList()
                        }
                    } ?: continue

                    withContext(Dispatchers.IO) {
                        val p = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
                        val existing = p.getStringSet("recent_files_v2", emptySet())?.toMutableSet() ?: mutableSetOf()
                        existing.removeAll { it.startsWith("${file.uri}|") }
                        existing.add("${file.uri}|${file.name}|${stats.joinToString(",")}")
                        p.edit().putStringSet("recent_files_v2", existing).commit()
                    }

                    _recentFiles.value = _recentFiles.value.map {
                        if (it.uri == file.uri) it.copy(deckStats = stats) else it
                    }
                } catch (_: Exception) { }
            }
        }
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
        val prefs = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
        val existing = prefs.getStringSet("recent_files_v2", emptySet())?.toMutableSet() ?: mutableSetOf()
        existing.removeAll { it.startsWith("${uri}|") }
        existing.add("${uri}|${name}|${stats}")
        prefs.edit().putStringSet("recent_files_v2", existing).apply()
        _recentFiles.value = existing.map { it.toRecentFile() }.sortedWith(Comparator { a, b -> NATURAL_ORDER.compare(a.name, b.name) })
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
                val stats = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val data = cc.trsk.vocageforandroid.data.VocaPersistence.read(stream)
                        val numDecks = if (data.session.decks.isNotEmpty()) data.session.decks.size else 11
                        val s = MutableList(numDecks) { 0 }
                        data.cards.forEach { card -> if (card.deck in 0 until numDecks) s[card.deck]++ }
                        s.toList()
                    }
                } ?: return@launch
                val name = withContext(Dispatchers.IO) { getFileName(context, uri) }
                withContext(Dispatchers.IO) {
                    val prefs = context.getSharedPreferences("voca_prefs", Context.MODE_PRIVATE)
                    val existing = prefs.getStringSet("recent_files_v2", emptySet())?.toMutableSet() ?: mutableSetOf()
                    existing.removeAll { it.startsWith("${uri}|") }
                    existing.add("${uri}|${name}|${stats.joinToString(",")}")
                    prefs.edit().putStringSet("recent_files_v2", existing).commit()
                    _recentFiles.value = existing.map { it.toRecentFile() }.sortedWith(Comparator { a, b -> NATURAL_ORDER.compare(a.name, b.name) })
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
                updateStats()
                addRecentFile(context, uri)
                startSession(context)
            } catch (e: Exception) {
                Toast.makeText(context, "Error loading file: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateStats() {
        val data = currentData ?: return
        val numDecks = if (data.session.decks.isNotEmpty()) data.session.decks.size else 11
        val stats = MutableList(numDecks) { 0 }
        for (card in data.cards) {
            val deck = card.deck
            if (deck in 0 until numDecks) stats[deck]++
        }
        _deckStats.value = stats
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
            if (settings.dueOnly && card.due != null && card.due!!.isAfter(now)) null else index
        }
        if (eligible.isEmpty()) return false

        val nextIndex = if (settings.orderedMode) {
            val after = eligible.firstOrNull { it > currentCardIndex }
            after ?: eligible.first()
        } else {
            eligible.random()
        }
        currentCardIndex = nextIndex
        _currentCard.value = data.cards[nextIndex]
        return true
    }

    fun promote() {
        val data = currentData ?: return
        val card = data.cards.getOrNull(currentCardIndex) ?: return
        val session = data.session
        val maxDeck = if (session.decks.isNotEmpty()) session.decks.size - 1 else 10
        val nextDeck = (card.deck + 1).coerceAtMost(maxDeck)
        val interval = session.intervals.getOrNull(nextDeck) ?: (nextDeck * 24L * 60L)
        card.deck = nextDeck
        card.due = LocalDateTime.now().plusMinutes(interval)
        updateStats()
        if (!pickNextCard()) _uiState.value = VocaUiState.FileSelection
    }

    fun demote() {
        val data = currentData ?: return
        val card = data.cards.getOrNull(currentCardIndex) ?: return
        card.due = LocalDateTime.now()
        updateStats()
        if (!pickNextCard()) _uiState.value = VocaUiState.FileSelection
    }

    fun toggleLanguageOrder() {
        _settings.value = _settings.value.copy(reverseLanguage = !_settings.value.reverseLanguage)
    }

    fun toggleDueOnly() {
        _settings.value = _settings.value.copy(dueOnly = !_settings.value.dueOnly)
        pickNextCard()
    }

    fun toggleOrderedMode() {
        _settings.value = _settings.value.copy(orderedMode = !_settings.value.orderedMode)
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

    fun showDeckDetails(deckIndex: Int) {
        val data = currentData ?: return
        val cards = data.cards.filter { it.deck == deckIndex }
        _selectedDeckDetails.value = DeckDetails(deckIndex, cards)
    }

    fun dismissDeckDetails() { _selectedDeckDetails.value = null }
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
    val parts = split("|", limit = 3)
    val uri = Uri.parse(parts[0])
    val name = if (parts.size > 1) parts[1] else "Unknown"
    val stats = if (parts.size > 2) parts[2].split(",").mapNotNull { it.toIntOrNull() } else emptyList()
    return RecentFile(uri, name, stats)
}
