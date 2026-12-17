package app.pdflite.reader

import android.app.Application
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface PdfUiState {
    data object Empty : PdfUiState
    data class Loading(val name: String) : PdfUiState
    data class NeedsPassword(val name: String, val wrong: Boolean) : PdfUiState
    data class Ready(val name: String, val id: String, val engine: PdfEngine) : PdfUiState
    data class Failed(val message: String) : PdfUiState
}

private const val UNAVAILABLE =
    "This file can't be opened any more. The app that shared it no longer allows access. " +
        "Open it again from its source (e.g. the email), and star it to keep a copy here."

/** Folder inside cacheDir that holds the copy handed to other apps by "Share". */
const val SHARED_DIR = "shared"

/** Makes a display name safe to use as a file name, and makes sure it ends in .pdf. */
fun safePdfName(name: String): String {
    val base = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().ifEmpty { "document" }
    return if (base.endsWith(".pdf", ignoreCase = true)) base else "$base.pdf"
}

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    val store = LibraryStore(app)
    val prefs = Prefs(app)

    private val _state = MutableStateFlow<PdfUiState>(PdfUiState.Empty)
    val state: StateFlow<PdfUiState> = _state.asStateFlow()

    private val resolver: ContentResolver get() = getApplication<Application>().contentResolver
    private var cachedFile: File? = null
    private var displayName = ""
    private var currentUri: String? = null
    private var currentId = ""
    private var job: Job? = null

    /** Open a file from "Open with", Share, or the file picker. */
    fun open(uri: Uri) {
        // Works when the sender offers a persistable grant (file picker does); ignored otherwise.
        runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        launchOpen(queryName(uri), uri.toString()) { resolver.openInputStream(uri) }
    }

    /** Open from Starred / History. */
    fun openEntry(e: LibraryEntry) {
        val copy = store.starredFile(e.id)
        val uri = e.uri
        when {
            e.starred && copy.exists() -> launchOpen(e.name, uri) { copy.inputStream() }
            uri != null -> launchOpen(e.name, uri) { resolver.openInputStream(Uri.parse(uri)) }
            else -> _state.value = PdfUiState.Failed(UNAVAILABLE)
        }
    }

    fun submitPassword(password: String) {
        job?.cancel()
        job = viewModelScope.launch { tryOpen(password) }
    }

    fun cancelPassword() {
        deleteCache()
        _state.value = PdfUiState.Empty
    }

    /** Close the current document and go back to the tabs. */
    fun close() {
        job?.cancel()
        closeEngine()
        deleteCache()
        _state.value = PdfUiState.Empty
    }

    fun toggleStar() {
        val s = _state.value as? PdfUiState.Ready ?: return
        val star = store.entries.value.none { it.id == s.id && it.starred }
        val src = cachedFile
        viewModelScope.launch(Dispatchers.IO) { runCatching { store.setStarred(s.id, star, src) } }
    }

    /** Suggested file name for "Save a copy" / "Share" (always ends in .pdf). */
    fun suggestedFileName(): String = safePdfName(displayName)

    /**
     * "Save a copy": writes the open PDF to [dest], a location the user picked in the
     * system "Save to" screen (Downloads, any folder, Google Drive, ...).
     */
    fun saveCopy(dest: Uri, onDone: (Boolean) -> Unit) {
        val src = cachedFile ?: return onDone(false)
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    (resolver.openOutputStream(dest, "wt") ?: throw FileNotFoundException()).use { out ->
                        src.inputStream().use { it.copyTo(out) }
                    }
                }.isSuccess
            }
            onDone(ok)
        }
    }

    /**
     * "Share": copies the open PDF into cache/shared/ under its real name and returns a
     * content:// Uri other apps (WhatsApp, Gmail, Drive...) can read via FileProvider.
     */
    fun prepareShare(onReady: (Uri?) -> Unit) {
        val src = cachedFile ?: return onReady(null)
        val app = getApplication<Application>()
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(app.cacheDir, SHARED_DIR)
                    dir.deleteRecursively() // only keep the latest shared file
                    dir.mkdirs()
                    val out = File(dir, safePdfName(displayName))
                    src.copyTo(out, overwrite = true)
                    FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", out)
                }.getOrNull()
            }
            onReady(uri)
        }
    }

    fun unstar(id: String) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { store.setStarred(id, false, null) } }
    }

    fun removeFromHistory(id: String) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { store.removeFromHistory(id) } }
    }

    fun clearHistory() {
        viewModelScope.launch(Dispatchers.IO) { runCatching { store.clearHistory() } }
    }

    private fun launchOpen(name: String, uri: String?, input: () -> InputStream?) {
        job?.cancel()
        job = viewModelScope.launch {
            closeEngine()
            displayName = name
            currentUri = uri
            _state.value = PdfUiState.Loading(name)
            try {
                withContext(Dispatchers.IO) { copyToCache(input) }
                tryOpen("")
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                _state.value = PdfUiState.Failed(UNAVAILABLE)
            } catch (e: FileNotFoundException) {
                _state.value = PdfUiState.Failed(UNAVAILABLE)
            } catch (e: Exception) {
                _state.value = PdfUiState.Failed("Couldn't open this file: ${e.message ?: "unknown error"}")
            }
        }
    }

    private suspend fun tryOpen(password: String) {
        val file = cachedFile ?: return
        _state.value = PdfUiState.Loading(displayName)
        try {
            val engine = PdfEngine.open(getApplication<Application>(), file, password)
            withContext(Dispatchers.IO) {
                runCatching { store.recordOpened(currentId, displayName, currentUri, file.length()) }
            }
            _state.value = PdfUiState.Ready(displayName, currentId, engine)
        } catch (e: PdfPasswordRequiredException) {
            _state.value = PdfUiState.NeedsPassword(displayName, wrong = password.isNotEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = PdfUiState.Failed("Couldn't read this PDF: ${e.message ?: "unknown error"}")
        }
    }

    /** Copies the PDF into cache and computes its SHA-256 (used as the file's id). */
    private fun copyToCache(input: () -> InputStream?) {
        deleteCache()
        val out = File(getApplication<Application>().cacheDir, "current.pdf")
        val digest = MessageDigest.getInstance("SHA-256")
        (input() ?: throw FileNotFoundException()).use { src ->
            out.outputStream().use { dst ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    dst.write(buf, 0, n)
                }
            }
        }
        cachedFile = out
        currentId = digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun queryName(uri: Uri): String = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "document.pdf"

    private fun closeEngine() {
        (_state.value as? PdfUiState.Ready)?.engine?.close()
    }

    // Don't leave a (possibly password-protected) PDF copy lying around in cache.
    private fun deleteCache() {
        cachedFile?.delete()
        cachedFile = null
    }

    override fun onCleared() {
        closeEngine()
        deleteCache()
    }
}
