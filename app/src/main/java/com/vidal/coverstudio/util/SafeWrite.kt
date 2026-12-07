package com.vidal.coverstudio.util

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.OutputStream

/** Safe atomic writes inside SAF folders and app-private files. */
object SafeWrite {

    data class DocChild(val id: String, val name: String, val isDir: Boolean, val mtime: Long)

    private fun doc(tree: Uri, id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    fun listChildren(resolver: ContentResolver, tree: Uri, dirId: String): List<DocChild> {
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId), cols, null, null, null)
            ?: throw java.io.IOException("can't open folder")
        val out = mutableListOf<DocChild>()
        cursor.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                out += DocChild(
                    c.getString(0),
                    name,
                    c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    if (c.isNull(3)) 0L else c.getLong(3),
                )
            }
        }
        return out
    }

    fun writeLocal(file: File, write: (File) -> Unit) {
        val tmp = File(file.path + ".part")
        try {
            write(tmp)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun children(resolver: ContentResolver, tree: Uri, dirId: String): Map<String, String> =
        runCatching { listChildren(resolver, tree, dirId).associate { it.name to it.id } }.getOrDefault(emptyMap())

    private fun sizeOf(resolver: ContentResolver, uri: Uri): Long = resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use {
        if (it.moveToFirst()) it.getLong(0) else -1
    } ?: -1

    fun write(resolver: ContentResolver, tree: Uri, dirId: String, name: String, data: ByteArray, existingId: String? = null): String {
        return writeStream(
            resolver = resolver,
            tree = tree,
            dirId = dirId,
            name = name,
            existingId = existingId,
            writer = { out -> out.write(data) },
            verify = { part ->
                val size = sizeOf(resolver, part)
                if (size != data.size.toLong()) error("$name.part has $size bytes, expected ${data.size}")
                true
            },
        )
    }

    fun writeStream(
        resolver: ContentResolver,
        tree: Uri,
        dirId: String,
        name: String,
        existingId: String? = null,
        writer: (OutputStream) -> Unit,
        verify: (Uri) -> Boolean = { true },
    ): String {
        val dir = doc(tree, dirId)
        var names = children(resolver, tree, dirId)
        fun findId(target: String): String? =
            names[target] ?: names.entries.firstOrNull { it.key.equals(target, ignoreCase = true) }?.value

        var partDeleted = false
        findId("$name.part")?.let {
            if (runCatching { DocumentsContract.deleteDocument(resolver, doc(tree, it)) }.getOrDefault(false)) {
                partDeleted = true
            }
        }
        if (partDeleted) names = children(resolver, tree, dirId)
        findId("$name.old")?.let { oldId ->
            if (findId(name) == null) DocumentsContract.renameDocument(resolver, doc(tree, oldId), name)
            else DocumentsContract.deleteDocument(resolver, doc(tree, oldId))
            names = children(resolver, tree, dirId)
        }

        // Always create the temp part as octet-stream so SAF providers don't append a duplicate extension (.part.jpg)
        val part = DocumentsContract.createDocument(resolver, dir, "application/octet-stream", "$name.part")
            ?: error("could not create $name.part")
        try {
            val out = resolver.openOutputStream(part, "wt") ?: throw java.io.IOException("could not open output stream for $name.part")
            out.use { writer(it) }
            val size = sizeOf(resolver, part)
            if (size <= 0L) error("$name.part is empty")
            if (!verify(part)) error("verification failed for $name.part")
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, part) } catch (_: Exception) { }
            throw e
        }

        val oldId = existingId?.takeIf { it in names.values } ?: findId(name)
        var oldUri: Uri? = null
        if (oldId != null) {
            oldUri = try {
                DocumentsContract.renameDocument(resolver, doc(tree, oldId), "$name.old") ?: error("could not rename the old $name")
            } catch (e: Exception) {
                try { DocumentsContract.deleteDocument(resolver, part) } catch (_: Exception) { }
                throw e
            }
        }
        val final = try {
            DocumentsContract.renameDocument(resolver, part, name) ?: error("could not rename $name.part")
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, part) } catch (_: Exception) { }
            oldUri?.let { try { DocumentsContract.renameDocument(resolver, it, name) } catch (_: Exception) { } }
            throw e
        }
        val finalName = resolver.query(final, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        if (finalName == null || !finalName.equals(name, ignoreCase = true)) {
            try { DocumentsContract.deleteDocument(resolver, final) } catch (_: Exception) { }
            oldUri?.let { try { DocumentsContract.renameDocument(resolver, it, name) } catch (_: Exception) { } }
            error("saved as \"$finalName\" instead of \"$name\"")
        }
        oldUri?.let { try { DocumentsContract.deleteDocument(resolver, it) } catch (_: Exception) { } }
        return DocumentsContract.getDocumentId(final)
    }
}
