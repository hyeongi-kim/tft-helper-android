package com.tfthelper.guide

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** 🔒 해금(Unlock) 기물 정보 — lolchess championRefs[].unlock 에서 온 실제 요구 조건. */
data class UnlockInfo(
    val key: String,
    val nameKo: String,
    val cost: Int,
    val traits: List<String>,
    val levelReq: Int,
    val requirementKo: String,
    val source: String,
)

/** 챔피언 요약(코스트·특성·역할·피해 유형). */
data class ChampionInfo(
    val key: String,
    val nameKo: String,
    val cost: Int,
    val traits: List<String>,
    val role: String,
    val damageType: String,
    val isTank: Boolean,
    val isUnlock: Boolean,
)

/** 특성 정보. */
data class TraitInfo(
    val key: String,
    val nameKo: String,
    val type: String,
    val thresholds: List<Int>,
)

/** 레벨별 빌드업 단계(큐레이션 참고). */
data class LevelStep(
    val level: Int,
    val stage: String,
    val tip: String,
)

/** 레벨 플랜에서 현재 레벨/스테이지에 해당하는 줄. */
data class LevelStepLine(
    val step: LevelStep,
    val isCurrent: Boolean,
)

/** `assets/build_guides_19_2.json` 전체. */
data class BuildGuideData(
    val set: Int?,
    val patch: String?,
    val noteKo: String,
    val unlockSource: String,
    val unlocks: Map<String, UnlockInfo>,
    val champions: Map<String, ChampionInfo>,
    val traits: Map<String, TraitInfo>,
    val levelPlans: Map<String, List<LevelStep>>,
    val positioning: Map<String, String>,
)

/**
 * 빌드업 / 레벨별 운영 / 대체 기물 / 🔒 해금 표시 담당.
 *
 * 롤체지지(lolchess.gg) 가이드 덱에는 slots(champion·star·items)·augments 만 있고
 * 스테이지별 빌드업·대체 기물·배치 좌표·해금 필드는 덱에 없다.
 *  - 🔒 해금: lolchess `championRefs[].unlock` (실제 요구 조건) — 사실 데이터
 *  - 레벨별 빌드업·배치: 아키타입별 큐레이션(참고)
 *  - 대체 기물: 같은 특성을 공유하고 코스트가 ±1 이내인 기물을 자동 추정(참고)
 */
class BuildGuide(val data: BuildGuideData) {

    fun champion(key: String): ChampionInfo? = data.champions[key]

    fun unlock(key: String): UnlockInfo? = data.unlocks[key]

    fun traitNameKo(key: String): String = data.traits[key]?.nameKo ?: key

    /** 이 기물이 해금 기물이면 [UnlockInfo], 아니면 null. */
    fun unlockBadge(unitKey: String): UnlockInfo? = data.unlocks[unitKey]

    /** 덱 기물 중 해금 기물만. */
    fun unlockBadges(unitKeys: List<String>): List<UnlockInfo> =
        unitKeys.mapNotNull { data.unlocks[it] }.distinctBy { it.key }

    /** 아키타입 + 현재 레벨/스테이지 기준 레벨 플랜(현재 단계 표시). */
    fun levelPlanLines(archetype: String?, level: Int?, stage: String?): List<LevelStepLine> {
        val plan = data.levelPlans[normalizeArchetype(archetype)] ?: data.levelPlans["standard"] ?: emptyList()
        if (plan.isEmpty()) return emptyList()
        val currentIndex = currentStepIndex(plan, level, stage)
        return plan.mapIndexed { i, step -> LevelStepLine(step, i == currentIndex) }
    }

    /** 대체 기물 추정: 같은 특성 ≥1개 공유, 코스트 ±1, 같은 덱에 없는 기물. */
    fun substitutes(unitKey: String, exclude: Set<String> = emptySet(), max: Int = 3): List<ChampionInfo> {
        val base = data.champions[unitKey] ?: return emptyList()
        val excluded = exclude + unitKey
        return data.champions.values
            .asSequence()
            .filter { it.key !in excluded }
            .filter { it.cost in 1..5 }
            .map { cand ->
                val shared = cand.traits.count { it in base.traits }
                val sameDmg = cand.damageType == base.damageType && base.damageType != "hybrid"
                val costGap = kotlin.math.abs(cand.cost - base.cost)
                Triple(cand, shared, sameDmg to costGap)
            }
            .filter { (_, shared, rest) -> shared >= 1 && rest.second <= 1 }
            .sortedWith(
                compareByDescending<Triple<ChampionInfo, Int, Pair<Boolean, Int>>> { it.second }
                    .thenByDescending { it.third.first }
                    .thenBy { it.third.second }
                    .thenBy { -it.first.cost }
                    .thenBy { it.first.key }
            )
            .take(max)
            .map { it.first }
            .toList()
    }

    fun positioning(archetype: String?): String =
        data.positioning[normalizeArchetype(archetype)] ?: data.positioning["standard"] ?: ""

    private fun normalizeArchetype(archetype: String?): String = when (archetype?.lowercase(Locale.ROOT)) {
        "slowroll", "hyperroll", "fast8", "standard" -> archetype.lowercase(Locale.ROOT)
        else -> "standard"
    }

    private fun currentStepIndex(plan: List<LevelStep>, level: Int?, stage: String?): Int {
        if (level != null) {
            var idx = 0
            for (i in plan.indices) if (plan[i].level <= level) idx = i
            return idx
        }
        // 레벨을 모르면 스테이지로 추정: 2→2-1, 3→3-2, 4→4-2, 5+→마지막
        val major = stage?.let { Regex("([1-7])").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        if (major != null) {
            val targetStage = when (major) {
                1, 2 -> "2-1"
                3 -> "3-2"
                4 -> "4-2"
                else -> "5-1"
            }
            val idx = plan.indexOfFirst { it.stage == targetStage }
            if (idx >= 0) return idx
        }
        return 0
    }

    companion object {
        const val ASSET_NAME = "build_guides_19_2.json"

        fun parse(jsonText: String): BuildGuide {
            val root = JSONObject(jsonText)
            val unlocks = LinkedHashMap<String, UnlockInfo>()
            root.optJSONArray("unlocks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = o.optString("key", "")
                    if (key.isEmpty()) continue
                    unlocks[key] = UnlockInfo(
                        key = key,
                        nameKo = o.optString("name_ko", key),
                        cost = o.optInt("cost", 0),
                        traits = o.optJSONArray("traits").toStringList(),
                        levelReq = o.optInt("level_req", 0),
                        requirementKo = o.optString("requirement_ko", ""),
                        source = o.optString("source", ""),
                    )
                }
            }
            val champions = LinkedHashMap<String, ChampionInfo>()
            root.optJSONObject("champions")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val o = obj.optJSONObject(key) ?: continue
                    champions[key] = ChampionInfo(
                        key = key,
                        nameKo = o.optString("name_ko", key),
                        cost = o.optInt("cost", 0),
                        traits = o.optJSONArray("traits").toStringList(),
                        role = o.optString("role", ""),
                        damageType = o.optString("damage_type", "hybrid"),
                        isTank = o.optBoolean("is_tank", false),
                        isUnlock = o.optBoolean("unlock", false),
                    )
                }
            }
            val traits = LinkedHashMap<String, TraitInfo>()
            root.optJSONObject("traits")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val o = obj.optJSONObject(key) ?: continue
                    val thresholds = ArrayList<Int>()
                    o.optJSONArray("thresholds")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val t = arr.optJSONObject(i) ?: continue
                            thresholds.add(t.optInt("min", 0))
                        }
                    }
                    traits[key] = TraitInfo(
                        key = key,
                        nameKo = o.optString("name_ko", key),
                        type = o.optString("type", ""),
                        thresholds = thresholds,
                    )
                }
            }
            val plans = LinkedHashMap<String, List<LevelStep>>()
            root.optJSONObject("level_plans")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val arch = keys.next()
                    val arr = obj.optJSONArray(arch) ?: continue
                    val steps = ArrayList<LevelStep>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        steps.add(LevelStep(o.optInt("level", 0), o.optString("stage", ""), o.optString("tip", "")))
                    }
                    plans[arch] = steps
                }
            }
            val positioning = LinkedHashMap<String, String>()
            root.optJSONObject("positioning")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    positioning[k] = obj.optString(k, "")
                }
            }
            return BuildGuide(
                BuildGuideData(
                    set = if (root.has("set")) root.optInt("set") else null,
                    patch = root.optString("patch", "").takeIf { it.isNotBlank() },
                    noteKo = root.optString("note_ko", ""),
                    unlockSource = root.optString("unlock_source", ""),
                    unlocks = unlocks,
                    champions = champions,
                    traits = traits,
                    levelPlans = plans,
                    positioning = positioning,
                )
            )
        }

        fun loadFromAssets(context: Context, assetName: String = ASSET_NAME): BuildGuide {
            val text = context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parse(text)
        }

        fun normalize(text: String?): String {
            if (text == null) return ""
            val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)
            return Regex("[^0-9a-z가-힣]").replace(nfkc, "")
        }

        private fun org.json.JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            val out = ArrayList<String>(length())
            for (i in 0 until length()) {
                if (!isNull(i)) out.add(optString(i, ""))
            }
            return out
        }
    }

    /** OCR 텍스트에서 한글 특성 이름을 찾기 위한 (정규화 이름 → key) 목록. */
    fun traitNameIndex(): List<Pair<String, String>> =
        data.traits.values.map { normalize(it.nameKo) to it.key }.filter { it.first.isNotEmpty() }

    /** OCR 텍스트에서 한글 챔피언 이름을 찾기 위한 (정규화 이름 → key) 목록. */
    fun championNameIndex(): List<Pair<String, String>> =
        data.champions.values.map { normalize(it.nameKo) to it.key }.filter { it.first.isNotEmpty() }
}
