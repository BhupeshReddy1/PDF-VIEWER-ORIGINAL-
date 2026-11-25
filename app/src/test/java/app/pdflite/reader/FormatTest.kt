package app.pdflite.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test fun bytes() = assertEquals("500 B", formatSize(500))
    @Test fun kilobytes() = assertEquals("2 KB", formatSize(2048))
    @Test fun megabytes() = assertEquals("1.5 MB", formatSize(1_572_864))
}
