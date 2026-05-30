package cc.trsk.vocageforandroid.data

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object VocaPersistence {
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun read(inputStream: InputStream): VocaData {
        val reader = BufferedReader(InputStreamReader(inputStream))
        val cards = mutableListOf<VocaCard>()
        val comments = mutableListOf<Pair<Int, String>>()
        var columnCount = 0
        val metadataArgs = mutableMapOf<String, String>()
        val showColumnsList = mutableListOf<List<Int>>()
        var header = false

        reader.use { br ->
            br.lineSequence().forEachIndexed { lineIndex, line ->
                when {
                    line.startsWith("#--") -> {
                        val parts = line.substring(3).split(" ", limit = 2)
                        val key = parts[0]
                        val value = if (parts.size > 1) parts[1] else ""
                        if (key == "showcolumns") {
                            metadataArgs[key] = (metadataArgs[key]?.let { "$it;" } ?: "") + value
                        } else {
                            metadataArgs[key] = value
                        }
                    }
                    line.startsWith("#") -> comments.add(cards.size to line)
                    line.isNotEmpty() -> {
                        val card = parseLine(line)
                        if (lineIndex == 0 && !line.contains("deck#") && !line.contains("due@")) {
                            val upper = line.uppercase()
                            if (line == upper) {
                                metadataArgs["columns"] = card.fields.joinToString(",")
                                header = true
                            }
                        }
                        if (card.fields.size > columnCount) columnCount = card.fields.size
                        cards.add(card)
                    }
                    else -> comments.add(cards.size to line)
                }
            }
        }

        val columns = metadataArgs["columns"]
            ?.split(",")?.map { it.trim() }
            ?: (1..columnCount).map { "column#$it" }

        val showColumns = metadataArgs["showcolumns"]
            ?.split(";")
            ?.mapNotNull { group ->
                val indices = group.split(",").map { columns.indexOf(it.trim()) }.filter { it != -1 }
                indices.takeIf { it.isNotEmpty() }
            }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(listOf(0), (1 until columns.size).toList())

        val decks = metadataArgs["decks"]?.split(",")?.map { it.trim() } ?: emptyList()
        val intervals = metadataArgs["intervals"]?.split(",")?.map { it.trim().toLong() } ?: emptyList()

        val session = VocaSession(
            columns = columns,
            decks = decks,
            intervals = intervals,
            returnToFirst = metadataArgs.containsKey("returntofirst"),
            showColumns = showColumns,
            listDelimiter = metadataArgs["listdelimiter"],
            header = header
        )
        return VocaData(session, cards, comments)
    }

    private fun parseLine(line: String): VocaCard {
        val fields = mutableListOf<String>()
        var due: LocalDateTime? = null
        var deck = 0
        for (part in line.split("\t")) {
            when {
                part.startsWith("deck#") -> {
                    deck = (part.substring(5).toIntOrNull() ?: 1) - 1
                }
                part.startsWith("due@") -> {
                    due = try { LocalDateTime.parse(part.substring(4), dateFormatter) } catch (e: Exception) { null }
                }
                part == "-" -> fields.add("")
                part.isNotEmpty() -> fields.add(part.trim())
                else -> fields.add("")
            }
        }
        return VocaCard(fields, due, deck)
    }

    fun write(outputStream: OutputStream, data: VocaData) {
        val writer = PrintWriter(outputStream)
        if (data.session.header) {
            writer.println(data.session.columns.joinToString("\t"))
        }
        val commentsMap = data.comments.groupBy { it.first }
        data.cards.forEachIndexed { index, card ->
            commentsMap[index]?.forEach { writer.println(it.second) }
            writer.println(writeCard(card, data.session.columns.size))
        }
        commentsMap[data.cards.size]?.forEach { writer.println(it.second) }

        if (data.session.decks.isNotEmpty())
            writer.println("#--decks " + data.session.decks.joinToString(","))
        if (data.session.intervals.isNotEmpty())
            writer.println("#--intervals " + data.session.intervals.joinToString(","))
        data.session.listDelimiter?.let { writer.println("#--listdelimiter $it") }
        if (data.session.returnToFirst) writer.println("#--returntofirst")
        if (data.session.columns.isNotEmpty() && !data.session.header)
            writer.println("#--columns " + data.session.columns.joinToString(","))
        data.session.showColumns.forEach { group ->
            writer.println("#--showcolumns " + group.joinToString(",") { data.session.columns[it] })
        }
        writer.flush()
    }

    private fun writeCard(card: VocaCard, columnCount: Int): String {
        val parts = card.fields.toMutableList()
        while (parts.size < columnCount) parts.add("")
        val line = parts.joinToString("\t")
        val deckStr = if (card.deck > 0) "\tdeck#${card.deck + 1}" else "\t"
        val dueStr = card.due?.let { "\tdue@${it.format(dateFormatter)}" } ?: "\t"
        return "$line$deckStr$dueStr"
    }
}
