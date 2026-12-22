package com.tfthelper

import com.tfthelper.vision.RgbImage
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * 최소 PNG 디코더 (color type 2 RGB / 6 RGBA, 8-bit, non-interlaced).
 *
 * Android 단위 테스트 컴파일 클래스패스(android.jar)에는 `java.awt` / `javax.imageio` 가 없어서
 * 픽스처 PNG 를 AWT 없이 읽으려고 직접 구현했다. (실기기 코드에는 쓰이지 않는다)
 */
object TestPng {

    fun decode(bytes: ByteArray): RgbImage {
        require(bytes.size > 8 && (bytes[0].toInt() and 0xFF) == 0x89) { "PNG 시그니처 아님" }
        var pos = 8
        var width = 0
        var height = 0
        var colorType = 2
        val idat = ByteArrayOutputStream()
        while (pos + 8 <= bytes.size) {
            val len = be32(bytes, pos)
            val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
            val dataStart = pos + 8
            when (type) {
                "IHDR" -> {
                    width = be32(bytes, dataStart)
                    height = be32(bytes, dataStart + 4)
                    val bitDepth = bytes[dataStart + 8].toInt() and 0xFF
                    colorType = bytes[dataStart + 9].toInt() and 0xFF
                    val interlace = bytes[dataStart + 12].toInt() and 0xFF
                    require(bitDepth == 8 && (colorType == 2 || colorType == 6) && interlace == 0) {
                        "지원하지 않는 PNG (depth=$bitDepth colorType=$colorType interlace=$interlace)"
                    }
                }
                "IDAT" -> idat.write(bytes, dataStart, len)
                "IEND" -> break
            }
            pos = dataStart + len + 4
        }
        require(width > 0 && height > 0) { "IHDR 없음" }
        val bpp = if (colorType == 6) 4 else 3
        val expected = height * (1 + width * bpp)
        val raw = ByteArray(expected)
        val inf = Inflater()
        inf.setInput(idat.toByteArray())
        var off = 0
        while (off < expected) {
            val n = inf.inflate(raw, off, expected - off)
            if (n <= 0) break
            off += n
        }
        inf.end()

        val stride = width * bpp
        val out = IntArray(width * height)
        val prev = ByteArray(stride)
        val cur = ByteArray(stride)
        var rp = 0
        for (y in 0 until height) {
            val filter = raw[rp++].toInt() and 0xFF
            System.arraycopy(raw, rp, cur, 0, stride)
            rp += stride
            if (filter != 0) {
                for (i in 0 until stride) {
                    val a = if (i >= bpp) cur[i - bpp].toInt() and 0xFF else 0
                    val b = prev[i].toInt() and 0xFF
                    val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                    val x = cur[i].toInt() and 0xFF
                    val v = when (filter) {
                        1 -> x + a
                        2 -> x + b
                        3 -> x + ((a + b) ushr 1)
                        4 -> x + paeth(a, b, c)
                        else -> error("알 수 없는 PNG 필터 $filter")
                    }
                    cur[i] = (v and 0xFF).toByte()
                }
            }
            for (x in 0 until width) {
                val r = cur[x * bpp].toInt() and 0xFF
                val g = cur[x * bpp + 1].toInt() and 0xFF
                val b = cur[x * bpp + 2].toInt() and 0xFF
                out[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            System.arraycopy(cur, 0, prev, 0, stride)
        }
        return RgbImage(width, height, out)
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)
}
