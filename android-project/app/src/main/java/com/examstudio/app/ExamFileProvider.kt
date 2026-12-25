package com.examstudio.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Pure-SDK ContentProvider replacing AndroidX FileProvider so the APK needs zero external libraries.
 * Safely restricts access strictly to cacheDir/camera_tmp and cacheDir/shared_exports.
 */
class ExamFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.examstudio.app.fileprovider"
        private const val DIR_CAMERA = "camera_tmp"
        private const val DIR_SHARED = "shared_exports"

        fun getCameraTempFile(context: Context): File {
            val dir = File(context.cacheDir, DIR_CAMERA).apply { mkdirs() }
            return File(dir, "capture_${System.currentTimeMillis()}.jpg")
        }

        fun getSharedDir(context: Context): File {
            return File(context.cacheDir, DIR_SHARED).apply { mkdirs() }
        }

        fun getUriForFile(context: Context, file: File): Uri {
            val canonical = file.canonicalFile
            val cameraRoot = File(context.cacheDir, DIR_CAMERA).canonicalFile
            val sharedRoot = File(context.cacheDir, DIR_SHARED).canonicalFile

            val (bucket, root) = when {
                canonical.path.startsWith(cameraRoot.path + File.separator) -> DIR_CAMERA to cameraRoot
                canonical.path.startsWith(sharedRoot.path + File.separator) -> DIR_SHARED to sharedRoot
                else -> throw SecurityException("File is outside ExamFileProvider allowed roots: ${canonical.path}")
            }

            val relative = canonical.path.removePrefix(root.path + File.separator)
            return Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(bucket)
                .appendEncodedPath(Uri.encode(relative, "/"))
                .build()
        }
    }

    override fun onCreate(): Boolean = true

    private fun resolveFile(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("No context")
        val segments = uri.pathSegments
        if (segments.size < 2) throw SecurityException("Invalid URI path")
        val bucket = segments[0]
        val root = when (bucket) {
            DIR_CAMERA -> File(ctx.cacheDir, DIR_CAMERA).canonicalFile
            DIR_SHARED -> File(ctx.cacheDir, DIR_SHARED).canonicalFile
            else -> throw SecurityException("Disallowed bucket: $bucket")
        }
        val relPath = segments.drop(1).joinToString(File.separator)
        val target = File(root, relPath).canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) {
            throw SecurityException("Path traversal blocked")
        }
        return target
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolveFile(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = arrayOfNulls<Any>(cols.size)
        for (i in cols.indices) {
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> row[i] = file.name
                OpenableColumns.SIZE -> row[i] = if (file.exists()) file.length() else 0L
                else -> row[i] = null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String {
        val name = resolveFile(uri).name.lowercase()
        return when {
            name.endsWith(".jpg") || name.endsWith(".jpeg") -> "image/jpeg"
            name.endsWith(".png") -> "image/png"
            name.endsWith(".webp") -> "image/webp"
            name.endsWith(".pdf") -> "application/pdf"
            else -> "application/octet-stream"
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolveFile(uri)
        val pfdMode = when (mode) {
            "r" -> ParcelFileDescriptor.MODE_READ_ONLY
            "w", "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            "wa" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_APPEND
            "rw" -> ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
            "rwt" -> ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            else -> throw IllegalArgumentException("Unsupported mode: $mode")
        }
        if ((pfdMode and ParcelFileDescriptor.MODE_CREATE) != 0) {
            file.parentFile?.mkdirs()
        }
        return ParcelFileDescriptor.open(file, pfdMode)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("Insert not supported")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val file = resolveFile(uri)
        return if (file.exists() && file.delete()) 1 else 0
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = throw UnsupportedOperationException("Update not supported")
}
