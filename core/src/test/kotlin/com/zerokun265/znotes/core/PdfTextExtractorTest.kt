package com.zerokun265.znotes.core

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PdfTextExtractorTest {

    private fun deflate(text: String): ByteArray {
        val raw = text.toByteArray(Charsets.ISO_8859_1)
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) bos.write(buf, 0, n)
        }
        deflater.end()
        return bos.toByteArray()
    }

    @Test
    fun extractsPlainAndFlateDecodeAndToUnicodeTextPerPage() {
        val page1Stream = "BT /F1 12 Tf 72 720 Td [(Fire) -200 (ball) -220 (Spell)] TJ 0 -16 Td (8d6 fire damage) Tj ET"
        val cmapText = """
            /CIDInit /ProcSet findresource begin
            1 beginbfrange
            <0001> <0004> <0041>
            endbfrange
            1 beginbfchar
            <0005> <0020>
            endbfchar
            endcmap
        """.trimIndent()
        val page2Compressed = deflate("BT /F2 12 Tf <00010002000500030004> Tj ET")

        val bos = ByteArrayOutputStream()
        fun w(s: String) = bos.write(s.toByteArray(Charsets.ISO_8859_1))

        w("%PDF-1.4\n")
        w("1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n")
        w("2 0 obj << /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >> endobj\n")
        w("3 0 obj << /Type /Page /Parent 2 0 R /Contents 5 0 R >> endobj\n")
        w("4 0 obj << /Type /Page /Parent 2 0 R /Contents 6 0 R /Resources << /Font << /F2 7 0 R >> >> >> endobj\n")
        w("5 0 obj << /Length ${page1Stream.length} >> stream\n$page1Stream\nendstream endobj\n")
        w("6 0 obj << /Filter /FlateDecode /Length ${page2Compressed.size} >> stream\n")
        bos.write(page2Compressed)
        w("\nendstream endobj\n")
        w("7 0 obj << /Type /Font /Subtype /Type0 /ToUnicode 8 0 R >> endobj\n")
        w("8 0 obj << /Length ${cmapText.length} >> stream\n$cmapText\nendstream endobj\n")
        w("trailer << /Root 1 0 R >>\n%%EOF\n")

        val texts = PdfTextExtractor.extractPageTexts(bos.toByteArray())
        assertEquals(2, texts.size)
        assertTrue(texts[0].contains("Fire ball Spell"), "Got: ${texts[0]}")
        assertTrue(texts[0].contains("8d6 fire damage"), "Got: ${texts[0]}")
        assertEquals("AB CD", texts[1])
    }

    @Test
    fun handlesScannedPdfWithNoTextCleanly() {
        val pdf = """
            %PDF-1.4
            1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
            2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj
            3 0 obj << /Type /Page /Parent 2 0 R /Contents 4 0 R >> endobj
            4 0 obj << /Length 14 >> stream
            q 100 0 0 100 0 0 cm /Im0 Do Q
            endstream endobj
            trailer << /Root 1 0 R >>
            %%EOF
        """.trimIndent().toByteArray(Charsets.ISO_8859_1)

        val texts = PdfTextExtractor.extractPageTexts(pdf)
        assertEquals(1, texts.size)
        assertEquals("", texts[0])
    }
}
