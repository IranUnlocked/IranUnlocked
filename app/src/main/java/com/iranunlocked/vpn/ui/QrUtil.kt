package com.iranunlocked.vpn.ui

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter

object QrUtil {

    fun encode(text: String, size: Int = 800): Bitmap {
        val hints = mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8")
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(m.width * m.height)
        for (y in 0 until m.height) {
            val off = y * m.width
            for (x in 0 until m.width) pixels[off + x] = if (m.get(x, y)) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
    }

    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    private fun decode(source: LuminanceSource): String? {
        val reader = MultiFormatReader()
        reader.setHints(hints)
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (e: Exception) {
            try {
                reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))).text
            } catch (e2: Exception) {
                null
            }
        } finally {
            reader.reset()
        }
    }

    fun decode(bitmap: Bitmap): String? {
        var bmp = bitmap
        // very large photos slow the decoder down; scale to a reasonable size
        val max = maxOf(bmp.width, bmp.height)
        if (max > 1600) {
            val s = 1600f / max
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
        }
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return decode(RGBLuminanceSource(bmp.width, bmp.height, px))
    }

    /** Decodes a camera preview frame (NV21). */
    fun decodeYuv(data: ByteArray, width: Int, height: Int): String? {
        val side = (minOf(width, height) * 0.8).toInt()
        val left = (width - side) / 2
        val top = (height - side) / 2
        return decode(PlanarYUVLuminanceSource(data, width, height, left, top, side, side, false))
    }
}
