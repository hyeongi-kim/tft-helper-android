package com.tfthelper.guide

import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.item.ItemPriorityReport

/**
 * v3.4: **지금 바로 조합 가능한 아이템**을 "누구에게 바로 끼우는지"까지 연결한다.
 *
 * 규칙(지어내지 않음 — [ItemPriorityReport]·[TransitionReport] 실제 계산만 사용):
 *  - 그 아이템의 최종 대상 기물이 **이미 보유** 중이면 → `🧪 쇼진의 창 → 룰루 (바로 장착)`
 *  - 아직 없으면 [TransitionReport] 의 홀더(가능하면 보유 홀더)에게 임시로 →
 *    `🧪 쇼진의 창 → 케넨 (임시 · 4-2 룰루 이관)`
 *  - 홀더 후보도 없으면 → `🧪 쇼진의 창 → 미보유 (최종 룰루)` 로 정직하게 표시.
 */
data class CraftableEquipPlan(
    val itemNameKo: String,
    val itemShortKo: String,
    /** 지금 당장 끼워야 할 기물(최종 기물이 소유면 최종 기물, 아니면 홀더/미보유). */
    val targetNameKo: String,
    /** 목표 최종 기물. */
    val finalUnitNameKo: String,
    val onFinal: Boolean,
    val onHolder: Boolean,
    val holderOwned: Boolean,
    val timingStageKo: String?,
    /** 펼친 카드/라인용: `🧪 쇼진의 창 → 케넨 (임시 · 4-2 룰루 이관)` */
    val lineKo: String,
    /** 미니 HUD용: `🧪 쇼진→케넨(임시)` / `🧪 쇼진→룰루(장착)` */
    val shortLineKo: String,
)

object CraftableEquipAdvisor {

    fun build(
        itemReport: ItemPriorityReport?,
        transition: TransitionReport?,
        ownedUnitKeys: Set<String> = emptySet(),
        ownedUnitNamesKo: Set<String> = emptySet(),
    ): List<CraftableEquipPlan> {
        if (itemReport == null) return emptyList()
        val out = ArrayList<CraftableEquipPlan>()
        for (t in itemReport.targets.filter { it.craftableNow }) {
            val tr = transition?.plans?.firstOrNull { it.targetUnitKey == t.unitKey }
            val finalName = tr?.targetNameKo?.takeIf { it.isNotBlank() } ?: t.unitNameKo
            val ownedFinal = tr?.targetOwned ?: (t.unitKey in ownedUnitKeys || finalName in ownedUnitNamesKo)
            val short = ItemPriorityAdvisor.shortItemKo(t.nameKo)
            val plan: CraftableEquipPlan = when {
                ownedFinal -> CraftableEquipPlan(
                    itemNameKo = t.nameKo,
                    itemShortKo = short,
                    targetNameKo = finalName,
                    finalUnitNameKo = finalName,
                    onFinal = true,
                    onHolder = false,
                    holderOwned = false,
                    timingStageKo = null,
                    lineKo = "🧪 ${t.nameKo} → $finalName (바로 장착)",
                    shortLineKo = "🧪 $short→$finalName(장착)",
                )
                tr?.holder != null -> {
                    val h = tr.holder
                    val stage = tr.timingStageKo.takeIf { it.isNotBlank() }
                    val stagePart = if (stage != null) " · $stage $finalName 이관" else " · $finalName 이관"
                    CraftableEquipPlan(
                        itemNameKo = t.nameKo,
                        itemShortKo = short,
                        targetNameKo = h.nameKo,
                        finalUnitNameKo = finalName,
                        onFinal = false,
                        onHolder = true,
                        holderOwned = h.owned,
                        timingStageKo = stage,
                        lineKo = "🧪 ${t.nameKo} → ${h.nameKo} (임시${if (h.owned) "·보유" else ""}$stagePart)",
                        shortLineKo = "🧪 $short→${h.nameKo}(임시)",
                    )
                }
                else -> CraftableEquipPlan(
                    itemNameKo = t.nameKo,
                    itemShortKo = short,
                    targetNameKo = finalName,
                    finalUnitNameKo = finalName,
                    onFinal = false,
                    onHolder = false,
                    holderOwned = false,
                    timingStageKo = null,
                    lineKo = "🧪 ${t.nameKo} → 아직 미보유 (최종 $finalName)",
                    shortLineKo = "🧪 $short→미보유",
                )
            }
            out.add(plan)
        }
        return out
    }

    /** 추천 탭 한 줄용: `🧪 조합 가능: 쇼진의 창 → 룰루 (바로 장착) · 수은 → 케넨 (임시 · 4-2 룰루 이관)` */
    fun composeLine(plans: List<CraftableEquipPlan>, maxChars: Int = 150): String? {
        if (plans.isEmpty()) return null
        val sb = StringBuilder("🧪 조합 가능: ")
        for ((i, p) in plans.withIndex()) {
            val piece = p.lineKo.removePrefix("🧪 ")
            if (i > 0 && sb.length + piece.length + 3 > maxChars) break
            if (i > 0) sb.append(" · ")
            sb.append(piece)
        }
        return sb.toString()
    }
}
