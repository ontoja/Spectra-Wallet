package pl.adixlink.spectra.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrPlaceTest {
    private val address = "9UeojrBVbN7xG6Fh8qHkzPq1eWuJ3oDY4Lz5aSwJJDaz"
    private val art = QRCodeWriter().encode(address, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
    private val module = 6
    private val side = art.width * module

    private fun picture(left: Int, top: Int, stride: Int, rows: Int) = ByteArray(stride * rows) { LIGHT }.also {
        for (y in 0 until side) for (x in 0 until side) if (art[x / module, y / module]) it[(y + top) * stride + x + left] = DARK
    }

    private fun near(expected: List<Pair<Float, Float>>, found: List<QrPoint>) = expected.zip(found).forEach { (point, corner) ->
        assertEquals(point.first, corner.x, module * 1.5f)
        assertEquals(point.second, corner.y, module * 1.5f)
    }

    private fun square(x: Float, y: Float, side: Float) = listOf(x to y, x + side to y, x + side to y + side, x to y + side)

    @Test
    fun tellsWhereTheCodeIs() {
        val found = Qr.find(picture(400, 200, 1300, 720), 1300, 720, 100, 50, 1000, 600)!!
        assertEquals(address, found.text)
        near(square(300f, 150f, side.toFloat()), found.corners)
    }

    @Test
    fun turnsThePictureTheWayThePhoneIsHeld() {
        val found = Qr.find(picture(400, 200, 1300, 720), 1300, 720, 100, 50, 1000, 600)!!
        val far = side.toFloat()
        near(square(300f, 150f, far), found.onScreen(0, 1000f, 600f))
        near(square(600f - 150f - far, 300f, far), found.onScreen(90, 600f, 1000f))
        near(square(1000f - 300f - far, 600f - 150f - far, far), found.onScreen(180, 1000f, 600f))
        near(square(150f, 1000f - 300f - far, far), found.onScreen(270, 600f, 1000f))
        near(square((600f - 150f - far) * 2, 600f, far * 2), found.onScreen(90, 1200f, 2000f))
    }

    @Test
    fun givesTheSquaresOfTheCode() {
        val found = Qr.find(picture(400, 200, 1300, 720), 1300, 720, 100, 50, 1000, 600)!!
        val across = art.width
        fun squares(turn: Int) = found.cellsOnScreen(turn, 1000f, 600f).map { (it.x * across).toInt() to (it.y * across).toInt() }.toSet()
        val drawn = (0 until across).flatMap { y -> (0 until across).filter { art[it, y] }.map { it to y } }.toSet()
        assertEquals(across, found.cellsAcross)
        assertEquals(drawn, squares(0))
        assertEquals(drawn.map { (x, y) -> across - 1 - y to x }.toSet(), squares(90))
        assertEquals(drawn.map { (x, y) -> across - 1 - x to across - 1 - y }.toSet(), squares(180))
        assertEquals(drawn.map { (x, y) -> y to across - 1 - x }.toSet(), squares(270))
    }

    @Test
    fun ignoresWhatTheScreenDoesNotShow() {
        assertNull(Qr.find(picture(400, 200, 1300, 720), 1300, 720, 0, 0, 390, 720))
    }

    private companion object {
        const val DARK: Byte = 20
        const val LIGHT: Byte = -20
    }
}
