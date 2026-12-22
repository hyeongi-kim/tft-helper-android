package com.tfthelper.vision

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** ROI 안의 픽셀 사각형 [left, right) × [top, bottom). */
data class PixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** `damage_left` / `damage_right` ROI 하나를 스캔한 결과. */
data class PanelScanResult(
    val boxes: List<PixelBox>,
    /** 박스 순서대로의 매칭 결과(임계값 미달 포함). */
    val matches: List<IconMatch>,
) {
    val accepted: List<IconMatch> get() = matches.filter { it.accepted }
    val rejected: List<IconMatch> get() = matches.filter { !it.accepted }
    /** 채택된 기물 이름(한글 — 메타 별칭으로 그대로 해석 가능). 박스 순서 유지. */
    val acceptedNames: List<String> get() = accepted.map { it.nameKo }
}

/** `item_bench` ROI 스캔 결과. */
data class ItemBenchScanResult(
    val slots: List<PixelBox>,
    val matches: List<IconMatch>,
) {
    val accepted: List<IconMatch> get() = matches.filter { it.accepted }
    val acceptedItems: List<IconMatch> get() = accepted.filter { it.kind == IconKind.ITEM }
    val acceptedComponents: List<IconMatch> get() = accepted.filter { it.kind == IconKind.COMPONENT }
    val itemNames: List<String> get() = acceptedItems.map { it.nameKo }
    val componentNames: List<String> get() = acceptedComponents.map { it.nameKo }
    val rejectedCount: Int get() = matches.count { !it.accepted }
}

/**
 * v3: 게임 화면 ROI(픽셀 버퍼)에서 **2D 초상화 카드 / 아이템 슬롯을 찾아내고**(검출),
 * 각각을 잘라 [IconTemplateMatcher] 로 매칭한다. 순수 Kotlin(Android 의존성 없음).
 *
 * 검출 규칙 (실스샷 2048×945 4장에서 확인·튜닝)
 *  - 피해량 창(damage_left/damage_right): 패널 배경(어두운 청록 RGB 18,33,36)과 다른 픽셀을 "내용"으로 보고
 *    ① 가로 0.16×ROI폭 크기의 창을 슬라이드해 세로로 가장 길게 내용이 찬 x(초상화 열)를 찾고
 *    ② 그 열에서 상하로 이어진 내용 밴드를 초상화 박스로 본다.
 *    → 애니메이션 중이라 행 높이가 35~47px 로 들쭉날쭉해도(스크린샷 222) 박스 위치를 고정 좌표 없이 찾는다.
 *  - 아이템 창(item_bench): 슬롯의 **금색 테두리**(수평선 → 세로 테두리 열)를 찾아 2열×5행 슬롯을 복원한다.
 *    (아이템 창 뒤 게임 배경이 밝은 하늘인 스크린샷 218 에서도 동작)
 *  - 초상화 크롭: 테두리 4.5% 안쪽, 위쪽 62% 구간(성급 ★ 배지 제외)을 변형 3개(세로 시작 0/18/30%)로 자른다.
 *  - 아이템 크롭: 테두리 5% 안쪽 전체(아이콘이 그대로 들어옴).
 */
class BoardIconExtractor(private val matcher: IconTemplateMatcher) {

    // ------------------------------------------------------------------ 피해량 창

    fun detectPortraitBoxes(roi: RgbImage): List<PixelBox> {
        val w = roi.width
        val h = roi.height
        val content = BooleanArray(w * h)
        for (y in 0 until h) {
            val rowBase = y * w
            for (x in 0 until w) {
                if (isContent(roi.pixels[rowBase + x])) content[rowBase + x] = true
            }
        }
        val bw = (0.16f * w).roundToInt().coerceAtLeast(8)
        if (bw >= w) return emptyList()

        // 행별 누적합 → 창 합산
        val prefix = IntArray(h * (w + 1))
        for (y in 0 until h) {
            var acc = 0
            val pBase = y * (w + 1)
            val cBase = y * w
            for (x in 0 until w) {
                if (content[cBase + x]) acc++
                prefix[pBase + x + 1] = acc
            }
        }
        val need = ceil(DENS * bw).toInt()
        val windows = w - bw + 1
        var bestX = 0
        var bestScore = -1
        for (x0 in 0 until windows) {
            var cnt = 0
            for (y in 0 until h) {
                val pBase = y * (w + 1)
                if (prefix[pBase + x0 + bw] - prefix[pBase + x0] >= need) cnt++
            }
            if (cnt > bestScore) {
                bestScore = cnt
                bestX = x0
            }
        }
        if (bestScore <= 0) return emptyList()

        // x0 열에서 내용이 찬 행들
        val rows = ArrayList<Int>()
        for (y in 0 until h) {
            val pBase = y * (w + 1)
            if (prefix[pBase + bestX + bw] - prefix[pBase + bestX] >= need) rows.add(y)
        }
        if (rows.isEmpty()) return emptyList()

        // 열 범위 정제: 내용이 있는 열들(colCnt >= 30% rows) 중 창과 가장 겹치는 연속 구간
        val colCnt = IntArray(w)
        for (y in rows) {
            val cBase = y * w
            for (x in 0 until w) if (content[cBase + x]) colCnt[x]++
        }
        val minCol = (0.30f * rows.size).toInt().coerceAtLeast(1)
        val lo = maxOf(0, bestX - 8)
        val hi = minOf(w, bestX + bw + 8)
        var bestRunStart = -1
        var bestRunEnd = -1
        var bestOverlap = -1
        var bestCenterDist = Int.MAX_VALUE
        var runStart = -1
        var x = lo
        while (x <= hi) {
            if (x < hi && colCnt[x] >= minCol) {
                if (runStart < 0) runStart = x
            } else if (runStart >= 0) {
                val runEnd = x
                val overlap = maxOf(0, minOf(runEnd, bestX + bw) - maxOf(runStart, bestX))
                val centerDist = abs((runStart + runEnd) / 2 - (bestX + bw / 2))
                if (overlap > bestOverlap || (overlap == bestOverlap && centerDist < bestCenterDist)) {
                    bestOverlap = overlap
                    bestCenterDist = centerDist
                    bestRunStart = runStart
                    bestRunEnd = runEnd
                }
                runStart = -1
            }
            x++
        }
        if (bestRunStart < 0) return emptyList()
        var x1 = bestRunStart
        var x2 = bestRunEnd
        if (x2 - x1 > 1.15f * bw) {
            val c = bestX + bw / 2
            val half = (0.52f * bw).roundToInt()
            x1 = maxOf(x1, c - half)
            x2 = minOf(x2, c - half + 2 * half)
        }
        val boxW = x2 - x1
        if (boxW < 8) return emptyList()

        // 행 밴드 (간격 ≤ 2px 인 밴드는 합침)
        val rowNeed = DENS * boxW
        val bands = ArrayList<IntArray>()
        var bandStart = -1
        for (y in 0..h) {
            var on = false
            if (y < h) {
                var cnt = 0
                val cBase = y * w
                for (xx in x1 until x2) if (content[cBase + xx]) cnt++
                on = cnt >= rowNeed
            }
            if (on) {
                if (bandStart < 0) bandStart = y
            } else if (bandStart >= 0) {
                val s = bandStart
                val e = y
                bandStart = -1
                if (bands.isNotEmpty() && s - bands[bands.size - 1][1] <= 2) {
                    bands[bands.size - 1][1] = e
                } else {
                    bands.add(intArrayOf(s, e))
                }
            }
        }
        val boxes = ArrayList<PixelBox>()
        for (band in bands) {
            val hh = band[1] - band[0]
            if (hh >= 0.55f * boxW && hh <= 1.5f * boxW) boxes.add(PixelBox(x1, band[0], x2, band[1]))
        }
        return boxes
    }

    /** 초상화 박스 → 세로 변형 3개(시작 0% / 18% / 30%, 높이 62%×안쪽 폭) 크롭. */
    fun portraitVariantCrops(roi: RgbImage, box: PixelBox): List<RgbImage> {
        val w = box.width
        val ins = maxOf(1, (INSET_FRAC * w).roundToInt())
        val innerW = w - 2 * ins
        val innerH = box.height - 2 * ins
        if (innerW < 6 || innerH < 6) return emptyList()
        val out = ArrayList<RgbImage>(CHAMPION_VARIANTS.size)
        for (v in CHAMPION_VARIANTS) {
            val ys = box.top + ins + (v.start * innerH).roundToInt()
            var hc = (innerW * v.height).roundToInt()
            val maxH = box.bottom - ins - ys
            if (hc > maxH) hc = maxH
            if (hc < 6) continue
            out.add(roi.crop(box.left + ins, ys, innerW, hc))
        }
        return out
    }

    fun scanDamagePanel(roi: RgbImage): PanelScanResult {
        val boxes = detectPortraitBoxes(roi)
        val matches = ArrayList<IconMatch>(boxes.size)
        for (b in boxes) {
            matcher.matchChampion(portraitVariantCrops(roi, b))?.let { matches.add(it) }
        }
        return PanelScanResult(boxes, matches)
    }

    // ------------------------------------------------------------------ 아이템 창

    fun detectItemSlots(roi: RgbImage): List<PixelBox> {
        val w = roi.width
        val h = roi.height
        val gold = BooleanArray(w * h)
        for (y in 0 until h) {
            val base = y * w
            for (x in 0 until w) {
                val c = roi.pixels[base + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (isGold(r, g, b)) gold[base + x] = true
            }
        }

        // 1) 수평 금색 테두리 선(간격 ≤ GAP 인 조각은 하나로 합침) → y 방향으로 묶어 선 그룹으로
        class HLine(var y0: Int, var y1: Int, var a: Int, var b: Int)
        val groups = ArrayList<HLine>()
        val minLen = (0.28f * w).toInt()
        for (y in 0 until h) {
            val base = y * w
            var x = 0
            while (x < w) {
                if (!gold[base + x]) {
                    x++
                    continue
                }
                val start = x
                var last = x
                x++
                while (x < w) {
                    if (gold[base + x]) {
                        last = x
                        x++
                    } else {
                        var k = x
                        while (k < w && k - last <= GAP && !gold[base + k]) k++
                        if (k < w && k - last <= GAP) {
                            x = k
                        } else break
                    }
                }
                val end = last + 1
                if (end - start >= minLen) {
                    var merged = false
                    for (g in groups) {
                        if (y - g.y1 <= 4 && !(end < g.a - 20 || start > g.b + 20)) {
                            g.y1 = y
                            g.a = minOf(g.a, start)
                            g.b = maxOf(g.b, end)
                            merged = true
                            break
                        }
                    }
                    if (!merged) groups.add(HLine(y, y, start, end))
                }
                if (x <= start) x = start + 1
            }
        }
        if (groups.isEmpty()) return emptyList()

        // 2) 슬롯 폭 추정(한 칸 폭인 선들의 중앙값)
        val widths = ArrayList<Float>()
        for (g in groups) {
            val ww = g.b - g.a
            if (ww < 0.45f * w) widths.add(ww.toFloat())
        }
        val slotW: Float = if (widths.isEmpty()) 0.32f * w else median(widths)

        // 3) 위/아래 테두리 쌍 + 세로 테두리 열 → 슬롯 박스
        val slots = ArrayList<PixelBox>()
        for (t in groups) {
            for (b in groups) {
                if (b.y0 <= t.y1) continue
                val hh = b.y1 - t.y0
                if (hh < 0.86f * slotW || hh > 1.10f * slotW) continue
                val bandH = b.y1 - t.y0
                val colCnt = IntArray(w)
                for (y in t.y0 until b.y1) {
                    val base = y * w
                    for (x in 0 until w) if (gold[base + x]) colCnt[x]++
                }
                val need = 0.72f * bandH
                // 세로 테두리 후보: 연속 열 구간(width 2..10)
                val edges = ArrayList<IntArray>() // [start, end)
                var runStart = -1
                for (x in 0..w) {
                    val on = x < w && colCnt[x] >= need
                    if (on) {
                        if (runStart < 0) runStart = x
                    } else if (runStart >= 0) {
                        val ww = x - runStart
                        if (ww in 2..10) edges.add(intArrayOf(runStart, x))
                        runStart = -1
                    }
                }
                var k = 0
                while (k < edges.size - 1) {
                    val e1 = edges[k]
                    val e2 = edges[k + 1]
                    val ww = e2[1] - e1[0]
                    if (ww >= 0.7f * slotW && ww <= 1.25f * slotW) {
                        addDedup(slots, PixelBox(e1[0], t.y0, e2[1], b.y1))
                        k += 2
                    } else {
                        k += 1
                    }
                }
            }
        }
        slots.sortWith(compareBy({ it.top }, { it.left }))
        return slots
    }

    /** 아이템 슬롯 → 테두리 5% 안쪽 전체 크롭. */
    fun itemInnerCrop(roi: RgbImage, slot: PixelBox): RgbImage {
        val w = slot.width
        val ins = maxOf(2, (0.05f * w).roundToInt())
        val cw = maxOf(1, w - 2 * ins)
        val ch = maxOf(1, slot.height - 2 * ins)
        return roi.crop(slot.left + ins, slot.top + ins, cw, ch)
    }

    fun scanItemBench(roi: RgbImage): ItemBenchScanResult {
        val slots = detectItemSlots(roi)
        val matches = ArrayList<IconMatch>(slots.size)
        for (s in slots) {
            matcher.matchItem(itemInnerCrop(roi, s))?.let { matches.add(it) }
        }
        return ItemBenchScanResult(slots, matches)
    }

    // ------------------------------------------------------------------ 도우미

    private fun addDedup(list: ArrayList<PixelBox>, box: PixelBox) {
        for (o in list) {
            if (abs(box.left - o.left) <= 2 && abs(box.top - o.top) <= 2) return
        }
        list.add(box)
    }

    private fun median(values: List<Float>): Float {
        val s = values.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2f
    }

    private fun isContent(argb: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val diff = abs(r - BG_R) + abs(g - BG_G) + abs(b - BG_B)
        return diff > CONTENT_DIFF || maxOf(r, g, b) > CONTENT_MAX
    }

    private fun isGold(r: Int, g: Int, b: Int): Boolean =
        r > 95 && g > 70 && (r - b) >= 40 && (g - b) >= 15 && r >= g - 10 && b < 160

    data class VariantSpec(val start: Float, val height: Float)

    companion object {
        /** 피해량 패널 배경색(2048×945 실스샷 4장에서 동일: RGB 18,33,36). */
        const val BG_R = 18
        const val BG_G = 33
        const val BG_B = 36
        const val CONTENT_DIFF = 55
        const val CONTENT_MAX = 70
        const val DENS = 0.55f
        const val INSET_FRAC = 0.045f
        const val GAP = 6

        /** 챔피언 초상화 세로 변형(시작 비율, 높이 비율) — `build_icon_templates.py` 의 CHAMPION_VARIANTS 와 동일 순서. */
        val CHAMPION_VARIANTS: List<VariantSpec> = listOf(
            VariantSpec(0.0f, 0.62f),
            VariantSpec(0.18f, 0.62f),
            VariantSpec(0.30f, 0.62f),
        )
    }
}
