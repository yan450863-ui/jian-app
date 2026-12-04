package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem

internal object BookmarkSearch {
    private val whitespace = Regex("[\\s\\p{Z}]+")

    fun find(root: BookmarkFolderItem, query: String): Map<BookmarkSiteItem, BookmarkFolderItem> = buildMap {
        val terms = query.split(whitespace).filter(String::isNotEmpty)
        val folders = ArrayDeque<Pair<BookmarkFolderItem, Iterator<BookmarkItem>>>()
        folders.addLast(root to root.itemList.iterator())
        while (folders.isNotEmpty()) {
            val (folder, children) = folders.last()
            if (!children.hasNext()) {
                folders.removeLast()
                continue
            }
            when (val item = children.next()) {
                is BookmarkFolderItem -> folders.addLast(item to item.itemList.iterator())
                is BookmarkSiteItem -> if (terms.all { term ->
                    item.title.orEmpty().contains(term, ignoreCase = true) || item.url.contains(term, ignoreCase = true)
                }) put(item, folder)
            }
        }
    }
}
