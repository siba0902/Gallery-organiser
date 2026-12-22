package com.siba.galleryorganiser

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ViewerScreen(items: List<Media>, startId: Long, actions: MediaActions, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val pager = rememberPagerState(items.indexOfFirst { it.id == startId }.coerceAtLeast(0)) { items.size }
    var bars by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<Media?>(null) }
    val current = items[pager.currentPage.coerceIn(items.indices)]

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { items.getOrNull(it)?.id ?: it }) { page ->
            val m = items.getOrNull(page) ?: return@HorizontalPager
            if (m.isVideo) VideoPage(m, actions) { bars = !bars }
            else PhotoPage(m, pager.settledPage == page) { bars = !bars }
        }
        if (bars) {
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x88000000)).statusBarsPadding(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Text(dayText(current.taken) + "  •  " + timeText(current.taken), color = Color.White)
            }
            Row(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x88000000)).navigationBarsPadding().padding(8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton({ actions.share(listOf(current)) }) { Icon(Icons.Filled.Share, "Share", tint = Color.White) }
                IconButton({ info = current }) { Icon(Icons.Filled.Info, "Details", tint = Color.White) }
                IconButton({ actions.trash(listOf(current)) }) { Icon(Icons.Filled.Delete, "Move to Bin", tint = Color.White) }
            }
        }
    }
    info?.let { m ->
        AlertDialog(
            onDismissRequest = { info = null },
            confirmButton = { TextButton({ info = null }) { Text("Close") } },
            title = { Text(m.name) },
            text = {
                Text(
                    listOfNotNull(
                        "Date: ${dayText(m.taken)}, ${timeText(m.taken)}",
                        "Size: ${sizeText(m.size)}",
                        if (m.width > 0) "Picture: ${m.width} × ${m.height}" else null,
                        "Folder: ${m.path.ifEmpty { m.bucket }}",
                        Library.placeOf(m)?.let { "Place: $it" }
                    ).joinToString("\n")
                )
            }
        )
    }
}

@Composable
private fun VideoPage(m: Media, actions: MediaActions, onTap: () -> Unit) {
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onTap() } }, contentAlignment = Alignment.Center) {
        Thumb(m, Modifier.fillMaxWidth().padding(vertical = 120.dp).fillMaxSize())
        IconButton({ actions.play(m) }, Modifier.size(84.dp).background(Color(0xAA000000), CircleShape)) {
            Icon(Icons.Filled.PlayArrow, "Play video", Modifier.size(56.dp), tint = Color.White)
        }
    }
}

@Composable
private fun PhotoPage(m: Media, active: Boolean, onTap: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(Thumbs.cached(m), m.id) {
        withContext(Dispatchers.IO) { runCatching { Decode.bitmap(ctx, m.uri, 2560) }.getOrNull() }?.let { value = it }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(active) { if (!active) { scale = 1f; offset = Offset.Zero } }

    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f }
                )
            }
            .pointerInput(Unit) {
                // One finger swipes to the next photo; two fingers zoom; when zoomed, one finger moves the photo
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val e = awaitPointerEvent()
                        val fingers = e.changes.count { it.pressed }
                        if (fingers > 1 || scale > 1f) {
                            scale = (scale * e.calculateZoom()).coerceIn(1f, 6f)
                            val maxX = size.width * (scale - 1) / 2
                            val maxY = size.height * (scale - 1) / 2
                            val o = offset + e.calculatePan()
                            offset = Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        bmp?.let {
            Image(
                it.asImageBitmap(), m.name,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                },
                contentScale = ContentScale.Fit
            )
        }
    }
}
