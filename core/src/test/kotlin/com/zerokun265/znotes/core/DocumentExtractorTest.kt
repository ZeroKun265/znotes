package com.zerokun265.znotes.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocumentExtractorTest {

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, body) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun extractsPptxSlidesInOrder() {
        val bytes = zipOf(
            "docProps/core.xml" to """<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Lecture 1</dc:title></cp:coreProperties>""",
            "ppt/slides/slide2.xml" to """<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr><p:txBody><a:p><a:r><a:t>Second Slide</a:t></a:r></a:p></p:txBody></p:sp><p:sp><p:nvSpPr><p:nvPr/></p:nvSpPr><p:txBody><a:p><a:r><a:t>Point A</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>""",
            "ppt/slides/slide1.xml" to """<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:nvSpPr><p:nvPr><p:ph type="ctrTitle"/></p:nvPr></p:nvSpPr><p:txBody><a:p><a:r><a:t>Intro</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>"""
        )
        val doc = DocumentExtractor.extractPptx(ByteArrayInputStream(bytes))
        assertEquals("Lecture 1", doc.title)
        assertEquals(2, doc.pages.size)
        assertEquals("Intro", doc.pages[0].title)
        assertEquals("Second Slide", doc.pages[1].title)
        assertEquals("Point A", doc.pages[1].blocks[0].text)
    }

    @Test
    fun extractsDocxHeadingsAndParagraphs() {
        val bytes = zipOf(
            "word/document.xml" to """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Chapter One</w:t></w:r></w:p><w:p><w:r><w:t>Hello world.</w:t></w:r></w:p></w:body></w:document>"""
        )
        val doc = DocumentExtractor.extractDocx(ByteArrayInputStream(bytes))
        assertEquals(1, doc.pages.size)
        assertTrue(doc.pages[0].blocks[0].isHeading)
        assertEquals("Chapter One", doc.pages[0].blocks[0].text)
        assertEquals("Hello world.", doc.pages[0].blocks[1].text)
    }

    @Test
    fun extractsEpubSpineChapters() {
        val bytes = zipOf(
            "META-INF/container.xml" to """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OEBPS/content.opf" to """<package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:title>Sample Book</dc:title></metadata><manifest><item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>""",
            "OEBPS/ch1.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><h1>Prologue</h1><p>Once upon a time &amp; more.</p></body></html>"""
        )
        val doc = DocumentExtractor.extractEpub(ByteArrayInputStream(bytes))
        assertEquals("Sample Book", doc.title)
        assertEquals(1, doc.pages.size)
        assertEquals("Prologue", doc.pages[0].title)
        assertEquals("Once upon a time & more.", doc.pages[0].blocks[1].text)
    }
}
