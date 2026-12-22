package com.cookiejarapps.android.smartcookieweb.settings.fragment

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.BookmarkHtml
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.BookmarkImport
import com.cookiejarapps.android.smartcookieweb.browser.bookmark.repository.BookmarkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class BookmarkTransferViewModel(private val app: Application) : AndroidViewModel(app) {
    val busy = MutableLiveData(false)
    private val manager by lazy { BookmarkManager.getInstance(app) }

    fun importBookmarks(uri: Uri, allowBackup: Boolean) = runTransfer(R.string.jian_bookmarks_import_failed) {
        var counts: BookmarkHtml.Counts? = null
        manager.importBookmarks { snapshot ->
            checkNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                counts = BookmarkImport.read(input, snapshot, allowBackup)
            }
            counts?.added != 0 // A null result means a validated native backup.
        }
        val result = counts ?: return@runTransfer app.getString(R.string.successful)
        if (result.added == 0 && result.duplicates == 0) app.getString(R.string.jian_html_empty)
        else app.getString(R.string.jian_html_imported, result.added, result.duplicates, result.skipped)
    }

    fun export(uri: Uri, html: Boolean) = runTransfer(R.string.jian_bookmarks_export_failed) {
        withContext(Dispatchers.IO) {
            val resolver = app.contentResolver
            if (html) {
                val snapshot = manager.readSaved()
                val counts = checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use {
                    BookmarkHtml.write(snapshot, it)
                }
                app.getString(R.string.jian_html_exported, counts.added, counts.skipped)
            } else {
                manager.file.inputStream().use { input ->
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { input.copyTo(it) }
                }
                app.getString(R.string.successful)
            }
        }
    }

    private fun runTransfer(failure: Int, operation: suspend () -> String) {
        if (busy.value == true) return
        busy.value = true
        viewModelScope.launch {
            val message = try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: BookmarkImport.FileTooLarge) {
                app.getString(R.string.jian_bookmarks_large)
            } catch (_: Exception) {
                app.getString(failure)
            } finally {
                busy.value = false
            }
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        }
    }
}
