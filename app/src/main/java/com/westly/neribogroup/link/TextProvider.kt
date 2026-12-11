package com.westly.neribogroup.link

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/** A read-only provider that answers one piece of text, and only to apps signed with our key. */
abstract class TextProvider : ContentProvider() {
    protected abstract fun text(): String?

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val app = context ?: return null
        if (!PowerLink.callerTrusted(app)) return null
        val value = text() ?: return null
        return MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(value)) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
