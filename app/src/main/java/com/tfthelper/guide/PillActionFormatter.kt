package com.tfthelper.guide

import com.tfthelper.augment.AugmentRerollPlan
import com.tfthelper.item.AnvilEvaluation
import com.tfthelper.item.AnvilVerdict
import com.tfthelper.item.ComponentAnvilPlan
import com.tfthelper.vision.DetectedGameState

/**
 * v3.2: 접힌 알약(배지) 두 번째 줄에 붙는 **"지금 뭘 집어야 할지" 1줄 액션** 포매터.
 *
 * 우선순위(현재 화면에서 가장 먼저 할 행동):
 *  1. 증강 3장 모달   → `✨ 증강: #1 [이름] (리롤: #3)`  (리롤 대상이 없으면 `(리롤 아껴두기)`)
 *  2. 모루(유물/빛나는) → `🧰 집기: [이름]` (+ 리롤 고려면 `· 🔄 리롤 고려`)
 *  3. 조각 모루 4지선다 → `🧰 집기: [이름]`
 *  4. 상점 5칸        → `🛒 집기: [이름·이름]` 또는 `🛒 패스`
 *  5. 기본(전투/준비)  → `초밥: [1순위 조각] | 템홀더: ... | 해금: ...` ([NextActionHint])
 */
object PillActionFormatter {

    fun compose(
        state: DetectedGameState,
        augmentPlan: AugmentRerollPlan?,
        anvil: AnvilEvaluation?,
        componentAnvil: ComponentAnvilPlan?,
        shop: ShopPickPlan?,
        nextAction: String?,
    ): String? {
        if (state.augmentOffers.isNotEmpty() && augmentPlan != null && augmentPlan.slots.isNotEmpty()) {
            return augmentLine(augmentPlan)
        }
        if (anvil != null && anvil.choices.isNotEmpty()) {
            val top = anvil.choices.first()
            val tail = if (anvil.verdict == AnvilVerdict.CONSIDER_REROLL) " · 🔄 리롤 고려" else ""
            return "🧰 집기: ${top.nameKo}$tail"
        }
        val compPlan = componentAnvil
        if (compPlan != null && compPlan.pickNameKo != null) {
            return compPlan.lineKo
        }
        if (shop != null && state.shopOffers.isNotEmpty()) {
            return shop.lineKo
        }
        return nextAction?.takeIf { it.isNotBlank() }
    }

    private fun augmentLine(plan: AugmentRerollPlan): String {
        val best = plan.slots.firstOrNull { it.slot == plan.keepSlot }
            ?: plan.slots.maxByOrNull { it.rec.score }
            ?: plan.slots.first()
        val name = best.rec.augment?.displayName?.takeIf { it.isNotBlank() } ?: best.rec.offeredText
        val reroll = plan.rerollSlots.firstOrNull()
        return if (reroll != null) {
            "✨ 증강: #${best.slot} $name (리롤: #$reroll)"
        } else {
            "✨ 증강: #${best.slot} $name (리롤 아껴두기)"
        }
    }
}
