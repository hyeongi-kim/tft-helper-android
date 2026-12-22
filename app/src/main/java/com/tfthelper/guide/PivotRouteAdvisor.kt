package com.tfthelper.guide

import com.tfthelper.matcher.CompDefinition
import java.util.Locale

/**
 * v3.4: **1루트(#1 덱) vs 2루트(#2 덱) 전환/판매 IF 조건** (순수 로직).
 *
 * 사용자가 모은 기물(`units`)을 두 루트와 비교해 세 줄로 정리한다:
 *  - `🔒 킵 (공통)`        : #1·#2 둘 다 쓰는 기물 → 어느 쪽으로 가도 안전하게 들고 가는 기물
 *  - `💰 틀 때 판매 후보`  : #1 에만 있고 #2 에 없는 기물 → #2 로 전환하면 팔아서 골드로 바꿀 기물
 *  - `IF 전환 조건`        : `IF [2루트 핵심기물] 먼저 잡히면 → [2루트명] 전환 (...)` — 지금 격차가 [CLOSE_GAP]
 *                            이내이거나 #1 에 필수 증강 미보유/겹침이 있을 때도 전환을 고려하라는 신호를 붙인다.
 */
object PivotRouteAdvisor {

    /** #2 가 #1 과 이 점수 이내로 가까우면 "전환 고려" 신호를 띄운다. */
    const val CLOSE_GAP = 6.0

    data class Advice(
        val keepCommonKo: List<String>,
        val sellCandidatesKo: List<String>,
        val route2CoreKo: List<String>,
        val ifConditionKo: String?,
        /** 추천/우회·카운터 탭에 그대로 넣는 2~3줄 */
        val linesKo: List<String>,
    )

    fun build(
        guide: BuildGuide?,
        ownedUnits: List<String>,
        ownedCounts: Map<String, Int> = emptyMap(),
        route1: CompDefinition?,
        route1Score: Double,
        route1MissingRequiredAugment: Boolean = false,
        route1Contested: Boolean = false,
        route2: CompDefinition?,
        route2Score: Double,
    ): Advice? {
        if (route1 == null) return null
        val ownedEntries = resolveOwned(guide, ownedUnits)
        if (ownedEntries.isEmpty()) return null
        val r1 = (route1.coreUnits + route1.allUnits).map { keyOf(guide, it) }.toSet()
        val r2 = if (route2 != null) (route2.coreUnits + route2.allUnits).map { keyOf(guide, it) }.toSet() else emptySet()

        val common = ArrayList<String>()
        val sell = ArrayList<String>()
        for ((key, display) in ownedEntries) {
            val in1 = key in r1
            val in2 = key in r2
            when {
                in1 && in2 -> common.add(display)
                in1 && !in2 -> sell.add(display)
            }
        }
        val r2Core = route2?.coreUnits?.map { key -> nameOf(guide, key) }?.distinct() ?: emptyList()

        val gap = route1Score - route2Score
        val triggers = ArrayList<String>()
        if (route2 != null && gap <= CLOSE_GAP + 1e-9) {
            triggers.add("격차 ${String.format(Locale.US, "%.1f", gap)}점")
        }
        if (route1MissingRequiredAugment) triggers.add("#1 필수증강 미보유")
        if (route1Contested) triggers.add("#1 겹침")
        // 2루트 핵심 기물 페어(2장 이상) 보유 → 전환 신호
        for (key in route2?.coreUnits.orEmpty()) {
            val display = nameOf(guide, key)
            val c = ownedCounts[display] ?: ownedCounts[key] ?: ownedCounts.entries.firstOrNull {
                BuildGuide.normalize(it.key) == BuildGuide.normalize(display) || BuildGuide.normalize(it.key) == BuildGuide.normalize(key)
            }?.value ?: 0
            if (c >= 2) {
                triggers.add("${display}×$c 페어")
                break
            }
        }

        val ifCondition = if (route2 == null) null else {
            val corePart = r2Core.take(2).joinToString("·")
            val sb = StringBuilder()
            sb.append("IF ")
            if (corePart.isNotBlank()) sb.append(corePart).append(" 먼저 잡히면 → ") else sb.append("전환하면 → ")
            sb.append(route2.nameKoKo()).append(" 전환")
            if (triggers.isNotEmpty()) sb.append(" (지금: ").append(triggers.joinToString(" · ")).append(")")
            if (sell.isNotEmpty()) sb.append(" · 팔면 되는 기물: ").append(sell.joinToString("·"))
            sb.toString()
        }

        val lines = ArrayList<String>()
        lines.add("🔒 킵 (공통): " + if (common.isEmpty()) "없음" else common.joinToString(" · "))
        lines.add(
            if (route2 != null) "💰 틀 때 판매 후보: " + if (sell.isEmpty()) "없음" else sell.joinToString(" · ")
            else "💰 판매 후보: 2루트 후보 없음"
        )
        if (ifCondition != null) lines.add(ifCondition)

        return Advice(
            keepCommonKo = common,
            sellCandidatesKo = sell,
            route2CoreKo = r2Core,
            ifConditionKo = ifCondition,
            linesKo = lines,
        )
    }

    private fun CompDefinition.nameKoKo(): String = nameKo.ifBlank { id }

    private fun keyOf(guide: BuildGuide?, raw: String): String {
        val g = guide ?: return raw
        if (g.data.champions.containsKey(raw)) return raw
        val norm = BuildGuide.normalize(raw)
        for ((key, champ) in g.data.champions) {
            if (BuildGuide.normalize(key) == norm || BuildGuide.normalize(champ.nameKo) == norm) return key
        }
        return raw
    }

    private fun nameOf(guide: BuildGuide?, key: String): String =
        guide?.champion(key)?.nameKo ?: key

    private fun resolveOwned(
        guide: BuildGuide?,
        rawUnits: List<String>,
    ): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()
        for (raw in rawUnits) {
            for (token in raw.split(',')) {
                val t = token.trim()
                if (t.isEmpty()) continue
                val key = keyOf(guide, t)
                if (key.isEmpty()) continue
                val display = nameOf(guide, key).ifBlank { t }
                if (!out.containsKey(key)) out[key] = display
            }
        }
        return out.map { (k, v) -> k to v }
    }
}
