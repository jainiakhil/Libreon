// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.extract

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EmbeddedPartsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun zip(vararg parts: Pair<String, String>): File = temp.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            parts.forEach { (name, text) ->
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
            }
        }
    }

    private fun word(body: String) = zip("word/document.xml" to """<w:document xmlns:w="w"><w:body>$body</w:body></w:document>""")
    private fun cell(text: String, props: String = "") = "<w:tc>$props<w:p><w:r><w:t>$text</w:t></w:r></w:p></w:tc>"

    @Test fun picturesInNaturalOrderWithoutDrawings() {
        val doc = zip(
            "word/media/image10.png" to "ten", "word/media/image2.JPG" to "two", "word/media/image1.emf" to "x",
            "docProps/thumbnail.jpeg" to "x", "word/document.xml" to "<w:document/>",
        )
        val files = EmbeddedParts.copyPictures(doc, temp.newFolder(), 10)
        assertEquals(listOf("1.jpg", "2.png"), files.map { it.name })
        assertEquals(listOf("two", "ten"), files.map { it.readText() })
    }

    @Test fun pictureNamesCannotLeaveTheFolder() {
        val dir = temp.newFolder()
        EmbeddedParts.copyPictures(zip("word/media/../../../evil.png" to "x", "Pictures/a.png" to "ok"), dir, 10)
        assertEquals(listOf("1.png"), dir.list()!!.toList())
        assertFalse(File(dir.parentFile, "evil.png").exists())
    }

    @Test fun wordTableWithMergedCells() {
        val doc = word(
            "<w:p><w:r><w:t>Before</w:t></w:r></w:p><w:tbl><w:tr>${cell("Name")}${cell("A &amp; B", """<w:tcPr><w:gridSpan w:val="2"/></w:tcPr>""")}</w:tr>" +
                "<w:tr>${cell("x")}${cell("1")}<w:tc><w:p><w:r><w:t>two</w:t></w:r></w:p><w:p><w:r><w:t>lines</w:t></w:r></w:p></w:tc></w:tr></w:tbl>",
        )
        assertEquals(listOf(listOf(listOf("Name", "A & B", ""), listOf("x", "1", "two\nlines"))), EmbeddedParts.tables(doc))
    }

    @Test fun tableInsideACellIsItsOwn() {
        val doc = word("<w:tbl><w:tr><w:tc><w:p><w:r><w:t>out</w:t></w:r></w:p><w:tbl><w:tr>${cell("in")}</w:tr></w:tbl></w:tc>${cell("next")}</w:tr></w:tbl>")
        assertEquals(listOf(listOf(listOf("out", "next")), listOf(listOf("in"))), EmbeddedParts.tables(doc))
    }

    @Test fun slidesInOrderAndEmptyTablesLeftOut() {
        fun slide(text: String) = """<p:sld><a:t>no</a:t><a:tbl><a:tr><a:tc><a:txBody><a:p><a:r><a:t>$text</a:t></a:r></a:p></a:txBody></a:tc></a:tr></a:tbl></p:sld>"""
        val doc = zip("ppt/slides/slide10.xml" to slide("last"), "ppt/slides/slide2.xml" to slide("first"), "ppt/slides/slide3.xml" to slide(" "))
        assertEquals(listOf(listOf(listOf("first")), listOf(listOf("last"))), EmbeddedParts.tables(doc))
    }

    @Test fun openDocumentTable() {
        val doc = zip(
            "content.xml" to """<office:text><table:table><table:table-row><table:table-cell table:number-columns-repeated="2"><text:p>a<text:s text:c="2"/>b</text:p></table:table-cell>""" +
                """<table:covered-table-cell/></table:table-row></table:table></office:text>""",
        )
        assertEquals(listOf(listOf(listOf("a  b", "a  b", ""))), EmbeddedParts.tables(doc))
    }

    @Test fun csvQuotesWhatNeedsIt() {
        assertEquals("a,\"b,c\",\"say \"\"hi\"\"\"\r\n\"1\n2\",,\r\n", EmbeddedParts.toCsv(listOf(listOf("a", "b,c", "say \"hi\""), listOf("1\n2", "", ""))))
    }

    @Test fun recognisesPackages() {
        assertTrue(EmbeddedParts.isOfficePackage(word("")))
        assertFalse(EmbeddedParts.isOfficePackage(zip("Index/Document.iwa" to "x")))
        assertFalse(EmbeddedParts.isOfficePackage(temp.newFile().apply { writeText("%PDF-1.7") }))
    }
}
