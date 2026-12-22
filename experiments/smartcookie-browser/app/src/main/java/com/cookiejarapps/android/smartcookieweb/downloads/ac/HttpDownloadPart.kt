// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads.ac

import android.content.Context
import android.util.AtomicFile
import mozilla.components.browser.state.state.content.DownloadState
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID

internal class HttpDownloadPart(context: Context, private val download: DownloadState) {
    private val directory = if (download.private) File(context.cacheDir, PRIVATE_DIRECTORY)
        else File(context.noBackupFilesDir, "jian-download-parts")
    private val key = if (download.private) "$privateRun-${download.id}" else download.id
    val data = File(directory, "$key.part")
    val video = File(directory, "$key.video")
    private val metadata = AtomicFile(File(directory, "$key.resume"))

    init { require(idPattern.matches(download.id)) }

    fun size(): Long = if (data.isFile) data.length() else 0

    fun checkpoint(): HttpCheckpoint? {
        return try {
            DataInputStream(metadata.openRead()).use {
                if (it.readInt() != SCHEMA || it.readUTF() != download.url) return null
                val saved = HttpCheckpoint(it.readUTF(), it.readUTF(), it.readLong())
                saved.takeIf { entry -> entry.total > 0 && isHttpDownloadUrl(entry.url) &&
                    ResumePolicy.strongTag(entry.tag) && it.read() == -1 }
            }
        } catch (_: IOException) { null }
    }

    fun <T> exclusive(block: () -> T): T = synchronized(locks[(key.hashCode() and Int.MAX_VALUE) % locks.size], block)

    fun begin(checkpoint: HttpCheckpoint?) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Cannot open download staging directory")
        }
        metadata.delete()
        RandomAccessFile(data, "rw").use { it.setLength(0); it.fd.sync() }
        if (checkpoint == null) return
        val file = metadata.startWrite()
        try {
            val writer = DataOutputStream(file)
            writer.writeInt(SCHEMA)
            writer.writeUTF(download.url)
            writer.writeUTF(checkpoint.url)
            writer.writeUTF(checkpoint.tag)
            writer.writeLong(checkpoint.total)
            writer.flush()
            metadata.finishWrite(file)
        } catch (e: Exception) {
            metadata.failWrite(file)
            throw e
        }
    }

    fun clear() {
        metadata.delete()
        data.delete()
        if (video.isDirectory) video.deleteRecursively()
    }

    companion object {
        private const val SCHEMA = 1
        private const val PRIVATE_DIRECTORY = "jian-private-download-parts"
        private val idPattern = Regex("[a-fA-F0-9-]{36}")
        private val privateRun = UUID.randomUUID().toString()
        private val locks = Array(64) { Any() }

        fun clearPreviousPrivateParts(context: Context) {
            val previous = Regex("[a-fA-F0-9-]{73}\\.(?:part|resume(?:\\.bak|\\.new)?)")
            File(context.cacheDir, PRIVATE_DIRECTORY).listFiles()?.forEach { file ->
                if (previous.matches(file.name) && !file.name.startsWith("$privateRun-")) file.delete()
            }
        }
    }
}
