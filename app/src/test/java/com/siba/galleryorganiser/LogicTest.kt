package com.siba.galleryorganiser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.max

class LogicTest {
    private val names = listOf("coffee", "astronaut", "chelsea", "rocket")
    private class Img(val w: Int, val h: Int, val px: IntArray)

    private fun img(n: String): Img {
        val b = GZIPInputStream(javaClass.getResourceAsStream("/$n.bin")).readBytes()
        fun u(i: Int) = b[i].toInt() and 255
        val w = u(0) * 256 + u(1)
        val h = u(2) * 256 + u(3)
        return Img(w, h, IntArray(w * h) { (u(4 + it * 3) shl 16) or (u(5 + it * 3) shl 8) or u(6 + it * 3) })
    }

    /** Average over a box of the source picture for every new pixel. */
    private fun remake(i: Img, w: Int, h: Int, box: (Int, Int) -> IntArray) = Img(w, h, IntArray(w * h) { k ->
        val (x0, y0, x1, y1) = box(k % w, k / w)
        var r = 0; var g = 0; var b = 0; var n = 0
        for (y in max(0, y0)..minOf(i.h - 1, y1)) for (x in max(0, x0)..minOf(i.w - 1, x1)) {
            val p = i.px[y * i.w + x]
            r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255; n++
        }
        (r / n shl 16) or (g / n shl 8) or (b / n)
    })
    private fun half(i: Img) = remake(i, i.w / 2, i.h / 2) { x, y -> intArrayOf(x * 2, y * 2, x * 2 + 1, y * 2 + 1) }
    private fun blur(i: Img, w: Int, h: Int) = remake(i, i.w, i.h) { x, y -> intArrayOf(x - w / 2, y - h / 2, x + w / 2, y + h / 2) }
    private fun look(i: Img) = Pixels.look(i.px, Pixels.gray(i.px), i.w, i.h)
    private fun sharp(i: Img) = Pixels.sharpness(Pixels.gray(i.px), i.w, i.h)

    @Test fun sharpPhotosAreNotBlurry() = names.forEach { assertFalse(it, Rules.isBlurry(sharp(img(it)))) }
    @Test fun outOfFocusIsBlurry() = names.forEach { assertTrue(it, Rules.isBlurry(sharp(blur(blur(img(it), 7, 7), 7, 7)))) }
    @Test fun shakyIsBlurry() = names.forEach { assertTrue(it, Rules.isBlurry(sharp(blur(img(it), 21, 1)))) }

    @Test fun smallerCopyIsSimilarAndOthersAreNot() {
        val looks = names.map { look(img(it)) }
        val items = ArrayList<Grouping.Item>()
        looks.forEachIndexed { i, l -> items.add(Grouping.Item(i.toLong(), i * 1000L, l)) } // all clicked in the same minute
        names.forEachIndexed { i, n -> items.add(Grouping.Item(100L + i, 9_000_000_000L + i * 1000, look(half(img(n))))) }
        assertEquals((0L..3L).map { setOf(it, 100 + it) }.toSet(), Grouping.similar(items).map { it.toSet() }.toSet())
    }

    @Test fun dates() {
        assertEquals(Triple(2024, 1, 2), Rules.dateFromName("IMG-20240102-WA0001.jpg"))
        assertEquals(Triple(2026, 12, 22), Rules.dateFromName("Screenshot_2026-12-22-07-53.png"))
        assertEquals(java.util.GregorianCalendar(2026, 10, 1, 8, 10, 0).timeInMillis, Rules.exifTime("2026:11:01 08:10:00"))
        assertEquals(0L, Rules.exifTime("0000:00:00 00:00:00"))
        assertNull(Rules.dateFromName("photo_1234567890123.jpg"))
    }

    @Test fun documents() {
        assertTrue(Rules.isDocument(19, 0.089f))
        assertTrue(Rules.isDocument(33, 0.039f))
        assertFalse(Rules.isDocument(8, 0.065f))
        assertFalse(Rules.isDocument(4, 0.038f))
        assertTrue(Rules.hasText(2, 0.022f))
    }

    @Test fun places() {
        val p = GZIPInputStream(File("src/main/assets/places.tsv.gz.bin").inputStream()).bufferedReader().useLines { PlaceIndex(it) }
        assertEquals("Bhubaneswar, Odisha", p.nearest(20.2961, 85.8245))
        assertTrue(p.nearest(19.8135, 85.8312)!!.startsWith("Puri"))
        assertTrue(p.nearest(48.8584, 2.2945)!!.endsWith("France"))
        assertNull(p.nearest(0.0, 0.0))
    }

    @Test fun people() {
        fun v(vararg f: Float) = FaceMath.normalise(f)
        var n = 0L
        val x = PeopleIndex { ++n }
        val a = x.assign(v(1f, 0f, 0f))
        assertEquals(a, x.assign(v(0.9f, 0.2f, 0f)))
        val b = x.assign(v(0f, 1f, 0f))
        assertNotEquals(a, b)
        assertNotEquals(a, x.assign(v(1f, 0f, 0f), setOf(a))) // two faces in one photo are two people
        x.people[0].name = "Asha"
        val moved = x.mergeClose()
        assertEquals(1, moved.size)
        assertEquals(a, moved.values.single())
        assertEquals(2, x.people.size)
        assertTrue(max(x.people[0].count, x.people[1].count) == 3)
    }
}
