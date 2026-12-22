package com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository

import android.content.Context
import android.util.Log
import android.system.ErrnoException
import android.system.Os
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkFolderItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkItem
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.items.BookmarkSiteItem
import com.cookiejarapps.android.smartcookieweb.utils.BookmarkUtils
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.Serializable

class BookmarkManager private constructor(context: Context) : Serializable {
    val file = File(context.getDir("bookmarks", Context.MODE_PRIVATE), "bookmarks.dat")
    var root = BookmarkFolderItem(null, null, -1)
        private set
    private var revision = 0L
    private var siteIndex = ArrayList<BookmarkSiteItem>()
    private val siteComparator: Comparator<BookmarkSiteItem> = Comparator { s1, s2 -> s1.url.hashCode().compareTo(s2.url.hashCode()) }

    init {
        initialize()
    }

    companion object {
        private var instance: BookmarkManager? = null

        @Synchronized
        fun getInstance(context: Context): BookmarkManager {
            if (instance == null) {
                instance = BookmarkManager(context.applicationContext)
            }

            return instance!!
        }
    }

    fun initialize(): Boolean {
        try {
            root = readSaved()
            siteIndex = buildIndex(root)
            revision++
            return true
        } catch (e: Exception) {
            Log.d("BookmarkManager", e.toString())
        }
        return false
    }

    internal fun readSaved(): BookmarkFolderItem {
        val snapshot = BookmarkFolderItem(null, null, -1)
        if (file.exists()) JsonReader.of(file.source().buffer()).use { reader ->
            if (!snapshot.readForRoot(reader) || reader.peek() != JsonReader.Token.END_DOCUMENT) {
                throw IOException("Invalid bookmark file")
            }
        }
        return snapshot
    }

    // Work on a private snapshot. Only the atomic rename and the in-memory swap run on the UI thread.
    internal suspend fun importBookmarks(merge: (BookmarkFolderItem) -> Boolean) {
        val originalRevision = revision
        withContext(Dispatchers.IO) {
            val snapshot = readSaved()
            if (!merge(snapshot)) return@withContext
            val index = buildIndex(snapshot)
            val pending = File.createTempFile("bookmarks-", ".tmp", file.parentFile)
            try {
                writePending(snapshot, pending)
                withContext(Dispatchers.Main.immediate) {
                    check(revision == originalRevision) { "Bookmarks changed during import" }
                    Os.rename(pending.absolutePath, file.absolutePath)
                    root = snapshot
                    siteIndex = index
                    revision++
                }
            } finally {
                pending.delete()
            }
        }
    }

    private fun writePending(tree: BookmarkFolderItem, pending: File) {
        FileOutputStream(pending).use { output ->
            val writer = JsonWriter.of(output.sink().buffer())
            if (!tree.writeForRoot(writer)) throw IOException("Could not write bookmarks")
            writer.flush()
            output.fd.sync()
        }
    }

    fun save(): Boolean {
        val directory = file.parentFile ?: return false
        var pending: File? = null
        try {
            pending = File.createTempFile("bookmarks-", ".tmp", directory)
            writePending(root, pending)
            Os.rename(pending.absolutePath, file.absolutePath)
            revision++
            siteIndex = buildIndex(root)
            return true
        } catch (e: IOException) {
            Log.d("BookmarkManager", e.toString())
        } catch (e: ErrnoException) {
            Log.d("BookmarkManager", e.toString())
        } finally {
            pending?.delete()
        }
        return false
    }

    internal fun addCurrentPage(title: String, url: String, preferredFolderId: Long): SavePageResult {
        if (isBookmarked(url)) return SavePageResult.ALREADY_SAVED
        val folder = get(preferredFolderId) as? BookmarkFolderItem ?: root
        val item = BookmarkSiteItem(title.ifBlank { url }, url, BookmarkUtils.getNewId())
        return if (insertAndSave(folder, item, atTop = false)) SavePageResult.SAVED else SavePageResult.FAILED
    }

    internal enum class SavePageResult { SAVED, ALREADY_SAVED, FAILED }

    internal fun insertAndSave(folder: BookmarkFolderItem, item: BookmarkItem, atTop: Boolean): Boolean {
        if (!containsFolder(folder)) return false
        val index = if (atTop) 0 else folder.list.size
        folder.list.add(index, item)
        if (save()) return true
        folder.list.removeAt(index)
        return false
    }

    internal fun editSiteAndSave(item: BookmarkSiteItem, title: String, url: String): Boolean {
        if (siteIndex.none { it === item }) return false
        val previousTitle = item.title
        val previousUrl = item.url
        item.title = title
        item.url = url
        if (save()) return true
        item.title = previousTitle
        item.url = previousUrl
        return false
    }

    internal fun renameFolderAndSave(folder: BookmarkFolderItem, title: String): Boolean {
        if (folder === root || !containsFolder(folder)) return false
        val previousTitle = folder.title
        folder.title = title
        if (save()) return true
        folder.title = previousTitle
        return false
    }

    internal fun removeAndSave(folder: BookmarkFolderItem, item: BookmarkItem): Boolean {
        if (!containsFolder(folder)) return false
        val index = folder.list.indexOf(item)
        if (index < 0) return false
        folder.list.removeAt(index)
        if (save()) return true
        folder.list.add(index, item)
        return false
    }

    internal fun moveAndSave(from: BookmarkFolderItem, to: BookmarkFolderItem, item: BookmarkItem): Boolean {
        if (!containsFolder(from) || !containsFolder(to)) return false
        val index = from.list.indexOf(item)
        if (index < 0) return false
        if (from === to) return true
        if (generateSequence(to) { it.parent }.any { it === item }) return false
        moveTo(from, to, index)
        if (save()) return true
        to.list.removeAt(to.list.lastIndex)
        from.list.add(index, item)
        if (item is BookmarkFolderItem) item.parent = from
        return false
    }

    internal fun reorderAndSave(folder: BookmarkFolderItem, original: List<BookmarkItem>, reordered: List<BookmarkItem>): Boolean {
        if (!containsFolder(folder) || folder.list != original) return false
        if (reordered == original) return true
        if (reordered.size != original.size ||
            reordered.groupingBy { it }.eachCount() != original.groupingBy { it }.eachCount()
        ) return false

        folder.list.clear()
        folder.list.addAll(reordered)
        if (save()) return true
        folder.list.clear()
        folder.list.addAll(original)
        return false
    }

    internal fun containsFolder(folder: BookmarkFolderItem): Boolean {
        var child = folder
        while (child !== root) {
            val parent = child.parent ?: return false
            if (child !in parent.list) return false
            child = parent
        }
        return true
    }

    fun addFirst(folder: BookmarkFolderItem, item: BookmarkItem) {
        folder.list.add(0, item)
        if (item is BookmarkSiteItem) {
            addToIndex(item)
        }
    }

    fun add(folder: BookmarkFolderItem, item: BookmarkItem) {
        folder.add(item)
        if (item is BookmarkSiteItem) {
            addToIndex(item)
        }
    }

    fun moveToFirst(folder: BookmarkFolderItem, item: BookmarkItem) {
        folder.list.remove(item)
        folder.list.add(0, item)
    }

    fun remove(folder: BookmarkFolderItem, index: Int) {
        val item = folder.list.removeAt(index)

        if (item is BookmarkSiteItem) {
            removeSiteFromIndex(item)
        }
    }

    fun removeAll(url: String) {
        val it = siteIndex.iterator()
        while (it.hasNext()) {
            val site = it.next()
            if (site.url == url) {
                it.remove()
                recursiveRemove(root, site)
            }
        }
    }

    private fun recursiveRemove(folder: BookmarkFolderItem, item: BookmarkItem): Boolean {
        val it = folder.list.iterator()
        while (it.hasNext()) {
            val child = it.next()
            if (child is BookmarkFolderItem) {
                if (recursiveRemove(child, item))
                    return true
            } else if (child is BookmarkSiteItem) {
                if (child == item) {
                    it.remove()
                    return true
                }
            }
        }
        return false
    }

    fun moveTo(from: BookmarkFolderItem, to: BookmarkFolderItem, siteIndex: Int) {
        val item = from.list.removeAt(siteIndex)
        to.list.add(item)
        if (item is BookmarkFolderItem) {
            item.parent = to
        }
    }

    internal fun siteFor(url: String) = siteIndex.firstOrNull { it.url == url }

    fun isBookmarked(url: String?): Boolean {
        if (url == null){
            return false
        }

        var low = 0
        var high = siteIndex.size - 1
        val hash = url.hashCode()

        while (low <= high) {
            val mid = (low + high).ushr(1)
            val itemHash = siteIndex[mid].url.hashCode()
            when {
                itemHash < hash -> low = mid + 1
                itemHash > hash -> high = mid - 1
                else -> {
                    if (url == siteIndex[mid].url) {
                        return true
                    }
                    for (i in mid - 1 downTo 0) {
                        val nowHash = siteIndex[i].url.hashCode()
                        if (hash != nowHash) {
                            break
                        }
                        if (siteIndex[i].url == url) {
                            return true
                        }
                    }
                    for (i in mid + 1 until siteIndex.size) {
                        val nowHash = siteIndex[i].url.hashCode()
                        if (hash != nowHash) {
                            break
                        }
                        if (siteIndex[i].url == url) {
                            return true
                        }
                    }
                    return false
                }
            }
        }
        return false
    }

    operator fun get(id: Long): BookmarkItem? {
        return if (id < 0){
            null
        } else{
            get(id, root)
        }
    }

    private fun get(id: Long, root: BookmarkFolderItem): BookmarkItem? {
        for (item in root.list) {
            if (item.id == id) {
                return item
            } else if (item is BookmarkFolderItem) {
                val inner = get(id, item)
                if (inner != null) {
                    return inner
                }
            }
        }
        return null
    }

    private fun buildIndex(tree: BookmarkFolderItem): ArrayList<BookmarkSiteItem> {
        val sites = ArrayList<BookmarkSiteItem>()
        fun collect(folder: BookmarkFolderItem) {
            for (item in folder.list) when (item) {
                is BookmarkFolderItem -> collect(item)
                is BookmarkSiteItem -> sites.add(item)
            }
        }
        collect(tree)
        sites.sortWith(siteComparator)
        return sites
    }

    private fun addToIndex(site: BookmarkSiteItem) {
        val hash = site.url.hashCode()
        val index = siteIndex.binarySearch(site, siteComparator)
        if (index < 0) {
            siteIndex.add(index.inv(), site)
        } else {
            if (siteIndex[index] != site) {
                for (i in index - 1 downTo 0) {
                    val itemHash = siteIndex[i].url.hashCode()
                    if (hash != itemHash) {
                        break
                    }
                    if (siteIndex[i] == site) {
                        return
                    }
                }

                for (i in index + 1 until siteIndex.size) {
                    val itemHash = siteIndex[i].url.hashCode()
                    if (hash != itemHash) {
                        break
                    }
                    if (siteIndex[i] == site) {
                        return
                    }
                }
                siteIndex.add(index, site)
            }
        }
    }

    private fun removeSiteFromIndex(site: BookmarkSiteItem) {
        val hash = site.url.hashCode()
        val index = siteIndex.binarySearch(site, siteComparator)
        if (index >= 0) {
            if (siteIndex[index] == site) {
                siteIndex.removeAt(index)
                return
            }
            for (i in index - 1 downTo 0) {
                val itemHash = siteIndex[i].url.hashCode()
                if (hash != itemHash) {
                    break
                }
                if (siteIndex[i] == site) {
                    siteIndex.removeAt(index)
                    return
                }
            }
            for (i in index + 1 until siteIndex.size) {
                val itemHash = siteIndex[i].url.hashCode()
                if (hash != itemHash) {
                    break
                }
                if (siteIndex[i] == site) {
                    siteIndex.removeAt(index)
                    return
                }
            }
        }
    }
}
