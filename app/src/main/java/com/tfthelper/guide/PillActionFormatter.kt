package com.tfthelper.guide

import com.tfthelper.augment.AugmentRerollPlan
import com.tfthelper.item.AnvilEvaluation
import com.tfthelper.item.AnvilVerdict
import com.tfthelper.item.ComponentAnvilPlan
import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.vision.DetectedGameState

/**
 * v3.2 → v3.3: 접힌 알약(배지) 두 번째 줄에 붙는 **"지금 뭘 집어야 할지" 1줄 액션** 포매터.
 *
 * 우선순위(현재 화면에서 가장 먼저 할 행동 — 사용자 요청 순서):
 *  1. 증강 3장 모달   → `✨ 증강: #3 후방 설계도 (리롤: #1·#2)`  (리롤 대상 없으면 `(리롤 아껴두기)`)
 *  2. 모루(유물/빛나는) → `🧰 모루: 금지된 우상` (+ 리롤 고려면 `· 🔄 리롤 고려`)
 *  3. 조각 모루 4지선다 → `🧰 모루: 허리띠` (조각은 짧은 이름)
 *  4. 상점 5칸        → `🛒 상점: 올라프·케넨` 또는 `🛒 패스`
 *  5. 기본(전투/준비)  → `🎯 노릴 기물: 이블린·크산테·오로라 | 초밥: 여눈` ([UnitChecklistAdvisor.pillLineKo])
 *     - 없으면 기존 [NextActionHint] 로 폴백
 *
 * v3.3 핵심: 기본 줄은 **단어 중간에서 잘리지 않도록** [UnitChecklistAdvisor.composePillLine] 이
 * 길이를 지켜 조립한다(65278 `템홀더: 럭스 → 이블...` 처럼 잘리던 문제).
 */
object PillActionFormatter {

    fun compose(
        state: DetectedGameState,
        augmentPlan: AugmentRerollPlan?,
        anvil: AnvilEvaluation?,
        componentAnvil: ComponentAnvilPlan?,
        shop: ShopPickPlan?,
        nextAction: String?,
        pickLine: String? = null,
    ): String? {
        if (state.augmentOffers.isNotEmpty() && augmentPlan != null && augmentPlan.slots.isNotEmpty()) {
            return augmentLine(augmentPlan)
        }
        if (anvil != null && anvil.choices.isNotEmpty()) {
            val top = anvil.choices.first()
            val tail = if (anvil.verdict == AnvilVerdict.CONSIDER_REROLL) " · 🔄 리롤 고려" else ""
            return "🧰 모루: ${top.nameKo}$tail"
        }
        val compPlan = componentAnvil
        if (compPlan != null && compPlan.pickNameKo != null) {
            return "🧰 모루: ${ItemPriorityAdvisor.shortKo(compPlan.pickNameKo)}"
        }
        if (shop != null && state.shopOffers.isNotEmpty()) {
            return shop.lineKo
        }
        if (!pickLine.isNullOrBlank()) return pickLine
        return nextAction?.takeIf { it.isNotBlank() }
    }

    private fun augmentLine(plan: AugmentRerollPlan): String {
        val best = plan.slots.firstOrNull { it.slot == plan.keepSlot }
            ?: plan.slots.maxByOrNull { it.rec.score }
            ?: plan.slots.first()
        val name = best.titleKo.takeIf { it.isNotBlank() }
            ?: best.rec.augment?.displayName?.takeIf { it.isNotBlank() }
            ?: best.rec.offeredText
        val reroll = plan.rerollSlots
        return if (reroll.isNotEmpty()) {
            "✨ 증강: #${best.slot} $name (리롤: ${reroll.joinToString("·") { "#$it" }})"
        } else {
            "✨ 증강: #${best.slot} $name (리롤 아껴두기)"
        }
    }
}
