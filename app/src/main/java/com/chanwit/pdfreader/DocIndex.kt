package com.chanwit.pdfreader

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/** Text of every page (for search) and the table of contents as (title, pageIndex). */
class DocIndex(val pages: List<String>, val outline: List<Pair<String, Int>>)

object DocIndexer {
    fun build(file: File): DocIndex {
        PDDocument.load(file).use { doc ->
            val stripper = PDFTextStripper()
            val n = doc.numberOfPages
            val pages = ArrayList<String>(n)
            for (i in 1..n) {
                stripper.setStartPage(i)
                stripper.setEndPage(i)
                pages.add(stripper.getText(doc))
            }
            val outline = ArrayList<Pair<String, Int>>()
            val root = doc.documentCatalog.documentOutline
            if (root != null) walk(root, 0, doc, outline)
            return DocIndex(pages, outline)
        }
    }

    private fun walk(parent: PDOutlineNode, depth: Int, doc: PDDocument, out: MutableList<Pair<String, Int>>) {
        if (depth > 5 || out.size > 500) return
        var item = parent.firstChild
        while (item != null) {
            val page = try { item.findDestinationPage(doc) } catch (e: Exception) { null }
            val idx = if (page != null) doc.pages.indexOf(page) else -1
            if (idx >= 0) out.add(Pair("  ".repeat(depth) + (item.title ?: ""), idx))
            walk(item, depth + 1, doc, out)
            item = item.nextSibling
        }
    }
}
