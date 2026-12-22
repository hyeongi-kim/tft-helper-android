package com.tfthelper.contest

import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.MetaMatcher

/**
 * 한 명의 상대에 대해 이번 판에서 관찰한 내용(패시브).
 * `damage_left` 초상화 매칭(향후) 또는 `synergy_panel` OCR, 데모 시나리오에서 채워진다.
 */
data class OpponentObservation(
    val nickname: String,
    /** 기물 이름(한글/영문 키 아무거나 — [ContestTracker] 생성 시 준 별칭으로 정규화). */
    val units: List<String> = emptyList(),
    /** 상대 특성(영문 키 또는 한글명). */
    val traits: List<String> = emptyList(),
    val level: Int? = null,
    val stage: String? = null,
    /** 3성 저코스트 리롤 등 빠른 템포 신호. */
    val hyperroll: Boolean = false,
)

/** 한 덱 vs 한 상대의 겹침 정도. */
data class OpponentContest(
    val nickname: String,
    val matchedCore: List<String>,
    val matchedFlex: List<String>,
    val matchedUnitsKo: List<String>,
    /** 핵심 2개 이상, 또는 핵심+궁합, 또는 궁합 3개 이상이면 "무겁게 겹침". */
    val heavy: Boolean,
) {
    val totalOverlap: Int get() = matchedCore.size + matchedFlex.size
}

/** 덱 하나에 대한 겹침 분석 결과. */
data class ContestReport(
    val compId: String,
    val compNameKo: String,
    /** 겹침이 감지된 모든 상대(핵심 1개 이상 또는 궁합 2개 이상, 또는 무겁게 겹침). */
    val contestants: List<OpponentContest>,
    val opponentCount: Int,
    /** 겹침 페널티(음수 아님, 점수에서 뺄 값). */
    val penalty: Double,
) {
    val heavyContestants: List<OpponentContest> get() = contestants.filter { it.heavy }
    val contestCount: Int get() = contestants.size
    val isContested: Boolean get() = contestants.isNotEmpty()
    val isUncontested: Boolean get() = contestants.isEmpty()

    /** 오버레이/카드에 표시하는 배지: "✅ 빈집" 또는 "⚠️ N명 겹침 (닉네임…)". */
    fun badge(maxNicknames: Int = 3): String {
        if (isUncontested) return "✅ 빈집"
        val names = contestants.take(maxNicknames).joinToString(", ") { it.nickname }
        val more = if (contestants.size > maxNicknames) " 외 ${contestants.size - maxNicknames}명" else ""
        return "⚠️ ${contestants.size}명 겹침 ($names$more)"
    }
}

/**
 * 이번 판에서 관찰한 상대 닉네임 → 기물/특성 맵을 메모리에 유지하고,
 * 후보 덱마다 겹침 여부와 페널티(기본 상대 1명당 -5점, 최대 -15점)를 계산한다.
 *
 * 앱을 끄거나 "새 판 초기화" 를 누르면 기록이 지워진다(디스크 저장 없음).
 */
class ContestTracker(
    unitAliases: Map<String, List<String>> = emptyMap(),
    private val maxOpponents: Int = 8,
) {
    private data class MutableOpponent(
        val nickname: String,
        val units: LinkedHashSet<String>,
        val traits: LinkedHashSet<String>,
        var level: Int?,
        var stage: String?,
        var hyperroll: Boolean,
    )

    private val aliasIndex: Map<String, String> = buildAliasIndex(unitAliases)
    private val opponents = LinkedHashMap<String, MutableOpponent>()

    /** 별칭(한/영)을 덱 데이터의 canonical 키로 정규화. 모르면 원문 유지. */
    fun resolveUnit(raw: String): String {
        val trimmed = raw.trim()
        val key = MetaMatcher.normalizeName(trimmed)
        if (key.isEmpty()) return trimmed
        return aliasIndex[key] ?: trimmed
    }

    @Synchronized
    fun observe(observation: OpponentObservation) {
        val nickname = observation.nickname.trim()
        if (nickname.isEmpty()) return
        val resolvedUnits = observation.units.map { resolveUnit(it) }.filter { it.isNotEmpty() }
        val existing = opponents[nickname]
        if (existing != null) {
            existing.units.addAll(resolvedUnits)
            existing.traits.addAll(observation.traits.filter { it.isNotBlank() })
            if (observation.level != null) existing.level = observation.level
            if (!observation.stage.isNullOrBlank()) existing.stage = observation.stage
            existing.hyperroll = existing.hyperroll || observation.hyperroll
            return
        }
        while (opponents.size >= maxOpponents) {
            val oldest = opponents.keys.firstOrNull() ?: break
            opponents.remove(oldest)
        }
        opponents[nickname] = MutableOpponent(
            nickname = nickname,
            units = LinkedHashSet(resolvedUnits),
            traits = LinkedHashSet(observation.traits.filter { it.isNotBlank() }),
            level = observation.level,
            stage = observation.stage,
            hyperroll = observation.hyperroll,
        )
    }

    @Synchronized
    fun reset() {
        opponents.clear()
    }

    @Synchronized
    fun opponentCount(): Int = opponents.size

    @Synchronized
    fun snapshot(): List<OpponentObservation> = opponents.values.map { o ->
        OpponentObservation(
            nickname = o.nickname,
            units = o.units.toList(),
            traits = o.traits.toList(),
            level = o.level,
            stage = o.stage,
            hyperroll = o.hyperroll,
        )
    }

    /** 덱 vs 관찰된 상대들. 무거운 겹침 1명당 [penaltyPerOpponent], 최대 [maxPenalty]. */
    @Synchronized
    fun analyze(
        comp: CompDefinition,
        koUnit: Map<String, String> = emptyMap(),
        penaltyEnabled: Boolean = true,
        penaltyPerOpponent: Double = DEFAULT_PENALTY_PER_OPPONENT,
        maxPenalty: Double = DEFAULT_MAX_PENALTY,
    ): ContestReport {
        val core = comp.coreUnits.toSet()
        val all = comp.allUnits.toSet()
        val flex = all - core

        val contestants = ArrayList<OpponentContest>()
        for (o in opponents.values) {
            val matchedCore = o.units.filter { it in core }
            val matchedFlex = o.units.filter { it in flex }
            val heavy = matchedCore.size >= 2 ||
                (matchedCore.size >= 1 && matchedFlex.size >= 1) ||
                matchedFlex.size >= 3
            val contests = heavy || matchedCore.size >= 1 || matchedFlex.size >= 2
            if (!contests) continue
            val matchedUnits = matchedCore + matchedFlex
            contestants.add(
                OpponentContest(
                    nickname = o.nickname,
                    matchedCore = matchedCore,
                    matchedFlex = matchedFlex,
                    matchedUnitsKo = matchedUnits.map { koUnit[it] ?: it },
                    heavy = heavy,
                )
            )
        }
        val heavyCount = contestants.count { it.heavy }
        val penalty = if (!penaltyEnabled || heavyCount == 0) {
            0.0
        } else {
            minOf(maxPenalty, heavyCount * penaltyPerOpponent)
        }
        return ContestReport(
            compId = comp.id,
            compNameKo = comp.nameKo.ifEmpty { comp.id },
            contestants = contestants,
            opponentCount = opponents.size,
            penalty = penalty,
        )
    }

    /** 상대들이 많이 가진 특성 상위 목록(특성 → 그 특성을 가진 상대 수). */
    @Synchronized
    fun dominantTraits(): List<Pair<String, Int>> {
        val counts = LinkedHashMap<String, Int>()
        for (o in opponents.values) {
            for (t in o.traits) counts[t] = (counts[t] ?: 0) + 1
        }
        return counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
    }

    companion object {
        const val DEFAULT_PENALTY_PER_OPPONENT = 5.0
        const val DEFAULT_MAX_PENALTY = 15.0

        fun buildAliasIndex(unitAliases: Map<String, List<String>>): Map<String, String> {
            val index = LinkedHashMap<String, String>()
            for ((canonical, alts) in unitAliases) {
                val ck = MetaMatcher.normalizeName(canonical)
                if (ck.isNotEmpty() && !index.containsKey(ck)) index[ck] = canonical
                for (alt in alts) {
                    val ak = MetaMatcher.normalizeName(alt)
                    if (ak.isNotEmpty() && !index.containsKey(ak)) index[ak] = canonical
                }
            }
            return index
        }
    }
}
