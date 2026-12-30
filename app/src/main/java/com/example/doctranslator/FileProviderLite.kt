package com.example.doctranslator

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/** فقط دو فایل upload.docx و upload.pdf را می‌دهد؛ exported=false */
class FileProviderLite : ContentProvider() {
    private fun file(uri: Uri): File {
        val name = uri.lastPathSegment
        require(name != null && name.matches(Regex("upload\\.(docx|pdf|pptx|xlsx)")))
        return File(context!!.cacheDir, name!!)
    }
    override fun onCreate() = true
    override fun getType(uri: Uri) =
        android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(file(uri).extension) ?: "application/octet-stream"
    override fun openFile(uri: Uri, mode: String) =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf<Any>(file(uri).name, file(uri).length()))
        }
    override fun insert(uri: Uri, v: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        fun uri(f: File): Uri = Uri.parse("content://com.example.doctranslator.files/${f.name}")
    }
}
