package com.examstudio.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Handles MediaStore saving to Pictures/ExamStudio/ (images) and Downloads/ExamStudio/ (PDFs)
 * with IS_PENDING=1->0 on Android 10+ and MediaScannerConnection on Android 7-9,
 * plus persistent local history metadata and cached thumbnails.
 */
object SavedStore {

    data class SavedItem(
        val id: String,
        val displayName: String,
        val mimeType: String,
        val formatLabel: String,
        val byteSize: Long,
        val widthPx: Int,
        val heightPx: Int,
        val uriString: String,
        val thumbPath: String?,
        val createdAtMs: Long,
        val folderLabel: String
    ) {
        val uri: Uri get() = Uri.parse(uriString)
    }

    private const val PREFS_NAME = "exam_studio_saved_history"
    private const val KEY_ITEMS = "saved_items_json"
    private const val ALBUM_NAME = "ExamStudio"

    fun saveImage(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        formatLabel: String,
        widthPx: Int,
        heightPx: Int,
        previewBitmap: Bitmap?
    ): SavedItem {
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM_NAME")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Failed to create MediaStore image entry.")
            resolver.openOutputStream(itemUri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Failed to open image output stream.")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            itemUri
        } else {
            @Suppress("DEPRECATION")
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val appDir = File(picturesDir, ALBUM_NAME).apply { mkdirs() }
            val outFile = File(appDir, fileName)
            FileOutputStream(outFile).use { it.write(bytes) }
            MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf(mimeType), null)
            Uri.fromFile(outFile)
        }

        val id = "img_${System.currentTimeMillis()}"
        val thumbPath = saveThumbnail(context, id, previewBitmap, bytes, false)
        val item = SavedItem(
            id = id,
            displayName = fileName,
            mimeType = mimeType,
            formatLabel = formatLabel,
            byteSize = bytes.size.toLong(),
            widthPx = widthPx,
            heightPx = heightPx,
            uriString = uri.toString(),
            thumbPath = thumbPath,
            createdAtMs = System.currentTimeMillis(),
            folderLabel = "Pictures/$ALBUM_NAME"
        )
        prependItem(context, item)
        return item
    }

    fun savePdf(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        pageCount: Int,
        firstPagePreview: Bitmap?
    ): SavedItem {
        val mimeType = "application/pdf"
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$ALBUM_NAME")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Failed to create MediaStore PDF entry.")
            resolver.openOutputStream(itemUri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Failed to open PDF output stream.")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            itemUri
        } else {
            @Suppress("DEPRECATION")
            val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val appDir = File(dlDir, ALBUM_NAME).apply { mkdirs() }
            val outFile = File(appDir, fileName)
            FileOutputStream(outFile).use { it.write(bytes) }
            MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf(mimeType), null)
            Uri.fromFile(outFile)
        }

        val id = "pdf_${System.currentTimeMillis()}"
        val thumbPath = saveThumbnail(context, id, firstPagePreview, null, true)
        val item = SavedItem(
            id = id,
            displayName = fileName,
            mimeType = mimeType,
            formatLabel = "PDF · $pageCount p",
            byteSize = bytes.size.toLong(),
            widthPx = 595,
            heightPx = 842,
            uriString = uri.toString(),
            thumbPath = thumbPath,
            createdAtMs = System.currentTimeMillis(),
            folderLabel = "Downloads/$ALBUM_NAME"
        )
        prependItem(context, item)
        return item
    }

    /**
     * Copies content into cacheDir/shared_exports and returns a secure ExamFileProvider URI
     * so sharing works reliably across WhatsApp, Gmail, Drive, and Android 7–14.
     */
    fun getShareableUri(context: Context, item: SavedItem): Uri {
        val dir = ExamFileProvider.getSharedDir(context)
        val dest = File(dir, item.displayName)
        val stream = context.contentResolver.openInputStream(item.uri)
        if (stream != null) {
            stream.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
        } else if (item.uri.scheme == "file" && item.uri.path != null) {
            File(item.uri.path!!).copyTo(dest, overwrite = true)
        } else {
            throw IllegalStateException("Cannot read saved file: ${item.displayName}")
        }
        return ExamFileProvider.getUriForFile(context, dest)
    }

    fun getAll(context: Context): List<SavedItem> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<SavedItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    SavedItem(
                        id = obj.getString("id"),
                        displayName = obj.getString("displayName"),
                        mimeType = obj.getString("mimeType"),
                        formatLabel = obj.getString("formatLabel"),
                        byteSize = obj.getLong("byteSize"),
                        widthPx = obj.getInt("widthPx"),
                        heightPx = obj.getInt("heightPx"),
                        uriString = obj.getString("uriString"),
                        thumbPath = if (obj.isNull("thumbPath")) null else obj.optString("thumbPath"),
                        createdAtMs = obj.getLong("createdAtMs"),
                        folderLabel = obj.optString("folderLabel", "ExamStudio")
                    )
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun deleteItem(context: Context, item: SavedItem) {
        try {
            if (item.uri.scheme == "content") {
                context.contentResolver.delete(item.uri, null, null)
            } else if (item.uri.scheme == "file" && item.uri.path != null) {
                File(item.uri.path!!).delete()
            }
        } catch (_: Throwable) {
            // Even if user already deleted from gallery, still clean local history entry
        }
        item.thumbPath?.let { path ->
            try { File(path).delete() } catch (_: Throwable) {}
        }
        val remaining = getAll(context).filterNot { it.id == item.id }
        persistAll(context, remaining)
    }

    private fun saveThumbnail(
        context: Context,
        id: String,
        preview: Bitmap?,
        fallbackBytes: ByteArray?,
        isPdf: Boolean
    ): String? {
        return try {
            val bmp = when {
                preview != null -> preview
                !isPdf && fallbackBytes != null -> {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    BitmapFactory.decodeByteArray(fallbackBytes, 0, fallbackBytes.size, opts)
                }
                else -> null
            } ?: return null

            val thumb = ImageSizeEngine.makeSafePreview(bmp, 180)
            val dir = File(context.filesDir, "thumbs").apply { mkdirs() }
            val file = File(dir, "$id.jpg")
            val bytes = ImageSizeEngine.encodeBitmap(thumb, ImageSizeEngine.OutputFormat.JPG, 78)
            FileOutputStream(file).use { it.write(bytes) }
            if (thumb !== preview && thumb !== bmp) thumb.recycle()
            file.absolutePath
        } catch (_: Throwable) {
            null
        }
    }

    private fun prependItem(context: Context, item: SavedItem) {
        val updated = getAll(context).toMutableList()
        updated.add(0, item)
        // Keep history tidy (max 150 records)
        val trimmed = if (updated.size > 150) updated.subList(0, 150) else updated
        persistAll(context, trimmed)
    }

    private fun persistAll(context: Context, list: List<SavedItem>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("displayName", item.displayName)
                    .put("mimeType", item.mimeType)
                    .put("formatLabel", item.formatLabel)
                    .put("byteSize", item.byteSize)
                    .put("widthPx", item.widthPx)
                    .put("heightPx", item.heightPx)
                    .put("uriString", item.uriString)
                    .put("thumbPath", item.thumbPath ?: JSONObject.NULL)
                    .put("createdAtMs", item.createdAtMs)
                    .put("folderLabel", item.folderLabel)
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
    }
}
