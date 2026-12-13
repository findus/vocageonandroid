package cc.trsk.vocageforandroid.ui

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the document provider reports about a stored file URI. */
data class FileMetadata(
    val name: String,
    val loading: Boolean = false,
    /** Path as far as it could be determined, or null if the provider doesn't expose one. */
    val path: String? = null,
    /** How the path was obtained, or why it couldn't be. */
    val pathSource: String? = null,
    /** Raw rows: label to value, in display order. */
    val entries: List<Pair<String, String>> = emptyList(),
    /** Set when the provider no longer resolves the URI. */
    val error: String? = null
)

object FileMetadataReader {
    private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

    fun read(context: Context, file: RecentFile): FileMetadata {
        val uri = file.uri
        val resolver = context.contentResolver
        val entries = mutableListOf<Pair<String, String>>()

        entries += "URI" to uri.toString()
        entries += "Authority" to (uri.authority ?: "—")
        val providerApp = uri.authority?.let {
            context.packageManager.resolveContentProvider(it, 0)?.packageName
        }
        entries += "Provider app" to (providerApp ?: "not installed / unknown")

        val docId = try { DocumentsContract.getDocumentId(uri) } catch (_: Exception) { null }
        entries += "Document ID" to (docId ?: "—")

        val perm = resolver.persistedUriPermissions.firstOrNull { it.uri == uri }
        entries += "Persisted permission" to if (perm == null) "none" else buildString {
            append(listOfNotNull(if (perm.isReadPermission) "read" else null, if (perm.isWritePermission) "write" else null).joinToString("+"))
            append(", granted ").append(timeFormat.format(Instant.ofEpochMilli(perm.persistedTime)))
        }

        // Every column the provider returns for its default projection.
        var error: String? = null
        try {
            resolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    for (i in 0 until c.columnCount) {
                        entries += c.getColumnName(i) to formatColumn(c, i)
                    }
                } else {
                    error = "Provider returned no row for this document."
                }
            } ?: run { error = "Provider returned no cursor." }
        } catch (e: Exception) {
            error = "${e.javaClass.simpleName}: ${e.message}"
        }

        val (path, source) = resolvePath(context, uri, docId)
        return FileMetadata(file.name, path = path, pathSource = source, entries = entries, error = error)
    }

    private fun formatColumn(c: Cursor, i: Int): String {
        val name = c.getColumnName(i)
        if (c.isNull(i)) return "null"
        return when (name) {
            DocumentsContract.Document.COLUMN_LAST_MODIFIED ->
                c.getLong(i).let { "${timeFormat.format(Instant.ofEpochMilli(it))} ($it)" }
            DocumentsContract.Document.COLUMN_SIZE -> "${c.getLong(i)} bytes"
            DocumentsContract.Document.COLUMN_FLAGS -> describeFlags(c.getInt(i))
            else -> c.getString(i) ?: "null"
        }
    }

    private fun describeFlags(flags: Int): String {
        val known = listOf(
            DocumentsContract.Document.FLAG_SUPPORTS_WRITE to "write",
            DocumentsContract.Document.FLAG_SUPPORTS_DELETE to "delete",
            DocumentsContract.Document.FLAG_SUPPORTS_RENAME to "rename",
            DocumentsContract.Document.FLAG_SUPPORTS_COPY to "copy",
            DocumentsContract.Document.FLAG_SUPPORTS_MOVE to "move",
            DocumentsContract.Document.FLAG_SUPPORTS_REMOVE to "remove",
            DocumentsContract.Document.FLAG_SUPPORTS_THUMBNAIL to "thumbnail",
            DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT to "virtual",
        ).filter { flags and it.first != 0 }.map { it.second }
        return "$flags (${known.joinToString(", ").ifEmpty { "none" }})"
    }

    /** Tries every way a generic provider can reveal a path; returns (path, how / why not). */
    private fun resolvePath(context: Context, uri: Uri, docId: String?): Pair<String?, String> {
        val tried = mutableListOf<String>()

        // 1. Official API. Nextcloud doesn't implement it.
        try {
            val p = DocumentsContract.findDocumentPath(context.contentResolver, uri)
            if (p != null && p.path.isNotEmpty()) {
                val names = p.path.map { id -> displayNameFor(context, uri.authority, id) ?: id }
                return names.joinToString("/", prefix = "/") to "DocumentsContract.findDocumentPath"
            }
            tried += "findDocumentPath: empty"
        } catch (e: Exception) {
            tried += "findDocumentPath: ${e.javaClass.simpleName}"
        }

        // 2. Legacy _data column (some local providers still fill it).
        try {
            context.contentResolver.query(uri, arrayOf("_data"), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { return it to "_data column" }
                }
            }
            tried += "_data: not provided"
        } catch (e: Exception) {
            tried += "_data: ${e.javaClass.simpleName}"
        }

        // 3. Path encoded in the document ID, e.g. "primary:Documents/words.tsv".
        if (uri.authority == "com.android.externalstorage.documents" && docId != null && ':' in docId) {
            val (volume, rel) = docId.split(':', limit = 2)
            return "$volume:/$rel" to "decoded from document ID"
        }
        tried += if (docId != null && Regex("^[0-9a-f]{32}/\\d+$").matches(docId)) {
            // Nextcloud: "<account hash>/<local filelist row id>" — no path, and the row id
            // changes whenever the app rebuilds its cache, which is what breaks stored links.
            "document ID is account/row ${docId.substringAfter('/')} (Nextcloud-style, no path)"
        } else {
            "document ID: opaque"
        }

        return null to "Not exposed by this provider (${tried.joinToString("; ")})"
    }

    private fun displayNameFor(context: Context, authority: String?, id: String): String? = try {
        val docUri = DocumentsContract.buildDocumentUri(authority, id)
        context.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Exception) { null }
}
