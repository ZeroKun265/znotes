package com.zerokun265.znotes.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfOutlineExtractorTest {

    @Test
    fun `extractOutlines parses nested chapter and section bookmarks with UTF-16BE titles`() {
        val pdf = """
            %PDF-1.4
            1 0 obj << /Type /Catalog /Pages 2 0 R /Outlines 10 0 R >> endobj
            2 0 obj << /Type /Pages /Kids [3 0 R 4 0 R 5 0 R] /Count 3 >> endobj
            3 0 obj << /Type /Page /Parent 2 0 R >> endobj
            4 0 obj << /Type /Page /Parent 2 0 R >> endobj
            5 0 obj << /Type /Page /Parent 2 0 R >> endobj
            10 0 obj << /Type /Outlines /First 11 0 R /Last 13 0 R >> endobj
            11 0 obj << /Title (Chapter 1: Intro) /Parent 10 0 R /Next 13 0 R /First 12 0 R /Dest [3 0 R /Fit] >> endobj
            12 0 obj << /Title <FEFF00530065006300740069006F006E00200031> /Parent 11 0 R /A << /S /GoTo /D [4 0 R /XYZ 0 800 null] >> >> endobj
            13 0 obj << /Title (Chapter 2: Summary) /Parent 10 0 R /Dest [5 0 R /Fit] >> endobj
            trailer << /Root 1 0 R >>
            %%EOF
        """.trimIndent().toByteArray(Charsets.ISO_8859_1)

        val outlines = PdfOutlineExtractor.extractOutlines(pdf)
        assertEquals(3, outlines.size)
        assertEquals(OutlineEntry("Chapter 1: Intro", 0, 0), outlines[0])
        assertEquals(OutlineEntry("Section 1", 1, 1), outlines[1])
        assertEquals(OutlineEntry("Chapter 2: Summary", 2, 0), outlines[2])
    }
}
