package app.pdflite.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.util.LruCache
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfiumCore
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

data class PageSize(val width: Float, val height: Float)

/** Thrown when the PDF needs a password, or the supplied one is wrong. */
class PdfPasswordRequiredException : Exception("Password required")

private val renderDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

private fun Throwable.looksLikePasswordError(): Boolean =
    generateSequence(this) { it.cause }.any {
        it.javaClass.simpleName.contains("password", ignoreCase = true) ||
            it.message?.contains("password", ignoreCase = true) == true
    }

/**
 * All PDF library usage lives here (PDFium, the engine used by Chrome),
 * so the renderer can be swapped without touching the UI.
 */
class PdfEngine private constructor(
    @Suppress("unused") private val core: PdfiumCore,
    private val doc: PdfDocument,
    private val fd: ParcelFileDescriptor,
    val pageSizes: List<PageSize>,
) : Closeable {

    private val lock = Any()
    private var closed = false
    private val cache = object : LruCache<Int, Bitmap>(60 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }

    /** Last render error, shown in the UI to make problems easy to diagnose. */
    @Volatile
    var lastError: String? = null
        private set

    val pageCount get() = pageSizes.size

    fun cached(index: Int): Bitmap? = cache.get(index)

    /** Renders page [index] so it is [targetWidthPx] wide. Returns null on failure. */
    suspend fun render(index: Int, targetWidthPx: Int): Bitmap? {
        cache.get(index)?.let { return it }
        return withContext(renderDispatcher) {
            cache.get(index) ?: synchronized(lock) {
                if (closed) return@synchronized null
                try {
                    val size = pageSizes[index]
                    val w = targetWidthPx
                    val h = (targetWidthPx * size.height / size.width).roundToInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    val page = doc.openPage(index) ?: error("cannot open page")
                    try {
                        page.renderPageBitmap(bmp, 0, 0, w, h)
                    } finally {
                        page.close()
                    }
                    cache.put(index, bmp)
                    bmp
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                    null
                } catch (e: OutOfMemoryError) {
                    cache.evictAll()
                    lastError = "Out of memory"
                    null
                }
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            cache.evictAll()
            runCatching { doc.close() }
            runCatching { fd.close() }
        }
    }

    companion object {
        /** Throws [PdfPasswordRequiredException] if the file needs a (different) password. */
        suspend fun open(context: Context, file: File, password: String): PdfEngine =
            withContext(Dispatchers.IO) {
                val core = PdfiumCore(context.applicationContext)
                val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val doc = try {
                    core.newDocument(fd, password.ifEmpty { null })
                } catch (e: Exception) {
                    runCatching { fd.close() }
                    if (e.looksLikePasswordError()) throw PdfPasswordRequiredException()
                    throw e
                }
                try {
                    val sizes = (0 until doc.getPageCount()).map { i ->
                        val page = doc.openPage(i) ?: error("cannot open page ${i + 1}")
                        try {
                            PageSize(page.getPageWidthPoint().toFloat(), page.getPageHeightPoint().toFloat())
                        } finally {
                            page.close()
                        }
                    }
                    PdfEngine(core, doc, fd, sizes)
                } catch (t: Throwable) {
                    runCatching { doc.close() }
                    runCatching { fd.close() }
                    throw t
                }
            }
    }
}
