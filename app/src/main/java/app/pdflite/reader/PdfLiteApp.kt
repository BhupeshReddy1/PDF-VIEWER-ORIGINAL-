package app.pdflite.reader

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class PdfLiteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
    }
}
