package com.siba.galleryorganiser

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** All the "thinking" that needs no Android, so it can be tested on GitHub at every build. */

/** Fingerprint of how a picture looks: two photos of the same scene give nearly the same one. */
class Look(val h1: Long, val h2: Long, val color: ByteArray) {
    fun hamming(o: Look) = java.lang.Long.bitCount(h1 xor o.h1) + java.lang.Long.bitCount(h2 xor o.h2)
    fun colorGap(o: Look): Float {
        var s = 0
        for (i in color.indices) s += abs((color[i].toInt() and 255) - (o.color[i].toInt() and 255))
        return s.toFloat() / color.size
    }
    fun matches(o: Look, maxBits: Int, maxColor: Float) = hamming(o) <= maxBits && colorGap(o) <= maxColor
}

class Sharpness(val weakest: Float, val ratio: Float, val contrast: Float)

object Pixels {
    fun gray(p: IntArray): FloatArray = FloatArray(p.size) {
        val c = p[it]
        0.299f * (c shr 16 and 255) + 0.587f * (c shr 8 and 255) + 0.114f * (c and 255)
    }

    fun look(p: IntArray, gray: FloatArray, w: Int, h: Int): Look {
        val s = IntArray(81)
        for (r in 0 until 9) for (c in 0 until 9) {
            s[r * 9 + c] = Math.round(mean(w, h, 9, c, r) { gray[it] })
        }
        var a = 0L
        var b = 0L
        for (r in 0 until 8) for (c in 0 until 8) {
            val bit = 1L shl (r * 8 + c)
            if (s[r * 9 + c + 1] > s[r * 9 + c]) a = a or bit
            if (s[(r + 1) * 9 + c] > s[r * 9 + c]) b = b or bit
        }
        val color = ByteArray(48)
        for (r in 0 until 4) for (c in 0 until 4) for (ch in 0 until 3) {
            val shift = 16 - 8 * ch
            color[(r * 4 + c) * 3 + ch] = Math.round(mean(w, h, 4, c, r) { (p[it] shr shift and 255).toFloat() }).toByte()
        }
        return Look(a, b, color)
    }

    private inline fun mean(w: Int, h: Int, n: Int, cx: Int, cy: Int, value: (Int) -> Float): Float {
        val x0 = cx * w / n
        val x1 = max(x0 + 1, (cx + 1) * w / n).coerceAtMost(w)
        val y0 = cy * h / n
        val y1 = max(y0 + 1, (cy + 1) * h / n).coerceAtMost(h)
        var s = 0.0
        var k = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            s += value(y * w + x)
            k++
        }
        return if (k == 0) 0f else (s / k).toFloat()
    }

    /**
     * Measures fine detail in 4 directions, on small tiles, and takes the best tiles - so a portrait with a
     * soft background is still "sharp". Shaky photos lose detail in just one direction, out-of-focus in all.
     */
    fun sharpness(g: FloatArray, w: Int, h: Int): Sharpness {
        var sum = 0.0
        var sq = 0.0
        for (v in g) { sum += v; sq += v * v }
        val mean = sum / g.size
        val std = sqrt(max(0.0, sq / g.size - mean * mean)).toFloat()
        val t = 64
        val nx = (w - 2) / t
        val ny = (h - 2) / t
        if (nx * ny < 6) return Sharpness(Float.MAX_VALUE, 1f, std) // too small to judge
        val e = Array(4) { FloatArray(nx * ny) }
        val off = intArrayOf(1, w, w + 1, w - 1)
        for (ty in 0 until ny) for (tx in 0 until nx) for (d in 0 until 4) {
            var acc = 0.0
            val o = off[d]
            for (y in 1 + ty * t until 1 + ty * t + t) {
                var i = y * w + 1 + tx * t
                repeat(t) {
                    val v = 2 * g[i] - g[i - o] - g[i + o]
                    acc += v * v
                    i++
                }
            }
            e[d][ty * nx + tx] = (acc / (t * t)).toFloat()
        }
        val p = FloatArray(4) { percentile(e[it], 0.90f) }
        val lo = p.min()
        val hi = p.max()
        return Sharpness(lo, if (hi > 0f) lo / hi else 1f, std)
    }

    fun percentile(a: FloatArray, q: Float): Float {
        val s = a.sortedArray()
        val pos = q * (s.size - 1)
        val i = floor(pos).toInt()
        val j = min(i + 1, s.size - 1)
        return s[i] + (s[j] - s[i]) * (pos - i)
    }
}

object Rules {
    /** Limits were tuned on sharp, WhatsApp-compressed, out-of-focus and shaky versions of real photos. */
    fun isBlurry(s: Sharpness): Boolean =
        s.contrast >= 12f && (s.weakest < 7f || (s.ratio < 0.09f && s.weakest < 60f))

    fun isDocument(textPieces: Int, textArea: Float) =
        textPieces >= 12 || (textPieces >= 7 && textArea >= 0.10f)

    fun hasText(textPieces: Int, textArea: Float) =
        (textPieces >= 2 && textArea >= 0.02f) || (textPieces >= 3 && textArea >= 0.012f)

    /** "2026:11:01 08:10:00" -> time, or 0 when missing or nonsense (some cameras write 0000:00:00). */
    fun exifTime(s: String?): Long {
        val n = Regex("(\\d{4}):(\\d\\d):(\\d\\d) (\\d\\d):(\\d\\d):(\\d\\d)").find(s ?: return 0L)?.groupValues?.drop(1)?.map { it.toInt() } ?: return 0L
        if (n[0] < 1990 || n[1] !in 1..12 || n[2] !in 1..31) return 0L
        return java.util.GregorianCalendar(n[0], n[1] - 1, n[2], n[3], n[4], n[5]).timeInMillis
    }

    private val nameDate = Regex("(?<!\\d)(20[0-3]\\d)[-_]?(0[1-9]|1[0-2])[-_]?(0[1-9]|[12]\\d|3[01])(?!\\d)")

    /** IMG-20240102-WA0001.jpg -> 2024, 1, 2. WhatsApp removes the real date, but keeps it in the name. */
    fun dateFromName(name: String): Triple<Int, Int, Int>? = nameDate.find(name)?.destructured?.let { (y, m, d) ->
        Triple(y.toInt(), m.toInt(), d.toInt())
    }
}

object Spelling {
    // The town list still has some old names
    private val now = mapOf(
        "Bhubaneshwar" to "Bhubaneswar", "Bangalore" to "Bengaluru", "Mysore" to "Mysuru", "Mangalore" to "Mangaluru",
        "Gurgaon" to "Gurugram", "Allahabad" to "Prayagraj", "Cochin" to "Kochi", "Belgaum" to "Belagavi",
        "Konarka" to "Konark", "Bhadrakh" to "Bhadrak", "Khurda" to "Khordha", "Jaypur" to "Jeypore", "Paradip Garh" to "Paradip"
    )
    fun town(name: String, country: String) = if (country == "IN") now[name] ?: name else name
}

object Grouping {
    class Item(val id: Long, val taken: Long, val look: Look)

    private const val NEAR_MS = 120_000L

    /**
     * Same picture anywhere in the gallery (for example the camera photo and its WhatsApp copy) needs a very
     * close match; photos clicked within 2 minutes of each other may differ a bit more (person moved, blinked).
     */
    fun similar(input: List<Item>): List<List<Long>> {
        val items = input.sortedBy { it.taken }
        val group = IntArray(items.size) { -1 }
        val groups = ArrayList<MutableList<Int>>()
        for (i in items.indices) {
            val a = items[i]
            var j = i - 1
            while (j >= 0) {
                val b = items[j]
                val near = a.taken - b.taken <= NEAR_MS
                val hit = if (near) a.look.matches(b.look, 26, 20f) else a.look.matches(b.look, 12, 12f)
                if (hit) {
                    val g = group[j]
                    if (g < 0) {
                        group[j] = groups.size
                        group[i] = groups.size
                        groups.add(mutableListOf(j, i))
                        break
                    }
                    // Must also resemble the first photo of the group, so groups do not drift
                    val first = items[groups[g][0]]
                    if (a.look.matches(first.look, 32, 24f)) {
                        group[i] = g
                        groups[g].add(i)
                        break
                    }
                }
                j--
            }
        }
        return groups.map { g -> g.map { items[it].id } }
    }
}

object FaceMath {
    const val SAME_PERSON = 0.42f
    const val MERGE = 0.55f

    fun normalise(v: FloatArray): FloatArray {
        var s = 0f
        for (x in v) s += x * x
        val n = sqrt(s)
        return if (n == 0f) v else FloatArray(v.size) { v[it] / n }
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }
}

/** One person = the running average of all their faces. */
class PersonCluster(val id: Long, var name: String?, size: Int) {
    private val sum = FloatArray(size)
    var count = 0
        private set
    var centre = FloatArray(size)
        private set

    fun add(face: FloatArray) {
        for (i in sum.indices) sum[i] += face[i]
        count++
        centre = FaceMath.normalise(sum)
    }

    fun absorb(o: PersonCluster) {
        for (i in sum.indices) sum[i] += o.sum[i]
        count += o.count
        centre = FaceMath.normalise(sum)
    }
}

class PeopleIndex(private val newId: () -> Long) {
    val people = ArrayList<PersonCluster>()

    /** Puts the face with the closest known person, or starts a new person. [taken] = people already in this photo. */
    fun assign(face: FloatArray, taken: Set<Long> = emptySet()): Long {
        var best: PersonCluster? = null
        var bestSim = FaceMath.SAME_PERSON
        for (p in people) {
            if (p.id in taken) continue
            val s = FaceMath.dot(face, p.centre)
            if (s > bestSim) { bestSim = s; best = p }
        }
        val p = best ?: PersonCluster(newId(), null, face.size).also { people.add(it) }
        p.add(face)
        return p.id
    }

    /** Joins people who turned out to be the same. Never joins two that you named differently. */
    fun mergeClose(): Map<Long, Long> {
        val moved = HashMap<Long, Long>()
        var again = true
        while (again) {
            again = false
            var bi = -1
            var bj = -1
            var best = FaceMath.MERGE
            for (i in people.indices) for (j in i + 1 until people.size) {
                val a = people[i]
                val b = people[j]
                if (a.name != null && b.name != null && a.name != b.name) continue
                val s = FaceMath.dot(a.centre, b.centre)
                if (s > best) { best = s; bi = i; bj = j }
            }
            if (bi >= 0) {
                val a = people[bi]
                val b = people[bj]
                val aStays = if ((a.name != null) != (b.name != null)) a.name != null else a.count >= b.count
                val stay = if (aStays) a else b
                val go = if (aStays) b else a
                stay.absorb(go)
                people.remove(go)
                for (k in moved.keys.toList()) if (moved[k] == go.id) moved[k] = stay.id
                moved[go.id] = stay.id
                again = true
            }
        }
        return moved
    }
}

/** Finds the nearest town for a photo without internet. Town list: GeoNames (CC BY 4.0). */
class PlaceIndex(lines: Sequence<String>) {
    private class Town(val lat: Float, val lon: Float, val name: String, val state: String, val country: String)

    private val cells = HashMap<Int, ArrayList<Town>>()

    init {
        for (l in lines) {
            val f = l.split('\t')
            if (f.size < 5) continue
            val t = Town(f[0].toFloat(), f[1].toFloat(), Spelling.town(f[2], f[4]), f[3], f[4])
            cells.getOrPut(key(floor(t.lat).toInt(), floor(t.lon).toInt())) { ArrayList(4) }.add(t)
        }
    }

    private fun key(la: Int, lo: Int) = (la + 90) * 360 + ((lo + 180) % 360 + 360) % 360

    fun nearest(lat: Double, lon: Double): String? {
        if (lat == 0.0 && lon == 0.0) return null
        val shrink = cos(Math.toRadians(lat))
        val la = floor(lat).toInt()
        val lo = floor(lon).toInt()
        var best: Town? = null
        var bestD = Double.MAX_VALUE
        for (y in la - 1..la + 1) for (x in lo - 1..lo + 1) for (t in cells[key(y, x)] ?: continue) {
            val dy = t.lat - lat
            var dx = abs(t.lon - lon)
            if (dx > 180) dx = 360 - dx
            dx *= shrink
            val d = dy * dy + dx * dx
            if (d < bestD) { bestD = d; best = t }
        }
        val b = best ?: return null
        val region = if (b.country == "IN") b.state else java.util.Locale("", b.country).getDisplayCountry(java.util.Locale.ENGLISH)
        return if (region.isBlank() || region == b.name) b.name else "${b.name}, $region"
    }
}
