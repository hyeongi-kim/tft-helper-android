package com.tfthelper.contest

import android.content.Context
import com.tfthelper.guide.BuildGuide
import com.tfthelper.matcher.MetaDocument
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.PlayerState
import com.tfthelper.matcher.ScoredComp
import org.json.JSONObject
import java.util.Locale

/**
 * 외부 공개 통계(MetaTFT / TFTCodex 19.2b)의 덱 지표 — 참고용.
 * Riot 매치 데이터에는 1:1 라운드 상대별 승률이 없으므로, 평균 순위·4강률·승률과
 * "혼자(alone) vs 2명 이상 겹침(contested)" 평균 순위 차이만 표시한다.
 */
data class ExternalCompStat(
    val compIds: List<String>,
    val compNameKo: String?,
    val externalName: String,
    val avgPlace: String,
    val top4Rate: String,
    val winRate: String,
    val aloneAvg: String?,
    val contestedAvg: String?,
    val contestedDelta: String?,
    val source: String,
) {
    val sourceTag: String get() = "MetaTFT/TFTCodex 19.2b"

    fun metricsLine(): String {
        val sb = StringBuilder("📊 외부 통계($sourceTag) 평균 $avgPlace · 4강 $top4Rate · 승률 $winRate")
        if (!contestedDelta.isNullOrBlank()) {
            sb.append(" · 겹침 시 평균 ${contestedAvg ?: "?"}($contestedDelta)")
            if (!aloneAvg.isNullOrBlank()) sb.append(" / 혼자 $aloneAvg")
        }
        return sb.toString()
    }
}

/** 후보 덱 하나의 겹침 + 외부 통계 요약. */
data class CompContestInfo(
    val compId: String,
    val nameKo: String,
    val tier: String?,
    val archetype: String,
    val baseScore: Double,
    val penalty: Double,
    val adjustedScore: Double,
    val report: ContestReport,
    val externalStat: ExternalCompStat?,
    val matchedCoreUnitsKo: List<String>,
    val coreUnitsKo: List<String>,
    val craftableItemsKo: List<String>,
    val matchedItemsKo: List<String>,
    val neededItemsKo: List<String>,
    val reasonKo: String,
) {
    val badge: String get() = report.badge()
    val isUncontested: Boolean get() = report.isUncontested
    val externalLine: String? get() = externalStat?.metricsLine()
    val scoreLine: String
        get() = if (penalty > 0.0) {
            "${fmt1(baseScore)} → ${fmt1(adjustedScore)} (${fmt1(-penalty)})"
        } else {
            fmt1(baseScore)
        }
}

/** 빈집 우회 추천 한 건. */
data class PivotSuggestion(
    val rank: Int,
    val info: CompContestInfo,
    val headlineKo: String,
    val detailKo: String,
)

/** 구조/아이템 기반 카운터 팁 한 건. */
data class CounterHint(
    val icon: String,
    val titleKo: String,
    val textKo: String,
    val itemsKo: List<String> = emptyList(),
)

/** 우회/카운터 탭 전체 결과. */
data class CounterReport(
    val topComp: CompContestInfo?,
    val pivots: List<PivotSuggestion>,
    val counterHints: List<CounterHint>,
    val disclaimerKo: String,
    val penaltyEnabled: Boolean,
    val observedOpponentCount: Int,
)

/**
 * 🔀 빈집 우회 추천 + 🛡️ 구조적 카운터 어드바이저.
 *
 * 1) [ContestTracker] 가 감지한 상대 겹침으로 후보 덱마다 페널티(기본 무거운 겹침 1명당 -5점, 최대 -15점)를 매기고,
 *    현재 보유 기물/조각/아이템/스테이지에 **여전히 맞는** 빈집 덱을 우회 순위로 제시한다.
 * 2) 관찰된 상대의 특성/역할군 분포로 구조적 카운터 팁(방깎·마저깎·치유감소, 리롤 로비 대응, 후방 캐리 대응)을 만든다.
 *    Riot 매치 데이터에 1:1 라운드 상대별 승률은 없으므로 승률 숫자를 지어내지 않는다.
 */
class CounterAdvisor(
    private val externalStats: Map<String, ExternalCompStat> = emptyMap(),
    private val guide: BuildGuide? = null,
    val penaltyEnabled: Boolean = true,
    private val penaltyPerOpponent: Double = ContestTracker.DEFAULT_PENALTY_PER_OPPONENT,
    private val maxPenalty: Double = ContestTracker.DEFAULT_MAX_PENALTY,
) {
    fun externalFor(compId: String): ExternalCompStat? = externalStats[compId]

    fun build(
        state: PlayerState,
        doc: MetaDocument,
        tracker: ContestTracker,
        topN: Int = 3,
    ): CounterReport {
        val all = MetaMatcher.recommend(state, doc, topN = null)
        val compById = doc.comps.associateBy { it.id }
        val infos = all.recommendations.mapNotNull { rec ->
            val comp = compById[rec.compId] ?: return@mapNotNull null
            val report = tracker.analyze(
                comp = comp,
                koUnit = koUnitMap(doc),
                penaltyEnabled = penaltyEnabled,
                penaltyPerOpponent = penaltyPerOpponent,
                maxPenalty = maxPenalty,
            )
            val ext = externalStats[rec.compId]
            val penalty = report.penalty
            val adjusted = round2(rec.score - penalty)
            CompContestInfo(
                compId = rec.compId,
                nameKo = rec.nameKo,
                tier = rec.tier,
                archetype = rec.archetype,
                baseScore = rec.score,
                penalty = penalty,
                adjustedScore = adjusted,
                report = report,
                externalStat = ext,
                matchedCoreUnitsKo = rec.matchedCoreUnitsKo,
                coreUnitsKo = rec.coreUnitsKo,
                craftableItemsKo = rec.craftableItemsKo,
                matchedItemsKo = rec.matchedItemsKo,
                neededItemsKo = rec.neededItemsKo,
                reasonKo = buildReason(rec, report, ext),
            )
        }
        val topComp = infos.firstOrNull()

        // 우회 추천: 빈집 우선 → 보정 점수 순. 모두 겹치면 "가장 덜 겹치는" 덱을 제시.
        val uncontested = infos.filter { it.isUncontested }
        val pool = if (uncontested.isNotEmpty()) {
            uncontested.sortedWith(compareByDescending<CompContestInfo> { it.adjustedScore }.thenByDescending { it.baseScore }.thenBy { it.compId })
        } else {
            infos.sortedWith(
                compareBy<CompContestInfo> { it.report.heavyContestants.size }
                    .thenBy { it.report.contestCount }
                    .thenByDescending { it.adjustedScore }
                    .thenBy { it.compId }
            )
        }
        val pivots = pool.take(topN).mapIndexed { i, info ->
            PivotSuggestion(
                rank = i + 1,
                info = info,
                headlineKo = "🔀 우회 ${i + 1}순위 · ${info.nameKo} [${info.tier ?: "-"}] ${info.scoreLine} · ${info.badge}",
                detailKo = info.reasonKo,
            )
        }

        val hints = buildCounterHints(tracker, state, doc)
        return CounterReport(
            topComp = topComp,
            pivots = pivots,
            counterHints = hints,
            disclaimerKo = DISCLAIMER_KO,
            penaltyEnabled = penaltyEnabled,
            observedOpponentCount = tracker.opponentCount(),
        )
    }

    private fun buildReason(rec: ScoredComp, report: ContestReport, ext: ExternalCompStat?): String {
        val parts = ArrayList<String>()
        if (report.penalty > 0.0) {
            val names = report.contestants.joinToString(", ") { it.nickname }
            parts.add("⚠️ ${report.contestants.size}명 겹침($names) → -${fmt1(report.penalty)}점")
        } else if (!report.isContested && report.opponentCount > 0) {
            parts.add("✅ 빈집 (관찰 상대 ${report.opponentCount}명 중 겹침 없음)")
        } else if (!report.isContested) {
            parts.add("빈집 (관찰된 상대 없음)")
        }
        if (rec.craftableItemsKo.isNotEmpty()) {
            parts.add("지금 조합 가능: ${rec.craftableItemsKo.joinToString(", ")}")
        }
        if (rec.matchedCoreUnitsKo.isNotEmpty()) {
            parts.add("핵심 보유: ${rec.matchedCoreUnitsKo.joinToString(", ")}")
        } else if (rec.matchedItemsKo.isNotEmpty()) {
            parts.add("보유 아이템: ${rec.matchedItemsKo.joinToString(", ")}")
        }
        if (ext != null) parts.add(ext.metricsLine())
        if (parts.isEmpty()) parts.add(rec.reasonKo)
        return parts.joinToString(" · ")
    }

    // -------------------------------------------------------------------------
    // 구조적 카운터 팁
    // -------------------------------------------------------------------------

    fun buildCounterHints(tracker: ContestTracker, state: PlayerState, doc: MetaDocument): List<CounterHint> {
        val opponents = tracker.snapshot()
        val hints = ArrayList<CounterHint>()
        if (opponents.isEmpty()) {
            hints.add(
                CounterHint(
                    icon = "🔍",
                    titleKo = "관찰된 상대 없음",
                    textKo = "아직 상대 기물·특성이 관찰되지 않았어요. 전투/정찰 화면이 읽히거나 데모 시나리오가 진행되면 카운터 팁이 나타납니다.",
                )
            )
            return hints
        }
        val traitCounts = tracker.dominantTraits()
        val traitKo: (String) -> String = { key -> guide?.traitNameKo(key) ?: key }

        val allUnits = opponents.flatMap { it.units }.distinct()
        var tankCount = 0
        var adCarryCount = 0
        var apCarryCount = 0
        for (u in allUnits) {
            val c = guide?.champion(u) ?: continue
            if (c.isTank) tankCount++ else if (c.damageType == "ad") adCarryCount++ else if (c.damageType == "ap") apCarryCount++
        }
        val tankTraitOpponents = opponents.count { o -> o.traits.any { it in TANK_TRAITS } }
        val tankTraitNames = traitCounts.filter { it.first in TANK_TRAITS }.joinToString(", ") { "${traitKo(it.first)}(${it.second}명)" }
        val tankRatio = if (allUnits.isEmpty()) 0.0 else tankCount.toDouble() / allUnits.size

        val components = resolveComponentCounts(state.components, doc)
        val craftableNow = COUNTER_RECIPES.filter { (_, _, recipe) ->
            val need = recipe.groupingBy { MetaMatcher.normalizeName(it) }.eachCount()
            need.all { (comp, count) -> (components[comp] ?: 0) >= count }
        }.map { it.second }

        // 1) 두꺼운 전방(탱커/경호대/전쟁기계) → 방깎·마저깎·치유 감소
        if (tankTraitOpponents > 0 || tankRatio >= 0.35) {
            val detail = buildString {
                append("적 전방이 두꺼워요")
                val bits = ArrayList<String>()
                if (tankTraitOpponents > 0) bits.add("탱커 특성 ${tankTraitOpponents}명: $tankTraitNames")
                if (tankCount > 0) bits.add("탱커 역할 기물 ${tankCount}명")
                if (bits.isNotEmpty()) append(" (${bits.joinToString(" · ")})")
                append(". 방어력 감소 '최후의 속삭임' · 마법 저항력 감소 '공허의 지팡이' · 치유 감소 '모렐로노미콘'을 우선 조합하세요.")
                if (craftableNow.isNotEmpty()) {
                    append(" 지금 조각으로 조합 가능: ${craftableNow.joinToString(", ")}.")
                } else if (components.isNotEmpty()) {
                    append(" (보유 조각으로는 위 카운터 템이 아직 완성되지 않아요.)")
                }
                append(" 치유 감소 대안: 붉은 덩굴정령·태양불꽃 망토.")
            }
            hints.add(
                CounterHint(
                    icon = "🛡️",
                    titleKo = "전방 탱커 대응 — 방깎 · 마저깎 · 치유 감소",
                    textKo = detail,
                    itemsKo = craftableNow,
                )
            )
        }

        // 2) 리롤 로비 → 템포 방어 후 4-2 롤다운
        val hyperrollCount = opponents.count { it.hyperroll }
        if (hyperrollCount >= 2) {
            hints.add(
                CounterHint(
                    icon = "⚡",
                    titleKo = "리롤 로비 — 템포 방어 후 4-2 전환",
                    textKo = "하이퍼롤/리롤 상대가 ${hyperrollCount}명 관찰됐어요. 2-1~3-2는 강한 기물로 체력을 지키고, 4-2 8렙 롤다운으로 4코스트 2성을 먼저 확보하는 운영이 유리합니다.",
                )
            )
        }

        // 3) 후방 물리/마법 캐리 편중
        if (adCarryCount >= 2 && adCarryCount >= apCarryCount) {
            hints.add(
                CounterHint(
                    icon = "🎯",
                    titleKo = "적 물리 캐리 ${adCarryCount}명 — 앞라인 방어 + 후방 견제",
                    textKo = "관찰된 비탱커 중 물리 딜러가 ${adCarryCount}명(마법 ${apCarryCount}명)이에요. 앞라인에 방어템(덤불 조끼·굳건한 심장 등)을 몰아주고, CC·후방 접근 조합으로 상대 캐리를 먼저 노리세요.",
                )
            )
        } else if (apCarryCount >= 2 && apCarryCount > adCarryCount) {
            hints.add(
                CounterHint(
                    icon = "✨",
                    titleKo = "적 마법 캐리 ${apCarryCount}명 — 마저 아이템 우선",
                    textKo = "관찰된 비탱커 중 마법 딜러가 ${apCarryCount}명(물리 ${adCarryCount}명)이에요. 용의 발톱·음전자 망토 같은 마법 저항력 아이템과 쉴드·CC로 상대 스킬 사이클을 끊으세요.",
                )
            )
        }

        if (hints.isEmpty()) {
            hints.add(
                CounterHint(
                    icon = "🎯",
                    titleKo = "뚜렷한 편중 없음",
                    textKo = "관찰된 상대 보드가 한쪽으로 치우치지 않았어요. 1위 덱의 카운터 템(방깎·마저깎·치유 감소)과 템포 운영만 챙겨도 충분합니다.",
                    itemsKo = craftableNow,
                )
            )
        }
        return hints
    }

    private fun resolveComponentCounts(components: List<String>, doc: MetaDocument): Map<String, Int> {
        val index = HashMap<String, String>()
        for ((canonical, alts) in doc.aliases.components) {
            val ck = MetaMatcher.normalizeName(canonical)
            if (ck.isNotEmpty() && !index.containsKey(ck)) index[ck] = canonical
            for (alt in alts) {
                val ak = MetaMatcher.normalizeName(alt)
                if (ak.isNotEmpty() && !index.containsKey(ak)) index[ak] = canonical
            }
        }
        val counts = HashMap<String, Int>()
        for (raw in components) {
            val key = MetaMatcher.normalizeName(raw)
            if (key.isEmpty()) continue
            val canonical = index[key] ?: raw.trim()
            val norm = MetaMatcher.normalizeName(canonical)
            counts[norm] = (counts[norm] ?: 0) + 1
        }
        return counts
    }

    companion object {
        const val ASSET_EXTERNAL_STATS = "external_comp_stats.json"

        const val DISCLAIMER_KO =
            "ℹ️ 구조·특성·아이템 기반 참고 팁입니다. Riot 매치 데이터에는 1:1 라운드 상대별 승률이 없어, 외부 통계의 '겹침 시 평균 순위 차이'와 함께 참고하세요."

        private val TANK_TRAITS = setOf("Bodyguard", "Juggernaut", "경호대", "전쟁기계")

        /** (아이템 키, 한글명, 필요 조각 2개) — 롤체지지 components_hint 기준. */
        val COUNTER_RECIPES: List<Triple<String, String, List<String>>> = listOf(
            Triple("LastWhisper", "최후의 속삭임", listOf("Recurve Bow", "Sparring Gloves")),
            Triple("VoidStaff", "공허의 지팡이", listOf("Recurve Bow", "Tear of the Goddess")),
            Triple("Morellonomicon", "모렐로노미콘", listOf("Giant's Belt", "Needlessly Large Rod")),
        )

        fun parseExternalStats(jsonText: String): Map<String, ExternalCompStat> {
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("entries") ?: return emptyMap()
            val out = LinkedHashMap<String, ExternalCompStat>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ids = ArrayList<String>()
                o.optJSONArray("comp_ids")?.let { a ->
                    for (k in 0 until a.length()) {
                        val s = a.optString(k, "")
                        if (s.isNotBlank()) ids.add(s)
                    }
                }
                val stat = ExternalCompStat(
                    compIds = ids,
                    compNameKo = o.optString("comp_name_ko", "").takeIf { it.isNotBlank() && it != "null" },
                    externalName = o.optString("external_name", ""),
                    avgPlace = o.optString("avg_place", "-"),
                    top4Rate = o.optString("top4_rate", "-"),
                    winRate = o.optString("win_rate", "-"),
                    aloneAvg = if (o.isNull("alone_avg")) null else o.optString("alone_avg", "").takeIf { it.isNotBlank() },
                    contestedAvg = if (o.isNull("contested_avg")) null else o.optString("contested_avg", "").takeIf { it.isNotBlank() },
                    contestedDelta = if (o.isNull("contested_delta")) null else o.optString("contested_delta", "").takeIf { it.isNotBlank() },
                    source = o.optString("source", "MetaTFT/TFTCodex 19.2b"),
                )
                for (id in ids) out[id] = stat
            }
            return out
        }

        fun loadExternalStats(context: Context, assetName: String = ASSET_EXTERNAL_STATS): Map<String, ExternalCompStat> {
            val text = context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parseExternalStats(text)
        }

        private fun koUnitMap(doc: MetaDocument): Map<String, String> {
            val out = HashMap<String, String>()
            for ((canonical, alts) in doc.aliases.units) {
                out[canonical] = alts.firstOrNull { alt -> alt.any { it in '\uAC00'..'\uD7A3' } } ?: canonical
            }
            return out
        }

        private fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0
    }
}

private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
