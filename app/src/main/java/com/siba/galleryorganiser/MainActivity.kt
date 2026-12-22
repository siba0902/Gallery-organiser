package com.siba.galleryorganiser

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { Surface(Modifier.fillMaxSize()) { App() } } }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
        dark -> darkColorScheme(primary = Color(0xFFA5B4FC))
        else -> lightColorScheme(primary = Color(0xFF3730A3))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

fun requiredPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 33) {
        add(Manifest.permission.READ_MEDIA_IMAGES)
        add(Manifest.permission.READ_MEDIA_VIDEO)
        add(Manifest.permission.POST_NOTIFICATIONS)
    } else add(Manifest.permission.READ_EXTERNAL_STORAGE)
    if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    add(Manifest.permission.ACCESS_MEDIA_LOCATION)
}.toTypedArray()

fun openAppSettings(ctx: Context) =
    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))

/** What can be done with selected photos. Android itself shows a confirmation before anything goes to the Bin. */
class MediaActions(
    val trash: (List<Media>) -> Unit,
    val restore: (List<Media>) -> Unit,
    val deleteForever: (List<Media>) -> Unit,
    val share: (List<Media>) -> Unit,
    val play: (Media) -> Unit
)

@Composable
fun App() {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(Library.canRead(ctx)) }
    var asked by remember { mutableStateOf(false) }
    /** Goes up every time files were trashed/restored, so screens clear their ticks. */
    var changes by remember { mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        allowed = Library.canRead(ctx)
        Library.reload(ctx)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = Library.canRead(ctx)
        Library.reload(ctx)
    }
    if (!allowed) {
        PermissionScreen(asked, { ask.launch(requiredPermissions()) }, { openAppSettings(ctx) })
        return
    }

    // Android limits one request, so very big selections are sent in parts
    var queue by remember { mutableStateOf<List<IntentSenderRequest>>(emptyList()) }
    var doneText by remember { mutableStateOf("") }
    val sender = rememberSender { ok, launchNext ->
        if (ok && queue.isNotEmpty()) {
            val next = queue.first()
            queue = queue.drop(1)
            launchNext(next)
        } else {
            queue = emptyList()
            if (ok) Toast.makeText(ctx, doneText, Toast.LENGTH_LONG).show()
        }
        if (ok) changes++
        Library.reload(ctx)
    }

    fun send(items: List<Media>, text: String, make: (List<Uri>) -> android.app.PendingIntent) {
        if (items.isEmpty()) return
        val parts = items.map { it.uri }.chunked(500).map { IntentSenderRequest.Builder(make(it).intentSender).build() }
        doneText = text
        queue = parts.drop(1)
        sender(parts.first())
    }

    val actions = MediaActions(
        trash = { l ->
            send(l, "${countText(l.size)} moved to Bin. Kept there 30 days.") { MediaStore.createTrashRequest(ctx.contentResolver, it, true) }
        },
        restore = { l -> send(l, "${countText(l.size)} restored") { MediaStore.createTrashRequest(ctx.contentResolver, it, false) } },
        deleteForever = { l -> send(l, "${countText(l.size)} deleted forever") { MediaStore.createDeleteRequest(ctx.contentResolver, it) } },
        share = { l -> share(ctx, l) },
        play = { m ->
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(m.uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (e: Exception) {
                Toast.makeText(ctx, "No video player found", Toast.LENGTH_SHORT).show()
            }
        }
    )
    Screens(actions, changes) { ask.launch(requiredPermissions()) }
}

@Composable
private fun rememberSender(onResult: (Boolean, (IntentSenderRequest) -> Unit) -> Unit): (IntentSenderRequest) -> Unit {
    val holder = remember { arrayOfNulls<(IntentSenderRequest) -> Unit>(1) }
    val l = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        onResult(r.resultCode == Activity.RESULT_OK) { holder[0]?.invoke(it) }
    }
    holder[0] = { l.launch(it) }
    return { l.launch(it) }
}

private fun share(ctx: Context, items: List<Media>) {
    if (items.isEmpty()) return
    if (items.size > 100) {
        Toast.makeText(ctx, "Please share up to 100 at a time", Toast.LENGTH_SHORT).show()
        return
    }
    val uris = ArrayList(items.map { it.uri })
    val type = if (items.all { !it.isVideo }) "image/*" else if (items.all { it.isVideo }) "video/*" else "*/*"
    val i = Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    ctx.startActivity(Intent.createChooser(i, "Share"))
}

@Composable
private fun PermissionScreen(asked: Boolean, onAllow: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Gallery Organiser", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text(
            "Allow access to all photos and videos to sort them into albums.\n\nEverything is done on this phone. The app has no internet permission, so your photos cannot be uploaded.",
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onAllow) { Text("Allow photos") }
        if (asked) TextButton(onSettings) { Text("Not working? Open phone settings") }
    }
}
