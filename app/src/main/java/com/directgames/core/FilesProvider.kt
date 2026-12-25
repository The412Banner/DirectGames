package com.directgames.core

import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Point
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/** Shows the app's own files in file managers, as a storage named like the app (each variant has its own). */
class FilesProvider : DocumentsProvider() {
    private val authority get() = context!!.packageName + ".documents"
    private val rootColumns = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_AVAILABLE_BYTES)
    private val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE)

    // Comes before the app's own start.
    override fun onCreate(): Boolean { Paths.init(context!!); return true }

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: rootColumns).apply {
        val app = context!!.applicationInfo
        newRow().add(Root.COLUMN_ROOT_ID, "app").add(Root.COLUMN_DOCUMENT_ID, AppFiles.ROOT).add(Root.COLUMN_TITLE, context!!.packageManager.getApplicationLabel(app))
            .add(Root.COLUMN_ICON, app.icon).add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_SUPPORTS_CREATE).add(Root.COLUMN_AVAILABLE_BYTES, Paths.files.usableSpace)
    }

    override fun queryDocument(id: String, projection: Array<out String>?): Cursor = MatrixCursor(projection ?: columns).apply { row(id, names()) }

    override fun queryChildDocuments(parent: String, projection: Array<out String>?, order: String?): Cursor = MatrixCursor(projection ?: columns).apply {
        val names = names()
        for (c in AppFiles.children(parent)) runCatching { row(c, names) }
        setNotificationUri(context!!.contentResolver, DocumentsContract.buildChildDocumentsUri(authority, parent))
    }

    private fun names(): Map<String, String> = Library.load().associate { it.id to it.name }

    private fun MatrixCursor.row(id: String, names: Map<String, String>) {
        if (id == AppFiles.ROOT) { newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR).add(Document.COLUMN_DISPLAY_NAME, "DirectGames").add(Document.COLUMN_FLAGS, 0); return }
        val f = AppFiles.at(id)
        val dir = f.isDirectory
        var flags = 0
        if (AppFiles.open(id)) flags = if (dir) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
        if (AppFiles.free(id)) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_MOVE
        val name = AppFiles.name(id) { names[it] }
        val type = if (dir) Document.MIME_TYPE_DIR else type(name)
        if (type.startsWith("image/")) flags = flags or Document.FLAG_SUPPORTS_THUMBNAIL
        newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_MIME_TYPE, type).add(Document.COLUMN_DISPLAY_NAME, name)
            .add(Document.COLUMN_LAST_MODIFIED, f.lastModified()).add(Document.COLUMN_FLAGS, flags).add(Document.COLUMN_SIZE, if (dir) null else f.length())
    }

    /** What text editors open is text for them. */
    private fun type(name: String): String {
        val e = name.substringAfterLast('.', "").lowercase()
        return if (e in setOf("txt", "ini", "cfg", "conf", "reg", "log", "json", "xml", "bat", "cmd", "lua", "inf", "url")) "text/plain" else MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: "application/octet-stream"
    }

    private fun told(parent: String) = context!!.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(authority, parent), null)
    private fun parent(id: String) = id.substringBeforeLast('/', AppFiles.ROOT)
    private fun allow(yes: Boolean) { if (!yes) throw SecurityException("This part belongs to the app") }

    override fun isChildDocument(parent: String, id: String) = AppFiles.below(parent, id)

    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val m = ParcelFileDescriptor.parseMode(mode)
        val f = AppFiles.at(id)
        if (m == ParcelFileDescriptor.MODE_READ_ONLY) return ParcelFileDescriptor.open(f, m)
        allow(AppFiles.open(id))
        return ParcelFileDescriptor.open(AppFiles.own(f), m)
    }

    override fun openDocumentThumbnail(id: String, size: Point, signal: CancellationSignal?) =
        AssetFileDescriptor(ParcelFileDescriptor.open(AppFiles.at(id), ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH)

    override fun createDocument(parent: String, type: String, name: String): String {
        allow(AppFiles.open(parent))
        val f = AppFiles.fresh(AppFiles.at(parent), name)
        if (if (type == Document.MIME_TYPE_DIR) !f.mkdir() else !f.createNewFile()) throw FileNotFoundException(name)
        told(parent)
        return "$parent/${f.name}"
    }

    override fun deleteDocument(id: String) {
        allow(AppFiles.free(id))
        AppFiles.delete(AppFiles.at(id))
        revokeDocumentPermission(id)
        told(parent(id))
    }

    override fun renameDocument(id: String, name: String): String = place(id, parent(id), name)

    override fun moveDocument(id: String, from: String, to: String): String = place(id, to, id.substringAfterLast('/')).also { told(from) }

    private fun place(id: String, to: String, name: String): String {
        allow(AppFiles.free(id) && AppFiles.open(to) && !AppFiles.below(id, "$to/"))
        val t = AppFiles.fresh(AppFiles.at(to), name)
        if (!AppFiles.at(id).renameTo(t)) throw FileNotFoundException(name)
        revokeDocumentPermission(id)
        told(to)
        return "$to/${t.name}"
    }
}
