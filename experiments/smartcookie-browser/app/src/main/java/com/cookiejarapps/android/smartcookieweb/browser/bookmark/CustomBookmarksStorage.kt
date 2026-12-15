package com.cookiejarapps.android.smartcookieweb.browser.bookmark

import android.content.Context
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import mozilla.components.concept.storage.BookmarkInfo
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.BookmarkNodeType
import mozilla.components.concept.storage.BookmarksStorage
import mozilla.components.concept.storage.bookmarks.InsertableBookmarkTreeRoot

class CustomBookmarksStorage(context: Context): BookmarksStorage {

    private val manager = BookmarkManager.getInstance(context)

    private fun <T> unsupported(operation: String): Result<T> =
        Result.failure(UnsupportedOperationException("Bookmark operation is not supported: $operation"))

    override suspend fun addFolder(parentGuid: String, title: String, position: UInt?): Result<String> {
        return unsupported("addFolder")
    }

    override suspend fun insertTree(tree: InsertableBookmarkTreeRoot): Result<String> {
        return unsupported("insertTree")
    }

    override suspend fun addItem(
        parentGuid: String,
        url: String,
        title: String,
        position: UInt?
    ): Result<String> {
        return unsupported("addItem")
    }

    override suspend fun addSeparator(parentGuid: String, position: UInt?): Result<String> {
        return unsupported("addSeparator")
    }

    override fun cleanup() {
        // The custom bookmark manager owns its file lifecycle.
    }

    override suspend fun countBookmarksInTrees(guids: List<String>): UInt {
        return 0u
    }

    override suspend fun deleteNode(guid: String): Result<Boolean> {
        return unsupported("deleteNode")
    }

    override suspend fun getBookmark(guid: String): Result<BookmarkNode?> {
        return unsupported("getBookmark")
    }

    override suspend fun getBookmarksWithUrl(url: String): Result<List<BookmarkNode>> {
        return unsupported("getBookmarksWithUrl")
    }

    override suspend fun getRecentBookmarks(
        limit: Int,
        maxAge: Long?
    ): Result<List<BookmarkNode>> {
        return unsupported("getRecentBookmarks")
    }

    override suspend fun getTree(guid: String, recursive: Boolean): Result<BookmarkNode?> {
        return unsupported("getTree")
    }

    override suspend fun runMaintenance(dbSizeLimit: UInt) {
        // The custom bookmark manager uses a compact JSON file and has no database maintenance step.
    }

    override suspend fun searchBookmarks(query: String, limit: Int): Result<List<BookmarkNode>> {
        if (limit <= 0 || query.isBlank()) return Result.success(emptyList())

        val needle = query.trim().lowercase()
        val bookmarks = buildList {
            fun collect(folder: com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem) {
                folder.itemList.forEach { item ->
                    when (item) {
                        is BookmarkSiteItem -> {
                            val title = item.title.orEmpty()
                            if (title.lowercase().contains(needle) || item.url.lowercase().contains(needle)) {
                                add(BookmarkNode(
                                    BookmarkNodeType.ITEM,
                                    "jian-bookmark-${item.id}",
                                    "",
                                    0u,
                                    title,
                                    item.url,
                                    0,
                                    0,
                                    null
                                ))
                            }
                        }
                        is com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem -> collect(item)
                    }
                }
            }
            collect(manager.root)
        }
        return Result.success(bookmarks.take(limit))
    }

    override suspend fun updateNode(guid: String, info: BookmarkInfo): Result<Unit> {
        return unsupported("updateNode")
    }

    override suspend fun warmUp() {
        // BookmarkManager initializes lazily when this adapter is created.
    }
}
