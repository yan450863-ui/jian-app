package com.cookiejarapps.android.smartcookieweb.browser.bookmark

import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter

class BookmarkHtmlTest {
    private fun root() = BookmarkFolderItem(null, null, -1)
    private val book = root()

    @Test fun nestedFoldersMergeByPathAndRepeatImportIsSafe() {
        val saved = BookmarkSiteItem("原来的标题", "https://old.test/", 1)
        book.add(saved)
        val html = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <DL><p>
              <DT><A HREF="https://old.test/">新的标题</A>
              <DT><H3 ADD_DATE="15">工作</H3>
              <DL><p>
                <DT><H3>资料</H3>
                <DL><p><DT><A HREF="https://a.test/?p=1&amp;q=2">甲 &amp; 乙</A></DL><p>
                <DT><A HREF="https://work.test/">工作站</A>
              </DL><p>
              <DT><H3>日常</H3><DD>介绍
              <DL><p><DT><H3>资料</H3><DL><p>
                <DT><A HREF="https://a.test/?p=1&amp;q=2">收藏</A>
              </DL><p></DL><p>
              <DT><A HREF="https://home.test/">首页</A>
            </DL><p>
        """.trimIndent()
        assertEquals(BookmarkHtml.Counts(4, 1, 0), BookmarkImport.read(html.byteInputStream(), book, false))
        assertEquals(BookmarkHtml.Counts(0, 5, 0), BookmarkImport.read(html.byteInputStream(), book, true))
        assertEquals(listOf("原来的标题", "工作", "日常", "首页"), book.itemList.map { it.title })
        assertSame(saved, book[0])
        val work = book[1] as BookmarkFolderItem
        val child = work[0] as BookmarkFolderItem
        assertSame(work, child.parent)
        assertEquals("工作站", work[1].title)
        assertEquals("甲 & 乙", child[0].title)
        assertEquals("https://a.test/?p=1&q=2", (child[0] as BookmarkSiteItem).url)
        assertEquals("收藏", ((book[2] as BookmarkFolderItem)[0] as BookmarkFolderItem)[0].title)
    }

    @Test fun htmlRoundTripPreservesNamesQueryStringsAndOrder() {
        val folder = BookmarkFolderItem("研发 <文档> & \"测试\"", book, 3)
        book.add(folder)
        val url = "https://example.test/?x=a&y=\"q\"#章节"
        folder.add(BookmarkSiteItem("<b>中英文</b> & 😀", url, 4))
        book.add(BookmarkSiteItem("", "http://x.test/", 5))
        val writer = StringWriter()
        assertEquals(2, BookmarkHtml.write(book, writer).added)
        val html = writer.toString()
        assertTrue(html.startsWith("<!DOCTYPE NETSCAPE-Bookmark-file-1>"))
        assertFalse(html.contains("<b>"))
        val copy = root()
        assertEquals(2, BookmarkHtml.merge(html.byteInputStream(), copy).added)
        val nested = copy[0] as BookmarkFolderItem
        assertEquals(folder.title, nested.title)
        assertEquals(folder[0].title, nested[0].title)
        assertEquals(url, (nested[0] as BookmarkSiteItem).url)
        assertEquals("http://x.test/", copy[1].title)
    }

    @Test fun htmlEntryCannotReplaceBookmarksWithBackupOrActiveLinks() {
        book.add(BookmarkSiteItem("现有", "https://keep.test/", 1))
        assertEquals(0, BookmarkImport.read("[]".byteInputStream(), book, false)!!.added)
        val html = """<a href="javascript:alert(1)">脚本</a><a href="file:///a">本地</a>
            <a href="data:text/html,abc">内嵌</a><a href="https://">无主机</a><a href="/x">相对</a>"""
        assertEquals(BookmarkHtml.Counts(0, 0, 5), BookmarkHtml.merge(html.byteInputStream(), book))
        assertEquals("现有", book.itemList.single().title)
    }

    @Test fun largeImportSavesUniqueIdsAndCanBeReloaded() {
        val input = buildString {
            append("<DL><p>")
            repeat(10_000) { append("<DT><A HREF='https://large.test/$it'>书签 $it</A>\n") }
            append("<DT><A HREF='https://large.test/9'>重复</A></DL><p>")
        }
        assertEquals(BookmarkHtml.Counts(10_000, 1, 0), BookmarkHtml.merge(input.byteInputStream(), book))
        val data = Buffer()
        JsonWriter.of(data).use { assertTrue(book.writeForRoot(it)) }
        val copy = root()
        assertTrue(copy.readForRoot(JsonReader.of(data)))
        assertEquals(10_000, copy.itemList.map { it.id }.toSet().size)
        assertEquals("书签 9999", copy.itemList.last().title)
    }
}
