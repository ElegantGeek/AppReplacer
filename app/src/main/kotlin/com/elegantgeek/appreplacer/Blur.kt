package com.elegantgeek.appreplacer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/** 不引第三方库：把屏幕压小、做几遍盒式模糊，够玻璃用了。 */
object Blur {

    fun of(src: Bitmap, radius: Int = 8, passes: Int = 3): Bitmap {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return src
        val w = src.width
        val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true) ?: return src
        val pix = IntArray(w * h)
        out.getPixels(pix, 0, w, 0, 0, w, h)
        repeat(passes) { boxBlur(pix, w, h, radius) }
        out.setPixels(pix, 0, w, 0, 0, w, h)

        // 只压一点饱和。以前这里给 RGB 各加 +18，白底会被抬成一整块死白，
        // 背景细节全丢，玻璃看起来就像一张灰纸。保持原始亮度，只让颜色更安静。
        val m = ColorMatrix().apply { setSaturation(0.94f) }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawBitmap(out, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
        out.recycle()
        return b
    }

    private fun boxBlur(pix: IntArray, w: Int, h: Int, r: Int) {
        // 横向
        val tmp = IntArray(w * h)
        for (y in 0 until h) {
            var sumR = 0; var sumG = 0; var sumB = 0; var sumA = 0
            val row = y * w
            for (i in -r..r) {
                val c = pix[row + i.coerceIn(0, w - 1)]
                sumA += c ushr 24 and 0xFF
                sumR += c ushr 16 and 0xFF
                sumG += c ushr 8 and 0xFF
                sumB += c and 0xFF
            }
            val div = 2 * r + 1
            for (x in 0 until w) {
                tmp[row + x] = (sumA / div shl 24) or (sumR / div shl 16) or (sumG / div shl 8) or (sumB / div)
                val add = pix[row + (x + r + 1).coerceAtMost(w - 1)]
                val rm = pix[row + (x - r).coerceAtLeast(0)]
                sumA += (add ushr 24 and 0xFF) - (rm ushr 24 and 0xFF)
                sumR += (add ushr 16 and 0xFF) - (rm ushr 16 and 0xFF)
                sumG += (add ushr 8 and 0xFF) - (rm ushr 8 and 0xFF)
                sumB += (add and 0xFF) - (rm and 0xFF)
            }
        }
        // 纵向
        for (x in 0 until w) {
            var sumR = 0; var sumG = 0; var sumB = 0; var sumA = 0
            for (i in -r..r) {
                val c = tmp[i.coerceIn(0, h - 1) * w + x]
                sumA += c ushr 24 and 0xFF
                sumR += c ushr 16 and 0xFF
                sumG += c ushr 8 and 0xFF
                sumB += c and 0xFF
            }
            val div = 2 * r + 1
            for (y in 0 until h) {
                pix[y * w + x] = (sumA / div shl 24) or (sumR / div shl 16) or (sumG / div shl 8) or (sumB / div)
                val add = tmp[(y + r + 1).coerceAtMost(h - 1) * w + x]
                val rm = tmp[(y - r).coerceAtLeast(0) * w + x]
                sumA += (add ushr 24 and 0xFF) - (rm ushr 24 and 0xFF)
                sumR += (add ushr 16 and 0xFF) - (rm ushr 16 and 0xFF)
                sumG += (add ushr 8 and 0xFF) - (rm ushr 8 and 0xFF)
                sumB += (add and 0xFF) - (rm and 0xFF)
            }
        }
    }
}
