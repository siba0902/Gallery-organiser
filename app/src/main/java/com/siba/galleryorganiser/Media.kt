package com.siba.galleryorganiser

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import java.util.Calendar

data class Media(
    val id: Long, val name: String, val path: String, val bucket: String, val size: Long,
    val width: Int, val height: Int, val taken: Long, val modified: Long, val isVideo: Boolean, val duration: Long,
    /** false when the phone did not know the date the photo was clicked */
    val dated: Boolean
) {
    val uri: Uri
        get() = ContentUris.withAppendedId(
            if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id
        )
    val pixels: Long get() = width.toLong() * height
    val isScreenshot: Boolean = !isVideo && ("$path$name").contains("screenshot", ignoreCase = true)
    val isWhatsApp: Boolean = path.contains("whatsapp", ignoreCase = true) || waName.containsMatchIn(name)

    private companion object { val waName = Regex("(IMG|VID)-\\d{8}-WA\\d+") }
}

object MediaLoader {
    private val columns = arrayOf(
        MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.RELATIVE_PATH, MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
        MediaStore.Files.FileColumns.SIZE, MediaStore.Files.FileColumns.WIDTH, MediaStore.Files.FileColumns.HEIGHT,
        MediaStore.Files.FileColumns.DATE_TAKEN, MediaStore.Files.FileColumns.DATE_MODIFIED,
        MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Files.FileColumns.DURATION
    )

    fun load(ctx: Context, bin: Boolean = false): List<Media> {
        val out = ArrayList<Media>()
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "media_type IN (1,3)")
            if (bin) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        ctx.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns, args, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: ""
                val modified = c.getLong(8)
                val size = c.getLong(4)
                if (size <= 0) continue
                out.add(
                    Media(
                        id = c.getLong(0), name = name, path = c.getString(2) ?: "", bucket = c.getString(3) ?: "Other",
                        size = size, width = c.getInt(5), height = c.getInt(6),
                        taken = bestDate(name, if (c.isNull(7)) 0L else c.getLong(7), modified * 1000),
                        modified = modified, isVideo = c.getInt(9) == 3, duration = c.getLong(10),
                        dated = !c.isNull(7) && c.getLong(7) > 0
                    )
                )
            }
        }
        out.sortByDescending { it.taken }
        return out
    }

    private fun bestDate(name: String, taken: Long, modified: Long): Long {
        if (taken > 0) return taken
        val (y, m, d) = Rules.dateFromName(name) ?: return modified
        val cal = Calendar.getInstance().apply { timeInMillis = modified }
        // Same day: the file time is right and also has the hour
        if (cal.get(Calendar.YEAR) == y && cal.get(Calendar.MONTH) == m - 1 && cal.get(Calendar.DAY_OF_MONTH) == d) return modified
        cal.clear()
        cal.set(y, m - 1, d, 12, 0)
        return cal.timeInMillis
    }
}
