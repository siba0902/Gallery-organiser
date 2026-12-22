package com.siba.galleryorganiser

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

object Thumbs {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6 / 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val gate = Semaphore(4)

    private fun key(m: Media, face: FaceRow?) = "${m.id}/${m.modified}/${face?.rowId ?: ""}"
    fun cached(m: Media, face: FaceRow? = null): Bitmap? = cache.get(key(m, face))

    suspend fun load(ctx: Context, m: Media, face: FaceRow? = null): Bitmap? {
        cached(m, face)?.let { return it }
        return try {
            gate.withPermit {
                withContext(Dispatchers.IO) {
                    val b = if (face == null) ctx.contentResolver.loadThumbnail(m.uri, Size(320, 320), null) else faceCrop(ctx, m, face)
                    cache.put(key(m, face), b)
                    b
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun faceCrop(ctx: Context, m: Media, f: FaceRow): Bitmap {
        val b = Decode.bitmap(ctx, m.uri, 1024)
        val side = (maxOf(f.w * b.width, f.h * b.height) * 1.5f).toInt().coerceIn(1, minOf(b.width, b.height))
        val x = ((f.x + f.w / 2) * b.width - side / 2).toInt().coerceIn(0, b.width - side)
        val y = ((f.y + f.h / 2) * b.height - side / 2).toInt().coerceIn(0, b.height - side)
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(b, x, y, side, side), 200, 200, true)
    }
}

@Composable
fun Thumb(m: Media, modifier: Modifier = Modifier, face: FaceRow? = null) {
    val ctx = LocalContext.current
    val bmp by produceState(Thumbs.cached(m, face), m.id, m.modified, face?.rowId) { value = Thumbs.load(ctx, m, face) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        bmp?.let { Image(it.asImageBitmap(), m.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
