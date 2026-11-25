package app.pdflite.reader

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * One known file. [id] is the SHA-256 of its contents, so the same file opened
 * from different places is one entry.
 * lastOpened > 0 means "shows in History"; starred means "shows in Starred".
 */
data class LibraryEntry(
    val id: String,
    val name: String,
    val uri: String?,
    val lastOpened: Long,
    val starred: Boolean,
    val size: Long,
)

private const val MAX_HISTORY = 50

/**
 * History + starred metadata in a small JSON file. Starred files also get a private
 * copy in the app's own storage so they can always be reopened.
 */
class LibraryStore(context: Context) {
    private val file = File(context.filesDir, "library.json")
    private val starredDir = File(context.filesDir, "starred").apply { mkdirs() }

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<LibraryEntry>> = _entries.asStateFlow()

    fun starredFile(id: String) = File(starredDir, "$id.pdf")

    @Synchronized
    fun recordOpened(id: String, name: String, uri: String?, size: Long) {
        val old = _entries.value.firstOrNull { it.id == id }
        val updated = (old ?: LibraryEntry(id, name, uri, 0L, false, size)).copy(
            name = name,
            uri = uri ?: old?.uri,
            lastOpened = System.currentTimeMillis(),
            size = size,
        )
        commit(listOf(updated) + _entries.value.filter { it.id != id })
    }

    /** [source] is the file to copy when starring (the currently open PDF). */
    @Synchronized
    fun setStarred(id: String, star: Boolean, source: File?) {
        val old = _entries.value.firstOrNull { it.id == id } ?: return
        if (star) {
            val dest = starredFile(id)
            if (!dest.exists()) {
                if (source == null) return
                source.copyTo(dest, overwrite = true)
            }
        } else {
            starredFile(id).delete()
        }
        commit(_entries.value.map { if (it.id == id) old.copy(starred = star) else it })
    }

    @Synchronized
    fun removeFromHistory(id: String) {
        commit(_entries.value.map { if (it.id == id) it.copy(lastOpened = 0L) else it })
    }

    @Synchronized
    fun clearHistory() {
        commit(_entries.value.map { it.copy(lastOpened = 0L) })
    }

    private fun normalize(list: List<LibraryEntry>): List<LibraryEntry> {
        var history = 0
        return list
            .filter { it.starred || it.lastOpened > 0 }
            .sortedByDescending { it.lastOpened }
            .filter { it.starred || ++history <= MAX_HISTORY }
    }

    private fun commit(list: List<LibraryEntry>) {
        val clean = normalize(list)
        _entries.value = clean
        val arr = JSONArray()
        clean.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("name", e.name)
                if (e.uri != null) put("uri", e.uri)
                put("lastOpened", e.lastOpened)
                put("starred", e.starred)
                put("size", e.size)
            })
        }
        val tmp = File(file.parentFile, "library.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    private fun load(): List<LibraryEntry> = runCatching {
        if (!file.exists()) return@runCatching emptyList<LibraryEntry>()
        val arr = JSONArray(file.readText())
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            LibraryEntry(
                id = o.getString("id"),
                name = o.getString("name"),
                uri = o.optString("uri", "").ifEmpty { null },
                lastOpened = o.optLong("lastOpened", 0L),
                starred = o.optBoolean("starred", false),
                size = o.optLong("size", 0L),
            )
        }
    }.getOrDefault(emptyList())
}
