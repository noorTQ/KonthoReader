// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.graphics.RectF
import android.net.Uri
import androidx.activity.ComponentActivity
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripperByArea

object PdfExtras {
    class Entry(val title: String, val page: Int, val depth: Int)

    class Comment(
        val page: Int, val author: String, val text: String, val quote: String,
        val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f
    )

    private val markupWithText = setOf("Highlight", "Underline", "StrikeOut", "Squiggly")

    private fun <T> withDocument(context: android.content.Context, uri: Uri, password: String?, block: (PDDocument) -> T): T {
        val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not read this PDF.")
        input.use {
            return PDDocument.load(it, password.orEmpty(), MemoryUsageSetting.setupTempFileOnly()).use(block)
        }
    }

    fun outline(context: android.content.Context, uri: Uri, password: String?): List<Entry> =
        withDocument(context, uri, password) { document ->
            val result = ArrayList<Entry>()
            val root = document.documentCatalog.documentOutline ?: return@withDocument result
            fun pageOf(item: PDOutlineItem): Int {
                return try {
                    var destination = item.destination
                    if (destination == null) {
                        val action = item.action
                        if (action is PDActionGoTo) destination = action.destination
                    }
                    if (destination is PDNamedDestination) {
                        destination = document.documentCatalog.findNamedDestinationPage(destination)
                    }
                    if (destination is PDPageDestination) destination.retrievePageNumber() else -1
                } catch (_: Exception) {
                    -1
                }
            }
            fun walk(node: PDOutlineNode, depth: Int) {
                if (result.size > 2000 || depth > 6) return
                for (child in node.children()) {
                    val page = pageOf(child)
                    val title = child.title.orEmpty().trim()
                    if (title.isNotEmpty() && page >= 0) result += Entry(title, page, depth)
                    walk(child, depth + 1)
                }
            }
            walk(root, 0)
            result
        }

    fun comments(context: android.content.Context, uri: Uri, password: String?): List<Comment> =
        withDocument(context, uri, password) { document ->
            val result = ArrayList<Comment>()
            for (index in 0 until document.numberOfPages) {
                if (result.size > 1000) break
                val page = document.getPage(index)
                val annotations = try { page.annotations } catch (_: Exception) { continue }
                for (annotation in annotations) {
                    if (annotation !is PDAnnotationMarkup) continue
                    val text = annotation.contents.orEmpty().trim()
                    if (text.isEmpty()) continue
                    var quote = ""
                    if (annotation.subtype in markupWithText) {
                        quote = try {
                            val rect = annotation.rectangle
                            val height = page.mediaBox.height
                            val stripper = PDFTextStripperByArea()
                            stripper.addRegion(
                                "r",
                                RectF(rect.lowerLeftX, height - rect.upperRightY, rect.upperRightX, height - rect.lowerLeftY)
                            )
                            stripper.extractRegions(page)
                            stripper.getTextForRegion("r").replace(Regex("\\s+"), " ").trim().take(1000)
                        } catch (_: Exception) {
                            ""
                        }
                    }
                    val box = page.mediaBox
                    val area = annotation.rectangle
                    val boxWidth = box.width.coerceAtLeast(1f)
                    val boxHeight = box.height.coerceAtLeast(1f)
                    result += if (area != null) Comment(
                        index, annotation.titlePopup.orEmpty().trim(), text, quote,
                        ((area.lowerLeftX - box.lowerLeftX) / boxWidth).coerceIn(0f, 1f),
                        ((box.upperRightY - area.upperRightY) / boxHeight).coerceIn(0f, 1f),
                        ((area.upperRightX - box.lowerLeftX) / boxWidth).coerceIn(0f, 1f),
                        ((box.upperRightY - area.lowerLeftY) / boxHeight).coerceIn(0f, 1f)
                    ) else Comment(index, annotation.titlePopup.orEmpty().trim(), text, quote)
                }
            }
            result
        }

    fun loadOutline(activity: ComponentActivity, uri: Uri, password: String?, done: (List<Entry>?) -> Unit) {
        Thread({
            val value = try { outline(activity, uri, password) } catch (_: Throwable) { null }
            activity.runOnUiThread { done(value) }
        }, "kontho-outline").apply { isDaemon = true }.start()
    }

    fun loadComments(activity: ComponentActivity, uri: Uri, password: String?, done: (List<Comment>?) -> Unit) {
        Thread({
            val value = try { comments(activity, uri, password) } catch (_: Throwable) { null }
            activity.runOnUiThread { done(value) }
        }, "kontho-comments").apply { isDaemon = true }.start()
    }
}
