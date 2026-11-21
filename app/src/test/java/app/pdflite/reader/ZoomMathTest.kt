package app.pdflite.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomMathTest {
    @Test fun clampsToMax() = assertEquals(MAX_ZOOM, applyZoom(2.5f, 2f), 0.001f)
    @Test fun clampsToMin() = assertEquals(MIN_ZOOM, applyZoom(1.1f, 0.1f), 0.001f)
    @Test fun scalesNormally() = assertEquals(1.5f, applyZoom(1f, 1.5f), 0.001f)
}
