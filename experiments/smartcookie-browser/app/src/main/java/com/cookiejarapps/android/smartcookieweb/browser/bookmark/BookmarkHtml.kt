package com.cookiejarapps.android.smartcookieweb.browser.bookmark

import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.io.InputStream
import java.io.Writer
import java.net.MalformedURLException
import java.net.URL
import java.util.ArrayDeque

/** Netscape bookmark HTML. The destination is a detached tree until the whole import succeeds. */
internal object BookmarkHtml {
    data class Counts(val added: Int, val duplicates: Int, val skipped: Int)

    private class Destination(val folder: BookmarkFolderItem) {
        val urls = HashSet<String>()
        val folders = HashMap<String, BookmarkFolderItem>()

        init {
            for (item in folder.itemList) when (item) {
                is BookmarkSiteItem -> urls.add(item.url)
                is BookmarkFolderItem -> folders.putIfAbsent(item.title.orEmpty(), item)
            }
        }
    }

    fun merge(input: InputStream, root: BookmarkFolderItem): Counts {
        val document = Jsoup.parse(input, null, "")
        val stack = ArrayDeque<Destination>()
        var target = Destination(root)
        var pendingFolder: String? = null
        var added = 0
        var duplicates = 0
        var skipped = 0

        // The normal per-tap ID generator waits after 1,000 IDs per second. Use a separate
        // range for bulk imports, checking existing IDs even across process restarts.
        val ids = HashSet<Long>()
        fun collectIds(folder: BookmarkFolderItem) {
            for (item in folder.itemList) {
                ids.add(item.id)
                if (item is BookmarkFolderItem) collectIds(item)
            }
        }
        collectIds(root)
        var nextId = System.currentTimeMillis() * 1000L
        fun newId(): Long {
            while (nextId in ids) nextId++
            return nextId++
        }

        // DT and DD often have no closing tag. Follow list boundaries, not DOM siblings.
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (node !is Element) return
                when (node.normalName()) {
                    "h3" -> pendingFolder = node.text().trim().ifEmpty { null }
                    "dl", "ul", "ol" -> {
                        require(stack.size < 100) // Each folder also needs two nested JSON levels.
                        stack.push(target)
                        pendingFolder?.let { name ->
                            val folder = target.folders.getOrPut(name) {
                                BookmarkFolderItem(name, target.folder, newId()).also(target.folder::add)
                            }
                            target = Destination(folder)
                        }
                        pendingFolder = null
                    }
                    "a" -> {
                        pendingFolder = null
                        val url = node.attr("href").trim()
                        when {
                            !isWebUrl(url) -> skipped++
                            !target.urls.add(url) -> duplicates++
                            else -> {
                                target.folder.add(BookmarkSiteItem(node.text().ifBlank { url }, url, newId()))
                                added++
                            }
                        }
                    }
                }
            }

            override fun tail(node: Node, depth: Int) {
                when (node.nodeName()) {
                    "dl", "ul", "ol" -> {
                        target = stack.pop()
                        pendingFolder = null
                    }
                }
            }
        }, document.body())
        return Counts(added, duplicates, skipped)
    }

    fun write(root: BookmarkFolderItem, output: Writer): Counts {
        var written = 0
        var skipped = 0
        output.write("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
        output.write("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        output.write("<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n")
        fun writeFolder(folder: BookmarkFolderItem, indent: String) {
            output.write("$indent<DL><p>\n")
            val childIndent = "$indent    "
            for (item in folder.itemList) when (item) {
                is BookmarkFolderItem -> {
                    output.write("$childIndent<DT><H3>${escape(item.title.orEmpty())}</H3>\n")
                    writeFolder(item, childIndent)
                }
                is BookmarkSiteItem -> {
                    if (!isWebUrl(item.url)) {
                        skipped++
                        continue
                    }
                    val title = item.title.orEmpty().ifBlank { item.url }
                    output.write("$childIndent<DT><A HREF=\"${escape(item.url)}\">${escape(title)}</A>\n")
                    written++
                }
            }
            output.write("$indent</DL><p>\n")
        }
        writeFolder(root, "")
        return Counts(written, 0, skipped)
    }

    private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;")

    private fun isWebUrl(value: String): Boolean {
        if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) return false
        if (value.any { it.isISOControl() }) return false
        return try {
            val host = URL(value).host
            host.isNotBlank() && host.none { it.isWhitespace() }
        } catch (_: MalformedURLException) {
            false
        }
    }
}
