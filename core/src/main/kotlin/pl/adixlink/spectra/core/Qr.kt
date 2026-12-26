package pl.adixlink.spectra.core

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.ResultPoint
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.decoder.QRCodeDecoderMetaData
import com.google.zxing.qrcode.detector.Detector
import com.google.zxing.qrcode.detector.FinderPattern

class QrPoint(val x: Float, val y: Float)

class QrFound(val text: String, val corners: List<QrPoint>, private val cells: List<QrPoint>, val cellsAcross: Int, private val width: Int, private val height: Int) {
    fun onScreen(turn: Int, screenWidth: Float, screenHeight: Float): List<QrPoint> {
        val placed = place(turn, screenWidth, screenHeight)
        val first = placed.nearest()
        return placed.drop(first) + placed.take(first)
    }

    fun cellsOnScreen(turn: Int, screenWidth: Float, screenHeight: Float): List<QrPoint> {
        val first = place(turn, screenWidth, screenHeight).nearest()
        return cells.map { cell -> (0 until first).fold(cell) { at, _ -> QrPoint(at.y, 1 - at.x) } }
    }

    private fun List<QrPoint>.nearest() = indices.minBy { this[it].x + this[it].y }

    private fun place(turn: Int, screenWidth: Float, screenHeight: Float): List<QrPoint> {
        val sideways = turn % 180 != 0
        val across = (if (sideways) height else width).toFloat()
        val down = (if (sideways) width else height).toFloat()
        val scale = maxOf(screenWidth / across, screenHeight / down)
        return corners.map {
            val (x, y) = when (turn) {
                90 -> height - it.y to it.x
                180 -> width - it.x to height - it.y
                270 -> it.y to width - it.x
                else -> it.x to it.y
            }
            QrPoint((x - across / 2) * scale + screenWidth / 2, (y - down / 2) * scale + screenHeight / 2)
        }
    }
}

object Qr {
    fun read(light: ByteArray, stride: Int, width: Int, height: Int): String? = find(light, stride, height, 0, 0, width, height)?.text

    fun find(light: ByteArray, stride: Int, rows: Int, left: Int, top: Int, width: Int, height: Int): QrFound? {
        val source = PlanarYUVLuminanceSource(light, stride, rows, left, top, width, height, false)
        return find(source) ?: find(source.invert())
    }

    private fun find(source: LuminanceSource): QrFound? = try {
        val hints = mapOf(DecodeHintType.CHARACTER_SET to "UTF-8")
        val spotted = Detector(BinaryBitmap(HybridBinarizer(source)).blackMatrix).detect(hints)
        val result = Decoder().decode(spotted.bits.clone(), hints)
        val mirror = result.other as? QRCodeDecoderMetaData
        mirror?.applyMirroredCorrection(spotted.points)
        if (result.text.isBlank() || result.text.length > MAX_LENGTH) null
        else QrFound(result.text, corners(spotted.points), cells(spotted.bits, mirror != null), spotted.bits.width, source.width, source.height)
    } catch (_: ReaderException) {
        null
    }

    private fun cells(bits: BitMatrix, mirrored: Boolean): List<QrPoint> {
        val across = bits.width
        return (0 until across * across).filter { if (mirrored) bits[it / across, it % across] else bits[it % across, it / across] }
            .map { QrPoint((it % across + 0.5f) / across, (it / across + 0.5f) / across) }
    }

    private fun corners(marks: Array<ResultPoint>): List<QrPoint> {
        val (low, turn, high) = marks
        val module = marks.take(3).map { (it as? FinderPattern)?.estimatedModuleSize ?: 0f }.average().toFloat()
        val right = step(turn, high, module)
        val down = step(turn, low, module)
        val last = QrPoint(high.x + low.x - turn.x, high.y + low.y - turn.y)
        return listOf(
            QrPoint(turn.x - right.x - down.x, turn.y - right.y - down.y),
            QrPoint(high.x + right.x - down.x, high.y + right.y - down.y),
            QrPoint(last.x + right.x + down.x, last.y + right.y + down.y),
            QrPoint(low.x - right.x + down.x, low.y - right.y + down.y),
        )
    }

    private fun step(from: ResultPoint, to: ResultPoint, module: Float): QrPoint {
        val length = ResultPoint.distance(from, to).coerceAtLeast(1f)
        return QrPoint((to.x - from.x) / length * module * HALF_MARK, (to.y - from.y) / length * module * HALF_MARK)
    }

    private const val HALF_MARK = 3.5f
    private const val MAX_LENGTH = 2_000
}
