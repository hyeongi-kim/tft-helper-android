package com.tfthelper.matcher

/**
 * TFT 덱 매칭 엔진 데이터 모델.
 *
 * `tft-matcher/meta_comps_*.json` 스키마와 1:1 대응하며,
 * 파이썬 `matcher.py` 의 `recommend()` 결과(JSON)와 같은 필드 구성을 가진다.
 */

/** 매칭 입력 상태. 이름은 영문/한글/대소문자 아무거나 넣어도 별칭으로 정규화된다. */
data class PlayerState(
    val units: List<String> = emptyList(),
    val items: List<String> = emptyList(),
    val components: List<String> = emptyList(),
    val stage: String? = null,
    val level: Int? = null,
    /** v3.4: 이미 선택/보유한 증강 이름 목록(한글 표시명 또는 key). 덱의 필수 증강 충족 판정에 쓴다. */
    val ownedAugments: List<String> = emptyList(),
)

/** 덱 하나의 정의 (`meta_comps_*.json` 의 `comps[i]`). */
data class CompDefinition(
    val id: String,
    val nameKo: String,
    val nameEn: String = "",
    val tier: String = "",
    val playstyle: String = "",
    /** 명시적 아키타입. 비어 있으면 playstyle 로 추정한다(slowroll|fast8|hyperroll|standard). */
    val archetype: String = "",
    /** 실시간 수집 캐시의 가이드 덱은 null 이다. */
    val avgPlace: Double? = null,
    /** 실시간 수집 캐시의 가이드 덱은 null 이다. */
    val top4Rate: Double? = null,
    val coreUnits: List<String> = emptyList(),
    val allUnits: List<String> = emptyList(),
    val coreItems: List<String> = emptyList(),
    /** 핵심 아이템 → 필요 조각 2개 (예: "Infinity Edge" -> ["B.F. Sword", "Sparring Gloves"]). */
    val componentsHint: Map<String, List<String>> = emptyMap(),
    /** v3.1: 롤체지지 guideDeck slots[].items 실제 기물별 아이템 배정 (unit key → item key 목록, 슬롯 순서·중복 보존). */
    val unitItems: Map<String, List<String>> = emptyMap(),
    /** v3.1: 롤체지지 guideDeck slots[].star 실제 성급 (unit key → star). */
    val unitStars: Map<String, Int> = emptyMap(),
    val notesKo: String = "",
    val sourceId: String? = null,
    /** v3.4: 롤체지지 guideDeck data.augments 실제 추천 증강 key 목록(영문 key). */
    val augmentKeys: List<String> = emptyList(),
    /** v3.4: 추천 증강 한국어 이름(같은 순서, 해석 실패 시 key). */
    val recommendedAugmentsKo: List<String> = emptyList(),
    /** v3.4: 이 덱이 사실상 필수로 요구하는 증강 key(lolchess 가이드 덱 이름 [증강명] · HeroAugment · [상징] 근거). 없으면 null. */
    val requiredAugmentKey: String? = null,
    /** v3.4: 필수 증강 한국어 표시명. */
    val requiredAugmentNameKo: String? = null,
    /** v3.4: 필수 증강 판정 근거(데이터 출처 문장). */
    val requiredAugmentBasisKo: String = "",
)

/** 별칭 섹션: 대표(canonical) 이름 → 한글/약칭 별칭 목록. */
data class MetaAliases(
    val units: Map<String, List<String>> = emptyMap(),
    val items: Map<String, List<String>> = emptyMap(),
    val components: Map<String, List<String>> = emptyMap(),
)

/** 검증을 통과한 메타 문서 전체. */
data class MetaDocument(
    val schemaVersion: Int = 1,
    val set: Int? = null,
    val patch: String? = null,
    val aliases: MetaAliases = MetaAliases(),
    val comps: List<CompDefinition> = emptyList(),
    val fetchedAt: String? = null,
    val sourceUrl: String? = null,
    /** 어떤 파일에서 읽었는지 (예: "meta_comps_cache.json"). */
    val dataFile: String? = null,
    /** 예: "assets/meta_comps_cache.json". */
    val dataPath: String? = null,
    /** 예: "실시간 수집 캐시" / "내장 기본 데이터". */
    val dataSource: String = "직접 전달한 문서",
)

/** 점수 가중치. 기본값 합계 100 (최종 점수 0~100). */
data class Weights(
    val unitOverlap: Double = 45.0,
    val itemFit: Double = 30.0,
    val metaBonus: Double = 15.0,
    val stageFit: Double = 10.0,
)

/** 정규화된 입력 상태(결과 JSON의 `input`). */
data class InputSnapshot(
    val units: List<String>,
    val items: List<String>,
    val components: List<String>,
    val stage: String?,
    val level: Int?,
)

/** 화면 표시용 입력 상태(결과 JSON의 `input_ko`). */
data class InputKoSnapshot(
    val units: List<String>,
    val items: List<String>,
    val components: List<String>,
    val stage: String?,
    val level: Int?,
    val phase: String?,
)

/** 덱 하나의 채점 결과 (`recommendations[i]`). */
data class ScoredComp(
    val rank: Int = 0,
    val compId: String,
    val nameKo: String,
    val nameEn: String = "",
    val tier: String? = null,
    val playstyle: String? = null,
    val archetype: String = "standard",
    val score: Double,
    val unitScore: Double,
    val itemScore: Double,
    val metaScore: Double,
    val stageScore: Double,
    val unitRatio: Double,
    val itemRatio: Double,
    val metaRatio: Double,
    val stageFitRatio: Double,
    val coreHitRatio: Double,
    val itemHitRatio: Double,
    val matchedUnits: List<String>,
    val matchedCoreUnits: List<String>,
    val matchedFlexUnits: List<String>,
    val missingCoreUnits: List<String>,
    val matchedItems: List<String>,
    val neededItems: List<String>,
    val craftableItems: List<String>,
    val matchedUnitsKo: List<String>,
    val matchedCoreUnitsKo: List<String>,
    val matchedFlexUnitsKo: List<String>,
    val missingCoreUnitsKo: List<String>,
    val matchedItemsKo: List<String>,
    val neededItemsKo: List<String>,
    val craftableItemsKo: List<String>,
    val coreUnitsKo: List<String>,
    val coreItemsKo: List<String>,
    val notesKo: String = "",
    val sourceId: String? = null,
    val reasonKo: String = "",
    val pivotHintKo: String = "",
    /** v3.4: 이 덱의 필수 증강(없으면 null). */
    val requiredAugmentNameKo: String? = null,
    /** v3.4: 필수 증강을 이미 보유/선택했는지(필수 증강이 없는 덱은 true 로 본다). */
    val requiredAugmentOwned: Boolean = true,
    /** v3.4: 필수 증강이 있는데 아직 없어서 경고 대상인지. */
    val missingRequiredAugment: Boolean = false,
    /** v3.4: 필수 증강 미보유로 깎인 점수(0 이면 없음). */
    val augmentPenalty: Double = 0.0,
    /** v3.4: 필수 증강 보유로 더한 보너스(0 이면 없음). */
    val augmentBonus: Double = 0.0,
    /** v3.4: 화면에 보여줄 추천 증강(한글) 목록. */
    val recommendedAugmentsKo: List<String> = emptyList(),
) {
    /** v3.4: 화면/정렬에 쓰는 실효 점수 = 원점수 - 필수 증강 미보유 페널티 + 보유 보너스. */
    val effectiveScore: Double get() = score - augmentPenalty + augmentBonus
}

/** `MetaMatcher.recommend()` 의 최종 결과. */
data class MatchResult(
    val schemaVersion: Int = 1,
    val set: Int? = null,
    val patch: String? = null,
    val dataFile: String? = null,
    val dataPath: String? = null,
    val dataSource: String = "",
    val compCount: Int = 0,
    val input: InputSnapshot,
    val inputKo: InputKoSnapshot,
    val weights: Map<String, Double>,
    val warnings: List<String> = emptyList(),
    val recommendations: List<ScoredComp> = emptyList(),
)

/** 메타 데이터 JSON 파싱/검증 실패. */
class MetaDataError(message: String) : RuntimeException(message)
