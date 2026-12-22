package com.tfthelper.guide

import com.tfthelper.item.ItemPriorityReport

/**
 * 추천 탭 1위 덱 카드에 붙는 초압축 한 줄 다음 행동 힌트.
 *
 * 예: `초밥: 여눈 > 대검 | 템홀더: 케넨 → 세라핀 | 해금: 스미치 Lv.8/9·특성 6/9`
 */
object NextActionHint {

    fun compose(
        item: ItemPriorityReport?,
        transition: TransitionReport?,
        unlock: UnlockBridgeReport?,
    ): String {
        val parts = ArrayList<String>()
        item?.carouselShortKo?.let { parts.add(it) }
        transition?.shortKo?.let { parts.add(it) }
        unlock?.topSummaryKo?.let { parts.add("해금: $it") }
        return parts.joinToString(" | ")
    }
}
