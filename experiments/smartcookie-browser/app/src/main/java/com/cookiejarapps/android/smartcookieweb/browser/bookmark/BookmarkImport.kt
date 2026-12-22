package com.cookiejarapps.android.smartcookieweb.browser.bookmark

import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import com.cookiejarapps.android.smartcookieweb.utils.BookmarkUtils
import com.squareup.moshi.JsonReader
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import okio.source
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream

internal object BookmarkImport {
    class FileTooLarge : IOException()

    // A provider may label an HTML export as plain text or generic binary data. Detect the
    // two native backup formats only when the user explicitly chose the restore action.
    fun read(input: InputStream, root: BookmarkFolderItem, allowBackup: Boolean): BookmarkHtml.Counts? {
        val limited = object : ForwardingSource(input.source()) {
            var bytes = 0L
            override fun read(sink: Buffer, byteCount: Long): Long {
                val count = super.read(sink, byteCount)
                if (count > 0) bytes += count
                if (bytes > 32L * 1024 * 1024) throw FileTooLarge()
                return count
            }
        }
        limited.buffer().use { source ->
            if (allowBackup) {
                while (source.request(1) && source.buffer[0].toInt().toChar().isWhitespace()) source.skip(1)
                when (source.buffer[0].toInt().toChar()) {
                    '[' -> {
                        root.clear()
                        val reader = JsonReader.of(source)
                        require(root.readForRoot(reader) && reader.peek() == JsonReader.Token.END_DOCUMENT)
                        return null
                    }
                    '{' -> {
                        root.clear()
                        val folders = mutableMapOf<String, BookmarkFolderItem>()
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (line.isBlank()) continue
                            val item = JSONObject(line)
                            val name = item.getString("folder")
                            val folder = if (name.isEmpty()) root else folders.getOrPut(name) {
                                BookmarkFolderItem(name, root, BookmarkUtils.getNewId()).also(root::add)
                            }
                            folder.add(BookmarkSiteItem(item.getString("title"), item.getString("url"), BookmarkUtils.getNewId()))
                        }
                        return null
                    }
                }
            }
            return BookmarkHtml.merge(source.inputStream(), root)
        }
    }
}
