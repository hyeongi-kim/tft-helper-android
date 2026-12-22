package com.tfthelper.guide

import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.item.ItemPriorityReport

/**
 * v3.4: 접힌 알약 **3줄 미니 HUD** 포매터.
 *
 * - Line 1: 티어 배지 · 점수 · 덱 이름 · 상태 칩(✅ 빈집 / ⚠ N명 / ⚠ 필수증강) — 뷰 4개로 조립(OverlayService)
 * - Line 2: 지금 할 행동 ([PillActionFormatter]) — 상점/모루/증강/노릴 기물
 * - Line 3: 항상 보이는 초압축 요약 (9sp muted) — [composeLine3]
 *     `🧪 쇼진→케넨(임시) | 초밥: 대검×2` 또는 `초밥: 대검×2 | 케넨[쇼진]→4-2(Lv.8) 룰루` 또는
 *     `초밥: 대검×3 · 해금: Lv.9` — 없는 항목은 빼고, 단어 중간은 절대 자르지 않는다.
 */
object MiniHudFormatter {

    /** Line 3 최대 글자 수(9sp · 290dp 폭에서 중간 잘림 없이 들어가는 길이). */
    const val MAX_LINE3_CHARS = 36

    /** Line 1 상태 칩: 필수 증강 미보유가 최우선(⚠ 필수증강), 없으면 기존 겹침 배지. */
    fun statusChip(missingRequiredAugment: Boolean, contestChip: String?): String? = when {
        missingRequiredAugment -> "⚠ 필수증강"
        !contestChip.isNullOrBlank() -> contestChip
        else -> null
    }

    /** `케넨[쇼진]→4-2(Lv.8) 룰루` — 홀더가 있을 때만(최종 캐리 미보유). */
    fun transitionCompact(plan: TransitionPlan?, withLevel: Boolean = true): String? {
        if (plan == null || plan.targetOwned) return null
        val h = plan.holder ?: return null
        val item = plan.holderTopItemKo?.takeIf { it.isNotBlank() }?.let { ItemPriorityAdvisor.shortItemKo(it) }
        val itemPart = if (item != null) "[$item]" else ""
        val timing = when {
            withLevel -> plan.timingShortKo
            else -> plan.timingStageKo
        }.takeIf { it.isNotBlank() } ?: plan.timingShortKo
        return "${h.nameKo}$itemPart→$timing ${plan.targetNameKo}"
    }

    /** `초밥: 대검×2` — 컴포넌트 1순위. */
    fun carouselSegment(item: ItemPriorityReport?): String? {
        val top = item?.componentRanks?.firstOrNull() ?: return null
        return "초밥: ${top.labelKo}"
    }

    /** `해금: Lv.9` (해금 기물이 없으면 null). */
    fun unlockSegment(unlock: UnlockBridgeReport?): String? {
        val entries = unlock?.entries ?: return null
        if (entries.isEmpty()) return null
        val e = entries.firstOrNull { it.inCore } ?: entries.first()
        return if (e.unlock.levelReq > 0) "해금: Lv.${e.unlock.levelReq}" else "해금: ${e.unitNameKo}"
    }

    /** `배치: 앞 에코·케넨 / 뒤 애쉬` — 아주 짧은 역할군 기반 배치. */
    fun placementSegment(grid: PositioningGrid?): String? {
        val rows = grid?.rows ?: return null
        if (rows.size < 4) return null
        val front = rows[0].filter { it.isNotBlank() }.take(2)
        val back = rows[3].filter { it.isNotBlank() }.take(1)
        if (front.isEmpty() && back.isEmpty()) return null
        val parts = ArrayList<String>()
        if (front.isNotEmpty()) parts.add("앞 " + front.joinToString("·"))
        if (back.isNotEmpty()) parts.add("뒤 " + back.joinToString("·"))
        return "배치: " + parts.joinToString(" / ")
    }

    /**
     * Line 3 조립.
     *
     * 우선순위(앞에 있을수록 먼저 노출): 지금 조합 가능 장착 → 초밥 → 홀더 이행 → 해금.
     * 길이 안에 안 들어오면 뒤 항목부터 떨어뜨리고, 홀더 줄은 `(Lv.x)` 를 뺀 짧은 형태를 한 번 더 시도한다.
     * 아무것도 없으면 배치 한 줄로 폴백. 단어 중간은 자르지 않는다.
     */
    fun composeLine3(
        item: ItemPriorityReport?,
        transition: TransitionReport?,
        unlock: UnlockBridgeReport?,
        positioning: PositioningGrid?,
        craftable: List<CraftableEquipPlan> = emptyList(),
        maxChars: Int = MAX_LINE3_CHARS,
    ): String? {
        val craftSeg = craftable.firstOrNull()?.shortLineKo
        val carouselSeg = carouselSegment(item)
        val mainPlan = transition?.mainPlan
        val transFull = transitionCompact(mainPlan, withLevel = true)
        val transShort = transitionCompact(mainPlan, withLevel = false)
        val unlockSeg = unlockSegment(unlock)

        // 조합 가능 장착이 이행 홀더와 같은 대상을 이미 말하면 중복 이행 줄은 생략
        val skipTransition = craftable.any { c ->
            val hName = mainPlan?.holder?.nameKo
            (c.onHolder && hName != null && c.targetNameKo == hName) ||
                (c.onFinal && mainPlan?.targetNameKo == c.finalUnitNameKo)
        }

        fun fit(segments: List<String?>): String? {
            val chosen = ArrayList<String>()
            var len = 0
            for (s in segments) {
                if (s.isNullOrBlank()) continue
                val add = if (chosen.isEmpty()) s.length else s.length + 3
                if (len + add <= maxChars) {
                    chosen.add(s)
                    len += add
                }
            }
            return if (chosen.isEmpty()) null else chosen.joinToString(" | ")
        }

        val primary = fit(listOf(craftSeg, carouselSeg, if (skipTransition) null else transFull, unlockSeg))
        if (primary != null) return primary

        // (Lv.x) 를 뺀 짧은 이행 줄로 한 번 더
        val secondary = fit(listOf(craftSeg, carouselSeg, if (skipTransition) null else transShort, unlockSeg))
        if (secondary != null) return secondary

        // 핵심 요약이 하나도 없으면 배치 한 줄
        return placementSegment(positioning)
    }
}
