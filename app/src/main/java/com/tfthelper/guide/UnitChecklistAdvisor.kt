package com.tfthelper.guide

import com.tfthelper.item.ItemPriorityReport
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.PlayerState
import com.tfthelper.shop.UnitCopyStars

/**
 * v3.3: `추천` 탭 1위 카드와 접힌 알약에 바로 띄우는 **"지금 집어야 할 기물"** 체크리스트 결과.
 */
data class PickChecklist(
    /** 아직 없는 핵심 기물 (한글 이름, 우선순위 순) */
    val missingCoreKo: List<String>,
    /** 아직 없는 궁합(비핵심) 기물 */
    val missingFlexKo: List<String>,
    /** 이미 보유한 목표 덱 기물 */
    val ownedKo: List<String>,
    /** 임시 템 홀더 · 해금 징검다리 설명 */
    val holderBridgeKo: List<String>,
    /** 추천 탭 체크리스트 줄들 */
    val checklistLinesKo: List<String>,
    /** 1. 집기 / 2. 해금 / 3. 배치 한 줄씩 */
    val stepsLinesKo: List<String>,
    /** 접힌 알약용 짧은 줄 (예: "🎯 노릴 기물: 이블린·크산테 | 초밥: 여눈") */
    val pillLineKo: String?,
    /** 3. 배치에 쓸 미니 배치 요약 */
    val placementSummaryKo: String,
    /** 3. 배치 미니 그리드 */
    val positioning: PositioningGrid,
    /** v3.4: 보유 장수 배지가 붙은 보유 기물 줄(예: "키아나 2★ · 에코×2") */
    val ownedBadgesKo: List<String> = emptyList(),
    /** v3.4: 페어(2장 이상) 힌트 한 줄 — 없으면 null */
    val pairHintKo: String? = null,
)

/**
 * v3.3 "지금 집어야 할 기물" 체크리스트 + `1. 집기 → 2. 해금 → 3. 배치` 요약 카드.
 *
 * - 기물 보유 여부는 [PlayerState.units] (MetaMatcher 가 정규 별칭으로 해석한 canonical key) 를 기준으로 한다.
 * - 미보유 핵심은 **코스트 높은 핵심 기물 우선**으로 보여준다(지금 보드에 없으니 나중에 가장 중요한 카드부터).
 * - 템 홀더/해금 징검다리는 [TransitionReport]·[UnlockBridgeReport] 의 실제 계산 결과만 쓴다(지어내지 않음).
 */
class UnitChecklistAdvisor(private val guide: BuildGuide) {

    fun build(
        comp: CompDefinition,
        state: PlayerState,
        transition: TransitionReport?,
        unlock: UnlockBridgeReport?,
        @Suppress("UNUSED_PARAMETER") itemReport: ItemPriorityReport?,
        ownedCounts: Map<String, Int> = emptyMap(),
    ): PickChecklist {
        val ownedKeys = state.units.toSet()
        val nameOf: (String) -> String = { key -> guide.champion(key)?.nameKo ?: key }
        val costOf: (String) -> Int = { key -> guide.champion(key)?.cost ?: 0 }

        val core = comp.coreUnits.distinct()
        val all = comp.allUnits.distinct()
        val flex = all.filter { it !in core }

        val missingCore = core.filter { it !in ownedKeys }.sortedWith(compareByDescending<String> { costOf(it) }.thenBy { nameOf(it) })
        val missingFlex = flex.filter { it !in ownedKeys }.sortedWith(compareByDescending<String> { costOf(it) }.thenBy { nameOf(it) })
        val owned = all.filter { it in ownedKeys }.sortedWith(compareByDescending<String> { costOf(it) }.thenBy { nameOf(it) })

        // v3.4: 보유 장수/성급 배지 (한글 이름 또는 key 로 조회)
        fun countOf(key: String): Int {
            val nm = nameOf(key)
            return ownedCounts[nm] ?: ownedCounts[key] ?: 1
        }
        val ownedBadges = owned.map { key ->
            val nm = nameOf(key)
            UnitCopyStars.badgeKo(nm, countOf(key)) + " ✅"
        }
        // 리롤/페어 힌트: 목표 덱 기물 중 2장 이상 보유한 기물이 있으면 한 줄로 정직하게 알려준다
        val archetype = MetaMatcher.compArchetype(comp)
        val pairUnits = (core + flex).filter { countOf(it) >= 2 }
        val pairHint = if (pairUnits.isEmpty()) null else {
            val isReroll = archetype == "slowroll" || archetype == "hyperroll"
            val first = pairUnits.maxByOrNull { countOf(it) }!!
            val c = countOf(first)
            val badge = UnitCopyStars.badgeKo(nameOf(first), c)
            val next = UnitCopyStars.copiesToNextStar(c)
            val tail = when {
                next == null -> "3★ 완성"
                isReroll -> "리롤 덱 — ${if (c < 3) "2★(3장)" else "3★(9장)"}까지 ${next}장"
                else -> "${if (c < 3) "2★(3장)" else "3★(9장)"}까지 ${next}장"
            }
            "🧩 페어: $badge — $tail"
        }

        // 임시 템 홀더 / 해금 징검다리
        val holderBridge = ArrayList<String>()
        transition?.plans?.forEach { p ->
            val h = p.holder
            if (h != null && !p.targetOwned) {
                holderBridge.add("${h.nameKo}(${if (h.owned) "보유 홀더" else "홀더"}→${p.targetNameKo})")
            }
        }
        unlock?.entries?.forEach { e ->
            e.bridgeUnits.take(1).forEach { b ->
                holderBridge.add("${b.nameKo}(해금 징검다리)")
            }
        }
        val holderBridgeDistinct = holderBridge.distinct().take(3)

        // 미니 배치도 (목표 덱 기물 역할군 기반)
        val compInfos = (core + flex).mapNotNull { guide.champion(it) }.distinctBy { it.key }
        val positioning = PositioningGridBuilder.build(compInfos)

        // 체크리스트 본문
        val lines = ArrayList<String>()
        lines.add("🛒 노릴 기물 체크리스트")
        val missingAll = missingCore + missingFlex
        lines.add(
            if (missingAll.isEmpty()) "❌ 미보유: 없음 — 핵심 기물을 다 모았어요!"
            else "❌ 미보유: " + missingAll.take(5).map { nameOf(it) }.joinToString(" · ")
        )
        lines.add(
            if (owned.isEmpty()) "✅ 보유: 아직 없음 (기물 정보창을 탭하면 등록돼요)"
            else "✅ 보유: " + ownedBadges.take(5).joinToString(" · ")
        )
        if (holderBridgeDistinct.isNotEmpty()) {
            lines.add("🔁 임시/징검다리: " + holderBridgeDistinct.joinToString(" · "))
        }
        if (pairHint != null) lines.add(pairHint + " (장수는 정보창 탭·상점 구매·판매 기반 보수적 추정)")

        // 1. 집기
        val stepPick = if (missingCore.isNotEmpty()) {
            val names = missingCore.take(3).map { nameOf(it) }
            val flexPart = if (missingFlex.isNotEmpty()) " · 다음 " + missingFlex.take(2).joinToString("·") { nameOf(it) } else ""
            "1. 집기: " + names.joinToString("·") + flexPart
        } else if (missingFlex.isNotEmpty()) {
            "1. 집기: " + missingFlex.take(3).joinToString("·") { nameOf(it) }
        } else {
            "1. 집기: 핵심 기물 완성 — 2성·레벨 투자"
        }

        // 2. 해금
        val stepUnlock = buildUnlockStep(unlock)

        // 3. 배치
        val stepPlace = "3. 배치: ${positioning.summaryLineKo}"

        val steps = listOf(stepPick, stepUnlock, stepPlace)
        lines.add("")
        lines.addAll(steps)

        // v3.4: Line 2 는 순수 "노릴 기물"만 — 초밥은 Line 3([MiniHudFormatter])로 분리
        val pill = composePickLine(missingAll.map { nameOf(it) })

        return PickChecklist(
            missingCoreKo = missingCore.map(nameOf),
            missingFlexKo = missingFlex.map(nameOf),
            ownedKo = owned.map(nameOf),
            holderBridgeKo = holderBridgeDistinct,
            checklistLinesKo = lines,
            stepsLinesKo = steps,
            pillLineKo = pill,
            placementSummaryKo = positioning.summaryLineKo,
            positioning = positioning,
            ownedBadgesKo = ownedBadges,
            pairHintKo = pairHint,
        )
    }

    private fun buildUnlockStep(unlock: UnlockBridgeReport?): String {
        val entries = unlock?.entries ?: emptyList()
        if (entries.isEmpty()) return "2. 해금: 해금 기물 없음 — 바로 핵심 기물 모으기"
        val e = entries.firstOrNull { it.inCore } ?: entries.first()
        val cond = e.conditionLinesKo.firstOrNull()?.takeIf { it.isNotBlank() } ?: e.progressTextKo
        val shortCond = cond.replace(Regex("\\s+"), " ").trim().let { if (it.length > 30) it.take(29) + "…" else it }
        val bridges = e.bridgeUnits.take(2).joinToString("·") { it.nameKo }
        val base = when {
            e.achieved == true -> "2. 해금: ${e.unitNameKo} 달성! — ${e.unitNameKo} 넣기"
            bridges.isNotEmpty() -> "2. 해금: ${e.unitNameKo} ${e.statusKo} — $shortCond (저코: $bridges)"
            else -> "2. 해금: ${e.unitNameKo} ${e.statusKo} — $shortCond"
        }
        return base
    }

    /**
     * 접힌 알약 2번째 줄: `🎯 노릴 기물: 이블린·크산테·오로라 | 초밥: 여눈`
     * 길이 제한([MAX_PILL_CHARS]) 안에 들어오도록 이름 개수와 꼬리(초밥)를 조절해 **단어 경계에서** 줄인다.
     */
    fun composePickLine(missingNamesKo: List<String>): String? {
        if (missingNamesKo.isEmpty()) return "✅ 핵심 기물 완성 — 2성·레벨 투자"
        val prefix = "🎯 노릴 기물: "
        // 이름 3~1개까지 길이 안에 들어오는 첫 후보로 채택 — 단어 중간은 절대 자르지 않는다.
        for (take in listOf(3, 2, 1)) {
            val line = prefix + missingNamesKo.take(take).joinToString("·")
            if (line.length <= MAX_PILL_CHARS) return line
        }
        return prefix + missingNamesKo.first().take(10)
    }

    /** v3.3 호환 이름 — 이제 Line 2 용(초밥 꼬리 없음). */
    fun composePillLine(missingNamesKo: List<String>, @Suppress("UNUSED_PARAMETER") itemReport: ItemPriorityReport?): String? =
        composePickLine(missingNamesKo)

    companion object {
        /** 접힌 알약 2번째 줄 최대 글자 수(한글 10sp · 250dp 폭에서 중간 잘림 없이 들어가는 길이). */
        const val MAX_PILL_CHARS = 30
    }
}
