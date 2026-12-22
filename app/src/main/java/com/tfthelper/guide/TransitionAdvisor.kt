package com.tfthelper.guide

import com.tfthelper.item.CarryArchetype
import com.tfthelper.item.CarryGroup
import com.tfthelper.item.CarryRole
import com.tfthelper.item.ItemPriorityReport
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.PlayerState
import java.util.Locale

/** 하위 캐리(아이템 홀더) 후보 한 명. */
data class HolderPick(
    val unitKey: String,
    val nameKo: String,
    val cost: Int,
    val owned: Boolean,
    val inComp: Boolean,
    val sharedTraitsBoardKo: List<String>,
    val sharedTraitsCompKo: List<String>,
    val score: Int,
    val reasonKo: String,
)

/** 캐리 하나에 대한 하위 캐리 → 최종 캐리 이행 플랜. */
data class TransitionPlan(
    val role: CarryRole,
    val roleLabelKo: String,
    val targetUnitKey: String,
    val targetNameKo: String,
    val targetCost: Int,
    val targetOwned: Boolean,
    val targetUnlockable: Boolean,
    val archetype: CarryArchetype,
    val profileKo: String,
    val profileReasonKo: String,
    val holder: HolderPick?,
    val alternatives: List<HolderPick>,
    val holderKindKo: String,
    val timingKo: String,
    val swapKo: String,
    val headlineKo: String,
    /** v3.4: 홀더가 임시로 착용할 아이템(우선순위: 지금 조합 가능 → 보유 → 나머지 목표템, 최대 3개). */
    val holderItemsKo: List<String> = emptyList(),
    /** v3.4: 컴팩트 줄에 쓸 1순위 아이템 이름(가능하면 지금 조합 가능/보유). */
    val holderTopItemKo: String? = null,
    /** v3.4: 짧은 타이밍 표기 — "4-2(Lv.8)" / "3-2(Lv.6)" / "3-1(Lv.5)". */
    val timingShortKo: String = "",
    /** v3.4: 타이밍 스테이지 — "4-2". */
    val timingStageKo: String = "",
    /** v3.4: 펼친 카드용 타이밍 문장 — "4-2 / Lv.8 롤다운에서 룰루 확보 즉시 판매 후 이관". */
    val timingDetailKo: String = "",
)

data class TransitionReport(
    val plans: List<TransitionPlan>,
    val disclaimerKo: String,
) {
    val mainPlan: TransitionPlan? get() = plans.firstOrNull()

    /** 예: "템홀더: 케넨 → 케일". */
    val shortKo: String?
        get() {
            val p = mainPlan ?: return null
            val h = p.holder ?: return null
            return "템홀더: ${h.nameKo} → ${p.targetNameKo}"
        }
}

/**
 * v3.1 하위 캐리(템 홀더) → 최종 캐리 이행 추천기.
 *
 * 규칙 기반 추천이다(Riot 매치 승률 통계 아님):
 *  - 최종 캐리의 목표 아이템 능력치로 프로필(물리/공속 · 마법/마나 · 전사/브루저 · 탱커)을 추정
 *  - 1~3코스트 기물 중 같은 프로필이면서 **현재 보유 보드** 또는 **목표 덱**과 특성을 공유하는 기물을 찾고
 *    현재 보유 기물에게 가장 높은 점수(+1000)를 준다.
 *  - 낮은 아키타입(리롤/패스트8/표준)에 맞춰 "언제 넘기는지" 타이밍을 제시한다.
 */
class TransitionAdvisor(private val guide: BuildGuide) {

    fun build(
        comp: CompDefinition,
        report: ItemPriorityReport,
        state: PlayerState,
        stateTraits: List<String> = emptyList(),
    ): TransitionReport {
        val boardUnits = resolveUnits(state.units)
        val boardTraits = LinkedHashSet<String>()
        for (u in boardUnits) guide.champion(u)?.traits?.let { boardTraits.addAll(it) }
        // OCR 시너지 패널에서 읽은 특성도 보드 특성으로 보강
        for (t in stateTraits) resolveTraitKey(t)?.let { boardTraits.add(it) }

        val compUnits = (comp.allUnits + comp.coreUnits).distinct()
        val compTraits = LinkedHashSet<String>()
        for (u in compUnits) guide.champion(u)?.traits?.let { compTraits.addAll(it) }

        val archetypeKey = MetaMatcher.compArchetype(comp)
        val targets = ArrayList<CarryGroup>()
        report.mainCarry?.let { targets.add(it) }
        report.tank?.let { targets.add(it) }
        if (targets.isEmpty()) report.carries.take(1).forEach { targets.add(it) }

        val plans = targets.map { group ->
            buildPlan(group, compUnits, boardUnits, boardTraits, compTraits, archetypeKey, report)
        }
        return TransitionReport(plans, DISCLAIMER_KO)
    }

    private fun buildPlan(
        group: CarryGroup,
        compUnits: List<String>,
        boardUnits: Set<String>,
        boardTraits: Set<String>,
        compTraits: Set<String>,
        archetypeKey: String,
        report: ItemPriorityReport? = null,
    ): TransitionPlan {
        val targetChamp = guide.champion(group.unitKey)
        val targetName = targetChamp?.nameKo ?: group.unitNameKo
        val targetOwned = group.unitKey in boardUnits
        val targetUnlockable = targetChamp?.isUnlock == true || guide.unlock(group.unitKey) != null
        val profileReason = if (group.itemNamesKo.isNotEmpty()) {
            "목표 아이템 ${group.itemNamesKo.joinToString(", ")} 능력치 기준 — ${group.archetype.labelKo}"
        } else {
            "챔피언 역할군 기준 — ${group.archetype.labelKo}"
        }

        val holder: HolderPick?
        val alternatives: List<HolderPick>
        val holderKind: String
        if (targetOwned) {
            holder = null
            alternatives = emptyList()
            holderKind = "최종 캐리 직접"
        } else {
            val candidates = rankHolders(group, compUnits, boardUnits, boardTraits, compTraits)
            holder = candidates.firstOrNull()
            alternatives = candidates.drop(1).take(2)
            holderKind = when {
                holder == null -> "후보 없음"
                holder.owned -> "현재 보유 기물"
                else -> "추천 저코 기물"
            }
        }

        val timing = timingKo(archetypeKey, group.archetype, group.role)
        // v3.4: 홀더 임시 착용 아이템 — 지금 조합 가능한 목표템 → 보유 → 나머지 순
        val groupTargets = report?.targets.orEmpty()
            .filter { it.unitKey == group.unitKey }
            .sortedBy { it.slotIndex }
        val orderedItems = ArrayList<String>()
        groupTargets.filter { it.craftableNow }.forEach { orderedItems.add(it.nameKo) }
        groupTargets.filter { it.held }.forEach { orderedItems.add(it.nameKo) }
        groupTargets.filter { !it.held && !it.craftableNow }.forEach { orderedItems.add(it.nameKo) }
        if (orderedItems.isEmpty()) orderedItems.addAll(group.itemNamesKo)
        val holderItems = orderedItems.distinct().take(3)
        val holderTopItem = holderItems.firstOrNull()
        val (timingShort, timingStage, timingDetail) = timingCompact(archetypeKey, targetName)
        val swap = when {
            targetOwned -> "이미 보드에 있음 — 바로 ${targetName}에게 템을 몰아주면 됩니다."
            holder == null -> "후보 홀더 없음 — 리롤/상점에서 ${group.archetype.labelKo} 1~3코 기물을 확보하세요."
            else -> swapSummary(holder, targetChamp, targetName)
        }

        val headline = when {
            targetOwned -> "${group.roleLabelKo} $targetName 이미 보유 — 바로 템 몰아주기"
            holder != null -> "${group.roleLabelKo} ${holder.nameKo}(${holder.cost}코) → $targetName(${group.cost}코) : ${timing}"
            else -> "${group.roleLabelKo} $targetName — 홀더 후보 없음"
        }
        return TransitionPlan(
            role = group.role,
            roleLabelKo = group.roleLabelKo,
            targetUnitKey = group.unitKey,
            targetNameKo = targetName,
            targetCost = group.cost,
            targetOwned = targetOwned,
            targetUnlockable = targetUnlockable,
            archetype = group.archetype,
            profileKo = group.archetype.labelKo,
            profileReasonKo = profileReason,
            holder = holder,
            alternatives = alternatives,
            holderKindKo = holderKind,
            timingKo = timing,
            swapKo = swap,
            headlineKo = headline,
            holderItemsKo = holderItems,
            holderTopItemKo = holderTopItem,
            timingShortKo = timingShort,
            timingStageKo = timingStage,
            timingDetailKo = timingDetail,
        )
    }

    /**
     * v3.4: 아키타입별 실제 레벨 플랜(build_guides_19_2.json level_plans) 기준 타이밍.
     *  - slowroll : 3-2 / Lv.6 리롤 구간
     *  - hyperroll: 3-1 / Lv.5 저코 리롤 구간
     *  - fast8    : 4-2 / Lv.8 롤다운 (5코스트 캐리는 5-3 / Lv.9 레전드리 구간까지)
     *  - standard : 4-2 / Lv.8
     */
    private fun timingCompact(archetypeKey: String, targetName: String): Triple<String, String, String> {
        val stage: String
        val lv: Int
        val detail: String
        when (archetypeKey) {
            "slowroll" -> {
                stage = "3-2"; lv = 6
                detail = "3-2 / Lv.6 리롤 중 ${targetName} 확보 즉시 판매 후 이관"
            }
            "hyperroll" -> {
                stage = "3-1"; lv = 5
                detail = "3-1 / Lv.5 저코 리롤 중 ${targetName} 3성 완성 즉시 판매 후 이관"
            }
            "fast8" -> {
                stage = "4-2"; lv = 8
                detail = "4-2 / Lv.8 롤다운에서 ${targetName} 확보 즉시 판매 후 이관"
            }
            else -> {
                stage = "4-2"; lv = 8
                detail = "4-2 / Lv.8에서 ${targetName} 확보 즉시 판매 후 이관"
            }
        }
        return Triple("$stage(Lv.$lv)", stage, detail)
    }

    private fun rankHolders(
        group: CarryGroup,
        compUnits: List<String>,
        boardUnits: Set<String>,
        boardTraits: Set<String>,
        compTraits: Set<String>,
    ): List<HolderPick> {
        val picks = ArrayList<HolderPick>()
        for (champ in guide.data.champions.values) {
            if (champ.key == group.unitKey) continue
            if (champ.cost !in 1..3) continue
            if (!profileMatches(champ, group.archetype)) continue
            val owned = champ.key in boardUnits
            val inComp = champ.key in compUnits
            val sharedBoard = champ.traits.filter { it in boardTraits }
            val sharedComp = champ.traits.filter { it in compTraits }
            val sharedBoardKo = sharedBoard.map { guide.traitNameKo(it) }
            val sharedCompKo = sharedComp.map { guide.traitNameKo(it) }

            var score = 0
            if (owned) score += 1000
            if (inComp) score += 300
            score += sharedBoard.size * 25
            score += sharedComp.size * 15
            score += (4 - champ.cost) * 4
            if (champ.isUnlock || guide.unlock(champ.key) != null) score -= 200

            val reasons = ArrayList<String>()
            if (owned) reasons.add("현재 보유") else reasons.add("미보유 추천")
            if (inComp) reasons.add("목표 덱 기물")
            if (sharedBoardKo.isNotEmpty()) reasons.add("보드 공유 특성: ${sharedBoardKo.joinToString("/")}")
            if (sharedCompKo.isNotEmpty()) reasons.add("목표 덱 공유 특성: ${sharedCompKo.joinToString("/")}")
            reasons.add("${champ.cost}코 ${group.archetype.labelKo} 프로필")
            picks.add(
                HolderPick(
                    unitKey = champ.key,
                    nameKo = champ.nameKo,
                    cost = champ.cost,
                    owned = owned,
                    inComp = inComp,
                    sharedTraitsBoardKo = sharedBoardKo,
                    sharedTraitsCompKo = sharedCompKo,
                    score = score,
                    reasonKo = reasons.joinToString(" · "),
                )
            )
        }
        return picks.sortedWith(
            compareByDescending<HolderPick> { it.score }
                .thenBy { it.cost }
                .thenBy { it.nameKo }
        )
    }

    /** 보유 여부와 무관하게 "추천 저코 기물" 후보만 보고 싶을 때(테스트/디버그). */
    fun profileMatches(champ: ChampionInfo, archetype: CarryArchetype): Boolean {
        val role = champ.role.lowercase(Locale.ROOT)
        return when (archetype) {
            CarryArchetype.AD_AS -> !champ.isTank && champ.damageType == "ad"
            CarryArchetype.AP_MANA -> !champ.isTank && champ.damageType == "ap"
            CarryArchetype.BRUISER_FIGHTER -> !champ.isTank && role.endsWith("fighter")
            CarryArchetype.TANK -> champ.isTank
        }
    }

    private fun timingKo(archetypeKey: String, carryArchetype: CarryArchetype, role: CarryRole): String {
        val base = when (archetypeKey) {
            "slowroll" -> "3-2(6렙) 리롤 중 홀더 2성으로 버티다 핵심 기물 3성 완성 시 교체"
            "hyperroll" -> "2-1~3-1 저코 리롤 완료(핵심 3성) 직후 교체"
            "fast8" -> "4-1까지 홀더로 버티고 4-2 8렙 롤다운에서 최종 캐리 확보 즉시 교체"
            else -> "3-2(6렙)까지 홀더 → 4-2(8렙) 최종 캐리 확보 후 교체"
        }
        return if (role == CarryRole.TANK && carryArchetype == CarryArchetype.TANK) {
            "방어템은 $base · 최종 탱커 확보 전까지 홀더가 방어템 몰아받음"
        } else base
    }

    private fun swapSummary(holder: HolderPick, targetChamp: ChampionInfo?, targetName: String): String {
        val holderChamp = guide.champion(holder.unitKey)
        val holderTraits = holderChamp?.traits ?: emptyList()
        val targetTraits = targetChamp?.traits ?: emptyList()
        if (holder.inComp && holderTraits.isNotEmpty()) {
            return "같은 목표 덱 기물(보드 교체 불필요) — ${holder.nameKo}에서 $targetName 로 템만 넘기면 됩니다."
        }
        val shared = holderTraits.filter { it in targetTraits }
        val lost = holderTraits.filter { it !in targetTraits }
        val gained = targetTraits.filter { it !in holderTraits }
        val parts = ArrayList<String>()
        parts.add("${holder.nameKo} → $targetName 교체")
        if (shared.isNotEmpty()) parts.add("유지 특성: ${shared.joinToString("/") { guide.traitNameKo(it) }}")
        if (lost.isNotEmpty()) parts.add("빠지는 특성: ${lost.joinToString("/") { guide.traitNameKo(it) }}")
        if (gained.isNotEmpty()) parts.add("얻는 특성: ${gained.joinToString("/") { guide.traitNameKo(it) }}")
        return parts.joinToString(" · ")
    }

    private fun resolveUnits(rawUnits: List<String>): Set<String> {
        val out = LinkedHashSet<String>()
        for (raw in rawUnits) {
            for (part in raw.split(',')) {
                val token = part.trim()
                if (token.isEmpty()) continue
                resolveUnitKey(token)?.let { out.add(it) }
            }
        }
        return out
    }

    private fun resolveUnitKey(raw: String): String? {
        if (guide.data.champions.containsKey(raw)) return raw
        val norm = BuildGuide.normalize(raw)
        if (norm.isEmpty()) return null
        for ((key, champ) in guide.data.champions) {
            if (BuildGuide.normalize(key) == norm || BuildGuide.normalize(champ.nameKo) == norm) return key
        }
        return null
    }

    private fun resolveTraitKey(raw: String): String? {
        if (guide.data.traits.containsKey(raw)) return raw
        val norm = BuildGuide.normalize(raw)
        if (norm.isEmpty()) return null
        for ((key, trait) in guide.data.traits) {
            if (BuildGuide.normalize(key) == norm || BuildGuide.normalize(trait.nameKo) == norm) return key
        }
        return null
    }

    companion object {
        const val DISCLAIMER_KO =
            "하위 캐리(템 홀더) 추천은 보유 기물·특성·코스트·아이템 프로필 기반 규칙 추천이며 Riot 승률 통계가 아닙니다."
    }
}
