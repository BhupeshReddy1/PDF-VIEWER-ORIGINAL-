package app.pdflite.reader

import android.graphics.Bitmap
import android.util.LruCache
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

data class PageSize(val width: Float, val height: Float)

private val renderDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

/**
 * All PDF library usage lives here, so the renderer can be swapped later
 * (e.g. for a faster native engine) without touching the UI.
 */
class PdfEngine private constructor(
    private val doc: PDDocument,
    val pageSizes: List<PageSize>,
) : Closeable {

    private val lock = Any()
    private var closed = false
    private val renderer = PDFRenderer(doc)
    private val cache = object : LruCache<Int, Bitmap>(60 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }

    val pageCount get() = pageSizes.size

    fun cached(index: Int): Bitmap? = cache.get(index)

    /** Renders page [index] so it is [targetWidthPx] wide. Returns null on failure. */
    suspend fun render(index: Int, targetWidthPx: Int): Bitmap? {
        cache.get(index)?.let { return it }
        return withContext(renderDispatcher) {
            cache.get(index) ?: synchronized(lock) {
                if (closed) return@synchronized null
                try {
                    val bmp = renderer.renderImage(index, targetWidthPx / pageSizes[index].width)
                    cache.put(index, bmp)
                    bmp
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    cache.evictAll()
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
        }
    }

    companion object {
        /** Throws InvalidPasswordException if the file needs a (different) password. */
        suspend fun open(file: File, password: String): PdfEngine = withContext(Dispatchers.IO) {
            val doc = PDDocument.load(file, password)
            try {
                val sizes = (0 until doc.numberOfPages).map { i ->
                    val page = doc.getPage(i)
                    val box = page.cropBox
                    if (page.rotation % 180 != 0) PageSize(box.height, box.width)
                    else PageSize(box.width, box.height)
                }
                PdfEngine(doc, sizes)
            } catch (t: Throwable) {
                runCatching { doc.close() }
                throw t
            }
        }
    }
}
