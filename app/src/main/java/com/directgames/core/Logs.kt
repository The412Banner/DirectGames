package com.directgames.core

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.database.MatrixCursor
import java.io.File

object Logs {
    fun all(context: Context) = Paths.logs(context).listFiles().orEmpty().sortedByDescending { it.lastModified() }

    fun share(context: Context, log: File) {
        val uri = Uri.parse("content://${context.packageName}.logs/${Uri.encode(log.name)}")
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(log.name, uri)
        context.startActivity(Intent.createChooser(send, "Share log"))
    }
}

/** Lets another app read exactly one of our logs when the user shares it. */
class LogProvider : ContentProvider() {
    private fun file(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw java.io.FileNotFoundException()
        return Logs.all(context!!).firstOrNull { it.name == name } ?: throw java.io.FileNotFoundException()
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "text/plain"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun query(uri: Uri, columns: Array<String>?, s: String?, a: Array<String>?, o: String?) =
        file(uri).let { f -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf(f.name, f.length())) } }
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
