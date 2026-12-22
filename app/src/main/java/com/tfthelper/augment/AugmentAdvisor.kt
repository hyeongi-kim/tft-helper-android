package com.tfthelper.augment

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlin.math.max

/**
 * 증강(Augment) 한 개의 정보. `assets/augments_19_2.json` 의 `items[]` 에 해당한다.
 *
 * 티어는 PivotTFT / SeeMeta / TFT Build 의 Set 19 · 19.2b 편집자 티어이고,
 * 한글 이름·효과·희귀도·등장 스테이지는 롤체지지(lolchess.gg) `/augments/set19` 에서 가져온 것이다.
 */
data class AugmentInfo(
    val id: String,
    val key: String,
    val nameEn: String,
    val nameKo: String,
    val aliases: List<String>,
    val tier: String,
    val rarity: String,
    val category: String,
    val fit: List<String>,
    val tags: List<String>,
    val stages: List<String>,
    val effectKo: String,
    val noteKo: String,
    val noteEn: String,
    val tierSources: Map<String, String>,
) {
    val displayName: String get() = if (nameKo.isNotBlank()) nameKo else nameEn
    val rarityKo: String
        get() = when (rarity.lowercase(Locale.ROOT)) {
            "silver" -> "실버"
            "gold" -> "골드"
            "prismatic" -> "프리즘"
            else -> rarity
        }
}

/** 증강 데이터 묶음. */
data class AugmentBook(
    val set: Int?,
    val patch: String?,
    val noteKo: String,
    val sources: List<String>,
    val items: List<AugmentInfo>,
) {
    private val index: Map<String, AugmentInfo> by lazy {
        val map = LinkedHashMap<String, AugmentInfo>()
        for (a in items) {
            for (key in keysOf(a)) {
                val n = normalize(key)
                if (n.isNotEmpty() && !map.containsKey(n)) map[n] = a
            }
        }
        map
    }

    private val byId: Map<String, AugmentInfo> by lazy { items.associateBy { it.id.lowercase(Locale.ROOT) } }

    fun byId(id: String): AugmentInfo? = byId[id.lowercase(Locale.ROOT)]

    fun entries(): List<Pair<String, AugmentInfo>> = index.entries.map { it.key to it.value }

    companion object {
        const val ASSET_NAME = "augments_19_2.json"

        fun keysOf(a: AugmentInfo): List<String> = buildList {
            add(a.nameEn)
            add(a.nameKo)
            add(a.id)
            add(a.key)
            addAll(a.aliases)
        }.filter { it.isNotBlank() }.distinct()

        fun normalize(text: String?): String {
            if (text == null) return ""
            val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)
            return Regex("[^0-9a-z가-힣]").replace(nfkc, "")
        }

        fun parse(jsonText: String): AugmentBook {
            val root = JSONObject(jsonText)
            val items = ArrayList<AugmentInfo>()
            val arr = root.optJSONArray("items") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sources = LinkedHashMap<String, String>()
                o.optJSONObject("tier_sources")?.let { ts ->
                    val keys = ts.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        sources[k] = ts.optString(k, "")
                    }
                }
                items.add(
                    AugmentInfo(
                        id = o.optString("id", ""),
                        key = o.optString("key", ""),
                        nameEn = o.optString("name_en", ""),
                        nameKo = o.optString("name_ko", ""),
                        aliases = o.optJSONArray("aliases").toStringList(),
                        tier = o.optString("tier", "").trim().uppercase(Locale.ROOT),
                        rarity = o.optString("rarity", "").lowercase(Locale.ROOT),
                        category = o.optString("category", "utility"),
                        fit = o.optJSONArray("fit").toStringList(),
                        tags = o.optJSONArray("tags").toStringList(),
                        stages = o.optJSONArray("stages").toStringList(),
                        effectKo = o.optString("effect_ko", ""),
                        noteKo = o.optString("note_ko", ""),
                        noteEn = o.optString("note_en", ""),
                        tierSources = sources,
                    )
                )
            }
            val sourceNames = ArrayList<String>()
            root.optJSONArray("sources")?.let { s ->
                for (i in 0 until s.length()) {
                    val o = s.optJSONObject(i) ?: continue
                    sourceNames.add(o.optString("name", ""))
                }
            }
            return AugmentBook(
                set = if (root.has("set")) root.optInt("set") else null,
                patch = root.optString("patch", "").takeIf { it.isNotBlank() },
                noteKo = root.optString("note_ko", ""),
                sources = sourceNames,
                items = items,
            )
        }

        fun loadFromAssets(context: Context, assetName: String = ASSET_NAME): AugmentBook {
            val text = context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parse(text)
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            val out = ArrayList<String>(length())
            for (i in 0 until length()) {
                if (!isNull(i)) {
                    val s = optString(i, "")
                    if (s.isNotBlank()) out.add(s)
                }
            }
            return out
        }
    }
}

/** 증강 1개에 대한 추천 결과. */
data class AugmentRecommendation(
    val rank: Int,
    val offeredText: String,
    val augment: AugmentInfo?,
    val matchScore: Double,
    val score: Double,
    val tierScore: Double,
    val rarityScore: Double,
    val fitScore: Double,
    val stageScore: Double,
    val reasonKo: String,
)

/** v3.1: 슬롯별 권장 행동(집기 / 보험 / 리롤). */
enum class AugmentAction(val labelKo: String) {
    PICK("✅ 집기"),
    HOLD("🟡 보험"),
    REROLL("🔄 리롤"),
}

/** v3.1: 증강 선택지 한 칸(슬롯 번호 = 제시 순서)에 대한 행동 추천. */
data class AugmentSlotAdvice(
    val slot: Int,
    val rec: AugmentRecommendation,
    val action: AugmentAction,
    val actionReasonKo: String,
)

/** v3.1: 3장 선택지 리롤 우선순위 루트. */
data class AugmentRerollPlan(
    val slots: List<AugmentSlotAdvice>,
    val routeKo: String,
    val rerollSlots: List<Int>,
    val keepSlot: Int?,
) {
    val hasReroll: Boolean get() = rerollSlots.isNotEmpty()
}

/**
 * OCR(또는 데모)로 읽은 증강 3개 이름을 매칭하고, 티어 + 희귀도(스테이지 기대값) + 현재 1위 덱의
 * 아키타입(slowroll/hyperroll/fast8) · 스테이지(2-1/3-2/4-2) 적합도로 순위를 매긴다.
 */
class AugmentAdvisor(private val book: AugmentBook) {

    /**
     * 증강 이름 하나를 퍼지 매칭. 정확 일치 → 부분 포함 → 문자열 유사도(≥0.62) 순.
     * @param strict true 면 퍼지 유사도(0.62~) 대신 정확/부분 포함만 허용한다(OCR 노이즈 오매칭 방지).
     */
    fun matchOne(raw: String, strict: Boolean = false): AugmentInfo? {
        val key = AugmentBook.normalize(raw)
        if (key.isEmpty()) return null
        book.byId(raw.trim())?.let { return it }
        if (key.length < 3) {
            // v3.2: 2글자 증강 이름(예: "돈독" — 65269 실스샷)도 정확 일치하면 채택한다.
            // (부분 포함·퍼지 매칭은 막아 오매칭을 방지)
            for ((candidateKey, info) in book.entries()) {
                if (candidateKey == key) return info
            }
            return null
        }
        var best: AugmentInfo? = null
        var bestScore = 0.0
        for ((candidateKey, info) in book.entries()) {
            if (candidateKey == key) return info
            var score = 0.0
            if (candidateKey.length >= 2 && key.length >= 2) {
                if (candidateKey.contains(key) || key.contains(candidateKey)) {
                    val ratio = minOf(candidateKey.length, key.length).toDouble() / max(candidateKey.length, key.length)
                    // 너무 짧은 부분 문자열(예: "드")이 아무 증강에나 붙지 않도록 최소 길이·비율 제한
                    if (key.length >= 3 && ratio >= STRICT_CONTAIN_MIN_RATIO) score = 0.80 + 0.15 * ratio
                }
            }
            if (score == 0.0 && !strict) {
                val ratio = sequenceRatio(key, candidateKey)
                if (ratio >= MATCH_CUTOFF) score = ratio
            }
            if (score > bestScore) {
                bestScore = score
                best = info
            }
        }
        return best
    }

    /**
     * @param offered OCR/데모로 읽은 3장의 증강 이름(영문/한글/약칭).
     * @param compArchetype 현재 1위 덱의 아키타입 (`slowroll` / `hyperroll` / `fast8` / `standard`).
     * @param stage 현재 스테이지 (`2-1` / `3-2` / `4-2` …).
     */
    fun recommend(
        offered: List<String>,
        compArchetype: String?,
        stage: String?,
        topN: Int = 3,
    ): List<AugmentRecommendation> {
        if (offered.isEmpty()) return emptyList()
        val archetype = normalizeArchetype(compArchetype)
        val stageKey = normalizeStage(stage)
        val results = offered.distinct().map { text -> scoreOne(text, archetype, stageKey) }
        val sorted = results.sortedWith(
            compareBy<AugmentRecommendation> { -it.score }
                .thenBy { tierRank(it.augment?.tier) }
                .thenBy { it.augment?.nameEn ?: it.offeredText }
        )
        return sorted.take(topN).mapIndexed { i, r -> r.copy(rank = i + 1) }
    }

    /** v3.1: 제시된 3~4장을 슬롯 순서 그대로 각각 집기/보험/리롤로 분류하고 리롤 우선순위 루트를 만든다. */
    fun planSlots(
        offered: List<String>,
        compArchetype: String?,
        stage: String?,
        rerollAvailable: Boolean = true,
    ): AugmentRerollPlan {
        if (offered.isEmpty()) {
            return AugmentRerollPlan(emptyList(), "감지된 증강이 없습니다", emptyList(), null)
        }
        val archetype = normalizeArchetype(compArchetype)
        val stageKey = normalizeStage(stage)
        val slots = offered.mapIndexed { i, text ->
            val rec = scoreOne(text, archetype, stageKey)
            val (action, reason) = classify(rec, archetype)
            AugmentSlotAdvice(slot = i + 1, rec = rec, action = action, actionReasonKo = reason)
        }

        val rerollSlots = slots.filter { it.action == AugmentAction.REROLL }
        val keepSlots = slots.filter { it.action != AugmentAction.REROLL }
        val bestKeep = keepSlots.maxByOrNull { it.rec.score }

        val route = when {
            !rerollAvailable -> {
                val pick = bestKeep ?: slots.first()
                "리롤 불가 — #${pick.slot} ${if (pick.action == AugmentAction.PICK) "바로 선택" else "우선 선택"} 추천 (리롤 토큰 없음)"
            }
            rerollSlots.isEmpty() -> {
                val pick = bestKeep ?: slots.maxByOrNull { it.rec.score }!!
                if (keepSlots.any { it.action == AugmentAction.PICK }) {
                    "#${pick.slot} 바로 선택 추천 (리롤 아껴 두기)"
                } else {
                    "#${pick.slot} 우선 선택 추천 (전부 보험권 — 리롤 아껴 두기)"
                }
            }
            keepSlots.isEmpty() -> {
                val order = rerollSlots.sortedWith(
                    compareBy<AugmentSlotAdvice> { it.rec.score }.thenByDescending { it.slot }
                ).map { "#${it.slot}" }
                "${slots.size}개 전부 약함 → ${order.joinToString(" → ")} 순서대로 리롤 추천"
            }
            else -> {
                val order = rerollSlots.sortedWith(
                    compareBy<AugmentSlotAdvice> { it.rec.score }.thenByDescending { it.slot }
                ).map { "#${it.slot}" }
                val keepPart = "#${bestKeep!!.slot} 냅두고"
                val rerollPart = if (order.size == 1) {
                    "${order[0]} 리롤"
                } else {
                    "${order[0]} 먼저 리롤 → 다음 ${order.drop(1).joinToString(" → ")} 리롤"
                }
                "$keepPart → $rerollPart"
            }
        }
        return AugmentRerollPlan(
            slots = slots,
            routeKo = route,
            rerollSlots = rerollSlots.map { it.slot },
            keepSlot = bestKeep?.slot,
        )
    }

    private fun normalizeArchetype(compArchetype: String?): String =
        compArchetype?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: "standard"

    private fun scoreOne(text: String, archetype: String, stageKey: String?): AugmentRecommendation {
        val aug = matchOne(text)
        if (aug == null) {
            return AugmentRecommendation(
                rank = 0,
                offeredText = text,
                augment = null,
                matchScore = 0.0,
                score = 3.0,
                tierScore = 3.0,
                rarityScore = 0.0,
                fitScore = 0.0,
                stageScore = 0.0,
                reasonKo = "목록에 없는 증강 — 티어 정보 없음(참고용 중립 점수)",
            )
        }
        val tierScore = tierBase(aug.tier)
        val rarityScore = rarityParityScore(aug.rarity, stageKey)
        val fitScore = fitScore(aug, archetype)
        val stageScore = stageMatchScore(aug, stageKey)
        val total = round2(tierScore + rarityScore + fitScore + stageScore)
        return AugmentRecommendation(
            rank = 0,
            offeredText = text,
            augment = aug,
            matchScore = 1.0,
            score = total,
            tierScore = tierScore,
            rarityScore = rarityScore,
            fitScore = fitScore,
            stageScore = stageScore,
            reasonKo = buildReason(aug, archetype, stageKey, fitScore),
        )
    }

    /** v3.1 집기/보험/리롤 규칙 (편집자 티어 + 희귀도·스테이지 + 아키타입 적합도 기반 휴리스틱). */
    private fun classify(rec: AugmentRecommendation, archetype: String): Pair<AugmentAction, String> {
        val aug = rec.augment ?: return AugmentAction.REROLL to "목록에 없는 증강(티어 정보 없음) — 리롤 대상"
        val tier = aug.tier.trim().uppercase(Locale.ROOT)
        val action = when {
            tier == "S" -> AugmentAction.PICK
            tier == "A" && rec.fitScore >= 2.0 && rec.score >= 9.0 -> AugmentAction.PICK
            rec.score >= 10.5 -> AugmentAction.PICK
            tier == "C" || tier == "D" -> AugmentAction.REROLL
            rec.fitScore == 0.0 -> AugmentAction.REROLL
            rec.score <= 5.0 -> AugmentAction.REROLL
            else -> AugmentAction.HOLD
        }
        val reason = when (action) {
            AugmentAction.PICK -> when {
                tier == "S" -> "S티어 핵심 픽 — 지금 집기"
                else -> "${archetypeLabel(archetype)} 아키타입 궁합 높음 — 지금 집기"
            }
            AugmentAction.HOLD -> "${tier}티어 안전한 대체 픽 — 남겨두고 약한 슬롯부터 리롤"
            AugmentAction.REROLL -> when {
                tier == "C" || tier == "D" -> "${tier}티어 — 가치 낮음, 리롤 대상"
                rec.fitScore == 0.0 -> "${archetypeLabel(archetype)} 아키타입과 어긋남 — 리롤 대상"
                rec.score <= 5.0 -> "점수 ${rec.score} — 리롤 대상"
                else -> "약한 선택지 — 리롤 대상"
            }
        }
        return action to reason
    }

    private fun buildReason(aug: AugmentInfo, archetype: String, stageKey: String?, fitScore: Double): String {
        val parts = ArrayList<String>()
        parts.add("${aug.tier}티어 ${aug.rarityKo}")
        parts.add(
            when {
                fitScore >= 2.0 -> "${archetypeLabel(archetype)} 궁합"
                fitScore >= 0.8 -> "전 덱 무난"
                else -> "${archetypeLabel(archetype)}에는 우선순위 낮음"
            }
        )
        if (stageKey != null) {
            if (stageKey in aug.stages) parts.add("${stageKey} 등장")
            else if (aug.stages.isNotEmpty()) parts.add("보통 ${aug.stages.joinToString("/")} 등장")
        }
        return parts.joinToString(" · ")
    }

    private fun archetypeLabel(archetype: String): String = when (archetype.lowercase(Locale.ROOT)) {
        "slowroll" -> "슬로우롤"
        "hyperroll" -> "하이퍼롤"
        "fast8" -> "Fast 8"
        else -> "표준 운영"
    }

    companion object {
        const val MATCH_CUTOFF = 0.62
        const val STRICT_CONTAIN_MIN_RATIO = 0.5
        private val ARCH_TYPES = setOf("slowroll", "hyperroll", "fast8")

        /** 티어 기본점 (S 10 / A 7 / B 4.5 / C 2 / 미상 3.5). */
        fun tierBase(tier: String?): Double = when (tier?.trim()?.uppercase(Locale.ROOT)) {
            "S" -> 10.0
            "A" -> 7.0
            "B" -> 4.5
            "C" -> 2.0
            "D" -> 1.0
            else -> 3.5
        }

        private fun tierRank(tier: String?): Int = when (tier?.trim()?.uppercase(Locale.ROOT)) {
            "S" -> 0
            "A" -> 1
            "B" -> 2
            "C" -> 3
            else -> 4
        }

        /** "3-2" / "3" / "Lv.6" 등에서 스테이지 키("3-2")만 정규화. */
        fun normalizeStage(stage: String?): String? {
            if (stage == null) return null
            val m = Regex("([1-7])\\s*-\\s*([1-7])").find(stage) ?: return null
            return "${m.groupValues[1]}-${m.groupValues[2]}"
        }

        /**
         * "희귀도 짝" 보정: 스테이지별로 보통 제시되는 희귀도와 같으면 +1.0, 인접하면 +0.4.
         *   2-1 → 실버/골드, 3-2 → 골드, 4-2 → 골드/프리즘 (모든 스테이지는 표준 오퍼 비율 기준의 경험적 기대값)
         */
        fun rarityParityScore(rarity: String, stageKey: String?): Double {
            if (stageKey == null) return 0.0
            val r = rarity.lowercase(Locale.ROOT)
            val expected = when (stageKey.substringBefore("-")) {
                "2" -> listOf("silver", "gold")
                "3" -> listOf("gold")
                "4" -> listOf("gold", "prismatic")
                "5", "6", "7" -> listOf("prismatic")
                else -> listOf("silver", "gold", "prismatic")
            }
            if (r in expected) return 1.0
            val order = listOf("silver", "gold", "prismatic")
            val idx = order.indexOf(r)
            if (idx < 0) return 0.0
            val near = expected.any { Math.abs(order.indexOf(it) - idx) == 1 }
            return if (near) 0.4 else 0.0
        }

        /** 아키타입 적합도: fit 에 구체 아키타입이 있으면 +2.0, "any" 면 +0.8, 구체 태그인데 불일치면 0. */
        fun fitScore(aug: AugmentInfo, archetype: String): Double {
            val fit = aug.fit.map { it.lowercase(Locale.ROOT) }
            val arch = archetype.lowercase(Locale.ROOT)
            if (arch in ARCH_TYPES && arch in fit) {
                // 카테고리까지 맞으면 소폭 추가
                val synergy = when (arch) {
                    "slowroll" -> aug.category in listOf("reroll", "econ", "items", "combat")
                    "hyperroll" -> aug.category in listOf("reroll", "econ", "tempo", "combat")
                    "fast8" -> aug.category in listOf("econ", "tempo", "items", "combat")
                    else -> false
                }
                return if (synergy) 2.5 else 2.0
            }
            if ("any" in fit || fit.isEmpty()) return 0.8
            return 0.0
        }

        /** 등장 스테이지 일치 +0.5 (등장 목록에 없으면 -0.3, 목록이 비어 있으면 0). */
        fun stageMatchScore(aug: AugmentInfo, stageKey: String?): Double {
            if (stageKey == null || aug.stages.isEmpty()) return 0.0
            return if (stageKey in aug.stages) 0.5 else -0.3
        }

        fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0

        /** SequenceMatcher.ratio() 와 같은 2*M/T 유사도. */
        fun sequenceRatio(a: String, b: String): Double {
            val total = a.length + b.length
            if (total == 0) return 1.0
            return 2.0 * matchingTotal(a, 0, a.length, b, 0, b.length) / total
        }

        private fun matchingTotal(a: String, alo: Int, ahi: Int, b: String, blo: Int, bhi: Int): Int {
            var bestSize = 0
            var bestI = alo
            var bestJ = blo
            for (i in alo until ahi) {
                for (j in blo until bhi) {
                    var k = 0
                    while (i + k < ahi && j + k < bhi && a[i + k] == b[j + k]) k++
                    if (k > bestSize) {
                        bestSize = k
                        bestI = i
                        bestJ = j
                    }
                }
            }
            if (bestSize == 0) return 0
            return bestSize +
                matchingTotal(a, alo, bestI, b, blo, bestJ) +
                matchingTotal(a, bestI + bestSize, ahi, b, bestJ + bestSize, bhi)
        }
    }
}
