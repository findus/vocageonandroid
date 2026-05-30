package cc.trsk.vocageforandroid.data

import java.time.LocalDateTime

data class VocaCard(
    val fields: List<String>,
    var due: LocalDateTime? = null,
    var deck: Int = 0
)

data class VocaData(
    val session: VocaSession,
    val cards: List<VocaCard>,
    val comments: List<Pair<Int, String>>
)

data class VocaSession(
    val columns: List<String> = emptyList(),
    val decks: List<String> = emptyList(),
    val intervals: List<Long> = emptyList(),
    val returnToFirst: Boolean = false,
    val showColumns: List<List<Int>> = emptyList(),
    val listDelimiter: String? = null,
    val header: Boolean = false
)
