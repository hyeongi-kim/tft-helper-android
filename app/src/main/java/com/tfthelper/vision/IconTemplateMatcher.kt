package com.tfthelper.vision

import org.json.JSONObject
import kotlin.math.sqrt

/**
 * v3: 2D 초상화/아이템 아이콘 템플릿 매처 (순수 Kotlin — Android 의존성 없음, JVM 단위 테스트 가능).
 *
 * 템플릿은 `scripts/build_icon_templates.py` 가 lolchess.gg/meta `__NEXT_DATA__` 의 실제 아이콘 URL 에서
 * 만들어 넣은 `icon_templates_19_2.bin`(8×8 RGB 썸네일) + `icon_templates_19_2.json`(인덱스)이다.
 *
 * 매칭 방식
 *  - 입력 이미지를 8×8 RGB 로 면적 평균 리샘플 → 평균 빼기 → L2 정규화 → 템플릿과 **코사인 유사도**.
 *  - 챔피언: 초상화에서 성급(★) 배지가 덮지 않는 위쪽 구간만 비교하며, 세로 정렬 흔들림을 대비해
 *    세로 크롭 변형 3개([CHAMPION_VARIANTS])를 각각 같은 변형의 템플릿과 비교해 **변형별 최댓값**을 점수로 쓴다.
 *  - 채택 규칙: `score >= minScore` 그리고 `score - secondScore >= minMargin` (둘 다 라이브러리 JSON 의
 *    `thresholds` 에서 온다 — 실스샷으로 튜닝한 값).
 */
enum class IconKind(val jsonName: String) {
    CHAMPION("champion"),
    ITEM("item"),
    COMPONENT("component"),

    /** v3.6: 소모품(아이템 제거기 · 챔피언 복제기 · 재조합기 등) — 완성 아이템/조각과 따로 분류한다. */
    CONSUMABLE("consumable");

    companion object {
        fun fromJson(value: String?): IconKind? = entries.firstOrNull { it.jsonName == value }
    }
}

/** 템플릿 1개 메타데이터. [offset]·[bytes] 는 bin 안에서의 위치. */
data class IconTemplateEntry(
    val id: String,
    val kind: IconKind,
    val key: String,
    val aliasKey: String,
    val nameKo: String,
    val nameEn: String,
    val offset: Int,
    val bytes: Int,
    val variants: Int,
    val sourceUrl: String,
)

/** 매칭 결과 1건. [accepted] 는 임계값(점수·마진) 통과 여부. */
data class IconMatch(
    val id: String,
    val kind: IconKind,
    val key: String,
    val aliasKey: String,
    val nameKo: String,
    val score: Float,
    val secondNameKo: String,
    val secondScore: Float,
    val minScore: Float,
    val minMargin: Float,
) {
    val margin: Float get() = score - secondScore
    val accepted: Boolean get() = score >= minScore && margin >= minMargin

    /** 오버레이/로그용 짧은 표현: "스웨인 0.89 (2위 피케 0.54)" */
    fun describe(): String {
        val pct = { f: Float -> String.format(java.util.Locale.ROOT, "%.2f", f) }
        return "$nameKo ${pct(score)}${if (accepted) "" else "✗"} (2위 $secondNameKo ${pct(secondScore)})"
    }
}

/**
 * `icon_templates_19_2.json` + `.bin` 을 파싱한 불변 라이브러리.
 */
class IconTemplateLibrary(
    val templates: List<IconTemplateEntry>,
    val bin: ByteArray,
    val featureSize: Int,
    val bytesPerVariant: Int,
    val championMinScore: Float,
    val championMinMargin: Float,
    val itemMinScore: Float,
    val itemMinMargin: Float,
    val set: Int?,
    val patch: String?,
    val generatedAt: String?,
) {
    val championTemplates: List<IconTemplateEntry> get() = templates.filter { it.kind == IconKind.CHAMPION }

    /** 아이템·조각은 한 번의 매칭에서 함께 비교한다(같은 48×48 아이콘 계열). */
    val itemTemplates: List<IconTemplateEntry> get() =
        templates.filter { it.kind == IconKind.ITEM || it.kind == IconKind.COMPONENT }

    /** v3.6: 소모품(제거기·복제기·재조합기 등)은 아이템과 섞지 않고 따로 매칭한다. */
    val consumableTemplates: List<IconTemplateEntry> get() = templates.filter { it.kind == IconKind.CONSUMABLE }

    fun entry(id: String): IconTemplateEntry? = templates.firstOrNull { it.id == id }

    companion object {
        const val INDEX_ASSET = "icon_templates_19_2.json"
        const val BIN_ASSET = "icon_templates_19_2.bin"

        fun parse(indexJson: String, bin: ByteArray): IconTemplateLibrary {
            val root = JSONObject(indexJson)
            val feat = root.optJSONObject("feature")
            val size = feat?.optInt("size", 8) ?: 8
            val bpv = feat?.optInt("bytesPerVariant", size * size * 3) ?: (size * size * 3)
            val th = root.optJSONObject("thresholds")
            val cth = th?.optJSONObject("champion")
            val ith = th?.optJSONObject("item")
            val arr = root.getJSONArray("templates")
            val list = ArrayList<IconTemplateEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val kind = IconKind.fromJson(o.optString("kind")) ?: continue
                val variants = o.optInt("variants", if (kind == IconKind.CHAMPION) 3 else 1)
                val bytes = o.optInt("bytes", variants * bpv)
                val offset = o.optInt("offset", -1)
                require(offset >= 0 && bytes == variants * bpv && offset + bytes <= bin.size) {
                    "템플릿 ${o.optString("id")} 의 offset/bytes 가 bin(${bin.size} bytes) 범위와 맞지 않습니다"
                }
                list.add(
                    IconTemplateEntry(
                        id = o.getString("id"),
                        kind = kind,
                        key = o.optString("key"),
                        aliasKey = o.optString("aliasKey", o.optString("key")),
                        nameKo = o.optString("nameKo"),
                        nameEn = o.optString("nameEn"),
                        offset = offset,
                        bytes = bytes,
                        variants = variants,
                        sourceUrl = o.optString("sourceUrl"),
                    )
                )
            }
            return IconTemplateLibrary(
                templates = list,
                bin = bin,
                featureSize = size,
                bytesPerVariant = bpv,
                championMinScore = (cth?.optDouble("minScore", 0.68) ?: 0.68).toFloat(),
                championMinMargin = (cth?.optDouble("minMargin", 0.07) ?: 0.07).toFloat(),
                itemMinScore = (ith?.optDouble("minScore", 0.80) ?: 0.80).toFloat(),
                itemMinMargin = (ith?.optDouble("minMargin", 0.05) ?: 0.05).toFloat(),
                set = if (root.has("set") && !root.isNull("set")) root.optInt("set") else null,
                patch = root.optString("patch").takeIf { it.isNotEmpty() },
                generatedAt = root.optString("generatedAt").takeIf { it.isNotEmpty() },
            )
        }

        fun loadFromFiles(indexFile: java.io.File, binFile: java.io.File): IconTemplateLibrary =
            parse(indexFile.readText(Charsets.UTF_8), binFile.readBytes())
    }
}

class IconTemplateMatcher(val library: IconTemplateLibrary) {

    private val size: Int = library.featureSize
    private val dim: Int = library.featureSize * library.featureSize * 3

    private val championEntries: List<IconTemplateEntry> = library.championTemplates
    private val championVectors: Array<Array<FloatArray>> = Array(championEntries.size) { i ->
        val e = championEntries[i]
        Array(e.variants) { v -> vectorFromBin(e.offset + v * library.bytesPerVariant) }
    }

    private val itemEntries: List<IconTemplateEntry> = library.itemTemplates
    private val itemVectors: Array<FloatArray> = Array(itemEntries.size) { i ->
        vectorFromBin(itemEntries[i].offset)
    }

    /** v3.6: 소모품 템플릿(10종). items/조각 풀과 별도로 비교해 오탐/점수 변화 없이 분류만 한다. */
    private val consumableEntries: List<IconTemplateEntry> = library.consumableTemplates
    private val consumableVectors: Array<FloatArray> = Array(consumableEntries.size) { i ->
        vectorFromBin(consumableEntries[i].offset)
    }

    private fun vectorFromBin(offset: Int): FloatArray {
        val v = FloatArray(dim)
        for (i in 0 until dim) {
            v[i] = (library.bin[offset + i].toInt() and 0xFF) / 255f
        }
        normalizeInPlace(v)
        return v
    }

    /**
     * 챔피언 초상화 매칭. [variantCrops] 는 같은 초상화 박스에서 세로 위치만 다른 크롭들
     * ([BoardIconExtractor.portraitVariantCrops]) — 변형 v 는 템플릿 변형 v 와 비교하고,
     * 템플릿 점수는 변형들 중 최댓값이다.
     */
    fun matchChampion(variantCrops: List<RgbImage>): IconMatch? {
        if (championEntries.isEmpty() || variantCrops.isEmpty()) return null
        val feats = variantCrops.map { featureVector(it, size) }
        var bestIdx = -1
        var secondIdx = -1
        var bestScore = -2f
        var secondScore = -2f
        for (ti in championEntries.indices) {
            val vecs = championVectors[ti]
            var s = -2f
            // v3.6: 크롭 변형(세로 시작 0/18/30%)을 같은 순번의 템플릿 변형에만 비교하던 것을
            //       템플릿 변형 전체와 비교해 최댓값을 쓰도록 넓혔다 — 실기기 초상화는 원본 아트와
            //       세로 정렬이 조금씩 달라 65422/65424 흡수한 피해량 패널에서 니코가 0.66 으로 거부됐다.
            for (f in feats) {
                for (vec in vecs) {
                    val c = dot(f, vec)
                    if (c > s) s = c
                }
            }
            if (s > bestScore) {
                secondScore = bestScore
                secondIdx = bestIdx
                bestScore = s
                bestIdx = ti
            } else if (s > secondScore) {
                secondScore = s
                secondIdx = ti
            }
        }
        if (bestIdx < 0) return null
        val e = championEntries[bestIdx]
        return IconMatch(
            id = e.id,
            kind = e.kind,
            key = e.key,
            aliasKey = e.aliasKey,
            nameKo = e.nameKo,
            score = bestScore,
            secondNameKo = if (secondIdx >= 0) championEntries[secondIdx].nameKo else "",
            secondScore = secondScore,
            minScore = library.championMinScore,
            minMargin = library.championMinMargin,
        )
    }

    /** 아이템/조각 아이콘 매칭(완성 아이템 + 조각을 한 번에 비교). */
    fun matchItem(crop: RgbImage): IconMatch? {
        if (itemEntries.isEmpty()) return null
        val f = featureVector(crop, size)
        var bestIdx = -1
        var secondIdx = -1
        var bestScore = -2f
        var secondScore = -2f
        for (ti in itemEntries.indices) {
            val s = dot(f, itemVectors[ti])
            if (s > bestScore) {
                secondScore = bestScore
                secondIdx = bestIdx
                bestScore = s
                bestIdx = ti
            } else if (s > secondScore) {
                secondScore = s
                secondIdx = ti
            }
        }
        if (bestIdx < 0) return null
        val e = itemEntries[bestIdx]
        return IconMatch(
            id = e.id,
            kind = e.kind,
            key = e.key,
            aliasKey = e.aliasKey,
            nameKo = e.nameKo,
            score = bestScore,
            secondNameKo = if (secondIdx >= 0) itemEntries[secondIdx].nameKo else "",
            secondScore = secondScore,
            minScore = library.itemMinScore,
            minMargin = library.itemMinMargin,
        )
    }

    /** v3.6: 소모품 아이콘 매칭(아이템·조각이 이미 임계 미달일 때만 보조로 호출). */
    fun matchConsumable(crop: RgbImage): IconMatch? {
        if (consumableEntries.isEmpty()) return null
        val f = featureVector(crop, size)
        var bestIdx = -1
        var secondIdx = -1
        var bestScore = -2f
        var secondScore = -2f
        for (ti in consumableEntries.indices) {
            val s = dot(f, consumableVectors[ti])
            if (s > bestScore) {
                secondScore = bestScore
                secondIdx = bestIdx
                bestScore = s
                bestIdx = ti
            } else if (s > secondScore) {
                secondScore = s
                secondIdx = ti
            }
        }
        if (bestIdx < 0) return null
        val e = consumableEntries[bestIdx]
        return IconMatch(
            id = e.id,
            kind = e.kind,
            key = e.key,
            aliasKey = e.aliasKey,
            nameKo = e.nameKo,
            score = bestScore,
            secondNameKo = if (secondIdx >= 0) consumableEntries[secondIdx].nameKo else "",
            secondScore = secondScore,
            minScore = library.itemMinScore,
            minMargin = library.itemMinMargin,
        )
    }

    companion object {
        /** 이미지를 size×size 로 면적 평균 리샘플 → 평균 빼기 → L2 정규화한 특징 벡터. */
        fun featureVector(img: RgbImage, size: Int = 8): FloatArray {
            val v = img.resampleTo(size, size)
            normalizeInPlace(v)
            return v
        }

        private fun normalizeInPlace(v: FloatArray) {
            // 평균 빼기·정규화는 double 로 계산한다(단색 이미지에서 float 반올림 잔차가 증폭되는 것을 막음)
            val n = v.size
            var s = 0.0
            for (i in 0 until n) s += v[i].toDouble()
            val mean = s / n
            var norm = 0.0
            for (i in 0 until n) {
                val d = v[i].toDouble() - mean
                v[i] = d.toFloat()
                norm += d * d
            }
            if (norm < 1e-10) {
                for (i in 0 until n) v[i] = 0f
                return
            }
            val inv = (1.0 / sqrt(norm)).toFloat()
            for (i in 0 until n) v[i] *= inv
        }

        fun dot(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s
        }
    }
}
