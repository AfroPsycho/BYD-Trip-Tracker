// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import io.github.afropsycho.bydtriptracker.R
import java.io.FileDescriptor
import java.io.IOException

/** Where a video is written to. */
sealed class ExportTarget {
    abstract val label: String

    /** The films folder of the head unit or of a plugged in disk, [volume] as MediaStore calls it. */
    data class Movies(val volume: String, override val label: String, val own: Boolean) : ExportTarget()

    /** A folder that the person picked, for disks that Android does not show to apps by itself. */
    data class Folder(val tree: Uri, override val label: String) : ExportTarget()

    private class Place(val uri: Uri, val finish: () -> Unit, val drop: () -> Unit)

    private fun create(c: Context, name: String): Place {
        val r = c.contentResolver
        when (this) {
            is Movies -> {
                val v = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = r.insert(MediaStore.Video.Media.getContentUri(volume), v) ?: throw IOException("no place for the file")
                return Place(uri, { r.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null) }, { r.delete(uri, null, null) })
            }
            is Folder -> {
                val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val uri = DocumentsContract.createDocument(r, folder, "video/mp4", name) ?: throw IOException("no place for the file")
                return Place(uri, { }, { DocumentsContract.deleteDocument(r, uri) })
            }
        }
    }

    /**
     * Writes one file of about [bytes]. What cannot be finished is taken away again, as far as the disk is still there.
     * [noRoom] has to throw.
     */
    fun write(c: Context, name: String, bytes: Long, noRoom: () -> Nothing, work: (FileDescriptor) -> Unit) {
        val p = create(c, name)
        try {
            val fd = c.contentResolver.openFileDescriptor(p.uri, "rw") ?: throw IOException("the file does not open")
            fd.use {
                val free = try {
                    Os.fstatvfs(it.fileDescriptor).let { s -> s.f_bavail * s.f_frsize }
                } catch (_: ErrnoException) {
                    Long.MAX_VALUE
                }
                // The head unit needs room of its own, a disk does not.
                if (free < bytes + (if (this is Movies && own) Engine.LITTLE_FREE else 20_000_000L)) noRoom()
                work(it.fileDescriptor)
                try {
                    // So that the disk can be pulled out as soon as the app says that it is done.
                    it.fileDescriptor.sync()
                } catch (_: IOException) {
                    // Some file systems have no such thing. Others tell below that the file is lost.
                }
            }
            p.finish()
        } catch (e: Throwable) {
            try {
                p.drop()
            } catch (_: Exception) {
            }
            throw e
        }
    }

    fun placeOf(name: String): String = when (this) {
        is Movies -> (if (own) "" else "$label: ") + "${Environment.DIRECTORY_MOVIES}/$FOLDER/$name"
        is Folder -> "$label/$name"
    }

    companion object {
        const val FOLDER = "BYD Trip Tracker"

        /** The head unit first, then the disks that are plugged in, then the folder picked last if it is still there. */
        fun all(c: Context, picked: String): List<ExportTarget> {
            val out = ArrayList<ExportTarget>()
            out.add(Movies(MediaStore.VOLUME_EXTERNAL_PRIMARY, c.getString(R.string.export_to_unit), true))
            val known = (c.getSystemService(Context.STORAGE_SERVICE) as StorageManager).storageVolumes
            for (v in MediaStore.getExternalVolumeNames(c)) {
                if (v == MediaStore.VOLUME_EXTERNAL_PRIMARY) continue
                out.add(Movies(v, known.firstOrNull { it.uuid?.lowercase() == v }?.getDescription(c) ?: "USB $v", false))
            }
            if (picked.isNotEmpty()) folder(c, Uri.parse(picked))?.let { out.add(it) }
            return out
        }

        /** Null when the folder cannot be reached, for example because the disk is not plugged in. */
        fun folder(c: Context, tree: Uri): Folder? = try {
            val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            c.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) Folder(tree, it.getString(0) ?: "USB") else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
