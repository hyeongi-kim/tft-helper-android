package com.tfthelper.guide

import com.tfthelper.vision.RoiNames
import com.tfthelper.vision.RoiProfile

/**
 * v3.5: 접힌 알약이 게임 인식 ROI 를 가리고 있는지 판정하는 순수 Kotlin 계산 (JVM 테스트 가능).
 *
 * 접힌 알약은 MediaProjection 캡처 화면 위에 떠 있으므로, 사용자가 알약을 잘못된 자리로 옮겨
 * 인식 ROI(예: 아이템 창·스테이지·피해량 창)를 덮으면 그 영역 OCR/아이콘 매칭이 알약 글자에 막혀
 * "데이터 연동"이 끊긴다. 이 가드가 가림을 감지해 알약 테두리·태그 경고를 띄우고,
 * [PillDodgePlanner.defaultSpot] (v3.4 바닥-중앙 스위트 스팟)으로 1탭 복귀할 근거를 준다.
 *
 * - 항상 쓰는 ROI(핵심 8종): stage_round · item_bench · damage_left · damage_right ·
 *   synergy_panel · unit_info_panel · gold_value · shop_cards
 * - 모달 ROI(모달이 떠 있을 때만): augment_cards · anvil_cards
 *   (v3.4 자동 비킴이 모달 중에는 왼쪽-아래로 피하지만, 사용자가 모달 중에 직접 드래그해 덮으면 경고한다)
 * - 1~2px 스침은 무시한다: 겹친 폭·높이가 각각 8px(2048×945 기준) 미만이거나 면적이 150px² 미만이면 안 침.
 * - `item_bench` 와 `synergy_panel` 은 같은 좌측 창 자리(아이템 탭/시너지 탭)에 박스가 겹쳐 있어
 *   둘 다 걸리면 아이템 창 하나로 표시한다. `damage_left`/`damage_right` 는 같은 "피해량 창" 라벨로 합친다.
 */
data class OverlapRect(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
) {
    val width: Float get() = (x2 - x1).coerceAtLeast(0f)
    val height: Float get() = (y2 - y1).coerceAtLeast(0f)
    val area: Float get() = width * height
    val isValid: Boolean get() = x2 > x1 && y2 > y1
}

enum class OverlapSeverity { NONE, WARN, DANGER }

/** 의미 있게 겹친 ROI 하나. 픽셀 수치는 2048×945 기준. */
data class RoiOverlapHit(
    val roiName: String,
    val labelKo: String,
    val overlapWidthPx: Float,
    val overlapHeightPx: Float,
    val overlapAreaPx: Float,
    val fractionOfPill: Float,
    val fractionOfRoi: Float,
)

data class OverlapReport(
    val hits: List<RoiOverlapHit>,
    val labelsKo: List<String>,
    val severity: OverlapSeverity,
    /** 예: `⚠ 아이템 창 가림` · 두 곳 이상이면 `⚠ 피해량 창·상점 가림`. 가림이 없으면 null. */
    val warningTextKo: String?,
) {
    val isClear: Boolean get() = hits.isEmpty()

    companion object {
        val CLEAR = OverlapReport(emptyList(), emptyList(), OverlapSeverity.NONE, null)
    }
}

object OverlayOverlapGuard {
    const val REFERENCE_WIDTH_PX = 2048f
    const val REFERENCE_HEIGHT_PX = 945f

    /** 이보다 얇은 스침(폭 또는 높이)은 무시한다 (2048×945 기준 8px). */
    const val MIN_OVERLAP_EDGE_PX = 8f

    /** 이보다 작은 면적은 무시한다 (2048×945 기준 150px²). */
    const val MIN_OVERLAP_AREA_PX = 150f

    /** 항상 쓰는 핵심 ROI — 알약이 여길 덮으면 인식 데이터가 끊긴다. */
    val ALWAYS_ON_ROIS: List<String> = listOf(
        RoiNames.STAGE_ROUND,
        RoiNames.ITEM_BENCH,
        RoiNames.DAMAGE_LEFT,
        RoiNames.DAMAGE_RIGHT,
        RoiNames.SYNERGY_PANEL,
        RoiNames.UNIT_INFO_PANEL,
        RoiNames.GOLD_VALUE,
        RoiNames.SHOP_CARDS,
    )

    /** 모달이 떠 있을 때만 의미 있는 ROI (v3.4 자동 비킴 대상). */
    val MODAL_ROIS: List<String> = listOf(
        RoiNames.AUGMENT_CARDS,
        RoiNames.ANVIL_CARDS,
    )

    val LABELS_KO: Map<String, String> = mapOf(
        RoiNames.STAGE_ROUND to "스테이지",
        RoiNames.ITEM_BENCH to "아이템 창",
        RoiNames.SYNERGY_PANEL to "시너지 창",
        RoiNames.DAMAGE_LEFT to "피해량 창",
        RoiNames.DAMAGE_RIGHT to "피해량 창",
        RoiNames.UNIT_INFO_PANEL to "기물 정보창",
        RoiNames.GOLD_VALUE to "골드",
        RoiNames.SHOP_CARDS to "상점",
        RoiNames.AUGMENT_CARDS to "증강 카드",
        RoiNames.ANVIL_CARDS to "모루 선택창",
    )

    /** 같은 자리에 겹쳐 있는 ROI 쌍 — 앞의 것(핵심)이 걸리면 뒤의 것은 같은 가림으로 접는다. */
    private val EXCLUSIVE_SECONDARY: Map<String, String> = mapOf(
        RoiNames.SYNERGY_PANEL to RoiNames.ITEM_BENCH,
    )

    /**
     * 오버레이 창의 픽셀 위치/크기(x, y, pillW, pillH)와 화면 크기를 정규화 [0..1] 사각형으로 바꾼다.
     * 화면 밖으로 넘치면 [0,1] 로 자른다. 0 이하 크기면 null.
     */
    fun normalizedPill(x: Int, y: Int, pillW: Int, pillH: Int, screenW: Int, screenH: Int): OverlapRect? {
        if (screenW <= 0 || screenH <= 0 || pillW <= 0 || pillH <= 0) return null
        val rect = OverlapRect(
            x1 = (x.toFloat() / screenW).coerceIn(0f, 1f),
            y1 = (y.toFloat() / screenH).coerceIn(0f, 1f),
            x2 = ((x + pillW).toFloat() / screenW).coerceIn(0f, 1f),
            y2 = ((y + pillH).toFloat() / screenH).coerceIn(0f, 1f),
        )
        return if (rect.isValid) rect else null
    }

    /** 활성 [RoiProfile] 의 ROI 박스로 가림을 판정한다. */
    fun check(pill: OverlapRect, profile: RoiProfile, includeModalRois: Boolean = false): OverlapReport {
        val names = if (includeModalRois) ALWAYS_ON_ROIS + MODAL_ROIS else ALWAYS_ON_ROIS
        val boxes = LinkedHashMap<String, OverlapRect>()
        for (name in names) {
            val box = profile.roi(name)?.box ?: continue
            boxes[name] = OverlapRect(box.left, box.top, box.right, box.bottom)
        }
        return check(pill, boxes)
    }

    /** 이름→정규화 사각형 맵으로 가림을 판정한다(순수 계산). */
    fun check(pill: OverlapRect, rois: Map<String, OverlapRect>): OverlapReport {
        if (!pill.isValid) return OverlapReport.CLEAR
        val pillAreaPx = pill.width * REFERENCE_WIDTH_PX * pill.height * REFERENCE_HEIGHT_PX
        val raw = ArrayList<RoiOverlapHit>()
        for ((name, roi) in rois) {
            if (!roi.isValid) continue
            val ovW = (minOf(pill.x2, roi.x2) - maxOf(pill.x1, roi.x1)).coerceAtLeast(0f)
            val ovH = (minOf(pill.y2, roi.y2) - maxOf(pill.y1, roi.y1)).coerceAtLeast(0f)
            if (ovW <= 0f || ovH <= 0f) continue
            val wPx = ovW * REFERENCE_WIDTH_PX
            val hPx = ovH * REFERENCE_HEIGHT_PX
            val areaPx = wPx * hPx
            if (wPx < MIN_OVERLAP_EDGE_PX || hPx < MIN_OVERLAP_EDGE_PX || areaPx < MIN_OVERLAP_AREA_PX) continue
            val roiAreaPx = roi.width * REFERENCE_WIDTH_PX * roi.height * REFERENCE_HEIGHT_PX
            raw.add(
                RoiOverlapHit(
                    roiName = name,
                    labelKo = LABELS_KO[name] ?: name,
                    overlapWidthPx = wPx,
                    overlapHeightPx = hPx,
                    overlapAreaPx = areaPx,
                    fractionOfPill = if (pillAreaPx > 0f) areaPx / pillAreaPx else 0f,
                    fractionOfRoi = if (roiAreaPx > 0f) areaPx / roiAreaPx else 0f,
                )
            )
        }
        val hitNames = raw.map { it.roiName }.toSet()
        val order = ALWAYS_ON_ROIS + MODAL_ROIS
        val hits = raw
            .filter { hit ->
                val primary = EXCLUSIVE_SECONDARY[hit.roiName]
                !(primary != null && hitNames.contains(primary))
            }
            .sortedBy { hit ->
                val idx = order.indexOf(hit.roiName)
                if (idx < 0) Int.MAX_VALUE else idx
            }
        val labels = hits.map { it.labelKo }.distinct()
        val severity = when {
            labels.isEmpty() -> OverlapSeverity.NONE
            labels.size >= 2 -> OverlapSeverity.DANGER
            else -> OverlapSeverity.WARN
        }
        return OverlapReport(
            hits = hits,
            labelsKo = labels,
            severity = severity,
            warningTextKo = warningTextFor(labels),
        )
    }

    /** `⚠ 아이템 창 가림` · 두 곳 이상이면 `⚠ 피해량 창·상점 가림` (세 곳 이상은 ` 외 N`). */
    fun warningTextFor(labelsKo: List<String>): String? {
        val distinct = labelsKo.distinct()
        if (distinct.isEmpty()) return null
        val head = distinct.take(2).joinToString("·")
        val more = if (distinct.size > 2) " 외 ${distinct.size - 2}" else ""
        return "⚠ $head$more 가림"
    }
}
