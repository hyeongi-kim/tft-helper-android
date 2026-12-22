package com.tfthelper.vision

/**
 * v3: 안드로이드 `Bitmap` 없이도 JVM 단위 테스트가 가능한 RGB 이미지 버퍼.
 *
 * 픽셀은 `0xAARRGGBB` (ARGB_8888) int 배열이다. Android 쪽에서는 `Bitmap.getPixels(...)` 로
 * 한 번 복사해 만들고([AndroidBitmapBridge]), 순수 매칭 로직([BoardIconExtractor] ·
 * [IconTemplateMatcher])은 이 클래스만 사용한다.
 */
class RgbImage(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
) {
    init {
        require(width > 0 && height > 0) { "RgbImage 크기는 양수여야 합니다: ${width}x$height" }
        require(pixels.size == width * height) { "픽셀 수 불일치: ${pixels.size} != ${width}x$height" }
    }

    fun redAt(x: Int, y: Int): Int = (pixels[y * width + x] shr 16) and 0xFF
    fun greenAt(x: Int, y: Int): Int = (pixels[y * width + x] shr 8) and 0xFF
    fun blueAt(x: Int, y: Int): Int = pixels[y * width + x] and 0xFF

    fun argbAt(x: Int, y: Int): Int = pixels[y * width + x]

    /** [left, top, left+w, top+h) 영역을 복사한 새 이미지 (범위를 이미지 안으로 클램프). */
    fun crop(left: Int, top: Int, w: Int, h: Int): RgbImage {
        val l = left.coerceIn(0, width - 1)
        val t = top.coerceIn(0, height - 1)
        val r = (left + w).coerceIn(l + 1, width)
        val b = (top + h).coerceIn(t + 1, height)
        val cw = r - l
        val ch = b - t
        val out = IntArray(cw * ch)
        for (y in 0 until ch) {
            System.arraycopy(pixels, (t + y) * width + l, out, y * cw, cw)
        }
        return RgbImage(cw, ch, out)
    }

    /**
     * 소스의 실수 좌표 사각형 `[x1, x2) × [y1, y2)` 를 `outW × outH` 로 **면적 평균(area-average)**
     * 리샘플한다. 다운스케일에서 픽셀 하나가 출력 셀에 기여하는 면적만큼 가중치를 준다.
     * (경계 좌표는 픽셀 단위 실수 — 예: 경계선을 정확히 제외하려고 0.5 오프셋을 줄 수 있다.)
     */
    fun resampleArea(x1: Float, y1: Float, x2: Float, y2: Float, outW: Int, outH: Int): FloatArray {
        require(outW > 0 && outH > 0)
        val out = FloatArray(outW * outH * 3)
        val sx = (x2 - x1) / outW
        val sy = (y2 - y1) / outH
        for (oy in 0 until outH) {
            val fy0 = y1 + oy * sy
            val fy1 = fy0 + sy
            val iy0 = kotlin.math.floor(fy0).toInt().coerceIn(0, height - 1)
            val iy1 = kotlin.math.ceil(fy1).toInt().coerceIn(iy0 + 1, height)
            for (ox in 0 until outW) {
                val fx0 = x1 + ox * sx
                val fx1 = fx0 + sx
                val ix0 = kotlin.math.floor(fx0).toInt().coerceIn(0, width - 1)
                val ix1 = kotlin.math.ceil(fx1).toInt().coerceIn(ix0 + 1, width)
                var wr = 0.0
                var wg = 0.0
                var wb = 0.0
                var wsum = 0.0
                for (py in iy0 until iy1) {
                    val oy0 = maxOf(fy0, py.toFloat())
                    val oy1 = minOf(fy1, (py + 1).toFloat())
                    val wy = (oy1 - oy0).toDouble()
                    if (wy <= 0.0) continue
                    for (px in ix0 until ix1) {
                        val ox0 = maxOf(fx0, px.toFloat())
                        val ox1 = minOf(fx1, (px + 1).toFloat())
                        val wx = (ox1 - ox0).toDouble()
                        if (wx <= 0.0) continue
                        val w = wx * wy
                        val c = pixels[py * width + px]
                        wr += (((c shr 16) and 0xFF) / 255.0) * w
                        wg += (((c shr 8) and 0xFF) / 255.0) * w
                        wb += ((c and 0xFF) / 255.0) * w
                        wsum += w
                    }
                }
                val inv = if (wsum > 0.0) 1.0 / wsum else 0.0
                val o = (oy * outW + ox) * 3
                out[o] = (wr * inv).toFloat()
                out[o + 1] = (wg * inv).toFloat()
                out[o + 2] = (wb * inv).toFloat()
            }
        }
        return out
    }

    /** 전체 이미지를 `outW × outH` 로 면적 평균 리샘플. */
    fun resampleTo(outW: Int, outH: Int): FloatArray =
        resampleArea(0f, 0f, width.toFloat(), height.toFloat(), outW, outH)

    companion object {
        /** 디버그/테스트용 단색 이미지. */
        fun solid(width: Int, height: Int, r: Int, g: Int, b: Int): RgbImage {
            val color = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
            return RgbImage(width, height, IntArray(width * height) { color })
        }
    }
}
