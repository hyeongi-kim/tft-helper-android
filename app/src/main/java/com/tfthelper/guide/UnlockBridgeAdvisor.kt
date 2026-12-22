package com.tfthelper.guide

import com.tfthelper.contest.ExternalCompStat
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.PlayerState
import java.util.Locale

/** 해금 징검다리로 추천하는 저코 기물 하나. */
data class BridgeUnit(
    val unitKey: String,
    val nameKo: String,
    val cost: Int,
    val gainKo: String,
)

/** 해금 기물 하나의 달성 상태 + 징검다리. */
data class UnlockCheck(
    val unlock: UnlockInfo,
    val unitNameKo: String,
    val inCore: Boolean,
    val statusKo: String,
    val achieved: Boolean?,
    val measurable: Boolean,
    val progressTextKo: String,
    val conditionLinesKo: List<String>,
    val bridgeUnits: List<BridgeUnit>,
    val summaryPartsKo: List<String>,
)

data class UnlockBridgeReport(
    val entries: List<UnlockCheck>,
    val externalStatLineKo: String?,
    val topSummaryKo: String?,
    val disclaimerKo: String,
)

/**
 * v3.1 상위 해금 기물 징검다리 루트.
 *
 * - 🔒 해금 조건 원문은 `assets/build_guides_19_2.json` 의 **실제 32개** `unlocks[]`
 *   (lolchess championRefs[].unlock)를 그대로 쓴다. 지어낸 조건 없음.
 * - 조건 중 프로그램으로 잴 수 있는 것만 진행도를 계산한다:
 *     · 레벨 요구(`level_req` / "N레벨")
 *     · "서로 다른 X 또는 Y 챔피언 N명" (보드 보유 기물 기준)
 *     · "… 별 레벨 총합 N" (성급 OCR 미지원 → 보유 기물 수 기준 최소값으로 정직하게 표시)
 *     · "고유 특성이 아닌 특성 N개 이상 활성화" (보드 기물의 실제 특성 임계값으로 계산)
 *     · "X를 배치한 상태로 …" (X 보유 여부)
 *     · "Y가 활성화된 상태로 …" (Y 특성 활성 여부)
 *   나머지(스킬 사용 횟수·킬·골드·블링 등 진행형 카운터)는 자동 측정이 불가능하므로
 *   **원문 조건을 그대로 보여주고 "직접 확인"으로 표시**한다.
 */
class UnlockBridgeAdvisor(private val guide: BuildGuide) {

    fun build(
        comp: CompDefinition,
        state: PlayerState,
        stateTraits: List<String> = emptyList(),
        external: ExternalCompStat? = null,
    ): UnlockBridgeReport {
        val units = resolveUnits(state.units)
        val activeTraits = activeTraitsOf(units) + stateTraits.mapNotNull { resolveTraitKey(it) }
        val activeNonUnique = activeTraits.filter { isNonUniqueTrait(it) }.toSet()

        val unlockUnits = (comp.coreUnits + comp.allUnits).distinct().filter { guide.unlock(it) != null }
        val entries = unlockUnits.map { key ->
            val info = guide.unlock(key)!!
            analyzeUnlock(
                unlock = info,
                inCore = key in comp.coreUnits,
                state = state,
                units = units,
                activeTraits = activeTraits,
                activeNonUnique = activeNonUnique,
                comp = comp,
            )
        }

        val top = entries.sortedWith(
            compareBy<UnlockCheck> { if (it.inCore) 0 else 1 }.thenByDescending { it.unlock.cost }.thenBy { it.unlock.nameKo }
        ).firstOrNull()
        val topSummary = top?.let { e ->
            val parts = e.summaryPartsKo.take(2)
            if (parts.isEmpty()) null else "${e.unlock.nameKo} ${parts.joinToString("·")}"
        }
        val lines = ArrayList<String>()
        if (external != null) lines.add(external.metricsLine())
        return UnlockBridgeReport(
            entries = entries,
            externalStatLineKo = lines.firstOrNull(),
            topSummaryKo = topSummary,
            disclaimerKo = DISCLAIMER_KO,
        )
    }

    // -------------------------------------------------------------------------
    // 개별 해금 분석
    // -------------------------------------------------------------------------

    private fun analyzeUnlock(
        unlock: UnlockInfo,
        inCore: Boolean,
        state: PlayerState,
        units: Set<String>,
        activeTraits: Set<String>,
        activeNonUnique: Set<String>,
        comp: CompDefinition,
    ): UnlockCheck {
        val text = unlock.requirementKo
        val conditions = ArrayList<String>()       // 사람용 조건 줄
        val summaryParts = ArrayList<String>()      // 한 줄 축약용
        val bridges = ArrayList<BridgeUnit>()
        var anyMeasurable = false
        var allMetSoFar = true
        var anyProgress = false

        // 원문에서 자동 측정한 부분을 지워 나가면서, 남는 문구가 있으면 '자동 측정 불가 조건 있음'으로 정직하게 남긴다.
        var residual: String = text
        fun consume(pattern: Regex): MatchResult? {
            val m = pattern.find(residual) ?: return null
            residual = residual.replace(m.value, " ")
            return m
        }

        // 0) 레벨 요구: level_req 필드 우선, 없으면 원문의 "N레벨"(예: "8레벨 이상일 때")에서 추출
        val levelFromText = Regex("(\\d+)\\s*레벨").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val levelReq = maxOf(unlock.levelReq, levelFromText)
        if (levelReq > 0) {
            residual = Regex("(?:\\+?\\s*요구\\s*사항:\\s*)?\\d+\\s*레벨(?:\\s*이상)?(?:\\s*일\\s*때)?").replace(residual, " ")
        }
        if (levelReq > 0) {
            anyMeasurable = true
            val cur = state.level
            val met = cur != null && cur >= levelReq
            if (cur == null) {
                conditions.add("레벨: Lv.$levelReq 필요 — 현재 레벨 미인식")
                summaryParts.add("Lv.?/$levelReq")
                allMetSoFar = false
            } else {
                conditions.add("레벨: ${if (met) "달성" else "미달"} (Lv.$cur / Lv.$levelReq 필요)")
                summaryParts.add("Lv.$cur/$levelReq")
                if (!met) allMetSoFar = false
                if (cur > 0 && cur < levelReq) anyProgress = true
                if (met) anyProgress = true
            }
        }

        // 2) "고유 특성이 아닌 특성 N개 이상 활성화"
        val nonUniqueMatch = consume(Regex("고유 특성이 아닌 특성\\s*(\\d+)\\s*개 이상(?:\\s*활성화)?"))
        if (nonUniqueMatch != null) {
            anyMeasurable = true
            val target = nonUniqueMatch.groupValues[1].toIntOrNull() ?: 0
            val cur = activeNonUnique.size
            val met = cur >= target
            val activeNames = activeNonUnique.map { guide.traitNameKo(it) }.sorted()
            conditions.add(
                "비고유 특성 활성화: $cur/${target}개 ${if (met) "달성" else "부족"}" +
                    if (activeNames.isNotEmpty()) " (활성: ${activeNames.joinToString(", ")})" else ""
            )
            summaryParts.add("특성 $cur/$target")
            if (!met) allMetSoFar = false
            if (cur > 0) anyProgress = true
            if (!met) {
                bridges.addAll(suggestNonUniqueTraitBridges(units, activeNonUnique, comp, target))
            }
        }

        // 3) "서로 다른 <특성들> (챔피언|유닛) N명" / "… 별 레벨 총합 N"
        val starSumMatch = consume(Regex("서로 다른\\s+(.+?)\\s+(?:챔피언|유닛)\\s*별 레벨 총합\\s*(\\d+)"))
        val distinctMatch = if (starSumMatch == null) {
            consume(Regex("서로 다른\\s+(.+?)\\s+(?:챔피언|유닛)\\s*(\\d+)\\s*명"))
        } else null
        if (starSumMatch != null || distinctMatch != null) {
            anyMeasurable = true
            val traitsPart = (starSumMatch ?: distinctMatch)!!.groupValues[1]
            val target = (starSumMatch ?: distinctMatch)!!.groupValues[2].toIntOrNull() ?: 0
            val traitTerms = resolveTraitTerms(traitsPart)
            val traitKeys = traitTerms.mapNotNull { it.second }.toSet()
            val unresolved = traitTerms.filter { it.second == null }.map { it.first }

            val matchingChamps = guide.data.champions.values.filter { c ->
                c.traits.any { it in traitKeys }
            }
            val owned = matchingChamps.filter { it.key in units }
            if (starSumMatch != null) {
                val minSum = owned.size
                val met = minSum >= target
                conditions.add(
                    "서로 다른 ${traitsPart.trim()} 별 레벨 총합: $minSum/$target " +
                        "(보유 ${owned.size}명 · 성급 미인식이라 최소 1성 합계 기준) ${if (met) "달성" else "부족"}"
                )
                summaryParts.add("별합≥$minSum/$target")
                if (!met) allMetSoFar = false
                if (owned.isNotEmpty()) anyProgress = true
            } else {
                val met = owned.size >= target
                val ownedNames = owned.map { it.nameKo }.joinToString(", ")
                conditions.add(
                    "서로 다른 ${traitsPart.trim()} 챔피언: ${owned.size}/${target}명 ${if (met) "달성" else "부족"}" +
                        if (owned.isNotEmpty()) " (보유: $ownedNames)" else ""
                )
                summaryParts.add("기물 ${owned.size}/$target")
                if (!met) allMetSoFar = false
                if (owned.isNotEmpty()) anyProgress = true
            }
            if (unresolved.isNotEmpty()) {
                conditions.add("특성 해석 실패(원문 기준 확인 필요): ${unresolved.joinToString(", ")}")
            }
            if (owned.size < target) {
                bridges.addAll(suggestTraitBridges(traitKeys, units, comp, target - owned.size))
            }
        }

        // 4) "X를 배치한 상태로/하고" — 보드에 X 보유 여부
        consume(Regex("([가-힣A-Za-z0-9 ]+?)(?:를|을)\\s*배치(?:한 상태로|하고)"))?.let { m ->
            val rawName = m.groupValues[1].trim().split(" ").lastOrNull() ?: m.groupValues[1].trim()
            val champKey = resolveChampionKey(rawName)
            if (champKey != null) {
                anyMeasurable = true
                val held = champKey in units
                val name = guide.champion(champKey)?.nameKo ?: rawName
                conditions.add("배치 필요: $name — ${if (held) "보드에 있음" else "보드에 없음"}")
                summaryParts.add("$name ${if (held) "O" else "X"}")
                if (!held) allMetSoFar = false else anyProgress = true
                if (!held) {
                    guide.champion(champKey)?.let { c ->
                        bridges.add(BridgeUnit(c.key, c.nameKo, c.cost, "배치 시 조건 진행 (${c.cost}코)"))
                    }
                }
            }
        }

        // 5) "2성 X 또는 Y" — 보유 여부(성급 자체는 OCR 미지원)
        consume(Regex("2성\\s*(.+?)\\s*또는\\s*(.+)"))?.let { m ->
            val a = resolveChampionKey(m.groupValues[1].trim())
            val b = resolveChampionKey(m.groupValues[2].trim())
            val keys = listOfNotNull(a, b)
            if (keys.isNotEmpty()) {
                anyMeasurable = true
                val held = keys.filter { it in units }
                val names = keys.joinToString(" 또는 ") { guide.champion(it)?.nameKo ?: it }
                conditions.add("2성 $names 보유: ${if (held.isNotEmpty()) "보유 확인(성급 미인식)" else "미보유"}")
                summaryParts.add("${guide.champion(keys.first())?.nameKo ?: keys.first()} 보유")
                if (held.isEmpty()) allMetSoFar = false else anyProgress = true
            }
        }

        // 6) "<특성>이/가 활성화된 상태로 …" — 특성 활성 여부
        val traitActiveMatch = consume(Regex("([가-힣A-Za-z0-9/ ]+?)(?:이|가)\\s*활성화(?:된 상태로|한 상태에서)"))
        if (traitActiveMatch != null) {
            val term = traitActiveMatch.groupValues[1].trim()
            val resolved = resolveTraitTerms(term).mapNotNull { it.second }.toSet()
            if (resolved.isNotEmpty()) {
                anyMeasurable = true
                val active = resolved.any { it in activeTraits }
                val names = resolved.joinToString("/") { guide.traitNameKo(it) }
                conditions.add("특성 활성화: $names — ${if (active) "활성" else "미활성"}")
                summaryParts.add("$names ${if (active) "활성" else "비활성"}")
                if (!active) allMetSoFar = false else anyProgress = true
                if (!active) {
                    val needTraits = resolved
                    val cands = guide.data.champions.values
                        .filter { it.cost in 1..3 && it.traits.any { t -> t in needTraits } && it.key !in units }
                        .sortedBy { it.cost }
                        .take(3)
                    for (c in cands) {
                        bridges.add(BridgeUnit(c.key, c.nameKo, c.cost, "$names 특성 보유 (${c.cost}코)"))
                    }
                }
            }
        } else if (text.contains("활성화")) {
            // "특성을 활성화한 상태에서 하이퍼팝 챔피언이 …" 같은 변형: 본문에 등장하는 특성 이름을 찾아 활성 여부만 확인
            residual = residual.replace(Regex("특성을\\s*활성화한\\s*상태에서"), " ")
            val mentioned = guide.data.traits.values
                .filter { it.nameKo.length >= 2 && text.contains(it.nameKo) }
                .map { it.key }
            if (mentioned.isNotEmpty()) {
                anyMeasurable = true
                val active = mentioned.any { it in activeTraits }
                val names = mentioned.joinToString("/") { guide.traitNameKo(it) }
                conditions.add("특성 활성화: $names — ${if (active) "활성" else "미활성"}")
                summaryParts.add("$names ${if (active) "활성" else "비활성"}")
                if (!active) allMetSoFar = false else anyProgress = true
            }
        }

        // 7) 자동 측정이 안 되는 잔여 조건이 남았는지 정직하게 판정
        val residualClean = residual.replace(Regex("[+\\-·,./()\\[\\]{}<>\"'~\\s]"), "")
            .replace("또는", "").replace("및", "").replace("이상", "").replace("이하", "").replace("때", "")
        val hasTextOnly = residualClean.length >= 2
        if (hasTextOnly) {
            val extra = residual.trim().replace(Regex("\\s+"), " ")
            conditions.add("그 외 조건(자동 측정 불가 · 직접 확인): $extra")
        }

        // 조건 원문은 항상 함께 표시 (정직성: 자동 측정 못 하는 부분 포함)
        val fullText = if (unlock.levelReq > 0) {
            "${unlock.requirementKo} (Lv.${unlock.levelReq} 요구)"
        } else unlock.requirementKo

        val achieved: Boolean? = when {
            !anyMeasurable -> null
            !allMetSoFar -> false
            hasTextOnly -> null
            else -> true
        }
        val status = when {
            !anyMeasurable -> "직접 확인 필요"
            !allMetSoFar -> if (anyProgress) "진행 중" else "미달성"
            hasTextOnly -> "부분 달성 — 나머지 직접 확인"
            else -> "달성"
        }

        val dedupBridges = bridges.distinctBy { it.unitKey }.take(3)
        return UnlockCheck(
            unlock = unlock,
            unitNameKo = unlock.nameKo,
            inCore = inCore,
            statusKo = status,
            achieved = achieved,
            measurable = anyMeasurable,
            progressTextKo = fullText,
            conditionLinesKo = conditions,
            bridgeUnits = dedupBridges,
            summaryPartsKo = summaryParts,
        )
    }

    // -------------------------------------------------------------------------
    // 특성/기물 해석
    // -------------------------------------------------------------------------

    private fun resolveUnits(rawUnits: List<String>): Set<String> {
        val out = LinkedHashSet<String>()
        for (raw in rawUnits) {
            for (part in raw.split(',')) {
                val token = part.trim()
                if (token.isEmpty()) continue
                resolveChampionKey(token)?.let { out.add(it) }
            }
        }
        return out
    }

    private fun resolveChampionKey(raw: String): String? {
        val trimmed = raw.trim()
        if (guide.data.champions.containsKey(trimmed)) return trimmed
        val norm = BuildGuide.normalize(trimmed)
        if (norm.isEmpty()) return null
        for ((key, champ) in guide.data.champions) {
            if (BuildGuide.normalize(key) == norm || BuildGuide.normalize(champ.nameKo) == norm) return key
        }
        return null
    }

    private fun resolveTraitKey(raw: String): String? {
        val trimmed = raw.trim()
        if (guide.data.traits.containsKey(trimmed)) return trimmed
        val norm = BuildGuide.normalize(trimmed)
        if (norm.isEmpty()) return null
        for ((key, trait) in guide.data.traits) {
            if (BuildGuide.normalize(key) == norm || BuildGuide.normalize(trait.nameKo) == norm) return key
        }
        return null
    }

    /** "K/DA 또는 무법자" → [(원문, key|해석실패)] */
    private fun resolveTraitTerms(part: String): List<Pair<String, String?>> {
        return part.split("또는", ",").map { it.trim() }.filter { it.isNotEmpty() }.map { term ->
            val key = resolveTraitKey(term)
            term to key
        }
    }

    /** 보드 기물의 특성 개수로 실제 활성 특성(가장 낮은 임계값 이상)을 계산한다. */
    private fun activeTraitsOf(units: Set<String>): Set<String> {
        val counts = HashMap<String, Int>()
        for (u in units) {
            guide.champion(u)?.traits?.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        val active = LinkedHashSet<String>()
        for ((key, count) in counts) {
            val info = guide.data.traits[key] ?: continue
            val minThreshold = info.thresholds.minOrNull() ?: continue
            if (minThreshold > 0 && count >= minThreshold) active.add(key)
        }
        return active
    }

    /** 고유 특성 = 임계값이 전부 1(또는 0)뿐인 특성. 그 외(2 이상 임계값 존재)는 비고유 특성. */
    private fun isNonUniqueTrait(key: String): Boolean {
        val info = guide.data.traits[key] ?: return false
        return info.thresholds.any { it > 1 }
    }

    // -------------------------------------------------------------------------
    // 징검다리 제안
    // -------------------------------------------------------------------------

    private fun suggestTraitBridges(
        traitKeys: Set<String>,
        owned: Set<String>,
        comp: CompDefinition,
        missingCount: Int,
    ): List<BridgeUnit> {
        val compTraits = comp.allUnits.flatMap { guide.champion(it)?.traits ?: emptyList() }.toSet()
        return guide.data.champions.values
            .filter { it.cost in 1..3 && it.key !in owned && it.traits.any { t -> t in traitKeys } }
            .map { c ->
                val sharedComp = c.traits.count { it in compTraits }
                val matched = c.traits.filter { it in traitKeys }.joinToString("/") { guide.traitNameKo(it) }
                Triple(c, sharedComp, matched)
            }
            .sortedWith(
                compareByDescending<Triple<ChampionInfo, Int, String>> { it.second }
                    .thenBy { it.first.cost }.thenBy { it.first.nameKo }
            )
            .take(3)
            .map { (c, _, matched) ->
                BridgeUnit(c.key, c.nameKo, c.cost, "$matched 특성 · ${c.cost}코" + if (missingCount > 1) " (${missingCount}명 필요)" else "")
            }
    }

    private fun suggestNonUniqueTraitBridges(
        units: Set<String>,
        activeNonUnique: Set<String>,
        comp: CompDefinition,
        target: Int,
    ): List<BridgeUnit> {
        val compTraits = comp.allUnits.flatMap { guide.champion(it)?.traits ?: emptyList() }.toSet()
        val currentActive = activeNonUnique.size
        val scored = ArrayList<Triple<ChampionInfo, Double, String>>()
        for (c in guide.data.champions.values) {
            if (c.cost !in 1..3 || c.key in units) continue
            if (c.isUnlock || guide.unlock(c.key) != null) continue
            val simulated = activeTraitsOf(units + c.key)
            val simNonUnique = simulated.filter { isNonUniqueTrait(it) }
            val delta = simNonUnique.size - currentActive
            val gainedTraits = simNonUnique - activeNonUnique
            val compShared = c.traits.count { it in compTraits }
            val score = delta * 100.0 + gainedTraits.size * 20.0 + compShared * 2.0 - c.cost
            if (delta > 0 || gainedTraits.isNotEmpty() || compShared > 0) {
                val gain = if (delta > 0 || gainedTraits.isNotEmpty()) {
                    "추가 시 비고유 특성 +${maxOf(delta, gainedTraits.size)} (" +
                        (if (gainedTraits.isNotEmpty()) gainedTraits.map { guide.traitNameKo(it) }.joinToString("/") else "임계값 진행") +
                        ")"
                } else {
                    "목표 덱 공유 특성"
                }
                scored.add(Triple(c, score, gain))
            }
        }
        val maxDelta = scored.maxOfOrNull { it.second } ?: 0.0
        val need = target - currentActive
        val best = scored.filter { it.second >= maxDelta - 15 }.sortedWith(
            compareByDescending<Triple<ChampionInfo, Double, String>> { it.second }
                .thenBy { it.first.cost }.thenBy { it.first.nameKo }
        ).take(3)
        return best.map { (c, _, gain) ->
            BridgeUnit(c.key, c.nameKo, c.cost, "$gain · ${c.cost}코 (부족 $need)")
        }
    }

    companion object {
        const val DISCLAIMER_KO =
            "🔒 해금 조건은 lolchess.gg championRefs[].unlock 실제 원문입니다. 진행도는 보유 기물·레벨·특성으로 계산 가능한 항목만 자동 측정하며, 나머지는 원문 조건을 직접 확인해야 합니다. 징검다리 기물은 1~3코 실데이터 기반 규칙 제안입니다."
    }
}
