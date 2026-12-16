package com.zerokun265.znotes.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeDocumentParserTest {

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (k, v) ->
                z.putNextEntry(ZipEntry(k))
                z.write(v)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `parseDocx preserves bold color alignment images and tables`() {
        val docXml = """
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                        xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                        xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/><w:jc w:val="center"/></w:pPr>
                  <w:r><w:rPr><w:b/><w:color w:val="2563EB"/><w:sz w:val="36"/></w:rPr><w:t>Lab Report</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:drawing><wp:inline><wp:extent cx="2540000" cy="1270000"/><a:blip r:embed="rId1"/></wp:inline></w:drawing></w:r>
                </w:p>
                <w:tbl>
                  <w:tblGrid><w:gridCol w:w="3000"/><w:gridCol w:w="3000"/></w:tblGrid>
                  <w:tr>
                    <w:tc><w:tcPr><w:shd w:fill="E2E8F0"/></w:tcPr><w:p><w:r><w:t>Key</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Value</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent().toByteArray()
        val relsXml = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="media/chart.png"/>
            </Relationships>
        """.trimIndent().toByteArray()
        val zip = buildZip(
            mapOf(
                "word/document.xml" to docXml,
                "word/_rels/document.xml.rels" to relsXml,
                "word/media/chart.png" to byteArrayOf(1, 2, 3, 4)
            )
        )

        val parsed = OfficeDocumentParser.parseDocx(ByteArrayInputStream(zip))
        assertEquals(3, parsed.blocks.size)
        val heading = parsed.blocks[0] as DocxBlock.Paragraph
        assertEquals(OfficeAlign.CENTER, heading.align)
        assertTrue(heading.isHeading)
        assertEquals(18f, heading.runs.first().fontSizePt, 0.1f)
        assertEquals(0xFF2563EB.toInt(), heading.runs.first().color)

        val imgPara = parsed.blocks[1] as DocxBlock.Paragraph
        assertEquals("word/media/chart.png", imgPara.runs.first().imagePath)
        assertNotNull(parsed.media["word/media/chart.png"])

        val tbl = parsed.blocks[2] as DocxBlock.Table
        assertEquals(1, tbl.rows.size)
        assertEquals(2, tbl.rows[0].cells.size)
        assertEquals(0xFFE2E8F0.toInt(), tbl.rows[0].cells[0].shadingColor)
    }

    @Test
    fun `parsePptx preserves slide geometry theme colors background and images`() {
        val presXml = """
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent().toByteArray()
        val presRels = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent().toByteArray()
        val slideXml = """
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                   xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:cSld>
                <p:bg><p:bgPr><a:solidFill><a:srgbClr val="0F172A"/></a:solidFill></p:bgPr></p:bg>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="609600" y="342900"/><a:ext cx="10972800" cy="1371600"/></a:xfrm>
                      <a:prstGeom prst="roundRect"/>
                      <a:solidFill><a:srgbClr val="1E3A8A"/></a:solidFill>
                    </p:spPr>
                    <p:txBody>
                      <a:p><a:r><a:rPr sz="3600" b="1"/><a:t>Thermodynamics</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                  <p:pic>
                    <p:blipFill><a:blip r:embed="rIdImg"/></p:blipFill>
                    <p:spPr><a:xfrm><a:off x="609600" y="2057400"/><a:ext cx="4876800" cy="3429000"/></a:xfrm></p:spPr>
                  </p:pic>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent().toByteArray()
        val slideRels = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rIdImg" Target="../media/diagram.png"/>
            </Relationships>
        """.trimIndent().toByteArray()

        val zip = buildZip(
            mapOf(
                "ppt/presentation.xml" to presXml,
                "ppt/_rels/presentation.xml.rels" to presRels,
                "ppt/slides/slide1.xml" to slideXml,
                "ppt/slides/_rels/slide1.xml.rels" to slideRels,
                "ppt/media/diagram.png" to byteArrayOf(9, 8, 7)
            )
        )

        val parsed = OfficeDocumentParser.parsePptx(ByteArrayInputStream(zip))
        assertEquals(960f, parsed.slideWidthPt, 1f)
        assertEquals(540f, parsed.slideHeightPt, 1f)
        assertEquals(1, parsed.slides.size)
        val slide = parsed.slides[0]
        assertEquals("Thermodynamics", slide.title)
        assertEquals(0xFF0F172A.toInt(), slide.backgroundColor)
        assertEquals(2, slide.elements.size)
        val shape = slide.elements[0] as PptxElement.Shape
        assertEquals("roundRect", shape.presetGeom)
        assertEquals(0xFF1E3A8A.toInt(), shape.fillColor)
        val pic = slide.elements[1] as PptxElement.Image
        assertEquals("ppt/media/diagram.png", pic.imagePath)
    }
}
