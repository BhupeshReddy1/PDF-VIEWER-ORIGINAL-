package app.pdflite.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class SafePdfNameTest {
    @Test fun keepsNormalName() = assertEquals("Report 2026.pdf", safePdfName("Report 2026.pdf"))
    @Test fun addsExtension() = assertEquals("invoice.pdf", safePdfName("invoice"))
    @Test fun keepsUpperCaseExtension() = assertEquals("SCAN.PDF", safePdfName("SCAN.PDF"))
    @Test fun replacesSlashes() = assertEquals("a_b_c.pdf", safePdfName("a/b\\c.pdf"))
    @Test fun emptyBecomesDocument() = assertEquals("document.pdf", safePdfName("  "))
}
