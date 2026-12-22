package com.siba.galleryorganiser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object Decode {
    /** Opens a photo already turned the right way up, with its longest side at most [longest]. */
    fun bitmap(ctx: Context, uri: Uri, longest: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val s = longest.toFloat() / max(w, h)
            if (s < 1f) d.setTargetSize(max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt()))
        }
}

class FoundFace(val x: Float, val y: Float, val w: Float, val h: Float, val vector: FloatArray)
class DeepResult(val textPieces: Int, val textArea: Float, val faces: List<FoundFace>)

/** Finds faces and writing in photos. Runs fully on the phone. Use from one thread at a time. */
class Vision(ctx: Context) {
    private val detector: FaceDetectorYN
    private val recognizer: FaceRecognizerSF
    private val text: Net

    init {
        check(OpenCVLoader.initLocal()) { "Vision library did not load" }
        detector = FaceDetectorYN.create(model(ctx, "face_det.onnx"), "", Size(320.0, 320.0), 0.85f, 0.3f, 200)
        recognizer = FaceRecognizerSF.create(model(ctx, "face_rec.onnx"), "")
        text = Dnn.readNetFromONNX(model(ctx, "text_det.onnx"))
    }

    private fun model(ctx: Context, name: String): String {
        val f = File(ctx.filesDir, name)
        val length = ctx.assets.openFd(name).use { it.length }
        if (f.length() != length) ctx.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
        return f.path
    }

    fun analyse(bmp: Bitmap): DeepResult {
        val rgba = Mat()
        val bgr = Mat()
        try {
            Utils.bitmapToMat(bmp, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            val (pieces, area) = findText(bgr)
            return DeepResult(pieces, area, findFaces(bgr))
        } finally {
            rgba.release()
            bgr.release()
        }
    }

    private fun findFaces(bgr: Mat): List<FoundFace> {
        val rows = Mat()
        detector.setInputSize(bgr.size())
        detector.detect(bgr, rows)
        val out = ArrayList<FoundFace>()
        val iw = bgr.cols().toFloat()
        val ih = bgr.rows().toFloat()
        val v = FloatArray(15)
        for (r in 0 until rows.rows()) {
            rows.get(r, 0, v)
            if (min(v[2], v[3]) < 36f) continue // far-away faces are too small to recognise
            val row = rows.row(r)
            val aligned = Mat()
            val feature = Mat()
            recognizer.alignCrop(bgr, row, aligned)
            recognizer.feature(aligned, feature)
            val f = FloatArray(feature.total().toInt())
            feature.get(0, 0, f)
            out.add(FoundFace(v[0] / iw, v[1] / ih, v[2] / iw, v[3] / ih, FaceMath.normalise(f)))
            row.release(); aligned.release(); feature.release()
        }
        rows.release()
        return out
    }

    private fun findText(bgr: Mat): Pair<Int, Float> {
        val s = min(1.0, TEXT_SIZE.toDouble() / max(bgr.cols(), bgr.rows()))
        val w = max(1, (bgr.cols() * s).roundToInt())
        val h = max(1, (bgr.rows() * s).roundToInt())
        val small = Mat()
        Imgproc.resize(bgr, small, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        val canvas = Mat.zeros(TEXT_SIZE, TEXT_SIZE, CvType.CV_8UC3)
        val spot = canvas.submat(Rect(0, 0, w, h))
        small.copyTo(spot)
        val x = Mat()
        canvas.convertTo(x, CvType.CV_32FC3)
        Core.subtract(x, Scalar(123.675, 116.28, 103.53), x)
        Core.multiply(x, Scalar(1 / 255.0 / 0.229, 1 / 255.0 / 0.224, 1 / 255.0 / 0.225), x)
        val blob = Dnn.blobFromImage(x)
        text.setInput(blob)
        val out = text.forward()
        val map = out.reshape(1, TEXT_SIZE)
        val mask = Mat()
        Core.compare(map, Scalar(0.3), mask, Core.CMP_GT)
        val labels = Mat()
        val stats = Mat()
        val centres = Mat()
        val n = Imgproc.connectedComponentsWithStats(mask, labels, stats, centres)
        var pieces = 0
        var area = 0
        for (i in 1 until n) {
            val a = stats.get(i, Imgproc.CC_STAT_AREA)[0].toInt()
            if (a >= 30) { pieces++; area += a }
        }
        for (m in listOf(small, spot, canvas, x, blob, out, map, mask, labels, stats, centres)) m.release()
        return pieces to area.toFloat() / (w * h)
    }

    private companion object { const val TEXT_SIZE = 640 }
}
