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

    // v3.4: 65313 실스샷 `1-10` 처럼 두 자리 라운드(10)도 읽는다 (9-9 같은 잘못된 값은 여전히 제외)
    private val STAGE_RE = Regex("(?<![0-9])([1-7])\\s*[-–—~]\\s*(10|[1-9])(?![0-9])")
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

    /** v3.3: ML Kit 이 준 줄 + 위치(픽셀 박스). 증강 3장 카드의 화면 위치 판별에 쓴다. */
    data class PositionedLine(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val centerX: Int get() = (left + right) / 2
    }

    /** v3.3: 증강 선택 모달의 상단 제목("하나 선택")인지. */
    fun isAugmentSelectHeader(text: String?): Boolean {
        val n = normalize(text)
        return n.isNotEmpty() && n.contains("하나선택")
    }

    /**
     * v3.3: 증강 3장 선택 모달 크롭의 **위치 있는 OCR 줄**을 카드 3칸(왼쪽 1 · 가운데 2 · 오른쪽 3)으로 나눈다.
     *
     * - 가로 위치(centerX)를 크롭 폭의 1/3 로 나눠 슬롯을 정한다 → **화면 위치 그대로의 슬롯 번호**.
     * - 각 칸에서 가장 위에 있는 줄을 카드 제목으로 보고, 나머지 줄은 효과 본문([AugmentSlotReading.effectText])으로 모은다.
     * - 제목이 DB 와 매칭되면 `matchedName`, 아니면 null(DB 미등록) — 그래도 제목과 본문은 남겨 UI 가 절대 칸을 숨기지 않는다.
     * - 카드 하단의 대회 문구("2022 … 챔피언십")는 효과에서 제외한다.
     */
    fun parseAugmentSlots(
        lines: List<PositionedLine>,
        cropWidth: Int,
        matcher: (String) -> String?,
    ): List<AugmentSlotReading> {
        if (cropWidth <= 0) return emptyList()
        val cols = Array(3) { ArrayList<PositionedLine>() }
        for (l in lines) {
            val t = l.text.trim()
            if (t.isEmpty()) continue
            // v3.4: 오버레이 자기 글자(추천·증강·빌드업·우회·카운터·체크리스트·TFT 메타) 차단
            if (OwnUiTextGuard.isOwnUiText(t)) continue
            val cx = l.centerX.coerceIn(0, cropWidth - 1)
            val col = (cx * 3 / cropWidth).coerceIn(0, 2)
            cols[col].add(l)
        }
        val out = ArrayList<AugmentSlotReading>(3)
        for (slot in 1..3) {
            val sorted = cols[slot - 1].sortedWith(compareBy<PositionedLine> { it.top }.thenBy { it.left })
            var title: String? = null
            val effect = StringBuilder()
            for (line in sorted) {
                val t = line.text.trim()
                val n = normalize(t)
                if (n.isEmpty()) continue
                if (title == null && n.length in 2..14 && !isFooterLine(t)) {
                    title = t
                    continue
                }
                if (isFooterLine(t)) continue
                if (effect.isNotEmpty()) effect.append(' ')
                effect.append(t)
            }
            val matched = title?.let { matcher(it) }
            out.add(
                AugmentSlotReading(
                    slot = slot,
                    title = title,
                    matchedName = matched,
                    effectText = effect.toString().trim(),
                )
            )
        }
        // 제목이 하나도 없으면 이 크롭은 증강 모달이 아니다
        if (out.none { it.readable }) return emptyList()
        return out
    }

    /**
     * v3.4: 증강 선택 후 단일 `증강` 팝업(65284)의 OCR 줄에서 **이미 고른 증강 제목**을 읽는다.
     *  - 헤더 `증강` 줄이 반드시 있어야 한다(팝업 확인).
     *  - 나머지 줄 중 DB 매칭되는 제목이 있으면 그 표시 이름, 없으면 2~16자 제목 원문을 그대로 반환.
     *  - 우리 오버레이 UI 문구(추천·빌드업·체크리스트 등)는 제외한다.
     */
    fun parseChosenAugment(lines: List<String>, matcher: (String) -> String?): String? {
        val headerIdx = lines.indexOfFirst { normalize(it) == "증강" }
        if (headerIdx < 0) return null
        val candidates = lines.filterIndexed { i, _ -> i != headerIdx }.map { it.trim() }.filter { it.isNotEmpty() }
        for (t in candidates) {
            if (OwnUiTextGuard.isOwnUiTitle(t)) continue
            matcher(t)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return candidates.firstOrNull { t ->
            val n = normalize(t)
            n.length in 2..16 && !OwnUiTextGuard.isOwnUiTitle(t) && !isFooterLine(t)
        }
    }

    /**
     * v3.4: 하단 판매 안내 `N골드` OCR 줄에서 판매가 N 을 읽는다.
     * 일반 화면의 `경험치 구매 4` 처럼 '골드' 글자가 없는 줄은 무시한다.
     */
    fun parseSellGold(lines: List<String>): Int? {
        val re = Regex("([0-9]{1,2})\\s*골드")
        for (line in lines) {
            if (!line.contains("골드")) continue
            val m = re.find(line) ?: continue
            val v = m.groupValues[1].toIntOrNull() ?: continue
            if (v in 1..99) return v
        }
        return null
    }

    /**
     * v3.4: 상점 이름 스트립의 **위치 있는 OCR 줄**을 5칸(슬롯 0..4)으로 나눠 이름을 읽는다.
     * 상점 카드 5장은 스트립 폭을 5등분한 위치에 있으므로 줄 중심 x 로 슬롯을 정한다.
     * 한 줄에 여러 이름이 붙어 읽히는 경우도 공백 토큰 1~3개 묶음으로 찾아 같은 슬롯에 둔다.
     */
    fun parseShopSlots(
        boxes: List<PositionedLine>,
        cropWidth: Int,
        nameIndex: List<Pair<String, String>>,
    ): List<String?> {
        if (cropWidth <= 0 || nameIndex.isEmpty()) return emptyList()
        val slots = arrayOfNulls<String>(5)
        var found = 0
        for (b in boxes) {
            val t = b.text.trim()
            if (t.isEmpty()) continue
            // boundingBox 가 없어 0,0,0,0 으로 들어온 줄은 슬롯을 잘못 배정하므로 버린다
            if (b.right <= b.left || b.bottom <= b.top) continue
            if (OwnUiTextGuard.isOwnUiText(t)) continue
            val names = parseStrictNameOffers(listOf(t), nameIndex)
            if (names.isEmpty()) continue
            val cx = b.centerX.coerceIn(0, cropWidth - 1)
            val col = (cx * 5 / cropWidth).coerceIn(0, 4)
            if (slots[col] == null) {
                slots[col] = names.first()
                found++
            }
        }
        return if (found == 0) emptyList() else slots.toList()
    }

    private fun isFooterLine(text: String): Boolean {
        val t = text.trim()
        return (t.startsWith("20") && (t.contains("챔피언십") || t.contains("기계와 장치"))) ||
            t.endsWith("챔피언십")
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
        // v3.6: 카드 이름이 두 줄로 쪼개져 읽힌 경우("쓸데없이 큰" / "지팡이") 인접 두 줄을 합쳐서도 찾는다.
        //       (실기기 65408 조각 모루 4지선다에서 카드 이름이 작아 한 줄로 안 읽히던 문제 보완)
        if (lines.size >= 2) {
            for (i in 0 until lines.size - 1) {
                val merged = lines[i].trim() + " " + lines[i + 1].trim()
                if (merged.isBlank()) continue
                strictNameMatch(merged, map)?.let { found.add(it) }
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

    /** v3.3: 인식된 줄 + 화면(크롭) 픽셀 박스. 증강 카드 열 나누기 등에 쓴다. */
    data class LineBox(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

    data class Result(
        val lines: List<String>,
        val error: String? = null,
        val boxes: List<LineBox> = emptyList(),
        val width: Int = 0,
        val height: Int = 0,
    )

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
            val boxes = ArrayList<LineBox>()
            for (block in text.textBlocks) {
                for (line in block.lines) {
                    val t = line.text.trim()
                    if (t.isEmpty()) continue
                    lines.add(t)
                    val r = line.boundingBox
                    if (r != null) {
                        boxes.add(LineBox(t, r.left, r.top, r.right, r.bottom))
                    } else {
                        boxes.add(LineBox(t, 0, 0, 0, 0))
                    }
                }
            }
            lastError = null
            Result(lines, null, boxes, bitmap.width, bitmap.height)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            lastError = "OCR 중단됨"
            Result(emptyList(), lastError, width = bitmap.width, height = bitmap.height)
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            Result(emptyList(), lastError, width = bitmap.width, height = bitmap.height)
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
        OcrTextParser.parseStageRound(recognizeUpscaled(crop, STAGE_MIN_WIDTH).lines)

    override fun readLevel(crop: Bitmap): Int? =
        OcrTextParser.parseLevel(recognizeUpscaled(crop, BADGE_MIN_WIDTH).lines)

    override fun readGold(crop: Bitmap): Int? =
        OcrTextParser.parseGold(recognizeUpscaled(crop, BADGE_MIN_WIDTH).lines)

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

    /**
     * v3.3: 증강 3장 선택 모달 — 카드 3칸의 **화면 위치별** 제목·본문·DB 매칭 결과.
     * 위치 있는 OCR 줄(LineBox)을 크롭 폭의 1/3 열로 나눠 슬롯(1=왼·2=가운데·3=오른)을 정한다.
     */
    override fun readAugmentSlots(crop: Bitmap): List<AugmentSlotReading> {
        val res = recognizeUpscaled(crop, AUGMENT_MIN_WIDTH)
        val lines = res.boxes.map { OcrTextParser.PositionedLine(it.text, it.left, it.top, it.right, it.bottom) }
        if (lines.isEmpty()) return emptyList()
        return OcrTextParser.parseAugmentSlots(lines, res.width) { raw -> augmentMatcher(raw) }
    }

    /** v3.3: 증강 선택 모달 상단 "하나 선택" 제목 확인 (선택 팝업 오탐 방지). */
    override fun readAugmentHeader(crop: Bitmap): Boolean {
        val res = recognizeUpscaled(crop, STAGE_MIN_WIDTH)
        return res.lines.any { OcrTextParser.isAugmentSelectHeader(it) }
    }

    /** v3.1: 모루/빛나는 아이템 선택지 OCR — lolchess 실데이터 이름 엄격 일치만. */
    override fun readAnvilOffers(crop: Bitmap): List<String> {
        val idx = anvilNameIndexProvider()
        if (idx.isEmpty()) return emptyList()
        val lines = recognizeUpscaled(crop, ANVIL_MIN_WIDTH).lines
        return OcrTextParser.parseAnvilOffers(lines, idx)
    }

    /**
     * v3.2: 모루 크롭 한 번의 OCR 로 유물/빛나는 아이템(엄격)과 조각 모루 4지선다(엄격)를 함께 읽는다.
     *
     * v3.6: 상단 하프 4장 카드 이름이 작아 원본 크기 OCR 로는 2개 미만만 읽히던 문제(실기기 65408
     *       `쓸데없이 큰 지팡이 / 여신의 눈물 / 음전자 망토 / 연습용 장갑`) → 2배 확대 OCR 을 먼저 하고,
     *       부족하면 원본 크기 OCR 결과를 합친다(합집합).
     */
    override fun readAnvilOffersBoth(crop: Bitmap): Pair<List<String>, List<String>> {
        val specialIdx = anvilNameIndexProvider()
        val compIdx = componentDisplayIndex()
        fun parse(lines: List<String>): Pair<List<String>, List<String>> {
            val special = if (specialIdx.isNotEmpty()) OcrTextParser.parseAnvilOffers(lines, specialIdx) else emptyList()
            val comp = if (compIdx.isNotEmpty()) OcrTextParser.parseStrictNameOffers(lines, compIdx) else emptyList()
            return special to comp
        }
        val upscaled = parse(recognizeUpscaled(crop, ANVIL_MIN_WIDTH).lines)
        if (upscaled.first.size + upscaled.second.size >= 2) return upscaled
        val raw = parse(engine.recognize(crop).lines)
        return (upscaled.first + raw.first).distinct() to (upscaled.second + raw.second).distinct()
    }

    /** v3.2: 상점 5칸 이름 스트립 OCR — Set 19 실제 챔피언 한글 이름과 엄격 일치만(슬롯 순서대로). */
    override fun readShopOffers(crop: Bitmap): List<String> {
        val idx = championDisplayIndex()
        if (idx.isEmpty()) return emptyList()
        val lines = recognizeUpscaled(crop, STRIP_MIN_WIDTH).lines
        return OcrTextParser.parseStrictNameOffers(lines, idx)
    }

    /** v3.2: 우측 기물 정보창 이름 스트립 OCR — 엄격 일치 1개(없으면 null). */
    override fun readUnitInfoName(crop: Bitmap): String? {
        val idx = championDisplayIndex()
        if (idx.isEmpty()) return null
        val lines = recognizeUpscaled(crop, STRIP_MIN_WIDTH).lines
        return OcrTextParser.parseStrictNameOffers(lines, idx).firstOrNull()
    }

    /** v3.2: 조각 모루 4지선다 OCR — Set 19 실제 조각 10종 한국어 이름과 엄격 일치만. */
    override fun readComponentOffers(crop: Bitmap): List<String> {
        val idx = componentDisplayIndex()
        if (idx.isEmpty()) return emptyList()
        val lines = recognizeUpscaled(crop, ANVIL_MIN_WIDTH).lines
        return OcrTextParser.parseStrictNameOffers(lines, idx)
    }

    /**
     * v3.3: 작은 글씨 크롭은 OCR 전에 확대한다(ML Kit 한국어 인식은 17px 안팎의 작은 UI 글씨를 자주 놓친다 —
     * 실기기 65278 `키아나` 정보창/스테이지 글씨). 확대한 비트맵은 인식이 끝나면 바로 해제한다.
     */
    private fun recognizeUpscaled(crop: Bitmap, minWidth: Int): MlKitOcrEngine.Result {
        val w = crop.width
        val h = crop.height
        if (w <= 0 || h <= 0) return MlKitOcrEngine.Result(emptyList(), "빈 크롭")
        val scale = if (w < minWidth) minOf(MAX_OCR_SCALE, (minWidth + w - 1) / w) else 1
        if (scale <= 1) return engine.recognize(crop)
        val big = try {
            Bitmap.createScaledBitmap(crop, w * scale, h * scale, true)
        } catch (_: Throwable) {
            return engine.recognize(crop)
        }
        return try {
            engine.recognize(big)
        } finally {
            if (big !== crop) {
                try {
                    big.recycle()
                } catch (_: Exception) {
                }
            }
        }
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

    /** v3.4: 증강 선택 후 단일 `증강` 팝업(65284)에서 이미 고른 증강 제목. */
    override fun readChosenAugment(crop: Bitmap): String? {
        val res = recognizeUpscaled(crop, STRIP_MIN_WIDTH)
        if (res.lines.isEmpty()) return null
        return OcrTextParser.parseChosenAugment(res.lines) { raw -> augmentMatcher(raw) }
    }

    /** v3.4: 상점 5칸 이름 스트립을 위치별 5칸으로 읽는다. */
    override fun readShopSlots(crop: Bitmap): List<String?> {
        val idx = championDisplayIndex()
        if (idx.isEmpty()) return emptyList()
        val res = recognizeUpscaled(crop, STRIP_MIN_WIDTH)
        if (res.boxes.isEmpty()) return emptyList()
        val lines = res.boxes.map { OcrTextParser.PositionedLine(it.text, it.left, it.top, it.right, it.bottom) }
        return OcrTextParser.parseShopSlots(lines, res.width, idx)
    }

    /** v3.4: 하단 판매 안내 `N골드`. */
    override fun readSellGold(crop: Bitmap): Int? {
        val lines = recognizeUpscaled(crop, BADGE_MIN_WIDTH).lines
        return OcrTextParser.parseSellGold(lines)
    }

    /** v3: 피해량 창 헤더(닉네임 등) 한 줄 텍스트. 줄들을 공백으로 이어 돌려준다. */
    override fun readHeaderText(crop: Bitmap): String? {
        val res = engine.recognize(crop)
        val joined = res.lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        return joined.ifBlank { null }
    }

    companion object {
        /** v3.3: OCR 전에 광대봐 줄 최소 폭 — 실기기 17px 글씨(기물 정보창 308×38, 스테이지 635×76, 레벨 배지 70×65). */
        const val STAGE_MIN_WIDTH = 900
        const val BADGE_MIN_WIDTH = 240
        const val STRIP_MIN_WIDTH = 700
        const val AUGMENT_MIN_WIDTH = 1213
        /** v3.6: 상단 하프 모루 4지선다(카드 이름 글씨가 작다) — 2048×945 기준 1393px → 2배 확대. */
        const val ANVIL_MIN_WIDTH = 2000
        const val MAX_OCR_SCALE = 4
    }
}
