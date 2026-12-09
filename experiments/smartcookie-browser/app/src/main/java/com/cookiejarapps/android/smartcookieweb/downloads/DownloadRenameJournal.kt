// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import mozilla.components.browser.state.state.content.DownloadState

internal data class DownloadRenameEntry(val url: String, val directory: String, val oldName: String,
    val requestedName: String, val sourceUri: String, val sha256: String)

/** A durable intent is written before moving the file; restored names must match the original file digest. */
internal class DownloadRenameJournal(
    private val read: (String) -> ByteArray?,
    private val write: (String, ByteArray?) -> Boolean,
) {
    fun begin(download: DownloadState, requested: String, uri: String, sha256: String): Boolean {
        if (download.private) return true
        val old = download.fileName ?: return false
        val bytes = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { output ->
                output.writeInt(1)
                listOf(download.url, download.directoryPath, old, requested, uri, sha256).forEach(output::writeUTF)
            }
        }.toByteArray()
        return write(download.id, bytes)
    }

    fun entry(download: DownloadState): DownloadRenameEntry? {
        if (download.private) return null
        val bytes = read(download.id) ?: return null
        return try {
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                if (input.readInt() != 1) return null
                val fields = List(6) { input.readUTF() }
                if (input.read() != -1 || fields[0] != download.url || fields[1] != download.directoryPath ||
                    DownloadNames.valid(fields[2]) != fields[2] || DownloadNames.valid(fields[3]) != fields[3] ||
                    !fields[5].matches(Regex("[a-f0-9]{64}"))) return null
                DownloadRenameEntry(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5])
            }
        } catch (_: IOException) { null }
    }

    fun remove(id: String) { write(id, null) }

    companion object {
        fun create(context: Context): DownloadRenameJournal {
            val directory = File(context.noBackupFilesDir, "jian-download-renames")
            fun file(id: String): AtomicFile {
                require(id.matches(Regex("[a-fA-F0-9-]{36}")))
                return AtomicFile(File(directory, "$id.rename"))
            }
            return DownloadRenameJournal(
                read = { id -> runCatching { file(id).openRead().use { it.readBytes() } }.getOrNull() },
                write = { id, data ->
                    runCatching {
                        val target = file(id)
                        if (data == null) target.delete() else {
                            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException()
                            val stream = target.startWrite()
                            try { stream.write(data); target.finishWrite(stream) }
                            catch (error: Exception) { target.failWrite(stream); throw error }
                        }
                        true
                    }.getOrDefault(false)
                },
            )
        }
    }
}

internal fun recoveredDownloadName(download: DownloadState, entry: DownloadRenameEntry, actualName: String?,
    matchesOriginal: (String) -> Boolean): String? {
    if (download.private || download.status != DownloadState.Status.COMPLETED || download.url != entry.url ||
        download.directoryPath != entry.directory) return null
    return listOfNotNull(actualName, download.fileName, entry.oldName, entry.requestedName).distinct()
        .firstOrNull { DownloadNames.valid(it) == it && matchesOriginal(it) }
}
