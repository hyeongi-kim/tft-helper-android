package com.tfthelper.matcher

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * TFT 덱 매칭 엔진 — `tft-matcher/matcher.py` 의 Kotlin 1:1 포팅.
 *
 * 점수 공식(합계 100 → 최종 0~100):
 *  - unit_overlap 45 : 핵심 기물 1.0 / 궁합 기물 0.40
 *  - item_fit 30     : 핵심 아이템 일치 비율
 *  - meta_bonus 15   : 티어 60% + 통계 40%(평균 순위 55% · 4강률 45%), 통계 null 이면 중립 0.5
 *  - stage_fit 10    : 스테이지·레벨 타이밍 보정(중립 0.50, ±0.25 안팎)
 *
 * 파이썬 원본과의 동치를 위해 반올림은 [roundTo] (HALF_EVEN, 이진 부동소수 기준)로
 * 각 항목 점수를 소수 둘째 자리로 반올림한 뒤 합산한다.
 */
object MetaMatcher {

    const val SCHEMA_VERSION = 1

    val DEFAULT_WEIGHTS = Weights(unitOverlap = 45.0, itemFit = 30.0, metaBonus = 15.0, stageFit = 10.0)
    val WEIGHT_KEYS: List<String> = listOf("unit_overlap", "item_fit", "meta_bonus", "stage_fit")

    /** core_units 대비 비핵심(궁합) 기물 가중치. */
    const val FLEX_UNIT_WEIGHT = 0.40

    // 메타 점수 내부 비율: 티어 60% + 통계(평균 순위 55% · 4강률 45%) 40%
    const val META_TIER_WEIGHT = 0.60
    const val META_STAT_WEIGHT = 0.40
    const val META_PLACE_SHARE = 0.55
    const val META_TOP4_SHARE = 0.45
    /** 통계가 없는 덱(avg_place/top4_rate null)에 쓰는 중립값. */
    const val NEUTRAL_STAT_FACTOR = 0.50
    /** 평균 4.00위 → 만점. */
    const val AVG_PLACE_CEIL = 4.00
    /** 평균 4.55위 → 0점. */
    const val AVG_PLACE_FLOOR = 4.55
    /** 4강률 50% → 0점. */
    const val TOP4_RATE_FLOOR = 50.0
    /** 4강률 60% → 만점. */
    const val TOP4_RATE_CEIL = 60.0

    val TIER_FACTORS: Map<String, Double> = mapOf(
        "S" to 1.0,
        "A" to 0.5,
        "B" to 0.25,
        "C" to 0.0,
        "D" to 0.0,
    )
    const val UNKNOWN_TIER_FACTOR = 0.25

    /** v3.4: 필수 증강이 있는데 아직 없을 때 점수 페널티(실효 점수에서 뺀다). */
    const val MISSING_REQUIRED_AUGMENT_PENALTY = 12.0
    /** v3.4: 필수 증강을 이미 보유/선택했을 때 보너스. */
    const val OWNED_REQUIRED_AUGMENT_BONUS = 3.0

    val ARCHETYPE_LABELS_KO: Map<String, String> = mapOf(
        "slowroll" to "슬로우 롤",
        "fast8" to "패스트 8",
        "hyperroll" to "하이퍼 롤",
        "standard" to "표준",
    )
    val PHASE_LABELS_KO: Map<String, String> = mapOf(
        "early" to "초반",
        "mid" to "중반",
        "late" to "후반",
    )

    private val VALID_ARCHETYPES = setOf("slowroll", "fast8", "hyperroll", "standard")
    private val REQUIRED_COMP_FIELDS = listOf("id", "name_ko", "tier", "core_units", "all_units", "core_items")
    private val LIST_FIELDS = listOf("core_units", "all_units", "core_items")

    /** NFKC + 소문자 + 영문/숫자/한글 이외 문자 제거. ("Kai'Sa" -> "kaisa", "B.F. Sword" -> "bfsword") */
    private val NON_WORD_REGEX = Regex("[^0-9a-z가-힣]+")
    private val STAGE_REGEX = Regex("^\\s*(\\d+)\\s*(?:[-:.]\\s*(\\d+))?")

    // -------------------------------------------------------------------------
    // JSON 파싱 / 검증
    // -------------------------------------------------------------------------

    data class ValidationResult(val ok: Boolean, val message: String)

    /**
     * JSON 문자열을 [MetaDocument] 로 파싱·검증한다.
     *
     * @throws MetaDataError 형식이 잘못되었거나 필수 필드가 없을 때
     */
    fun parseMetaDocument(
        jsonText: String,
        dataSource: String = "직접 전달한 문서",
        dataFile: String? = null,
        dataPath: String? = null,
    ): MetaDocument {
        val root: JSONObject = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            throw MetaDataError("JSON 파싱 실패${dataFile?.let { "($it)" } ?: ""}: ${e.message}")
        }
        val validation = validateMetaJson(root)
        if (!validation.ok) {
            throw MetaDataError("데이터 검증 실패${dataFile?.let { "($it)" } ?: ""}: ${validation.message}")
        }
        val aliasesObj = if (root.has("aliases") && !root.isNull("aliases")) root.optJSONObject("aliases") else null
        return MetaDocument(
            schemaVersion = root.optInt("schema_version", SCHEMA_VERSION),
            set = parseIntOrNull(root, "set"),
            patch = root.optText("patch"),
            aliases = MetaAliases(
                units = parseAliasSection(aliasesObj, "units"),
                items = parseAliasSection(aliasesObj, "items"),
                components = parseAliasSection(aliasesObj, "components"),
            ),
            comps = parseComps(root.getJSONArray("comps")),
            fetchedAt = root.optText("fetched_at"),
            sourceUrl = root.optText("source_url"),
            dataFile = dataFile,
            dataPath = dataPath,
            dataSource = dataSource,
        )
    }

    /** `validate_meta_doc()` 포팅: 매칭 엔진이 쓸 수 있는 형태인지 검사한다. */
    fun validateMetaJson(doc: JSONObject): ValidationResult {
        val comps = doc.optJSONArray("comps")
            ?: return ValidationResult(false, "comps 목록이 없거나 비어 있습니다")
        if (comps.length() == 0) return ValidationResult(false, "comps 목록이 없거나 비어 있습니다")

        val seenIds = HashSet<String>()
        for (i in 0 until comps.length()) {
            val comp = comps.optJSONObject(i)
                ?: return ValidationResult(false, "comps[$i]가 JSON 객체가 아닙니다")
            for (key in REQUIRED_COMP_FIELDS) {
                if (!comp.has(key)) {
                    return ValidationResult(
                        false,
                        "comps[$i](${comp.optText("id") ?: "?"})에 '$key' 필드가 없습니다"
                    )
                }
            }
            val cid = if (comp.isNull("id")) null else comp.optText("id")
            if (cid.isNullOrBlank()) {
                return ValidationResult(false, "comps[$i]의 id가 비어 있습니다")
            }
            if (!seenIds.add(cid)) {
                return ValidationResult(false, "중복된 comp id: $cid")
            }
            for (listKey in LIST_FIELDS) {
                val value = comp.optJSONArray(listKey)
                if (value == null || !isStringList(value)) {
                    return ValidationResult(false, "comps[$i]($cid)의 $listKey 가 문자열 목록이 아닙니다")
                }
            }
            val allUnits = comp.optJSONArray("all_units")!!
            if (allUnits.length() == 0) {
                return ValidationResult(false, "comps[$i]($cid)의 all_units 가 비어 있습니다")
            }
            val coreUnits = comp.optJSONArray("core_units")!!
            if (coreUnits.length() == 0) {
                return ValidationResult(false, "comps[$i]($cid)의 core_units 가 비어 있습니다")
            }
            val allList = allUnits.toStringList()
            val missingCore = coreUnits.toStringList().filter { it !in allList }
            if (missingCore.isNotEmpty()) {
                return ValidationResult(
                    false,
                    "comps[$i]($cid)의 core_units 가 all_units 에 없습니다: $missingCore"
                )
            }
            for (numKey in listOf("avg_place", "top4_rate")) {
                if (!comp.has(numKey) || comp.isNull(numKey)) continue
                if (comp.opt(numKey) !is Number) {
                    return ValidationResult(false, "comps[$i]($cid)의 $numKey 가 숫자 또는 null이 아닙니다")
                }
            }
        }

        if (doc.has("aliases") && !doc.isNull("aliases") && doc.optJSONObject("aliases") == null) {
            return ValidationResult(false, "aliases 가 JSON 객체가 아닙니다")
        }

        return ValidationResult(
            true,
            "덱 ${comps.length()}개 · 패치 ${doc.optText("patch") ?: "?"} · 세트 ${doc.optText("set") ?: "?"}"
        )
    }

    private fun isStringList(arr: JSONArray): Boolean {
        for (i in 0 until arr.length()) {
            if (arr.isNull(i)) return false
            val value = arr.opt(i)
            if (value !is String || value.isBlank()) return false
        }
        return true
    }

    private fun JSONArray.toStringList(): List<String> {
        val out = ArrayList<String>(length())
        for (i in 0 until length()) {
            if (!isNull(i)) out.add(optString(i))
        }
        return out
    }

    private fun parseAliasSection(aliases: JSONObject?, section: String): Map<String, List<String>> {
        val obj = aliases?.optJSONObject(section) ?: return emptyMap()
        val out = LinkedHashMap<String, List<String>>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val canonical = keys.next()
            val arr = obj.optJSONArray(canonical) ?: continue
            out[canonical] = arr.toStringList()
        }
        return out
    }

    private fun parseComps(arr: JSONArray): List<CompDefinition> {
        val out = ArrayList<CompDefinition>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val hints = LinkedHashMap<String, List<String>>()
            val hintsObj = o.optJSONObject("components_hint")
            if (hintsObj != null) {
                val keys = hintsObj.keys()
                while (keys.hasNext()) {
                    val item = keys.next()
                    val recipe = hintsObj.optJSONArray(item) ?: continue
                    hints[item] = recipe.toStringList()
                }
            }
            val unitItems = LinkedHashMap<String, List<String>>()
            o.optJSONObject("unit_items")?.let { ui ->
                val keys = ui.keys()
                while (keys.hasNext()) {
                    val unit = keys.next()
                    val itemsArr = ui.optJSONArray(unit) ?: continue
                    val items = itemsArr.toStringList().filter { it.isNotBlank() }
                    if (items.isNotEmpty()) unitItems[unit] = items
                }
            }
            val unitStars = LinkedHashMap<String, Int>()
            o.optJSONObject("unit_stars")?.let { us ->
                val keys = us.keys()
                while (keys.hasNext()) {
                    val unit = keys.next()
                    val star = us.optInt(unit, 0)
                    if (star > 0) unitStars[unit] = star
                }
            }
            // v3.4: lolchess guideDeck data.augments (추천 증강 key + 한국어 이름)
            val augKeys = o.optJSONArray("augments")?.toStringList()?.filter { it.isNotBlank() } ?: emptyList()
            val augKoRaw = o.optJSONArray("augments_ko")?.toStringList()?.filter { it.isNotBlank() } ?: emptyList()
            val augKo = if (augKoRaw.isNotEmpty()) augKoRaw else augKeys
            val reqObj = o.optJSONObject("required_augment")
            val reqKey = reqObj?.optText("key")?.takeIf { it.isNotBlank() }
            val reqName = reqObj?.optText("name_ko")?.takeIf { it.isNotBlank() } ?: reqKey
            val reqBasis = reqObj?.optText("basis") ?: ""
            out.add(
                CompDefinition(
                    id = o.optText("id") ?: "",
                    nameKo = o.optText("name_ko") ?: (o.optText("id") ?: ""),
                    nameEn = o.optText("name_en") ?: "",
                    tier = o.optText("tier") ?: "",
                    playstyle = o.optText("playstyle") ?: "",
                    archetype = o.optText("archetype") ?: "",
                    avgPlace = o.optDoubleOrNull("avg_place"),
                    top4Rate = o.optDoubleOrNull("top4_rate"),
                    coreUnits = o.optJSONArray("core_units")?.toStringList() ?: emptyList(),
                    allUnits = o.optJSONArray("all_units")?.toStringList() ?: emptyList(),
                    coreItems = o.optJSONArray("core_items")?.toStringList() ?: emptyList(),
                    componentsHint = hints,
                    unitItems = unitItems,
                    unitStars = unitStars,
                    notesKo = o.optText("notes_ko") ?: "",
                    sourceId = o.optText("source_id"),
                    augmentKeys = augKeys,
                    recommendedAugmentsKo = augKo,
                    requiredAugmentKey = reqKey,
                    requiredAugmentNameKo = reqName,
                    requiredAugmentBasisKo = reqBasis,
                )
            )
        }
        return out
    }

    private fun JSONObject.optText(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return opt(key)?.toString()
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key)) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull()
            else -> null
        }
    }

    private fun parseIntOrNull(o: JSONObject, key: String): Int? {
        if (!o.has(key) || o.isNull(key)) return null
        return when (val v = o.opt(key)) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull()
            else -> null
        }
    }

    // -------------------------------------------------------------------------
    // 이름 정규화 & 별칭(한/영) 해석
    // -------------------------------------------------------------------------

    fun normalizeName(text: String?): String {
        if (text == null) return ""
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)
        return NON_WORD_REGEX.replace(nfkc, "")
    }

    private fun hasHangul(text: String): Boolean = text.any { it in '\uAC00'..'\uD7A3' }

    private fun buildSectionIndex(
        aliasSection: Map<String, List<String>>?,
        extraNames: List<String>,
    ): Pair<Map<String, String>, List<String>> {
        val index = LinkedHashMap<String, String>()
        val canonicals = ArrayList<String>()
        aliasSection?.forEach { (canonical, alts) ->
            val key = normalizeName(canonical)
            if (key.isNotEmpty() && !index.containsKey(key)) {
                index[key] = canonical
                canonicals.add(canonical)
            }
            for (alt in alts) {
                val altKey = normalizeName(alt)
                if (altKey.isNotEmpty() && !index.containsKey(altKey)) {
                    index[altKey] = canonical
                }
            }
        }
        for (name in extraNames) {
            val key = normalizeName(name)
            if (key.isNotEmpty() && !index.containsKey(key)) {
                index[key] = name
                canonicals.add(name)
            }
        }
        return index to canonicals
    }

    /** 대표 이름 → 화면 표시용 한국어 이름. */
    private fun buildKoMap(aliasSection: Map<String, List<String>>?): Map<String, String> {
        val ko = LinkedHashMap<String, String>()
        aliasSection?.forEach { (canonical, alts) ->
            if (!ko.containsKey(canonical)) ko[canonical] = canonical
            for (alt in alts) {
                if (hasHangul(alt)) {
                    ko[canonical] = alt
                    break
                }
            }
        }
        return ko
    }

    /**
     * 파이썬 `difflib.get_close_matches(n=1, cutoff=0.6)` 상당.
     * SequenceMatcher.ratio() = 2*M/T (M = 일치 블록 길이 합) 를 재귀적 최장 일치 블록으로 계산한다.
     */
    private fun suggest(raw: String, index: Map<String, String>): String? {
        val key = normalizeName(raw)
        if (key.isEmpty() || index.isEmpty()) return null
        var bestKey: String? = null
        var bestScore = 0.0
        for (candidate in index.keys) {
            val ratio = sequenceRatio(key, candidate)
            if (ratio >= SUGGEST_CUTOFF && ratio > bestScore) {
                bestScore = ratio
                bestKey = candidate
            }
        }
        return bestKey?.let { index[it] }
    }

    private const val SUGGEST_CUTOFF = 0.6

    private fun sequenceRatio(a: String, b: String): Double {
        val total = a.length + b.length
        if (total == 0) return 1.0
        return 2.0 * matchingBlockTotal(a, 0, a.length, b, 0, b.length) / total
    }

    private fun matchingBlockTotal(a: String, alo: Int, ahi: Int, b: String, blo: Int, bhi: Int): Int {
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
            matchingBlockTotal(a, alo, bestI, b, blo, bestJ) +
            matchingBlockTotal(a, bestI + bestSize, ahi, b, bestJ + bestSize, bhi)
    }

    // -------------------------------------------------------------------------
    // 스테이지 / 단계 / 운영 성향 해석
    // -------------------------------------------------------------------------

    /** "3-2" -> (3, 2), "4" -> (4, null), null/"" -> (null, null). */
    fun parseStage(stage: String?): Pair<Int?, Int?> {
        if (stage == null) return null to null
        val m = STAGE_REGEX.find(stage) ?: return null to null
        val major = m.groupValues.getOrNull(1)?.toIntOrNull()
        val minor = m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }?.toIntOrNull()
        return major to minor
    }

    /** 스테이지(없으면 레벨)로 게임 단계를 early / mid / late 로 나눈다. */
    fun classifyPhase(stage: String?, level: Int?): String? {
        val (major, _) = parseStage(stage)
        if (major != null) {
            return when {
                major <= 3 -> "early"
                major == 4 -> "mid"
                else -> "late"
            }
        }
        if (level != null) {
            return when {
                level >= 8 -> "late"
                level >= 6 -> "mid"
                else -> "early"
            }
        }
        return null
    }

    /** 덱의 운영 성향: slowroll / fast8 / hyperroll / standard. */
    fun compArchetype(comp: CompDefinition): String {
        val explicit = comp.archetype.trim().lowercase(Locale.ROOT)
        if (explicit in VALID_ARCHETYPES) return explicit
        val playstyle = comp.playstyle.lowercase(Locale.ROOT)
        return when {
            playstyle.contains("fast") -> "fast8"
            playstyle.contains("hyper") -> "hyperroll"
            playstyle.contains("slow") || playstyle.contains("roll") || playstyle.contains("리롤") -> "slowroll"
            else -> "standard"
        }
    }

    /** 0~1 타이밍 보정 계수(중립 0.5). 과하게 흔들지 않도록 ±0.25 안팎으로 조정한다. */
    fun stageFitFactor(archetype: String, phase: String?, level: Int?, coreHitRatio: Double): Double {
        var factor = 0.50
        when (phase) {
            "early" -> when (archetype) {
                "slowroll" -> if (coreHitRatio >= 1.0 / 3.0) factor += 0.20
                "hyperroll" -> if (coreHitRatio > 0.0) factor += 0.25
                "fast8" -> factor -= 0.10
            }
            "mid" -> when (archetype) {
                "slowroll" -> if (coreHitRatio >= 1.0 / 3.0) factor += 0.15
                "hyperroll" -> if (coreHitRatio > 0.0) factor += 0.15
                // fast8 은 중반 중립
            }
            "late" -> when (archetype) {
                "fast8" -> factor += 0.25
                "slowroll" -> factor -= 0.15
                "hyperroll" -> factor -= 0.25
            }
        }
        if (level != null) {
            if (archetype == "fast8") {
                if (level >= 8) factor += 0.25 else if (level <= 5) factor -= 0.05
            } else if (archetype == "slowroll" || archetype == "hyperroll") {
                if (level >= 8) factor -= 0.15
            }
        }
        return clamp(factor, 0.0, 1.0)
    }

    /**
     * 0~1 메타 계수: 티어 60% + 통계 40%(평균 순위 55%, 4강률 45%).
     * avg_place / top4_rate 가 없으면 통계 자리는 중립 0.5 로 둔다.
     */
    fun metaRatio(comp: CompDefinition): Double {
        val tier = comp.tier.trim().uppercase(Locale.ROOT)
        val tierFactor = TIER_FACTORS[tier] ?: UNKNOWN_TIER_FACTOR

        val placeFactor = comp.avgPlace?.let {
            clamp((AVG_PLACE_FLOOR - it) / (AVG_PLACE_FLOOR - AVG_PLACE_CEIL), 0.0, 1.0)
        } ?: NEUTRAL_STAT_FACTOR

        val top4Factor = comp.top4Rate?.let {
            clamp((it - TOP4_RATE_FLOOR) / (TOP4_RATE_CEIL - TOP4_RATE_FLOOR), 0.0, 1.0)
        } ?: NEUTRAL_STAT_FACTOR

        val statFactor = META_PLACE_SHARE * placeFactor + META_TOP4_SHARE * top4Factor
        return clamp(META_TIER_WEIGHT * tierFactor + META_STAT_WEIGHT * statFactor, 0.0, 1.0)
    }

    private fun clamp(value: Double, lo: Double = 0.0, hi: Double = 1.0): Double = max(lo, min(hi, value))

    // -------------------------------------------------------------------------
    // 가중치
    // -------------------------------------------------------------------------

    /** 가중치를 정규화해 합계 100 으로 맞춘다(점수 스케일 0~100 유지). */
    fun normalizeWeights(weights: Weights? = null): Map<String, Double> {
        val w = LinkedHashMap<String, Double>()
        w["unit_overlap"] = weights?.unitOverlap ?: DEFAULT_WEIGHTS.unitOverlap
        w["item_fit"] = weights?.itemFit ?: DEFAULT_WEIGHTS.itemFit
        w["meta_bonus"] = weights?.metaBonus ?: DEFAULT_WEIGHTS.metaBonus
        w["stage_fit"] = weights?.stageFit ?: DEFAULT_WEIGHTS.stageFit
        if (w.values.any { it < 0.0 }) throw IllegalArgumentException("가중치는 0보다 작을 수 없습니다")
        val total = w.values.sum()
        if (total <= 0.0) throw IllegalArgumentException("가중치 합은 0보다 커야 합니다")
        if (abs(total - 100.0) > 1e-9) {
            for (key in w.keys.toList()) {
                w[key] = w.getValue(key) * 100.0 / total
            }
        }
        return w
    }

    // -------------------------------------------------------------------------
    // 점수 계산
    // -------------------------------------------------------------------------

    /** 파이썬 `round(x, digits)` 와 같은 방식(이진 부동소수 정확값 기준 HALF_EVEN). */
    private fun roundTo(value: Double, digits: Int): Double =
        BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN).toDouble()

    private fun koList(names: List<String>, koMap: Map<String, String>): String =
        names.joinToString(", ") { koMap[it] ?: it }

    private fun formatFixed(value: Double, digits: Int): String =
        String.format(Locale.US, "%.${digits}f", value)

    /** 보유 조각(components)으로 바로 조합 가능한 필요한 아이템 목록. */
    private fun craftableItems(
        comp: CompDefinition,
        neededItems: List<String>,
        componentCounts: Map<String, Int>,
    ): List<String> {
        if (componentCounts.isEmpty() || neededItems.isEmpty()) return emptyList()
        val craftable = ArrayList<String>()
        for (item in neededItems) {
            val recipe = comp.componentsHint[item] ?: continue
            if (recipe.size != 2) continue
            val need = HashMap<String, Int>()
            for (c in recipe) {
                val key = normalizeName(c)
                need[key] = (need[key] ?: 0) + 1
            }
            if (need.all { (key, count) -> (componentCounts[key] ?: 0) >= count }) {
                craftable.add(item)
            }
        }
        return craftable
    }

    /** `build_reason_ko()` 포팅. */
    fun buildReasonKo(
        comp: CompDefinition,
        rec: ScoredComp,
        phase: String?,
        stageLabel: String?,
        koUnit: Map<String, String>,
        koItem: Map<String, String>,
    ): String {
        val coreTotal = comp.coreUnits.size
        val itemTotal = comp.coreItems.size
        val matchedCore = rec.matchedCoreUnits
        val matchedFlex = rec.matchedFlexUnits
        val matchedItems = rec.matchedItems
        val missingCore = rec.missingCoreUnits
        val neededItems = rec.neededItems

        val sentences = ArrayList<String>()

        // 1) 현재 보유 현황
        if (matchedCore.isNotEmpty() || matchedFlex.isNotEmpty() || matchedItems.isNotEmpty()) {
            val chunks = ArrayList<String>()
            if (matchedCore.isNotEmpty()) {
                chunks.add("핵심 기물 ${matchedCore.size}/$coreTotal(${koList(matchedCore, koUnit)})")
            } else if (coreTotal > 0) {
                chunks.add("핵심 기물 0/$coreTotal")
            }
            if (matchedFlex.isNotEmpty()) {
                chunks.add("궁합 기물 ${matchedFlex.size}명(${koList(matchedFlex, koUnit)})")
            }
            if (matchedItems.isNotEmpty()) {
                chunks.add("핵심 아이템 ${matchedItems.size}/$itemTotal(${koList(matchedItems, koItem)})")
            } else if (itemTotal > 0) {
                chunks.add("핵심 아이템 0/$itemTotal")
            }
            sentences.add(chunks.joinToString(" · ") + " 확보.")
        } else {
            sentences.add("보유 기물·아이템 중 겹치는 카드가 없어 메타 기준으로 추천했어요.")
        }

        // 2) 부족한 것 / 조합 가능
        val needed = ArrayList<String>()
        if (missingCore.isNotEmpty()) {
            needed.add("핵심 기물 ${koList(missingCore, koUnit)}")
        }
        if (neededItems.isNotEmpty()) {
            needed.add("아이템 ${koList(neededItems, koItem)}")
        }
        if (needed.isNotEmpty()) {
            sentences.add("아직 필요한 것: " + needed.joinToString(" / ") + ".")
        } else if (coreTotal > 0 && itemTotal > 0) {
            sentences.add("핵심 기물과 핵심 아이템을 모두 갖췄어요.")
        }
        if (rec.craftableItems.isNotEmpty()) {
            sentences.add("보유 조각으로 ${koList(rec.craftableItems, koItem)} 조합이 가능해요.")
        }

        // 3) 메타 + 타이밍
        val metaBits = ArrayList<String>()
        val tier = comp.tier
        if (tier.isNotBlank()) {
            metaBits.add("${tier.uppercase(Locale.ROOT)}등급")
        }
        comp.avgPlace?.let { metaBits.add("평균 ${formatFixed(it, 2)}위") }
        comp.top4Rate?.let { metaBits.add("4강률 ${formatFixed(it, 1)}%") }
        val metaTxt = metaBits.joinToString(" · ")

        val archetype = rec.archetype
        val archTxt = ARCHETYPE_LABELS_KO[archetype] ?: archetype
        val fit = rec.stageFitRatio
        val whenText = stageLabel ?: (if (phase != null) PHASE_LABELS_KO[phase] ?: "" else "")
        val timingTxt = when {
            phase == null -> "${archTxt} 운영 기준으로 무난한 후보예요."
            fit >= 0.68 -> "지금($whenText) 시점 ${archTxt} 운영에 잘 맞아요."
            fit <= 0.32 -> "지금($whenText) 시점은 ${archTxt} 운영 타이밍과 조금 어긋나요."
            else -> "지금($whenText) 시점 ${archTxt} 운영에 무난해요."
        }

        if (metaTxt.isNotEmpty()) {
            sentences.add("${metaTxt} 메타이고 ${timingTxt}")
        } else {
            sentences.add(timingTxt)
        }
        return sentences.joinToString(" ")
    }

    /** `build_pivot_hint_ko()` 포팅: 다음 행동 방향(현재 덱 유지 / 전환 / 후보 탐색). */
    fun buildPivotHintKo(comp: CompDefinition, rec: ScoredComp, koUnit: Map<String, String>): String {
        val coreTotal = comp.coreUnits.size
        val hit = rec.coreHitRatio
        if (coreTotal > 0 && hit >= 2.0 / 3.0) {
            return "지금 보드에서 바로 이 덱으로 진행하세요."
        }
        if (hit > 0.0 || rec.itemHitRatio > 0.0) {
            val missing = rec.missingCoreUnits
            if (missing.isNotEmpty()) {
                return "보유 카드에서 이 덱으로 전환하는 방향이 좋아요. 부족: ${koList(missing, koUnit)}."
            }
            return "보유 카드에서 이 덱으로 전환하는 방향이 좋아요."
        }
        return "겹치는 카드가 적어요 — 메타 상위 후보이니 리롤·레벨업 후 피벗을 고려하세요."
    }

    private fun scoreComp(
        comp: CompDefinition,
        state: PlayerState,
        units: Set<String>,
        items: Set<String>,
        componentCounts: Map<String, Int>,
        phase: String?,
        stageLabel: String?,
        weights: Map<String, Double>,
        koUnit: Map<String, String>,
        koItem: Map<String, String>,
        ownedAugmentsNorm: Set<String>,
    ): ScoredComp {
        val coreUnits = comp.coreUnits
        val allUnits = comp.allUnits
        val coreSet = coreUnits.toSet()
        val flexUnits = allUnits.filter { it !in coreSet }

        val matchedCore = coreUnits.filter { it in units }
        val matchedFlex = flexUnits.filter { it in units }

        val rawUnit = matchedCore.size * 1.0 + matchedFlex.size * FLEX_UNIT_WEIGHT
        val unitRatio = clamp(rawUnit / max(1, coreUnits.size))
        val unitScore = roundTo(weights.getValue("unit_overlap") * unitRatio, 2)

        val coreItems = comp.coreItems
        val matchedItems = coreItems.filter { it in items }
        val neededItems = coreItems.filter { it !in items }
        val itemRatio = if (coreItems.isNotEmpty()) {
            clamp(matchedItems.size.toDouble() / max(1, coreItems.size))
        } else 0.0
        val itemScore = roundTo(weights.getValue("item_fit") * itemRatio, 2)

        val mRatio = metaRatio(comp)
        val metaScore = roundTo(weights.getValue("meta_bonus") * mRatio, 2)

        val archetype = compArchetype(comp)
        val coreHitRatio = if (coreUnits.isNotEmpty()) matchedCore.size.toDouble() / coreUnits.size else 0.0
        val sf = stageFitFactor(archetype, phase, state.level, coreHitRatio)
        val stageScore = roundTo(weights.getValue("stage_fit") * sf, 2)

        val total = roundTo(unitScore + itemScore + metaScore + stageScore, 2)

        // v3.4: 필수 증강(전용/상징 덱) 미보유 페널티 · 보유 보너스
        val reqKey = comp.requiredAugmentKey
        val reqName = comp.requiredAugmentNameKo
        val hasRequired = !reqKey.isNullOrBlank() || !reqName.isNullOrBlank()
        val reqOwned = if (!hasRequired) true else {
            val reqNormName = normalizeName(reqName)
            val reqNormKey = normalizeName(reqKey)
            ownedAugmentsNorm.any { it.isNotEmpty() && (it == reqNormName || it == reqNormKey) }
        }
        val missingReq = hasRequired && !reqOwned
        val penalty = if (missingReq) roundTo(MISSING_REQUIRED_AUGMENT_PENALTY, 2) else 0.0
        val bonus = if (hasRequired && reqOwned) roundTo(OWNED_REQUIRED_AUGMENT_BONUS, 2) else 0.0
        val craftable = craftableItems(comp, neededItems, componentCounts)

        val matchedUnits = matchedCore + matchedFlex
        val missingCore = coreUnits.filter { it !in units }

        var rec = ScoredComp(
            compId = comp.id,
            nameKo = comp.nameKo.ifEmpty { comp.id },
            nameEn = comp.nameEn,
            tier = comp.tier.ifEmpty { null },
            playstyle = comp.playstyle.ifEmpty { null },
            archetype = archetype,
            score = total,
            unitScore = unitScore,
            itemScore = itemScore,
            metaScore = metaScore,
            stageScore = stageScore,
            unitRatio = roundTo(unitRatio, 3),
            itemRatio = roundTo(itemRatio, 3),
            metaRatio = roundTo(mRatio, 3),
            stageFitRatio = roundTo(sf, 3),
            coreHitRatio = roundTo(coreHitRatio, 3),
            itemHitRatio = roundTo(itemRatio, 3),
            matchedUnits = matchedUnits,
            matchedCoreUnits = matchedCore,
            matchedFlexUnits = matchedFlex,
            missingCoreUnits = missingCore,
            matchedItems = matchedItems,
            neededItems = neededItems,
            craftableItems = craftable,
            matchedUnitsKo = matchedUnits.map { koUnit[it] ?: it },
            matchedCoreUnitsKo = matchedCore.map { koUnit[it] ?: it },
            matchedFlexUnitsKo = matchedFlex.map { koUnit[it] ?: it },
            missingCoreUnitsKo = missingCore.map { koUnit[it] ?: it },
            matchedItemsKo = matchedItems.map { koItem[it] ?: it },
            neededItemsKo = neededItems.map { koItem[it] ?: it },
            craftableItemsKo = craftable.map { koItem[it] ?: it },
            coreUnitsKo = coreUnits.map { koUnit[it] ?: it },
            coreItemsKo = coreItems.map { koItem[it] ?: it },
            notesKo = comp.notesKo,
            sourceId = comp.sourceId,
            requiredAugmentNameKo = if (hasRequired) reqName else null,
            requiredAugmentOwned = reqOwned,
            missingRequiredAugment = missingReq,
            augmentPenalty = penalty,
            augmentBonus = bonus,
            recommendedAugmentsKo = comp.recommendedAugmentsKo,
        )
        val reason = buildReasonKo(comp, rec, phase, stageLabel, koUnit, koItem)
        val pivot = buildPivotHintKo(comp, rec, koUnit)
        rec = rec.copy(reasonKo = reason, pivotHintKo = pivot)
        return rec
    }

    // -------------------------------------------------------------------------
    // 메인 추천 API
    // -------------------------------------------------------------------------

    /**
     * 현재 상태를 받아 상위 N개 덱 추천 결과를 돌려준다.
     *
     * @param topN null 이면 모든 덱
     * @throws IllegalArgumentException topN < 1 이거나 가중치가 잘못된 경우
     */
    fun recommend(
        state: PlayerState,
        doc: MetaDocument,
        topN: Int? = 3,
        weights: Weights? = null,
    ): MatchResult {
        if (topN != null && topN < 1) throw IllegalArgumentException("top_n 은 1 이상이어야 합니다")

        val w = normalizeWeights(weights)
        val aliases = doc.aliases
        val comps = doc.comps

        val unitExtra = ArrayList<String>()
        val itemExtra = ArrayList<String>()
        val compExtra = ArrayList<String>()
        for (c in comps) {
            unitExtra.addAll(c.coreUnits)
            unitExtra.addAll(c.allUnits)
            itemExtra.addAll(c.coreItems)
            for (recipe in c.componentsHint.values) compExtra.addAll(recipe)
        }

        val (unitIndex, _) = buildSectionIndex(aliases.units, unitExtra)
        val (itemIndex, _) = buildSectionIndex(aliases.items, itemExtra)
        val (compIndex, _) = buildSectionIndex(aliases.components, compExtra)

        val koUnit = buildKoMap(aliases.units)
        val koItem = buildKoMap(aliases.items)
        val koComp = buildKoMap(aliases.components)

        val warnings = ArrayList<String>()

        fun resolveNames(
            rawNames: List<String>,
            index: Map<String, String>,
            kind: String,
            koMap: Map<String, String>,
        ): List<String> {
            val resolved = ArrayList<String>()
            val seen = HashSet<String>()
            for (raw in rawNames) {
                val key = normalizeName(raw)
                if (key.isEmpty()) continue
                val canonical = index[key]
                if (canonical == null) {
                    val suggestion = suggest(raw, index)
                    val hint = if (suggestion != null) " 혹시 '${koMap[suggestion] ?: suggestion}'?" else ""
                    warnings.add("알 수 없는 $kind: '$raw' — 무시했습니다.$hint")
                    continue
                }
                if (seen.add(canonical)) resolved.add(canonical)
            }
            return resolved
        }

        val unitsList = resolveNames(flattenNames(state.units), unitIndex, "기물", koUnit)
        val itemsList = resolveNames(flattenNames(state.items), itemIndex, "아이템", koItem)
        val compsList = resolveNames(flattenNames(state.components), compIndex, "조각", koComp)

        val unitsSet = unitsList.toSet()
        val itemsSet = itemsList.toSet()
        // v3.4: 보유/선택 증강 정규화 집합 (증강 이름·key 모두 허용)
        val ownedAugmentsNorm = state.ownedAugments.map { normalizeName(it) }.filter { it.isNotEmpty() }.toSet()
        val componentCounts = HashMap<String, Int>()
        for (c in compsList) {
            val key = normalizeName(c)
            componentCounts[key] = (componentCounts[key] ?: 0) + 1
        }

        val stage = state.stage?.trim()?.takeIf { it.isNotEmpty() }
        val phase = classifyPhase(stage, state.level)
        val stageLabel = stage

        var scored = comps.map { comp ->
            scoreComp(
                comp = comp,
                state = state,
                units = unitsSet,
                items = itemsSet,
                componentCounts = componentCounts,
                phase = phase,
                stageLabel = stageLabel,
                weights = w,
                koUnit = koUnit,
                koItem = koItem,
                ownedAugmentsNorm = ownedAugmentsNorm,
            )
        }
        // v3.4: 필수 증강 미보유 덱은 페널티를 반영한 실효 점수(effectiveScore)로 정렬한다.
        scored = scored.sortedWith(
            compareBy<ScoredComp> { -it.effectiveScore }
                .thenBy { -it.unitScore }
                .thenBy { -it.itemScore }
                .thenBy { -it.metaScore }
                .thenBy { it.compId }
        )
        if (topN != null) scored = scored.take(topN)
        val recommendations = scored.mapIndexed { index, rec -> rec.copy(rank = index + 1) }

        return MatchResult(
            schemaVersion = SCHEMA_VERSION,
            set = doc.set,
            patch = doc.patch,
            dataFile = doc.dataFile,
            dataPath = doc.dataPath,
            dataSource = doc.dataSource,
            compCount = comps.size,
            input = InputSnapshot(
                units = unitsList,
                items = itemsList,
                components = compsList,
                stage = stage,
                level = state.level,
            ),
            inputKo = InputKoSnapshot(
                units = unitsList.map { koUnit[it] ?: it },
                items = itemsList.map { koItem[it] ?: it },
                components = compsList.map { koComp[it] ?: it },
                stage = stage,
                level = state.level,
                phase = phase,
            ),
            weights = w,
            warnings = warnings,
            recommendations = recommendations,
        )
    }

    /** 파이썬 `_as_name_list()` 처럼 각 항목을 쉼표로도 나눠 빈 토큰을 제거한다. */
    private fun flattenNames(values: List<String>): List<String> {
        val out = ArrayList<String>()
        for (value in values) {
            for (part in value.split(',')) {
                val trimmed = part.trim()
                if (trimmed.isNotEmpty()) out.add(trimmed)
            }
        }
        return out
    }
}
