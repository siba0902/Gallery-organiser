@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.siba.galleryorganiser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun format(pattern: String, t: Long) = SimpleDateFormat(pattern, Locale.ENGLISH).format(Date(t))
fun dayText(t: Long): String = format("d MMM yyyy", t)
fun timeText(t: Long): String = format("h:mm a", t)
fun countText(n: Int) = if (n == 1) "1 item" else "$n items"
fun sizeText(b: Long): String = when {
    b >= 1L shl 30 -> String.format(Locale.ENGLISH, "%.1f GB", b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "${b shr 20} MB"
    else -> "${(b shr 10).coerceAtLeast(1)} KB"
}
private fun List<Media>.bytes() = sumOf { it.size }

/** key says which album; the list itself always comes fresh from Library. */
sealed interface Screen {
    data class Grid(val key: String, val title: String) : Screen
    data class Groups(val exact: Boolean) : Screen
    data object People : Screen
    data object Places : Screen
    data object Bin : Screen
    data class Viewer(val ids: List<Long>, val start: Long) : Screen
}

/** Kept outside the screen so turning the phone does not lose your place. */
private object Nav {
    var stack by mutableStateOf<List<Screen>>(emptyList())
    var tab by mutableStateOf(0)
    fun open(s: Screen) { stack = stack + s }
    fun back() { stack = stack.dropLast(1) }
}

private fun itemsFor(key: String, all: List<Media>, a: Albums): List<Media> = when {
    key == "whatsapp" -> a.whatsapp
    key == "greetings" -> a.greetings
    key == "documents" -> a.documents
    key == "screenshots" -> a.screenshots
    key == "blurry" -> a.blurry
    key == "videos" -> a.videos
    key == "large" -> a.largeVideos
    key.startsWith("person:") -> a.people.firstOrNull { it.id.toString() == key.drop(7) }?.items.orEmpty()
    key.startsWith("place:") -> a.places.firstOrNull { it.first == key.drop(6) }?.second.orEmpty()
    key.startsWith("folder:") -> a.folders.firstOrNull { it.first == key.drop(7) }?.second.orEmpty()
    else -> all
}

@Composable
fun Screens(actions: MediaActions, changes: Int, askAccess: () -> Unit) {
    val media by Library.media.collectAsState()
    val albums by Library.albums.collectAsState()
    val all = media
    if (all == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    BackHandler(Nav.stack.isNotEmpty()) { Nav.back() }
    val saver = rememberSaveableStateHolder()
    val top = Nav.stack.lastOrNull()
    // The scroll position of each screen is remembered when you come back to it
    saver.SaveableStateProvider("${Nav.stack.size}:${if (top is Screen.Viewer) "viewer" else top}") {
        when (top) {
            null -> HomeScreen(all, albums, actions, changes, askAccess)
            is Screen.Grid -> GridScreen(top, itemsFor(top.key, all, albums), albums, actions, changes)
            is Screen.Groups -> GroupsScreen(top.exact, if (top.exact) albums.copies else albums.similar, actions, changes)
            Screen.People -> PeopleScreen(all, albums.people)
            Screen.Places -> PlacesScreen(albums.places)
            Screen.Bin -> BinScreen(actions, changes)
            is Screen.Viewer -> {
                val byId = remember(all) { all.associateBy { it.id } }
                ViewerScreen(remember(top, byId) { top.ids.mapNotNull { byId[it] } }, top.start, actions) { Nav.back() }
            }
        }
    }
}

// ---------------- Home ----------------

@Composable
private fun HomeScreen(all: List<Media>, a: Albums, actions: MediaActions, changes: Int, askAccess: () -> Unit) {
    var selected by remember(changes) { mutableStateOf(emptySet<Long>()) }
    val holder = rememberSaveableStateHolder()
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    Scaffold(
        topBar = {
            if (selected.isEmpty()) TopAppBar(title = { Text("Gallery Organiser") })
            else SelectionTop(selected.size) { selected = emptySet() }
        },
        bottomBar = {
            if (selected.isNotEmpty()) SelectionBar(all.filter { it.id in selected }, actions)
            else NavigationBar {
                NavigationBarItem(Nav.tab == 0, { Nav.tab = 0 }, { Icon(Icons.Filled.DateRange, null) }, label = { Text("Photos") })
                NavigationBarItem(Nav.tab == 1, { Nav.tab = 1 }, { Icon(Icons.Filled.Home, null) }, label = { Text("Albums") })
                NavigationBarItem(Nav.tab == 2, { Nav.tab = 2 }, { Icon(Icons.Filled.Delete, null) }, label = { Text("Clean up") })
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            StatusCards(askAccess)
            holder.SaveableStateProvider(Nav.tab) {
                when (Nav.tab) {
                    0 -> DateGrid(all, selected, { selected = it })
                    1 -> AlbumsTab(all, a)
                    else -> CleanTab(a)
                }
            }
        }
    }
}

@Composable
private fun StatusCards(askAccess: () -> Unit) {
    val ctx = LocalContext.current
    val p by Library.progress.collectAsState()
    if (Library.partialAccess(ctx)) Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Only the photos you selected are shown", Modifier.weight(1f))
            TextButton(askAccess) { Text("Allow all") }
        }
    }
    if (p.running || p.paused) Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.step.ifEmpty { "Paused" }, fontWeight = FontWeight.Medium)
                    if (p.total > 0) Text("${p.done} of ${p.total}" + if (p.paused) " • paused" else "", style = MaterialTheme.typography.bodySmall)
                }
                if (p.paused) TextButton({ Library.resume(ctx) }) { Text("Continue") } else TextButton({ Library.pause() }) { Text("Pause") }
            }
            if (p.total > 0) LinearProgressIndicator({ p.done.toFloat() / p.total }, Modifier.fillMaxWidth())
        }
    }
}

// ---------------- Photos by date ----------------

private enum class Span(val label: String, val pattern: String) {
    Day("Day", "EEE, d MMM yyyy"), Month("Month", "MMMM yyyy"), Year("Year", "yyyy")
}

@Composable
private fun DateGrid(items: List<Media>, selected: Set<Long>, onSelect: (Set<Long>) -> Unit, badge: ((Media) -> String?)? = null) {
    var span by rememberSaveable { mutableStateOf(Span.Day) }
    var jump by remember { mutableStateOf(false) }
    val sections = remember(items, span) {
        val f = SimpleDateFormat(span.pattern, Locale.ENGLISH)
        items.groupBy { f.format(Date(it.taken)) }.toList()
    }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val ids = remember(items) { items.map { it.id } }
    Column {
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Span.entries.forEach { s -> FilterChip(span == s, { span = s }, { Text(s.label) }) }
            Spacer(Modifier.weight(1f))
            TextButton({ jump = true }) { Text("Go to date") }
        }
        if (items.isEmpty()) Empty("No photos here")
        LazyVerticalGrid(
            GridCells.Adaptive(if (span == Span.Day) 100.dp else if (span == Span.Month) 78.dp else 56.dp), state = grid,
            contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            sections.forEach { (title, list) ->
                item(key = "h$title", span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                    val here = list.map { it.id }
                    val allIn = selected.containsAll(here)
                    Row(Modifier.padding(start = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Text("${list.size}", style = MaterialTheme.typography.bodySmall)
                        TextButton({ onSelect(if (allIn) selected - here.toSet() else selected + here) }) { Text(if (allIn) "Unselect" else "Select") }
                    }
                }
                items(list, key = { it.id }, contentType = { "photo" }) { m ->
                    Cell(m, m.id in selected, selected.isNotEmpty(), badge?.invoke(m),
                        onOpen = { Nav.open(Screen.Viewer(ids, m.id)) },
                        onToggle = { onSelect(if (m.id in selected) selected - m.id else selected + m.id) })
                }
            }
        }
    }
    if (jump) {
        // Months present in this album, with the position of each one in the grid
        val months = remember(sections) {
            val f = SimpleDateFormat(if (span == Span.Year) "yyyy" else "MMMM yyyy", Locale.ENGLISH)
            val out = LinkedHashMap<String, Int>()
            var pos = 0
            for ((_, l) in sections) {
                out.putIfAbsent(f.format(Date(l[0].taken)), pos)
                pos += l.size + 1
            }
            out.toList()
        }
        AlertDialog({ jump = false }, confirmButton = { TextButton({ jump = false }) { Text("Close") } }, title = { Text("Go to") }, text = {
            LazyColumn(Modifier.height(380.dp)) {
                items(months) { (t, pos) ->
                    Text(t, Modifier.fillMaxWidth().clickable { jump = false; scope.launch { grid.scrollToItem(pos) } }.padding(14.dp))
                }
            }
        })
    }
}

@Composable
private fun Cell(m: Media, ticked: Boolean, selecting: Boolean, badge: String?, onOpen: () -> Unit, onToggle: () -> Unit) {
    Box(
        Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp))
            .combinedClickable(onLongClick = onToggle, onClick = if (selecting) onToggle else onOpen)
    ) {
        Thumb(m, Modifier.fillMaxSize())
        if (m.isVideo) Icon(Icons.Filled.PlayArrow, "Video", Modifier.align(Alignment.Center).size(32.dp).background(Color(0x88000000), CircleShape), tint = Color.White)
        if (badge != null) Tag(badge, Modifier.align(Alignment.BottomStart))
        if (ticked) {
            Box(Modifier.fillMaxSize().background(Color(0x55000000)).border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)))
            Icon(Icons.Filled.CheckCircle, "Selected", Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.White, CircleShape), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier, color: Color = Color(0xAA000000)) {
    Text(text, modifier.padding(4.dp).background(color, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        color = Color.White, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { Text(text, textAlign = TextAlign.Center) }
}

// ---------------- Selection ----------------

@Composable
private fun SelectionTop(count: Int, onClear: () -> Unit) = TopAppBar(
    title = { Text("$count selected") },
    navigationIcon = { IconButton(onClear) { Icon(Icons.Filled.Close, "Clear selection") } }
)

@Composable
private fun SelectionBar(items: List<Media>, actions: MediaActions, extra: @Composable () -> Unit = {}) = BottomAppBar {
    IconButton({ actions.share(items) }) { Icon(Icons.Filled.Share, "Share") }
    extra()
    Spacer(Modifier.weight(1f))
    Button({ actions.trash(items) }, Modifier.padding(end = 12.dp)) {
        Icon(Icons.Filled.Delete, null)
        Text(" Move to Bin (${sizeText(items.bytes())})")
    }
}

// ---------------- Albums ----------------

@Composable
private fun AlbumsTab(all: List<Media>, a: Albums) {
    val byId = remember(all) { all.associateBy { it.id } }
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Heading("People", if (a.people.isEmpty()) null else "See all") { Nav.open(Screen.People) }
                if (a.people.isEmpty()) Text("People with 3 or more photos appear here after the face check.", style = MaterialTheme.typography.bodySmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(a.people.take(20), key = { it.id }) { p -> PersonFace(p, byId, 76) }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Heading("Places", if (a.places.isEmpty()) null else "See all") { Nav.open(Screen.Places) }
                if (a.places.isEmpty()) Text(
                    "Turn ON \"Location\" in your phone's Camera settings, and new photos will be sorted by place. WhatsApp photos have no place saved.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        items(a.places.take(4), key = { "p" + it.first }) { (n, l) -> AlbumCard(n, l) { Nav.open(Screen.Grid("place:$n", n)) } }
        item(span = { GridItemSpan(maxLineSpan) }) { Heading("Sorted for you") }
        listOf(
            Triple("whatsapp", "WhatsApp", a.whatsapp), Triple("documents", "Documents & bills", a.documents),
            Triple("screenshots", "Screenshots", a.screenshots), Triple("videos", "Videos", a.videos)
        ).forEach { (k, t, l) -> item(key = k) { AlbumCard(t, l) { Nav.open(Screen.Grid(k, t)) } } }
        item(span = { GridItemSpan(maxLineSpan) }) { Heading("Phone folders") }
        items(a.folders, key = { "f" + it.first }) { (n, l) -> AlbumCard(n, l) { Nav.open(Screen.Grid("folder:$n", n)) } }
    }
}

@Composable
private fun Heading(text: String, action: String? = null, onClick: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (action != null) TextButton(onClick) { Text(action) }
    }
}

@Composable
private fun AlbumCard(title: String, items: List<Media>, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)) {
        val cover = Modifier.fillMaxWidth().aspectRatio(1.3f).clip(RoundedCornerShape(12.dp))
        if (items.isEmpty()) Box(cover.background(MaterialTheme.colorScheme.surfaceVariant)) else Thumb(items[0], cover)
        Text(title, Modifier.padding(start = 4.dp, top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
        Text("${items.size}", Modifier.padding(start = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PersonFace(p: PersonAlbum, byId: Map<Long, Media>, size: Int) {
    val m = byId[p.cover.media] ?: return
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable { Nav.open(Screen.Grid("person:${p.id}", p.name ?: "")) }.padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Thumb(m, Modifier.size(size.dp).clip(CircleShape), p.cover)
        Text(p.name ?: "Add name", Modifier.width(size.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall, color = if (p.name == null) MaterialTheme.colorScheme.primary else Color.Unspecified)
        Text("${p.items.size}", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun BackScaffold(title: String, actions: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) = Scaffold(
    topBar = {
        TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton({ Nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }, actions = { actions() })
    }, content = content
)

@Composable
private fun PeopleScreen(all: List<Media>, people: List<PersonAlbum>) {
    val byId = remember(all) { all.associateBy { it.id } }
    BackScaffold("People") { pad ->
        Column(Modifier.padding(pad)) {
            Text("Tap a face to see the photos and add a name. If one person appears twice, give both the same name and they will join.",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
            LazyVerticalGrid(GridCells.Adaptive(104.dp), contentPadding = PaddingValues(12.dp)) {
                items(people, key = { it.id }) { p -> PersonFace(p, byId, 92) }
            }
        }
    }
}

@Composable
private fun PlacesScreen(places: List<Pair<String, List<Media>>>) = BackScaffold("Places") { pad ->
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.padding(pad), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(places, key = { it.first }) { (n, l) -> AlbumCard(n, l) { Nav.open(Screen.Grid("place:$n", n)) } }
        item(span = { GridItemSpan(maxLineSpan) }) { Text("Nearest town from GeoNames (CC BY 4.0), found without internet.", style = MaterialTheme.typography.labelSmall) }
    }
}

// ---------------- One album ----------------

@Composable
private fun GridScreen(s: Screen.Grid, items: List<Media>, a: Albums, actions: MediaActions, changes: Int) {
    val ctx = LocalContext.current
    var selected by remember(changes) { mutableStateOf(emptySet<Long>()) }
    var naming by remember { mutableStateOf(false) }
    val personId = if (s.key.startsWith("person:")) s.key.drop(7).toLong() else null
    val person = a.people.firstOrNull { it.id == personId }
    var textOnly by rememberSaveable { mutableStateOf(false) }
    val shown = if (s.key == "whatsapp" && textOnly) a.greetings else items
    val picked = shown.filter { it.id in selected }
    val title = if (personId != null) person?.name ?: "Who is this?" else s.title
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }

    Scaffold(
        topBar = {
            if (picked.isNotEmpty()) SelectionTop(picked.size) { selected = emptySet() }
            else TopAppBar(
                title = {
                    Column {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${countText(shown.size)} • ${sizeText(shown.bytes())}", style = MaterialTheme.typography.bodySmall)
                    }
                },
                navigationIcon = { IconButton({ Nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (personId != null) IconButton({ naming = true }) { Icon(Icons.Filled.Edit, "Name") }
                    TextButton({ selected = shown.map { it.id }.toSet() }) { Text("Select all") }
                }
            )
        },
        bottomBar = {
            if (picked.isNotEmpty()) SelectionBar(picked, actions) {
                val ids = picked.map { it.id }
                if (s.key == "blurry") TextButton({ Library.keep(ctx, ids); selected = emptySet() }) { Text("Not blurry") }
                if (personId != null) TextButton({ Library.notThisPerson(ctx, personId, ids); selected = emptySet() }) { Text("Not this person") }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (s.key == "whatsapp") Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!textOnly, { textOnly = false }, { Text("All") })
                FilterChip(textOnly, { textOnly = true }, { Text("Good morning & posters") })
            }
            if (s.key == "large" || s.key == "blurry") PlainGrid(shown, selected, { selected = it }) { if (s.key == "large") sizeText(it.size) else null }
            else DateGrid(shown, selected, { selected = it })
        }
    }
    if (naming && personId != null) NameDialog(person?.name.orEmpty(), a.people.mapNotNull { it.name }, { naming = false },
        onHide = { naming = false; Library.hidePerson(ctx, personId); Nav.back() }) { name ->
        naming = false
        Library.namePerson(ctx, personId, name) { id ->
            if (id != personId) { Nav.back(); Nav.open(Screen.Grid("person:$id", name)) }
        }
    }
}

@Composable
private fun PlainGrid(items: List<Media>, selected: Set<Long>, onSelect: (Set<Long>) -> Unit, badge: (Media) -> String?) {
    if (items.isEmpty()) Empty("Nothing here")
    val ids = remember(items) { items.map { it.id } }
    LazyVerticalGrid(GridCells.Adaptive(110.dp), contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        items(items, key = { it.id }) { m ->
            Cell(m, m.id in selected, selected.isNotEmpty(), badge(m), { Nav.open(Screen.Viewer(ids, m.id)) },
                { onSelect(if (m.id in selected) selected - m.id else selected + m.id) })
        }
    }
}

@Composable
private fun NameDialog(now: String, known: List<String>, onClose: () -> Unit, onHide: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(now) }
    AlertDialog(onClose,
        title = { Text("Who is this?") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    known.distinct().filter { it != now }.forEach { FilterChip(false, { name = it }, { Text(it) }) }
                }
                TextButton(onHide) { Text("I don't know them - hide this face") }
            }
        },
        confirmButton = { TextButton({ onSave(name) }) { Text("Save") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
}

// ---------------- Clean up ----------------

@Composable
private fun CleanTab(a: Albums) {
    val copies = a.copies.flatMap { it.drop(1) }
    val similar = a.similar.flatMap { it.drop(1) }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { CleanRow("Exact copies", "Same file saved again. One is always kept.", copies) { Nav.open(Screen.Groups(true)) } }
        item { CleanRow("Similar photos", "Many clicks of the same moment, or a WhatsApp copy", similar) { Nav.open(Screen.Groups(false)) } }
        item { CleanRow("Blurry photos", "Shaky or out of focus", a.blurry) { Nav.open(Screen.Grid("blurry", "Blurry photos")) } }
        item { CleanRow("Good morning & posters", "WhatsApp pictures with writing on them", a.greetings) { Nav.open(Screen.Grid("greetings", "Good morning & posters")) } }
        item { CleanRow("Large videos", "Bigger than ${sizeText(Library.LARGE_VIDEO)}, biggest first", a.largeVideos) { Nav.open(Screen.Grid("large", "Large videos")) } }
        item { CleanRow("Screenshots", "Old ones are often not needed", a.screenshots) { Nav.open(Screen.Grid("screenshots", "Screenshots")) } }
        item {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Card({ Nav.open(Screen.Bin) }, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Bin", fontWeight = FontWeight.SemiBold)
                    Text("Deleted photos stay here for 30 days. Space becomes free when the Bin is emptied.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun CleanRow(title: String, note: String, items: List<Media>, onClick: () -> Unit) {
    Card(onClick, Modifier.fillMaxWidth(), enabled = items.isNotEmpty()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val m = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
            if (items.isEmpty()) Box(m.background(MaterialTheme.colorScheme.surfaceVariant)) else Thumb(items[0], m)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(note, style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${items.size}", fontWeight = FontWeight.SemiBold)
                if (items.isNotEmpty()) Text(sizeText(items.bytes()), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun GroupsScreen(exact: Boolean, groups: List<List<Media>>, actions: MediaActions, changes: Int) {
    val extras = remember(groups) { groups.flatMap { it.drop(1) }.map { it.id }.toSet() }
    var selected by remember(changes) { mutableStateOf(emptySet<Long>()) }
    // Exact copies are safe to tick at once; for similar photos you decide
    LaunchedEffect(changes, exact, groups.size) { if (exact) selected = extras }
    val everything = remember(groups) { groups.flatten() }
    val picked = everything.filter { it.id in selected }
    val lostGroups = groups.count { g -> g.all { it.id in selected } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (exact) "Exact copies" else "Similar photos") },
                navigationIcon = { IconButton({ Nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (selected.isEmpty()) TextButton({ selected = extras }) { Text("Tick all except best") }
                    else TextButton({ selected = emptySet() }) { Text("Untick all") }
                }
            )
        },
        bottomBar = {
            if (picked.isNotEmpty()) Column {
                if (lostGroups > 0) Text(
                    "Careful: in $lostGroups group${if (lostGroups == 1) "" else "s"} every photo is ticked, none will remain.",
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(10.dp), color = MaterialTheme.colorScheme.onErrorContainer
                )
                SelectionBar(picked, actions)
            }
        }
    ) { pad ->
        if (groups.isEmpty()) { Box(Modifier.padding(pad)) { Empty(if (exact) "No copies found" else "No similar photos found") }; return@Scaffold }
        LazyColumn(Modifier.padding(pad)) {
            items(groups, key = { it[0].id }) { g ->
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text("${dayText(g[0].taken)} • ${g.size} photos • ${sizeText(g.bytes())}", style = MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(g, key = { it.id }) { m ->
                            Column(Modifier.width(120.dp)) {
                                Box {
                                    Cell(m, m.id in selected, true, "${sizeText(m.size)}", {}, { selected = if (m.id in selected) selected - m.id else selected + m.id })
                                    if (m.id == g[0].id) Row(Modifier.align(Alignment.TopStart).padding(4.dp).background(Color(0xFF15803D), RoundedCornerShape(4.dp)).padding(end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Filled.Star, null, Modifier.size(14.dp), tint = Color.White)
                                        Text(if (exact) "Keep" else "Best", color = Color.White, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                TextButton({ Nav.open(Screen.Viewer(g.map { it.id }, m.id)) }) { Text(if (m.isWhatsApp) "View (WA)" else "View") }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun BinScreen(actions: MediaActions, changes: Int) {
    val ctx = LocalContext.current
    val items by produceState<List<Media>?>(null, changes) { value = withContext(Dispatchers.IO) { MediaLoader.load(ctx, bin = true) } }
    var selected by remember(changes) { mutableStateOf(emptySet<Long>()) }
    val list = items
    val picked = list.orEmpty().filter { it.id in selected }
    BackScaffold("Bin", { if (!list.isNullOrEmpty()) TextButton({ selected = list.map { it.id }.toSet() }) { Text("Select all") } }) { pad ->
        Column(Modifier.padding(pad)) {
            Text("The phone deletes these by itself 30 days after you put them here.", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
            if (picked.isNotEmpty()) Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ actions.restore(picked) }) { Text("Restore ${picked.size}") }
                TextButton({ actions.deleteForever(picked) }) { Text("Delete forever (${sizeText(picked.bytes())})", color = MaterialTheme.colorScheme.error) }
            }
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                list.isEmpty() -> Empty("Bin is empty")
                else -> LazyVerticalGrid(GridCells.Adaptive(110.dp), contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    items(list, key = { it.id }) { m ->
                        val flip = { selected = if (m.id in selected) selected - m.id else selected + m.id }
                        Cell(m, m.id in selected, true, null, flip, flip)
                    }
                }
            }
        }
    }
}
