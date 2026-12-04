package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkSearchTest {
    private val root = BookmarkFolderItem(null, null, -1)
    private val notes = BookmarkFolderItem("Notes", root, 1)
    private val archived = BookmarkFolderItem("Archive", notes, 2)
    private val rootSite = BookmarkSiteItem("Guide", "https://example.test/current", 3)
    private val archivedSite = BookmarkSiteItem("Guide", "https://example.test/old", 4)
    private val urlOnly = BookmarkSiteItem("", "https://books.test/list", 5)

    init {
        root.add(rootSite)
        root.add(notes)
        notes.add(archived)
        archived.add(archivedSite)
        notes.add(urlOnly)
    }

    @Test fun findsTermsAcrossTitleAndAddressAndKeepsTheOwningFolder() {
        val matches = BookmarkSearch.find(root, "  GUIDE\u3000/old ")
        assertEquals(listOf(archivedSite), matches.keys.toList())
        assertSame(archived, matches[archivedSite])
        assertTrue(BookmarkSearch.find(root, "guide missing").isEmpty())
    }

    @Test fun keepsSameNamedBookmarksSeparateAndFindsUntitledAddresses() {
        val guides = BookmarkSearch.find(root, "guide")
        assertEquals(listOf(rootSite, archivedSite), guides.keys.toList())
        assertSame(root, guides[rootSite])
        assertSame(notes, BookmarkSearch.find(root, "books.test")[urlOnly])
    }

    @Test fun blankQueryKeepsTreeOrderWithoutIncludingFoldersOrChangingThem() {
        assertEquals(listOf(rootSite, archivedSite, urlOnly), BookmarkSearch.find(root, " \t").keys.toList())
        assertEquals(listOf(rootSite, notes), root.itemList)
        assertEquals(listOf(archived, urlOnly), notes.itemList)
    }
}
