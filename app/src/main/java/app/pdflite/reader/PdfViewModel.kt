package app.pdflite.reader

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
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
    data class Ready(val name: String, val engine: PdfEngine) : PdfUiState
    data class Failed(val message: String) : PdfUiState
}

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow<PdfUiState>(PdfUiState.Empty)
    val state: StateFlow<PdfUiState> = _state.asStateFlow()

    private var cachedFile: File? = null
    private var displayName = ""
    private var job: Job? = null

    fun open(uri: Uri) {
        job?.cancel()
        job = viewModelScope.launch {
            closeEngine()
            displayName = queryName(uri)
            _state.value = PdfUiState.Loading(displayName)
            try {
                cachedFile = withContext(Dispatchers.IO) { copyToCache(uri) }
                tryOpen("")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = PdfUiState.Failed("Couldn't open this file: ${e.message ?: "unknown error"}")
            }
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

    private suspend fun tryOpen(password: String) {
        val file = cachedFile ?: return
        _state.value = PdfUiState.Loading(displayName)
        try {
            _state.value = PdfUiState.Ready(displayName, PdfEngine.open(file, password))
        } catch (e: InvalidPasswordException) {
            _state.value = PdfUiState.NeedsPassword(displayName, wrong = password.isNotEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = PdfUiState.Failed("Couldn't read this PDF: ${e.message ?: "unknown error"}")
        }
    }

    private fun copyToCache(uri: Uri): File {
        deleteCache()
        val out = File(getApplication<Application>().cacheDir, "current.pdf")
        val input = getApplication<Application>().contentResolver.openInputStream(uri)
            ?: error("cannot read file")
        input.use { src -> out.outputStream().use { src.copyTo(it) } }
        return out
    }

    private fun queryName(uri: Uri): String = runCatching {
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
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
