package com.anyos.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * Lightweight read-only ContentProvider that exposes local game files to backend
 * emulators via content:// URIs while preserving the exact filename + extension in
 * the final path segment (required by Eden SX2A and HyperHLE Reborn).
 */
class AnyOSFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val file = resolveFile(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val names = ArrayList<String>(cols.size)
        val values = ArrayList<Any?>(cols.size)
        for (col in cols) {
            when (col) {
                OpenableColumns.DISPLAY_NAME -> {
                    names.add(OpenableColumns.DISPLAY_NAME)
                    values.add(file.name)
                }
                OpenableColumns.SIZE -> {
                    names.add(OpenableColumns.SIZE)
                    values.add(file.length())
                }
            }
        }
        return MatrixCursor(names.toTypedArray(), 1).apply {
            addRow(values.toTypedArray())
        }
    }

    override fun getType(uri: Uri): String {
        val file = resolveFile(uri)
        val ext = file?.extension?.lowercase().orEmpty()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolveFile(uri) ?: throw FileNotFoundException("Unresolvable URI: $uri")
        if (!file.exists()) throw FileNotFoundException("Missing file: ${file.absolutePath}")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun resolveFile(uri: Uri): File? {
        val segments = uri.pathSegments
        if (segments.size < 3 || segments[0] != "fs") return null
        return runCatching {
            val dirPath = String(
                Base64.decode(segments[1], Base64.URL_SAFE or Base64.NO_WRAP),
                Charsets.UTF_8
            )
            val fileName = segments.last()
            File(dirPath, fileName).canonicalFile
        }.getOrNull()
    }

    companion object {
        fun uriForFile(context: Context, file: File): Uri {
            val canonical = runCatching { file.canonicalFile }.getOrDefault(file.absoluteFile)
            val parentPath = canonical.parent ?: "/"
            val encodedParent = Base64.encodeToString(
                parentPath.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP
            )
            return Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.fileprovider")
                .appendPath("fs")
                .appendPath(encodedParent)
                .appendPath(canonical.name)
                .build()
        }
    }
}
