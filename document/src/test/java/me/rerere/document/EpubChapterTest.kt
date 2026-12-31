package me.rerere.document

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubChapterTest {
    @Test
    fun spineOrderBecomesStableReadingChapters() {
        val file = File.createTempFile("reading-", ".epub")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                fun add(path: String, text: String) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
                add("META-INF/container.xml", """
                    <?xml version="1.0"?>
                    <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles>
                    </container>
                """.trimIndent())
                add("OEBPS/content.opf", """
                    <?xml version="1.0"?>
                    <package xmlns="http://www.idpf.org/2007/opf">
                      <manifest>
                        <item id="c1" href="one.xhtml" media-type="application/xhtml+xml"/>
                        <item id="c2" href="two.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine><itemref idref="c2"/><itemref idref="c1"/></spine>
                    </package>
                """.trimIndent())
                add("OEBPS/one.xhtml", "<html><body><h1>第一章</h1><p>one</p></body></html>")
                add("OEBPS/two.xhtml", "<html><body><h1>第二章</h1><p>two</p></body></html>")
            }

            val chapters = EpubParser.parseChapters(file) { namespaces ->
                org.kxml2.io.KXmlParser().apply {
                    setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, namespaces)
                }
            }

            assertEquals(listOf("c2", "c1"), chapters.map { it.id })
            assertEquals(listOf("第二章", "第一章"), chapters.map { it.title })
            assertTrue(chapters[0].text.contains("two"))
        } finally {
            file.delete()
        }
    }
}
