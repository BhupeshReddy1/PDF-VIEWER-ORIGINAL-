package app.pdflite.reader

import android.app.Application
import java.io.File

class PdfLiteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Remove the copy left behind by the last "Share" (the receiving app has had it by now).
        File(cacheDir, SHARED_DIR).deleteRecursively()
    }
}
