package com.tfthelper.vision

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.tfthelper.guide.BuildGuide
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * OCR 텍스트 파서(순수 함수 모음 — Android/ML Kit 없이 단위 테스트 가능).
 *
 * 검증된 ROI 크롭에서 읽은 줄 목록을 다음과 같이 해석한다.
 *  - stage_round   → "3-2"        ([parseStageRound])
 *  - level_xp      → 레벨 1~10    ([parseLevel])
 *  - gold_streak   → 골드 0~999   ([parseGold])
 *  - synergy_panel → 특성(한글명→key)+카운트 ([parseTraitHits]) / 기물 이름 ([parseChampionHits])
 *  - augment_cards → 증강 3장 이름 매칭 ([parseAugmentOffers])
 */
object OcrTextParser {

    private val STAGE_RE = Regex("(?<![0-9])([1-7])\\s*[-–—~]\\s*([1-7])(?![0-9])")
    private val LEVEL_RE = Regex("(?:Lv\\.?|LV\\.?|레벨)\\s*([1-9]|10)")
    private val NUMBER_RE = Regex("([0-9]{1,3}(?:,[0-9]{3})*|[0-9]{1,3})")
    private val COUNT_RE = Regex("([0-9]{1,2})\\s*/?\\s*([0-9]{1,2})?")
    private val PART_SPLIT_RE = Regex("\\s{2,}|[|/·]")

    fun normalize(text: String?): String {
        if (text == null) return ""
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)
        return Regex("[^0-9a-z가-힣]").replace(nfkc, "")
    }

    /** "2-3" · "3-2" · "4-2" · "5-2" 같은 스테이지-라운드. */
    fun parseStageRound(lines: List<String>): String? {
        for (line in lines) {
            val m = STAGE_RE.find(line) ?: continue
            val major = m.groupValues[1].toIntOrNull() ?: continue
            val minor = m.groupValues[2].toIntOrNull() ?: continue
            if (major in 2..7 && minor in 1..7) return "$major-$minor"
        }
        for (line in lines) {
            val m = STAGE_RE.find(line) ?: continue
            return "${m.groupValues[1]}-${m.groupValues[2]}"
        }
        return null
    }

    /** level_xp ROI 에서 현재 레벨(1~10). "Lv.6" / "레벨 7" / 단독 숫자 순으로 시도. */
    fun parseLevel(lines: List<String>): Int? {
        for (line in lines) {
            val m = LEVEL_RE.find(line) ?: continue
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 1..10) return v
        }
        for (line in lines) {
            val v = line.trim().trimEnd('.').toIntOrNull()
            if (v != null && v in 1..10) return v
        }
        for (line in lines) {
            if (line.contains("/")) continue // 경험치 "12/20" 같은 표기는 레벨이 아님
            for (tok in line.split(' ', '\n', '\t')) {
                val v = tok.trim().trimEnd('.').toIntOrNull()
                if (v != null && v in 1..10) return v
            }
        }
        return null
    }

    /** gold_streak ROI 에서 골드(0~999). "골드" 키워드 → 순수 숫자 줄 → 줄 내 최댓값 순. */
    fun parseGold(lines: List<String>): Int? {
        for (line in lines) {
            if (line.contains("골드") || line.contains("G ") || line.contains("G:")) {
                val m = NUMBER_RE.find(line) ?: continue
                val v = m.value.replace(",", "").toIntOrNull()
                if (v != null && v in 0..999) return v
            }
        }
        for (line in lines) {
            val v = line.trim().replace(",", "").toIntOrNull()
            if (v != null && v in 0..999) return v
        }
        var best: Int? = null
        for (line in lines) {
            for (m in NUMBER_RE.findAll(line)) {
                val v = m.value.replace(",", "").toIntOrNull() ?: continue
                val currentBest = best
                if (v in 0..999 && (currentBest == null || v > currentBest)) best = v
            }
        }
        return best
    }

    data class TraitHit(val key: String, val nameKo: String, val count: Int?)

    /**
     * synergy_panel 줄 목록에서 한글 특성 이름을 찾는다.
     * @param traitIndex (정규화 한글 이름 → 특성 key) 목록 — [BuildGuide.traitNameIndex].
     */
    fun parseTraitHits(
        lines: List<String>,
        traitIndex: List<Pair<String, String>>,
        traitNameKo: (String) -> String = { it },
    ): List<TraitHit> {
        val hits = LinkedHashMap<String, TraitHit>()
        for (line in lines) {
            val normLine = normalize(line)
            if (normLine.isEmpty()) continue
            for ((normName, key) in traitIndex) {
                if (normName.isEmpty()) continue
                if (hits.containsKey(key)) continue
                // v3.2: 1글자 특성 이름(예: "락" — 65255 실스샷)은 줄 전체가 정확히 같을 때만 허용
                val matched = if (normName.length >= 2) {
                    normLine.contains(normName)
                } else {
                    normLine == normName
                }
                if (matched) {
                    val m = COUNT_RE.find(line)
                    val count = m?.groupValues?.get(1)?.toIntOrNull()
                    hits[key] = TraitHit(key, traitNameKo(key), count)
                }
            }
        }
        return hits.values.toList()
    }

    /** synergy_panel 등에서 한글 챔피언 이름이 보이면 canonical key 로 (보조 인식). */
    fun parseChampionHits(lines: List<String>, championIndex: List<Pair<String, String>>): List<String> {
        val hits = LinkedHashSet<String>()
        for (line in lines) {
            val normLine = normalize(line)
            if (normLine.length < 2) continue
            for ((normName, key) in championIndex) {
                if (normName.length >= 2 && normLine.contains(normName)) hits.add(key)
            }
        }
        return hits.toList()
    }

    /**
     * 증강 선택 화면(3장 카드)의 줄 목록에서 증강 이름을 찾는다.
     * [matcher] 는 줄 하나를 받아 매칭된 증강 표시 이름을 돌려주는 함수(보통 [com.tfthelper.augment.AugmentAdvisor.matchOne]).
     */
    fun parseAugmentOffers(lines: List<String>, matcher: (String) -> String?): List<String> {
        val found = LinkedHashSet<String>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            matcher(line)?.let { found.add(it) }
            if (line.length >= 12) {
                for (part in line.split(PART_SPLIT_RE)) {
                    val p = part.trim()
                    if (p.length >= 3) matcher(p)?.let { found.add(it) }
                }
            }
        }
        return found.toList()
    }

    /**
     * v3.1: 모루(유물/빛나는 아이템) 3~4지선다 OCR 줄에서 **엄격 일치**하는 아이템만 뽑는다.
     *
     * @param nameIndex (정규화 아이템 한국어 이름 → 표시 이름) — [com.tfthelper.item.ItemCatalog.strictSpecialNameIndex].
     *   정규화 줄이 이름과 정확히 같거나, 이름 앞부분 + 남는 글자 2자 이하(OCR 꼬리표)일 때만 채택한다.
     *   그래서 일반 아이템 이름(무한의 대검) · 증강 이름 · 스테이지/골드 같은 게임 텍스트는 매칭되지 않는다.
     */
    fun parseAnvilOffers(lines: List<String>, nameIndex: List<Pair<String, String>>): List<String> {
        if (nameIndex.isEmpty()) return emptyList()
        val map = HashMap<String, String>(nameIndex.size)
        for ((name, display) in nameIndex) {
            if (name.length >= 2) map.putIfAbsent(name, display)
        }
        val found = LinkedHashSet<String>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            strictItemMatch(line, map)?.let { found.add(it) }
            for (part in line.split(PART_SPLIT_RE)) {
                val p = part.trim()
                if (p.isNotEmpty()) strictItemMatch(p, map)?.let { found.add(it) }
            }
        }
        return found.toList()
    }

    private fun strictItemMatch(candidate: String, map: Map<String, String>): String? {
        val n = normalize(candidate)
        if (n.length < 2) return null
        map[n]?.let { return it }
        var best: String? = null
        var bestLen = 0
        for ((name, display) in map) {
            if (name.length < 2) continue
            if (n.startsWith(name) && n.length - name.length <= 2 && name.length > bestLen) {
                best = display
                bestLen = name.length
            }
        }
        return best
    }

    /**
     * v3.2: 상점 이름 스트립 / 기물 정보창 / 조각 모루 4지선다에서 **엄격 일치**하는 이름만 뽑는다.
     *
     * - 정규화 줄 전체가 이름과 정확히 같거나, 이름 앞부분 + 남는 글자 1자 이하(OCR 꼬리표, 예 "타릭 1")일 때만 채택.
     * - 한 줄에 여러 이름이 붙어 읽히면(예 "니코 1 올라프 1 카타리나 1") 공백 토큰 1~3개 묶음을 좌→우로 훑어 찾는다.
     *
     * @param nameIndex (정규화 이름 → 표시 이름) 목록
     */
    fun parseStrictNameOffers(lines: List<String>, nameIndex: List<Pair<String, String>>): List<String> {
        if (nameIndex.isEmpty()) return emptyList()
        val map = HashMap<String, String>(nameIndex.size)
        for ((name, display) in nameIndex) {
            if (name.length >= 2) map.putIfAbsent(name, display)
        }
        if (map.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val whole = strictNameMatch(line, map)
            if (whole != null) {
                found.add(whole)
                continue
            }
            val tokens = line.split(Regex("\\s+")).filter { it.isNotBlank() }
            var i = 0
            while (i < tokens.size) {
                var matched = false
                val maxN = minOf(3, tokens.size - i)
                for (n in maxN downTo 1) {
                    val cand = tokens.subList(i, i + n).joinToString(" ")
                    val hit = strictNameMatch(cand, map)
                    if (hit != null) {
                        found.add(hit)
                        i += n
                        matched = true
                        break
                    }
                }
                if (!matched) i++
            }
        }
        return found.toList()
    }

    private fun strictNameMatch(candidate: String, map: Map<String, String>): String? {
        val n = normalize(candidate)
        if (n.length < 2) return null
        map[n]?.let { return it }
        var best: String? = null
        var bestLen = 0
        for ((name, display) in map) {
            if (name.length < 2) continue
            if (n.startsWith(name) && n.length - name.length <= 1 && name.length > bestLen) {
                best = display
                bestLen = name.length
            }
        }
        return best
    }
}

/**
 * Google ML Kit Korean Text Recognition 래퍼.
 * `com.google.mlkit:text-recognition-korean:16.0.1` (한국어 모델 번들) — 첫 실행 시 모델 다운로드 불필요.
 * 호출은 작업 스레드에서 동기(`Tasks.await`)로 끝나며, 실패해도 예외를 던지지 않고 오류 메시지만 담는다.
 */
class MlKitOcrEngine {

    data class Result(val lines: List<String>, val error: String? = null)

    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    @Volatile
    var lastError: String? = null
        private set

    fun recognize(bitmap: Bitmap, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Result {
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val task = recognizer.process(image)
            val text = Tasks.await(task, timeoutMs, TimeUnit.MILLISECONDS)
            val lines = ArrayList<String>()
            for (block in text.textBlocks) {
                for (line in block.lines) {
                    val t = line.text.trim()
                    if (t.isNotEmpty()) lines.add(t)
                }
            }
            lastError = null
            Result(lines)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            lastError = "OCR 중단됨"
            Result(emptyList(), lastError)
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            Result(emptyList(), lastError)
        }
    }

    fun close() {
        try {
            recognizer.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 4_000L
    }
}

/**
 * ML Kit Korean OCR 을 [OcrHooks] 에 연결한다.
 *
 * - stage_round / level_xp / gold_streak / synergy_panel / augment_cards 크롭을 각각 읽어
 *   [OcrTextParser] 로 해석한다.
 * - 각 호출은 부수 효과 없는 짧은 동기 OCR(타임아웃 4초)이며 실패하면 빈 결과를 돌려준다.
 */
class KoreanMlKitOcrHooks(
    private val engine: MlKitOcrEngine,
    private val guideProvider: () -> BuildGuide? = { null },
    private val augmentMatcher: (String) -> String? = { null },
    private val anvilNameIndexProvider: () -> List<Pair<String, String>> = { emptyList() },
    private val itemCatalogProvider: () -> com.tfthelper.item.ItemCatalog? = { null },
) : OcrHooks {

    @Volatile
    private var traitIndex: List<Pair<String, String>>? = null

    @Volatile
    private var championIndex: List<Pair<String, String>>? = null

    /** 가이드 데이터가 서비스 초기화로 늦게 준비돼도 첫 OCR 시점에 인덱스를 만든다. */
    private fun ensureIndexes() {
        if (traitIndex != null && championIndex != null) return
        val g = guideProvider() ?: return
        traitIndex = g.traitNameIndex()
        championIndex = g.championNameIndex()
    }

    override fun readStageRound(crop: Bitmap): String? =
        OcrTextParser.parseStageRound(engine.recognize(crop).lines)

    override fun readLevel(crop: Bitmap): Int? =
        OcrTextParser.parseLevel(engine.recognize(crop).lines)

    override fun readGold(crop: Bitmap): Int? =
        OcrTextParser.parseGold(engine.recognize(crop).lines)

    override fun readTraits(crop: Bitmap): List<String> {
        ensureIndexes()
        val lines = engine.recognize(crop).lines
        val idx = traitIndex ?: emptyList()
        val g = guideProvider()
        return OcrTextParser.parseTraitHits(lines, idx) { key -> g?.traitNameKo(key) ?: key }.map { it.key }
    }

    override fun readUnitsFromSynergy(crop: Bitmap): List<String> {
        ensureIndexes()
        val lines = engine.recognize(crop).lines
        return OcrTextParser.parseChampionHits(lines, championIndex ?: emptyList())
    }

    override fun readItemBenchText(crop: Bitmap): List<String> {
        val result = engine.recognize(crop)
        return result.lines.map { it.trim() }.filter { it.isNotEmpty() }
    }

    override fun readAugmentOffers(crop: Bitmap): List<String> {
        val lines = engine.recognize(crop).lines
        return OcrTextParser.parseAugmentOffers(lines, augmentMatcher)
    }

    /** v3.1: 모루/빛나는 아이템 선택지 OCR — lolchess 실데이터 이름 엄격 일치만. */
    override fun readAnvilOffers(crop: Bitmap): List<String> {
        val idx = anvilNameIndexProvider()
        if (idx.isEmpty()) return emptyList()
        val lines = engine.recognize(crop).lines
        return OcrTextParser.parseAnvilOffers(lines, idx)
    }

    /**
     * v3.2: 모루 크롭 한 번의 OCR 로 유물/빛나는 아이템(엄격)과 조각 모루 4지선다(엄격)를 함께 읽는다.
     */
    override fun readAnvilOffersBoth(crop: Bitmap): Pair<List<String>, List<String>> {
        val lines = engine.recognize(crop).lines
        val special = if (anvilNameIndexProvider().isNotEmpty()) {
            OcrTextParser.parseAnvilOffers(lines, anvilNameIndexProvider())
        } else {
            emptyList()
        }
        val compIdx = componentDisplayIndex()
        val comp = if (compIdx.isNotEmpty()) OcrTextParser.parseStrictNameOffers(lines, compIdx) else emptyList()
        return special to comp
    }

    /** v3.2: 상점 5칸 이름 스트립 OCR — Set 19 실제 챔피언 한글 이름과 엄격 일치만(슬롯 순서대로). */
    override fun readShopOffers(crop: Bitmap): List<String> {
        val idx = championDisplayIndex()
        if (idx.isEmpty()) return emptyList()
        val lines = engine.recognize(crop).lines
        return OcrTextParser.parseStrictNameOffers(lines, idx)
    }

    /** v3.2: 우측 기물 정보창 이름 스트립 OCR — 엄격 일치 1개(없으면 null). */
    override fun readUnitInfoName(crop: Bitmap): String? {
        val idx = championDisplayIndex()
        if (idx.isEmpty()) return null
        val lines = engine.recognize(crop).lines
        return OcrTextParser.parseStrictNameOffers(lines, idx).firstOrNull()
    }

    /** v3.2: 조각 모루 4지선다 OCR — Set 19 실제 조각 10종 한국어 이름과 엄격 일치만. */
    override fun readComponentOffers(crop: Bitmap): List<String> {
        val idx = componentDisplayIndex()
        if (idx.isEmpty()) return emptyList()
        val lines = engine.recognize(crop).lines
        return OcrTextParser.parseStrictNameOffers(lines, idx)
    }

    private fun championDisplayIndex(): List<Pair<String, String>> {
        val g = guideProvider() ?: return emptyList()
        return g.championNameIndex().map { (norm, key) -> norm to (g.champion(key)?.nameKo ?: key) }
    }

    private fun componentDisplayIndex(): List<Pair<String, String>> {
        val c = itemCatalogProvider() ?: return emptyList()
        return c.components.map { com.tfthelper.item.ItemCatalog.normalize(it.nameKo) to it.nameKo }
            .filter { it.first.isNotEmpty() }
    }

    /** v3: 피해량 창 헤더(닉네임 등) 한 줄 텍스트. 줄들을 공백으로 이어 돌려준다. */
    override fun readHeaderText(crop: Bitmap): String? {
        val res = engine.recognize(crop)
        val joined = res.lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        return joined.ifBlank { null }
    }
}
