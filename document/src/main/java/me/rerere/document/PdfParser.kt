package me.rerere.document

import me.rerere.document.pdf.PdfFile
import me.rerere.document.pdf.PdfTextExtractor
import java.io.File

object PdfParser {
    fun parsePages(file: File): List<String> {
        val pdf = PdfFile(file.readBytes())
        val extractor = PdfTextExtractor(pdf)
        val pages = pdf.pages()
        if (pages.isEmpty()) throw IllegalStateException("No pages found in PDF")
        return pages.map { page ->
            try { extractor.extract(page) }
            catch (e: Exception) { "[Failed to extract text from this page: ${e.message}]" }
        }
    }

    fun parserPdf(file: File): String = buildString {
        parsePages(file).forEachIndexed { i, text ->
            append("---")
            append("Page ${i + 1}:\n")
            append(text)
            appendLine()
        }
    }
}
