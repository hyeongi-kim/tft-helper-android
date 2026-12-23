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
    /** v3.2: ROI 에 피해량 패널 헤더(짙은 청록 배경)가 있는지. false 면 패널이 닫혔거나 모달에 가려진 것. */
    val panelPresent: Boolean = true,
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

    /** v3.6: 소모품(제거기·복제기·재조합기·상자) — 완성 아이템/조각과 분리. */
    val acceptedConsumables: List<IconMatch> get() = accepted.filter { it.kind == IconKind.CONSUMABLE }
    val itemNames: List<String> get() = acceptedItems.map { it.nameKo }
    val componentNames: List<String> get() = acceptedComponents.map { it.nameKo }
    val consumableNames: List<String> get() = acceptedConsumables.map { it.nameKo }
    val rejectedCount: Int get() = matches.count { !it.accepted }
}

/**
 * v3: 게임 화면 ROI(픽셀 버퍼)에서 **2D 초상화 카드 / 아이템 슬롯을 찾아내고**(검출),
 * 각각을 잘라 [IconTemplateMatcher] 로 매칭한다. 순수 Kotlin(Android 의존성 없음).
 *
 * 검출 규칙 (실스샷 2048×945 4장 + v3.2 신규 10장에서 확인·튜닝)
 *  - 피해량 창(damage_left/damage_right):
 *    ⓪ **패널 헤더 게이트**([hasPanelHeader]): ROI 상단 밴드의 짙은 청록 배경 비율이 0.70 이상일 때만 패널이 열린 것으로 본다.
 *       (상점/점수판/기물 정보창을 피해량 창으로 오인해 초상화를 잘못 읽는 것을 막는다)
 *    ① 헤더 밴드(상위 12.5%)를 마스킹한 "내용" 마스크로 가로 0.16×ROI폭 창을 슬라이드해 세로로 가장 길게 찬 x(초상화 열)를 찾고
 *    ② 전체 열 run 중 폭이 ROI 폭의 8~40% 인 것에서 창과 겹침이 가장 큰 run(초상화 열)을 고른다.
 *    ③ 그 열에서 상하로 이어진 내용 밴드를 초상화 박스로 본다. 두 줄이 맞닿아 병합된 밴드(높이 > 1.32×열폭)는
 *       내용이 가장 적은 행(계곡)에서 재귀적으로 쪼갠다(65265 2·3행, 65265 좌측 1·2행).
 *  - 모달에 가려 어둡게 변한 패널(증강 모달 65267)은 헤더 배경 밝기에서 추정한 배율(scale < 0.90)로
 *    내용 임계값을 낮춘다(adaptive).
 *  - 아이템 창(item_bench): 슬롯의 **금색 테두리**(수평선 → 세로 테두리 열)를 찾아 1열×5행 / 2열×5행 슬롯을 복원한다.
 *    (아이템 창 뒤 게임 배경이 밝은 하늘인 스크린샷 218 에서도 동작)
 *  - 초상화 크롭: 테두리 4.5% 안쪽, 위쪽 62% 구간(성급 ★ 배지 제외)을 변형 3개(세로 시작 0/18/30%)로 자른다.
 *  - 아이템 크롭: 테두리 5% 안쪽 전체(아이콘이 그대로 들어옴).
 */
class BoardIconExtractor(private val matcher: IconTemplateMatcher) {

    // ------------------------------------------------------------------ 피해량 창

    /** v3.2: ROI 상단 밴드(높이 1.5%~11.5%, 가로 5%~95%)의 짙은 청록 패널 배경 비율. */
    fun panelHeaderTealFraction(roi: RgbImage): Float {
        val w = roi.width
        val h = roi.height
        if (w < 16 || h < 16) return 0f
        val y0 = (0.015f * h).toInt().coerceIn(0, h - 1)
        val y1 = (0.115f * h).toInt().coerceIn(y0 + 1, h)
        val x0 = (0.05f * w).toInt().coerceIn(0, w - 1)
        val x1 = (0.95f * w).toInt().coerceIn(x0 + 1, w)
        var teal = 0
        var total = 0
        for (y in y0 until y1) {
            val base = y * w
            for (x in x0 until x1) {
                if (isPanelTeal(roi.pixels[base + x])) teal++
                total++
            }
        }
        return if (total == 0) 0f else teal.toFloat() / total
    }

    /** v3.2: 피해량 패널 헤더(짙은 청록 배경)가 보이는지. 상점/정보창/닫힘 화면은 false. */
    fun hasPanelHeader(roi: RgbImage): Boolean {
        val header = panelHeaderTealFraction(roi)
        if (header >= PANEL_HEADER_MIN_TEAL) return true
        // v3.1 이하 왼쪽 열 크롭 호환: ROI 왼쪽에 게임 배경이 일부 끼어 헤더 비율이 낮아진 경우
        // (헤더 55% 이상 + ROI 전체의 짙은 청록 비율 40% 이상이면 패널로 본다)
        return header >= LEGACY_HEADER_MIN_TEAL && panelTealFraction(roi) >= LEGACY_FULL_MIN_TEAL
    }

    /** v3.2: ROI 전체의 짙은 청록 패널 배경 비율. */
    fun panelTealFraction(roi: RgbImage): Float {
        val n = roi.pixels.size
        if (n == 0) return 0f
        var teal = 0
        for (p in roi.pixels) if (isPanelTeal(p)) teal++
        return teal.toFloat() / n
    }

    /**
     * v3.2: 헤더 밴드의 패널 배경 밝기 배율(1.0 = 정상 21,32,34 · 0.79 = 증강 모달에 어둡게 가림).
     * 청록 픽셀이 거의 없으면 1.0.
     */
    internal fun panelDimScale(roi: RgbImage): Float {
        val w = roi.width
        val h = roi.height
        if (w < 16 || h < 16) return 1f
        val y0 = (0.015f * h).toInt().coerceIn(0, h - 1)
        val y1 = (0.115f * h).toInt().coerceIn(y0 + 1, h)
        val x0 = (0.05f * w).toInt().coerceIn(0, w - 1)
        val x1 = (0.95f * w).toInt().coerceIn(x0 + 1, w)
        val scales = ArrayList<Float>()
        for (y in y0 until y1) {
            val base = y * w
            for (x in x0 until x1) {
                val c = roi.pixels[base + x]
                if (isPanelTeal(c)) {
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    scales.add((r + g + b) / 87f)
                }
            }
        }
        if (scales.size < 10) return 1f
        scales.sort()
        return scales[scales.size / 2]
    }

    /** v3.2: 패널 배경 기준 내용 마스크(모달에 가려 어두우면 그만큼 임계값을 낮춘다). */
    private fun buildContentMask(roi: RgbImage): BooleanArray {
        val w = roi.width
        val h = roi.height
        val out = BooleanArray(w * h)
        val scale = panelDimScale(roi)
        if (scale < DIM_SCALE_THRESHOLD) {
            val bg = panelHeaderBackground(roi) ?: intArrayOf(BG_R, BG_G, BG_B)
            val diffTh = CONTENT_DIFF * scale
            val maxTh = CONTENT_MAX * scale
            for (i in out.indices) {
                val c = roi.pixels[i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                out[i] = abs(r - bg[0]) + abs(g - bg[1]) + abs(b - bg[2]) > diffTh || maxOf(r, g, b) > maxTh
            }
        } else {
            for (i in out.indices) out[i] = isContent(roi.pixels[i])
        }
        return out
    }

    private fun panelHeaderBackground(roi: RgbImage): IntArray? {
        val w = roi.width
        val h = roi.height
        if (w < 16 || h < 16) return null
        val y0 = (0.015f * h).toInt().coerceIn(0, h - 1)
        val y1 = (0.115f * h).toInt().coerceIn(y0 + 1, h)
        val x0 = (0.05f * w).toInt().coerceIn(0, w - 1)
        val x1 = (0.95f * w).toInt().coerceIn(x0 + 1, w)
        val rs = ArrayList<Int>()
        val gs = ArrayList<Int>()
        val bs = ArrayList<Int>()
        for (y in y0 until y1) {
            val base = y * w
            for (x in x0 until x1) {
                val c = roi.pixels[base + x]
                if (isPanelTeal(c)) {
                    rs.add((c shr 16) and 0xFF)
                    gs.add((c shr 8) and 0xFF)
                    bs.add(c and 0xFF)
                }
            }
        }
        if (rs.size < 10) return null
        rs.sort()
        gs.sort()
        bs.sort()
        val mid = rs.size / 2
        return intArrayOf(rs[mid], gs[mid], bs[mid])
    }

    fun detectPortraitBoxes(roi: RgbImage): List<PixelBox> {
        val w = roi.width
        val h = roi.height
        val content = buildContentMask(roi)
        // v3.2: 헤더 밴드(상위 12.5%)는 초상화 탐색에서 제외한다(가한 피해량 텍스트 오검출 방지)
        val headerRows = (HEADER_MASK_FRAC * h).toInt().coerceIn(0, h)
        for (y in 0 until headerRows) {
            val rowBase = y * w
            for (x in 0 until w) content[rowBase + x] = false
        }
        val bw = (0.16f * w).roundToInt().coerceAtLeast(8)
        if (bw >= w) return emptyList()

        val need = ceil(DENS * bw).toInt()
        val windows = w - bw + 1
        // 창 x0 별 행별 내용 수
        val cnts = Array(windows) { IntArray(h) }
        for (x0 in 0 until windows) {
            val arr = cnts[x0]
            for (y in 0 until h) {
                val base = y * w
                var c = 0
                for (x in x0 until x0 + bw) if (content[base + x]) c++
                arr[y] = c
            }
        }
        var bestX = 0
        var bestScore = -1
        for (x0 in 0 until windows) {
            var cnt = 0
            val arr = cnts[x0]
            for (y in 0 until h) if (arr[y] >= need) cnt++
            if (cnt > bestScore) {
                bestScore = cnt
                bestX = x0
            }
        }
        if (bestScore <= 0) return emptyList()

        // bestX 창에서 내용이 찬 행들
        val rows = ArrayList<Int>()
        for (y in 0 until h) if (cnts[bestX][y] >= need) rows.add(y)
        if (rows.isEmpty()) return emptyList()

        // v3.2: 전체 ROI 의 열 run 중 폭이 8%~40% 인 것에서 창과 겹침이 가장 큰 run 을 초상화 열로 채택
        val colCnt = IntArray(w)
        for (y in rows) {
            val cBase = y * w
            for (x in 0 until w) if (content[cBase + x]) colCnt[x]++
        }
        val minCol = (0.45f * rows.size).toInt().coerceAtLeast(1)
        val minRunW = maxOf(8, (0.08f * w).toInt())
        val maxRunW = maxOf(minRunW + 1, (0.40f * w).toInt())
        var bestRunStart = -1
        var bestRunEnd = -1
        var bestOverlap = -1
        var bestCenterDist = Int.MAX_VALUE
        var runStart = -1
        for (x in 0..w) {
            val on = x < w && colCnt[x] >= minCol
            if (on) {
                if (runStart < 0) runStart = x
            } else if (runStart >= 0) {
                val runEnd = x
                val rw = runEnd - runStart
                if (rw in minRunW until maxRunW) {
                    val overlap = maxOf(0, minOf(runEnd, bestX + bw) - maxOf(runStart, bestX))
                    val centerDist = abs((runStart + runEnd) / 2 - (bestX + bw / 2))
                    if (overlap > bestOverlap || (overlap == bestOverlap && centerDist < bestCenterDist)) {
                        bestOverlap = overlap
                        bestCenterDist = centerDist
                        bestRunStart = runStart
                        bestRunEnd = runEnd
                    }
                }
                runStart = -1
            }
        }
        if (bestRunStart < 0) return emptyList()
        val x1 = bestRunStart
        val x2 = bestRunEnd
        val boxW = x2 - x1
        if (boxW < 8) return emptyList()

        // 행별 내용 수(선택한 열 안)
        val rc = IntArray(h)
        for (y in 0 until h) {
            val base = y * w
            var c = 0
            for (x in x1 until x2) if (content[base + x]) c++
            rc[y] = c
        }
        val rowNeed = DENS * boxW
        val bands = ArrayList<IntArray>()
        var bandStart = -1
        for (y in 0..h) {
            val on = y < h && rc[y] >= rowNeed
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
            for (seg in splitTallBand(band[0], band[1], boxW, rc)) {
                val hh = seg[1] - seg[0]
                if (hh >= 0.60f * boxW && hh <= 1.55f * boxW) boxes.add(PixelBox(x1, seg[0], x2, seg[1]))
            }
        }
        return boxes
    }

    /**
     * v3.2: 높이가 열폭의 1.32배를 넘는 밴드(두 줄이 성급 배지 등으로 맞닿아 병합됨)를
     * 가운데 구간의 내용 최소 행(계곡)에서 재귀적으로 쪼갠다.
     */
    private fun splitTallBand(top: Int, bottom: Int, boxW: Int, rc: IntArray): List<IntArray> {
        val height = bottom - top
        if (height <= 1.32f * boxW) return listOf(intArrayOf(top, bottom))
        val margin = (0.65f * boxW).roundToInt()
        val m0 = top + margin
        val m1 = bottom - margin
        if (m1 <= m0) return listOf(intArrayOf(top, bottom))
        var cut = m0
        var minVal = Int.MAX_VALUE
        for (y in m0 until m1) {
            if (rc[y] < minVal) {
                minVal = rc[y]
                cut = y
            }
        }
        if (minVal >= 0.80f * boxW) return listOf(intArrayOf(top, bottom))
        val out = ArrayList<IntArray>(2)
        out.addAll(splitTallBand(top, cut + 1, boxW, rc))
        out.addAll(splitTallBand(cut + 1, bottom, boxW, rc))
        return out
    }

    /** 초상화 박스 → 세로 변형 3개(시작 0% / 18% / 30%, 높이 62%×안쪽 폭) 크롭. */
    fun portraitVariantCrops(roi: RgbImage, box: PixelBox): List<RgbImage> {
        val w = box.width
        // v3.6: 초상화 테두리·광택 여백을 더 안쪽으로 잘라낸다(12%). 실기기 65422/65424 `흡수한 피해량`
        //       패널에서 4.5% 인셋은 테두리/광택이 섞여 에코 0.64 · 니코 0.66 으로 임계 미달이 됐다.
        val ins = maxOf(1, (PORTRAIT_INSET_FRAC * w).roundToInt())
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
        // v3.2: 패널 헤더가 없으면(상점/점수판/정보창/닫힘) 초상화를 찾지 않는다.
        if (!hasPanelHeader(roi)) {
            return PanelScanResult(emptyList(), emptyList(), panelPresent = false)
        }
        val boxes = detectPortraitBoxes(roi)
        val matches = ArrayList<IconMatch>(boxes.size)
        for (b in boxes) {
            matcher.matchChampion(portraitVariantCrops(roi, b))?.let { matches.add(it) }
        }
        return PanelScanResult(boxes, matches, panelPresent = true)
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
                    // v3.3: 바로 다음 테두리(k+1)만 보지 않고 폭이 0.7~1.25×slotW 인 "다음 기둥"을 찾는다.
                    // (실기기 65278/65284/65271 첫 칸 — 금색 아이콘 내부의 금색 세로줄이 사이에 끼어
                    //  k,k+1 짝짓기가 깨지면서 왼쪽 위 칸을 통째로 놓쳤다)
                    var matchedJ = -1
                    for (j in k + 1 until edges.size) {
                        val ww = edges[j][1] - e1[0]
                        if (ww > 1.25f * slotW) break
                        if (ww >= 0.7f * slotW) {
                            matchedJ = j
                            break
                        }
                    }
                    if (matchedJ >= 0) {
                        addDedup(slots, PixelBox(e1[0], t.y0, edges[matchedJ][1], b.y1))
                        k = matchedJ + 1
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
            val crop = itemInnerCrop(roi, s)
            val m = matcher.matchItem(crop)
            // v3.6: 아이템·조각 풀에서 임계 미달이면 소모품(제거기·복제기·재조합기·상자)인지 한 번 더 본다.
            //       (실기기 65414/65426 아이템 창에서 소모품 2~4칸이 계속 미인식으로 남던 문제)
            if (m == null || !m.accepted) {
                val c = matcher.matchConsumable(crop)
                if (c != null && c.accepted && (m == null || c.score >= m.score)) {
                    matches.add(c)
                    continue
                }
            }
            if (m != null) matches.add(m)
        }
        return ItemBenchScanResult(slots, matches)
    }

    // ------------------------------------------------------------------ v3.4 장착 아이템 3칸

    /**
     * v3.4: 우측 기물 정보창의 장착 슬롯 **1칸** 판독.
     *
     * 실기기 65278/65271/65273 의 빈 슬롯은 완전히 평평한 어두운 사각형(max RGB ≤ 31)이라
     * [looksLikeEquippedIcon] 밝기/채도 게이트에서 먼저 걸러 **빈 슬롯 오탐 0** 을 보장한다.
     * 아이콘이 있을 때만 템플릿 매칭(item/component)을 하고, `score ≥ 0.80` + 마진 통과분만 채택한다.
     */
    fun scanEquippedSlot(roi: RgbImage): IconMatch? {
        val bounds = equippedIconBounds(roi) ?: return null
        val crop = roi.crop(bounds[0], bounds[1], bounds[2], bounds[3])
        val m = matcher.matchItem(crop) ?: return null
        if (!m.accepted) return null
        if (m.score < EQUIPPED_MIN_SCORE) return null
        if (m.kind != IconKind.ITEM && m.kind != IconKind.COMPONENT) return null
        return m
    }

    /**
     * v3.4: 장착 슬롯 크롭에서 아이콘이 차지하는 **정사각형 영역**을 찾는다. (없으면 null = 빈 슬롯)
     *
     * 실기기 65278/65271/65273 빈 슬롯은 완전히 평평한 어두운 사각형(max RGB≤57 — 아래 통계 아이콘
     * 경계 제외)이라 [EQUIPPED_BRIGHT_MIN] 게이트에서 즉시 걸러진다.
     * 65299 올라프처럼 장착 아이템이 있으면 밝은 픽셀(max≥70)의 경계 상자를 정사각형으로 넓혀
     * 아이콘만 정확히 잘라 템플릿과 비교한다(패널 높이 차이로 슬롯 y 가 달라도 동작).
     */
    fun equippedIconBounds(roi: RgbImage): IntArray? {
        val w = roi.width
        val h = roi.height
        val n = w * h
        if (w < 8 || h < 8 || n == 0) return null
        // v3.6: 밝은 픽셀(max≥70)을 행 밴드로 나눈다.
        //  - 슬롯 ROI 를 아래로 확장(0.452~0.572)해 니코처럼 세로로 긴 정보창(아이콘 y 466~528)도 담는다.
        //  - 확장한 아래쪽에 붙어 있는 스탯 아이콘 줄(65299 등)은 20px 이상 떨어진 별도 밴드라
        //    "높이 24~84px 이면서 밝은 픽셀이 가장 많은 밴드"만 아이콘으로 고른다(오탐/점수 저하 방지).
        val bright = BooleanArray(n)
        var totalBright = 0
        for (i in 0 until n) {
            val p = roi.pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (maxOf(r, g, b) >= EQUIPPED_BRIGHT_MIN) {
                bright[i] = true
                totalBright++
            }
        }
        if (totalBright == 0) return null
        if (totalBright.toFloat() / n < EQUIPPED_MIN_BRIGHT_FRACTION) return null

        // 행 밴드(행별 밝은 픽셀 수 > 0, 2px 이하 간격 병합)
        val rowCount = IntArray(h)
        for (y in 0 until h) {
            val base = y * w
            var c = 0
            for (x in 0 until w) if (bright[base + x]) c++
            rowCount[y] = c
        }
        var bestBandTop = -1
        var bestBandBottom = -1
        var bestBandCount = -1
        var y = 0
        while (y < h) {
            if (rowCount[y] == 0) { y++; continue }
            var top = y
            var bottom = y
            var count = rowCount[y]
            y++
            while (y < h) {
                if (rowCount[y] > 0) {
                    bottom = y
                    count += rowCount[y]
                    y++
                } else {
                    // 2px 이하 빈 행은 같은 밴드로 병합
                    var gap = 0
                    while (y + gap < h && gap <= 2 && rowCount[y + gap] == 0) gap++
                    if (gap <= 2 && y + gap < h && rowCount[y + gap] > 0) {
                        y += gap
                    } else break
                }
            }
            val bh = bottom - top + 1
            if (bh in EQUIPPED_BAND_MIN_H..EQUIPPED_BAND_MAX_H && count > bestBandCount) {
                bestBandCount = count
                bestBandTop = top
                bestBandBottom = bottom
            }
        }
        if (bestBandTop < 0) return null

        var minX = w
        var maxX = -1
        var minY = bestBandBottom
        var maxY = bestBandTop
        for (yy in bestBandTop..bestBandBottom) {
            val base = yy * w
            for (x in 0 until w) {
                if (!bright[base + x]) continue
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (yy < minY) minY = yy
                if (yy > maxY) maxY = yy
            }
        }
        if (maxX < minX || maxY < minY) return null
        val bw = maxX - minX + 1
        val bh = maxY - minY + 1
        val side = maxOf(bw, bh) + EQUIPPED_CROP_PAD
        val cx = (minX + maxX) / 2
        val cy = (minY + maxY) / 2
        var x1 = cx - side / 2
        var y1 = cy - side / 2
        if (x1 < 0) x1 = 0
        if (y1 < 0) y1 = 0
        var x2 = x1 + side
        var y2 = y1 + side
        if (x2 > w) { x2 = w; x1 = maxOf(0, w - side) }
        if (y2 > h) { y2 = h; y1 = maxOf(0, h - side) }
        val cw = x2 - x1
        val ch = y2 - y1
        if (cw < 8 || ch < 8) return null
        return intArrayOf(x1, y1, cw, ch)
    }

    /** v3.4: 장착 슬롯 크롭에 아이콘이 보이는지(빈 어두운 슬롯 거르기). */
    fun looksLikeEquippedIcon(roi: RgbImage): Boolean = equippedIconBounds(roi) != null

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

    /** v3.2: 피해량 패널 배경(정상 21,32,34 / 모달에 가린 상태 19,25,25) 판별. */
    private fun isPanelTeal(argb: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val normal = abs(r - 21) <= 16 && abs(g - 32) <= 16 && abs(b - 34) <= 16
        val dimmed = abs(r - 19) <= 10 && abs(g - 25) <= 10 && abs(b - 26) <= 10
        return normal || dimmed
    }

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

        /** v3.2: 패널 헤더 게이트 임계값(헤더 밴드의 청록 배경 비율). */
        const val PANEL_HEADER_MIN_TEAL = 0.70f
        /** v3.2: v3.1 이하 왼쪽 열 크롭 호환용 임계값(헤더 밴드). */
        const val LEGACY_HEADER_MIN_TEAL = 0.55f
        /** v3.2: v3.1 이하 왼쪽 열 크롭 호환용 임계값(ROI 전체). */
        const val LEGACY_FULL_MIN_TEAL = 0.40f
        /** v3.2: 헤더 밴드 중 초상화 탐색에서 제외할 상단 비율. */
        const val HEADER_MASK_FRAC = 0.125f
        /** v3.2: 이 배율 미만이면 모달에 가려 어두워진 패널로 보고 내용 임계값을 낮춘다. */
        const val DIM_SCALE_THRESHOLD = 0.90f

        /** v3.4: 장착 슬롯 아이템 채택 최소 코사인 유사도(빈 슬롯/오탐 방지). */
        const val EQUIPPED_MIN_SCORE = 0.80f
        /** v3.4: 장착 아이콘 픽셀 기준 — 빈 슬롯(최대 57) 제외, 실제 아이콘(150+)만. */
        const val EQUIPPED_BRIGHT_MIN = 70
        /** v3.4(→v3.6 확장 ROI 에 맞춰 0.15→0.12): 아이콘 밝은 픽셀 최소 비율(빈 슬롯/노이즈 차단). */
        const val EQUIPPED_MIN_BRIGHT_FRACTION = 0.12f
        /** v3.4: 아이콘 경계 상자에 더하는 정사각형 여백(px). */
        const val EQUIPPED_CROP_PAD = 4
        /** v3.6: 장착 아이콘으로 인정할 밝은 행 밴드 높이 범위(px). 스탯 아이콘 줄(≈18px)은 제외. */
        const val EQUIPPED_BAND_MIN_H = 24
        const val EQUIPPED_BAND_MAX_H = 84
        /** v3.6: 피해량 창 초상화 크롭의 안쪽 여백 비율(기존 4.5% → 12%). */
        const val PORTRAIT_INSET_FRAC = 0.12f

        /** 챔피언 초상화 세로 변형(시작 비율, 높이 비율) — `build_icon_templates.py` 의 CHAMPION_VARIANTS 와 동일 순서. */
        val CHAMPION_VARIANTS: List<VariantSpec> = listOf(
            VariantSpec(0.0f, 0.62f),
            VariantSpec(0.18f, 0.62f),
            VariantSpec(0.30f, 0.62f),
        )
    }
}
