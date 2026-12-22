package com.siba.galleryorganiser

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream

class PersonAlbum(val id: Long, val name: String?, val cover: FaceRow, val items: List<Media>)

/** The first item of every group is the one suggested to keep. */
class Albums(
    val copies: List<List<Media>> = emptyList(),
    val similar: List<List<Media>> = emptyList(),
    val blurry: List<Media> = emptyList(),
    val screenshots: List<Media> = emptyList(),
    val whatsapp: List<Media> = emptyList(),
    val greetings: List<Media> = emptyList(),
    val documents: List<Media> = emptyList(),
    val videos: List<Media> = emptyList(),
    val largeVideos: List<Media> = emptyList(),
    val people: List<PersonAlbum> = emptyList(),
    val places: List<Pair<String, List<Media>>> = emptyList(),
    val folders: List<Pair<String, List<Media>>> = emptyList()
)

data class Progress(val running: Boolean = false, val paused: Boolean = false, val step: String = "", val done: Int = 0, val total: Int = 0)

/** Holds everything the screens show, and does the checking in the background. Views only: files are never moved. */
object Library {
    private const val TAG = "GalleryOrganiser"
    const val LARGE_VIDEO = 50L * 1024 * 1024
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _media = MutableStateFlow<List<Media>?>(null)
    val media: StateFlow<List<Media>?> = _media
    private val _albums = MutableStateFlow(Albums())
    val albums: StateFlow<Albums> = _albums
    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress

    private val quick = ConcurrentHashMap<Long, Quick>()
    private val deep = ConcurrentHashMap<Long, Deep>()
    private val digests = ConcurrentHashMap<Long, Pair<Long, String>>()
    private val faceLock = Any()
    private var faces = ArrayList<FaceRow>()
    @Volatile private var kept: Set<Long> = emptySet()
    @Volatile private var similarIds: List<List<Long>> = emptyList()
    private var dbLoaded = false
    private val loadLock = Mutex()
    private val albumLock = Mutex()
    private var job: Job? = null
    private var towns: PlaceIndex? = null

    fun canRead(c: Context): Boolean = fullAccess(c) || partialAccess(c)

    fun fullAccess(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33) has(c, Manifest.permission.READ_MEDIA_IMAGES) else has(c, Manifest.permission.READ_EXTERNAL_STORAGE)

    fun partialAccess(c: Context): Boolean =
        Build.VERSION.SDK_INT >= 34 && !fullAccess(c) && has(c, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

    private fun has(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    fun reload(ctx: Context) {
        val app = ctx.applicationContext
        if (!canRead(app)) return
        scope.launch {
            loadLock.withLock {
                val db = Db.get(app)
                if (!dbLoaded) {
                    quick.putAll(db.quick()); deep.putAll(db.deep()); digests.putAll(db.digests())
                    synchronized(faceLock) { faces = ArrayList(db.faces()) }
                    kept = db.kept()
                    dbLoaded = true
                }
                val fresh = withPhotoDates(MediaLoader.load(app))
                val changed = fresh != _media.value
                _media.value = fresh
                if (changed) refreshAlbums(app, true)
            }
            if (!_progress.value.paused) startScan(app)
        }
    }

    fun pause() {
        job?.cancel()
        _progress.value = _progress.value.copy(running = false, paused = true)
    }

    fun resume(ctx: Context) {
        _progress.value = Progress()
        startScan(ctx.applicationContext)
    }

    private fun quickDone(m: Media) = quick[m.id]?.modified == m.modified
    private fun deepDone(m: Media) = deep[m.id]?.modified == m.modified
    private fun digestOf(m: Media) = digests[m.id]?.takeIf { it.first == m.modified }?.second

    private fun sameSize(all: List<Media>) = all.groupBy { it.size }.values.filter { it.size > 1 }.flatten()

    @Synchronized
    private fun startScan(app: Context) {
        if (job?.isActive == true) return
        val all = _media.value ?: return
        val photos = all.filter { !it.isVideo }
        val needHash = sameSize(all).filter { digestOf(it) == null }
        val needQuick = photos.filter { !quickDone(it) }
        val needDeep = photos.filter { !deepDone(it) }
        if (needHash.isEmpty() && needQuick.isEmpty() && needDeep.isEmpty()) return
        _progress.value = Progress(running = true, step = "Starting")
        if (needQuick.size + needDeep.size + needHash.size > 40) ScanService.start(app)
        job = scope.launch {
            try {
                runStep(app, "Finding exact copies", needHash, 2) { hash(app, it) }
                refreshAlbums(app, false)
                runStep(app, "Checking blur, similar photos and places", needQuick, 3) { quickCheck(app, it) }
                _media.value = _media.value?.let { withPhotoDates(it) }
                refreshAlbums(app, true)
                if (needDeep.isNotEmpty()) {
                    val vision = Vision(app)
                    val people = loadPeople(app)
                    runStep(app, "Finding faces and documents", needDeep, 1) { deepCheck(app, vision, people, it) }
                    joinPeople(app, people)
                }
                refreshAlbums(app, true)
                _progress.value = Progress()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Scan stopped", e)
                refreshAlbums(app, true)
                _progress.value = Progress(paused = true, step = "Checking stopped: ${e.message ?: e.javaClass.simpleName}")
            }
            // Photos added while we were busy
            val now = _media.value.orEmpty()
            if (now !== all && now.any { !it.isVideo && !deepDone(it) } && isActive) {
                job = null
                startScan(app)
            }
        }
    }

    private suspend fun runStep(app: Context, step: String, items: List<Media>, workers: Int, work: (Media) -> Unit) {
        if (items.isEmpty()) return
        val next = AtomicInteger()
        val done = AtomicInteger()
        _progress.value = Progress(true, false, step, 0, items.size)
        var lastRefresh = System.currentTimeMillis()
        coroutineScope {
            repeat(workers) { w ->
                launch(Dispatchers.IO) {
                    while (true) {
                        ensureActive()
                        val i = next.getAndIncrement()
                        if (i >= items.size) break
                        work(items[i])
                        val n = done.incrementAndGet()
                        if (isActive) _progress.value = Progress(true, false, step, n, items.size)
                        if (w == 0 && System.currentTimeMillis() - lastRefresh > 15_000) {
                            refreshAlbums(app, false)
                            lastRefresh = System.currentTimeMillis()
                        }
                    }
                }
            }
        }
    }

    private fun hash(app: Context, m: Media) {
        val md5 = try {
            val md = MessageDigest.getInstance("MD5")
            app.contentResolver.openInputStream(m.uri)!!.use { s ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            "unreadable-${m.id}" // unique, so it never counts as a copy
        }
        digests[m.id] = m.modified to md5
        Db.get(app).saveDigest(m.id, m.modified, md5)
    }

    private fun quickCheck(app: Context, m: Media) {
        val q = try {
            val b = Decode.bitmap(app, m.uri, 1024)
            val w = b.width
            val h = b.height
            val px = IntArray(w * h)
            b.getPixels(px, 0, w, 0, 0, w, h)
            b.recycle()
            val g = Pixels.gray(px)
            val (place, clicked) = inside(app, m)
            Quick(m.modified, Pixels.look(px, g, w, h), Pixels.sharpness(g, w, h), place, clicked)
        } catch (e: Exception) {
            Quick(m.modified, null, Sharpness(Float.MAX_VALUE, 1f, 0f), null, 0L)
        }
        quick[m.id] = q
        Db.get(app).saveQuick(m.id, q)
    }

    /** Place and date written inside the photo by the camera. */
    private fun inside(app: Context, m: Media): Pair<String?, Long> {
        if (m.isWhatsApp || m.isScreenshot) return null to 0L
        return try {
            val uri = if (has(app, Manifest.permission.ACCESS_MEDIA_LOCATION)) MediaStore.setRequireOriginal(m.uri) else m.uri
            val exif = app.contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }
            val town = exif.latLong?.let { townList(app).nearest(it[0], it[1]) }
            if (BuildConfig.PHONE_TEST) {
                fun head(u: android.net.Uri) = app.contentResolver.openInputStream(u)!!.use { st -> ByteArray(320).also { st.read(it) } }.joinToString("") { "%02x".format(it) }
                val sys = app.contentResolver.openInputStream(uri)!!.use { android.media.ExifInterface(it).getAttribute("GPSLatitude") }
                Log.i(TAG, "INSIDE ${m.name} gps=${exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)} system=$sys ${exif.latLong?.toList()} town=$town same=${head(uri) == head(m.uri)} ${if (m.name in listOf("P_img1.jpg", "P_img8.jpg")) head(uri) else ""}")
            }
            town to Rules.exifTime(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        } catch (e: Exception) {
            Log.w(TAG, "No details from ${m.name}: $e")
            null to 0L
        }
    }

    /** Copied or restored photos often lose their date in the phone's list, but still have it inside the file. */
    private fun withPhotoDates(list: List<Media>): List<Media> = list.map { m ->
        val clicked = if (m.dated || m.isVideo) 0L else quick[m.id]?.takeIf { it.modified == m.modified }?.clicked ?: 0L
        if (clicked > 0) m.copy(taken = clicked) else m
    }.sortedByDescending { it.taken }

    @Synchronized
    private fun townList(app: Context): PlaceIndex = towns ?: GZIPInputStream(app.assets.open("places.tsv.gz.bin"))
        .bufferedReader().useLines { PlaceIndex(it) }.also { towns = it }

    // ---------- faces ----------

    private fun loadPeople(app: Context): PeopleIndex {
        val db = Db.get(app)
        val index = PeopleIndex { db.newPerson() }
        val byPerson = synchronized(faceLock) { faces.toList() }.filter { it.person > 0 }.groupBy { it.person }
        for (p in db.persons()) {
            val list = byPerson[p.id] ?: continue
            index.people.add(PersonCluster(p.id, p.name, list[0].vector.size).apply { list.forEach { add(it.vector) } })
        }
        return index
    }

    private fun deepCheck(app: Context, vision: Vision, people: PeopleIndex, m: Media) {
        var found = DeepResult(0, 0f, emptyList())
        try {
            val b = Decode.bitmap(app, m.uri, 1024)
            found = vision.analyse(b)
            b.recycle()
        } catch (e: Exception) {
            Log.w(TAG, "Skipped ${m.name}: ${e.message}")
        }
        val inPhoto = HashSet<Long>()
        val useFaces = if (m.isScreenshot) emptyList() else found.faces
        val rows = useFaces.map { f ->
            val person = people.assign(f.vector, inPhoto)
            inPhoto.add(person)
            FaceRow(0, m.id, f.x, f.y, f.w, f.h, f.vector, person)
        }
        val d = Deep(m.modified, found.textPieces, found.textArea)
        val saved = Db.get(app).saveDeep(m.id, d, rows)
        synchronized(faceLock) {
            faces.removeAll { it.media == m.id }
            faces.addAll(saved)
        }
        deep[m.id] = d
    }

    private fun joinPeople(app: Context, people: PeopleIndex) {
        for ((from, to) in people.mergeClose()) movePerson(app, from, to)
    }

    private fun movePerson(app: Context, from: Long, to: Long) {
        Db.get(app).movePerson(from, to)
        synchronized(faceLock) { faces.forEach { if (it.person == from) it.person = to } }
    }

    /** Giving two people the same name joins them into one album. */
    fun namePerson(ctx: Context, id: Long, name: String, done: (Long) -> Unit) {
        val app = ctx.applicationContext
        scope.launch {
            val db = Db.get(app)
            val clean = name.trim().ifEmpty { null }
            val same = clean?.let { n -> db.persons().firstOrNull { it.id != id && !it.hidden && it.name.equals(n, ignoreCase = true) } }
            if (same != null) movePerson(app, id, same.id) else db.rename(id, clean)
            refreshAlbums(app, false)
            launch(Dispatchers.Main) { done(same?.id ?: id) }
        }
    }

    fun hidePerson(ctx: Context, id: Long) {
        val app = ctx.applicationContext
        scope.launch { Db.get(app).hidePerson(id); refreshAlbums(app, false) }
    }

    fun notThisPerson(ctx: Context, id: Long, items: Collection<Long>) {
        val app = ctx.applicationContext
        val set = items.toSet()
        scope.launch {
            Db.get(app).removeFromPerson(id, set)
            synchronized(faceLock) { faces.forEach { if (it.person == id && it.media in set) it.person = 0 } }
            refreshAlbums(app, false)
        }
    }

    /** "This photo is fine": it leaves Blurry and stays out. */
    fun keep(ctx: Context, items: Collection<Long>) {
        val app = ctx.applicationContext
        scope.launch {
            Db.get(app).keep(items)
            kept = kept + items
            refreshAlbums(app, false)
        }
    }

    // ---------- albums ----------

    private suspend fun refreshAlbums(app: Context, withSimilar: Boolean) = albumLock.withLock {
        val all = _media.value ?: return@withLock
        val byId = all.associateBy { it.id }
        val photos = all.filter { !it.isVideo }
        val docs = photos.filter { m -> !m.isScreenshot && deep[m.id]?.let { deepDone(m) && Rules.isDocument(it.textPieces, it.textArea) } == true }
        val docIds = docs.mapTo(HashSet()) { it.id }

        val copies = sameSize(all).filter { digestOf(it) != null }.groupBy { digestOf(it)!! }.values
            .filter { it.size > 1 }
            .map { g -> g.sortedWith(compareBy<Media> { it.isWhatsApp }.thenBy { it.taken }.thenBy { it.id }) }
            .sortedByDescending { g -> g.drop(1).sumOf { it.size } }
        val extraCopies = copies.flatMap { it.drop(1) }.mapTo(HashSet()) { it.id }

        if (withSimilar) {
            val items = photos.mapNotNull { m ->
                val q = quick[m.id]?.takeIf { it.modified == m.modified } ?: return@mapNotNull null
                val look = q.look ?: return@mapNotNull null
                // Chat screenshots and bills all look alike, and plain walls have nothing to compare
                if (m.isScreenshot || m.id in docIds || m.id in extraCopies || q.sharp.contrast < 8f) return@mapNotNull null
                Grouping.Item(m.id, m.taken, look)
            }
            similarIds = Grouping.similar(items)
        }
        val similar = similarIds.mapNotNull { ids ->
            val g = ids.mapNotNull { byId[it] }.filter { it.id !in extraCopies && it.id !in docIds }
            if (g.size < 2) null else bestFirst(g)
        }.sortedByDescending { it[0].taken }

        val whatsapp = all.filter { it.isWhatsApp }
        val people = synchronized(faceLock) { faces.toList() }.filter { it.person > 0 }.groupBy { it.person }
        val videos = all.filter { it.isVideo }
        _albums.value = Albums(
            copies = copies,
            similar = similar,
            blurry = photos.filter { m ->
                !m.isScreenshot && m.id !in docIds && m.id !in kept && quickDone(m) && Rules.isBlurry(quick[m.id]!!.sharp)
            },
            screenshots = photos.filter { it.isScreenshot },
            whatsapp = whatsapp,
            greetings = whatsapp.filter { m ->
                !m.isVideo && m.id !in docIds && deep[m.id]?.let { deepDone(m) && Rules.hasText(it.textPieces, it.textArea) } == true
            },
            documents = docs,
            videos = videos,
            largeVideos = videos.filter { it.size >= LARGE_VIDEO }.sortedByDescending { it.size },
            people = Db.get(app).persons().filter { !it.hidden }.mapNotNull { p ->
                val rows = people[p.id].orEmpty().filter { byId.containsKey(it.media) }
                val items = rows.map { it.media }.distinct().map { byId.getValue(it) }.sortedByDescending { it.taken }
                if (items.isEmpty() || (p.name == null && items.size < 3)) null
                else PersonAlbum(p.id, p.name, rows.maxBy { it.w * it.h }, items)
            }.sortedWith(compareBy<PersonAlbum> { it.name == null }.thenByDescending { it.items.size }),
            places = photos.filter { quickDone(it) && quick[it.id]?.place != null }.groupBy { quick[it.id]!!.place!! }
                .toList().sortedByDescending { it.second.size },
            folders = all.groupBy { it.bucket }.toList().sortedByDescending { it.second.size }
        )
    }

    /** Keep the biggest original; among photos of about the same size, the sharpest one. */
    private fun bestFirst(g: List<Media>): List<Media> {
        val top = g.maxOf { it.pixels }
        val clear = g.filter { m -> quick[m.id]?.let { !Rules.isBlurry(it.sharp) } == true }
        val best = g.filter { it.pixels >= top * 0.8 && (clear.isEmpty() || it in clear) }.ifEmpty { clear }.maxWith(
            compareBy<Media> { !it.isWhatsApp }.thenBy { quick[it.id]?.sharp?.weakest ?: 0f }.thenBy { it.size }
        )
        return listOf(best) + g.filter { it.id != best.id }
    }

    fun placeOf(m: Media): String? = quick[m.id]?.place
}
