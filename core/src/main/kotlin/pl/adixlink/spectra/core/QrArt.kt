package pl.adixlink.spectra.core

import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

class QrArt private constructor(val size: Int, private val modules: BooleanArray, val logo: Int) {
    private val logoStart = (size - logo) / 2

    fun dark(x: Int, y: Int): Boolean = modules[y * size + x]

    fun finder(x: Int, y: Int): Boolean = (x < FINDER && y < FINDER) || (x >= size - FINDER && y < FINDER) || (x < FINDER && y >= size - FINDER)

    fun underLogo(x: Int, y: Int): Boolean = logo > 0 && x in logoStart until logoStart + logo && y in logoStart until logoStart + logo

    fun dot(x: Int, y: Int): Boolean = dark(x, y) && !finder(x, y) && !underLogo(x, y)

    val corners: List<Pair<Int, Int>> get() = listOf(0 to 0, size - FINDER to 0, 0 to size - FINDER)

    companion object {
        const val FINDER = 7
        const val DOT = 0.38f
        private const val LOGO_SHARE = 0.24
        private const val LARGEST_WITH_LOGO = 41

        fun of(text: String): QrArt {
            val matrix = Encoder.encode(text, ErrorCorrectionLevel.H, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix
            val size = matrix.width
            val modules = BooleanArray(size * size) { matrix.get(it % size, it / size).toInt() == 1 }
            val logo = if (size > LARGEST_WITH_LOGO) 0 else (size * LOGO_SHARE).toInt().let { if ((size - it) % 2 == 0) it else it + 1 }
            return QrArt(size, modules, logo)
        }
    }
}
