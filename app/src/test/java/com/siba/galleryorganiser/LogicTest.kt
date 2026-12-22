package com.siba.galleryorganiser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.ConvolveOp
import java.awt.image.Kernel
import java.io.File
import java.util.zip.GZIPInputStream
import javax.imageio.ImageIO
import kotlin.math.max

class LogicTest {
    private val names = listOf("coffee", "astronaut", "chelsea", "rocket")
    private fun img(n: String): BufferedImage = scale(ImageIO.read(javaClass.getResource("/$n.png")), 1.0)
    private fun scale(i: BufferedImage, s: Double): BufferedImage {
        val o = BufferedImage((i.width * s).toInt(), (i.height * s).toInt(), BufferedImage.TYPE_INT_RGB)
        o.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            drawImage(i, 0, 0, o.width, o.height, null)
        }
        return o
    }
    private fun px(i: BufferedImage) = i.getRGB(0, 0, i.width, i.height, null, 0, i.width)
    private fun look(i: BufferedImage) = px(i).let { Pixels.look(it, Pixels.gray(it), i.width, i.height) }
    private fun sharp(i: BufferedImage) = Pixels.sharpness(Pixels.gray(px(i)), i.width, i.height)
    private fun blur(i: BufferedImage, w: Int, h: Int) = ConvolveOp(Kernel(w, h, FloatArray(w * h) { 1f / (w * h) }), ConvolveOp.EDGE_NO_OP, null).filter(i, null)

    @Test fun sharpPhotosAreNotBlurry() = names.forEach { assertFalse(it, Rules.isBlurry(sharp(img(it)))) }
    @Test fun outOfFocusIsBlurry() = names.forEach { assertTrue(it, Rules.isBlurry(sharp(blur(blur(img(it), 7, 7), 7, 7)))) }
    @Test fun shakyIsBlurry() = names.forEach { assertTrue(it, Rules.isBlurry(sharp(blur(img(it), 21, 1)))) }

    @Test fun smallerCopyIsSimilarAndOthersAreNot() {
        val looks = names.map { look(img(it)) }
        val items = ArrayList<Grouping.Item>()
        looks.forEachIndexed { i, l -> items.add(Grouping.Item(i.toLong(), i * 1000L, l)) } // all clicked in the same minute
        names.forEachIndexed { i, n -> items.add(Grouping.Item(100L + i, 9_000_000_000L + i * 1000, look(scale(img(n), 0.6)))) }
        assertEquals((0L..3L).map { setOf(it, 100 + it) }.toSet(), Grouping.similar(items).map { it.toSet() }.toSet())
    }

    @Test fun dates() {
        assertEquals(Triple(2024, 1, 2), Rules.dateFromName("IMG-20240102-WA0001.jpg"))
        assertEquals(Triple(2026, 12, 22), Rules.dateFromName("Screenshot_2026-12-22-07-53.png"))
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
        assertEquals("Bhubaneswar, Odisha", fix(p.nearest(20.2961, 85.8245)))
        assertTrue(p.nearest(19.8135, 85.8312)!!.startsWith("Puri"))
        assertTrue(p.nearest(48.8584, 2.2945)!!.endsWith("France"))
        assertNull(p.nearest(0.0, 0.0))
    }
    private fun fix(s: String?) = s?.replace("Orissa", "Odisha")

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
