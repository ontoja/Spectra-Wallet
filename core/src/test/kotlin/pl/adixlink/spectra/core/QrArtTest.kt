package pl.adixlink.spectra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrArtTest {
    @Test
    fun lightDotsOnDarkWithALogoStillScan() {
        listOf(
            "9UeojrBVbN7xG6Fh8qHkzPq1eWuJ3oDY4Lz5aSwJJDazj",
            "ltc1qcr8te4kr609gcawutmrza0j4xv80jy8zq7f8wm",
            "tltc1qcr8te4kr609gcawutmrza0j4xv80jy8zxk2v9q",
            "11111111111111111111111111111111",
        ).forEach { text ->
            val art = QrArt.of(text)
            assertTrue("$text has no logo", art.logo > 0)
            assertEquals(text, Qr.read(paint(art, 9), 9 * (art.size + 8), 9 * (art.size + 8), 9 * (art.size + 8)))
            assertEquals(text, Qr.read(paint(art, 6), 6 * (art.size + 8), 6 * (art.size + 8), 6 * (art.size + 8)))
        }
    }

    private fun paint(art: QrArt, scale: Int): ByteArray {
        val side = scale * (art.size + 8)
        val pixels = ByteArray(side * side) { DARK }
        val quiet = 4 * scale
        fun put(x: Int, y: Int) {
            if (x in 0 until side && y in 0 until side) pixels[y * side + x] = LIGHT
        }
        for (my in 0 until art.size) for (mx in 0 until art.size) {
            if (!art.dot(mx, my)) continue
            val cx = quiet + mx * scale + scale / 2f
            val cy = quiet + my * scale + scale / 2f
            val r = QrArt.DOT * scale
            for (py in (cy - r).toInt()..(cy + r).toInt()) for (px in (cx - r).toInt()..(cx + r).toInt()) {
                val dx = px + 0.5f - cx
                val dy = py + 0.5f - cy
                if (dx * dx + dy * dy <= r * r) put(px, py)
            }
        }
        art.corners.forEach { (fx, fy) ->
            val left = quiet + fx * scale
            val top = quiet + fy * scale
            for (py in 0 until 7 * scale) for (px in 0 until 7 * scale) {
                val outer = rounded(px, py, 0, 7 * scale, 1.6f * scale)
                val hole = rounded(px, py, scale, 5 * scale, 1f * scale)
                val inner = rounded(px, py, 2 * scale, 3 * scale, 0.8f * scale)
                if ((outer && !hole) || inner) put(left + px, top + py)
            }
        }
        val start = quiet + (art.size - art.logo) / 2 * scale
        val logo = art.logo * scale
        for (py in 0 until logo) for (px in 0 until logo) {
            val dx = px - logo / 2f
            val dy = py - logo / 2f
            if (dx * dx + dy * dy <= (logo * 0.3f) * (logo * 0.3f) && (py / scale) % 2 == 0) put(start + px, start + py)
        }
        return pixels
    }

    private fun rounded(px: Int, py: Int, offset: Int, side: Int, radius: Float): Boolean {
        val x = px + 0.5f - offset
        val y = py + 0.5f - offset
        if (x < 0 || y < 0 || x > side || y > side) return false
        val cx = x.coerceIn(radius, side - radius)
        val cy = y.coerceIn(radius, side - radius)
        return (x - cx) * (x - cx) + (y - cy) * (y - cy) <= radius * radius
    }

    private companion object {
        const val DARK: Byte = 28
        const val LIGHT: Byte = -26
    }
}
