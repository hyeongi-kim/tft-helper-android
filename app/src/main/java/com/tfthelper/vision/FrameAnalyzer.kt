package com.tfthelper.vision

import android.graphics.Bitmap
import com.tfthelper.contest.OpponentObservation
import com.tfthelper.matcher.PlayerState

/**
 * 한 프레임에서 인식한 게임 상태 (v2).
 *
 * 이름은 `matcher.py` 가 받는 영문 키/한글명/약칭 아무 표기나 넣어도 된다.
 * [toPlayerState] 로 그대로 [com.tfthelper.matcher.MetaMatcher] 에 넘긴다.
 */
data class DetectedGameState(
    val units: List<String> = emptyList(),
    val items: List<String> = emptyList(),
    val components: List<String> = emptyList(),
    val stage: String? = null,
    val level: Int? = null,
    /** `gold_streak` OCR 로 읽은 골드 (v2). */
    val gold: Int? = null,
    /** `synergy_panel` OCR 로 읽은 특성 key/이름 (v2). */
    val traits: List<String> = emptyList(),
    /** 증강 선택 화면에서 읽은 3장의 증강 이름 (v2). */
    val augmentOffers: List<String> = emptyList(),
    /** v3.1: 모루(유물/빛나는 아이템) 3~4지선다에서 엄격 매칭된 실데이터 아이템 이름. 2개 이상일 때만 채운다. */
    val anvilOffers: List<String> = emptyList(),
    /** v3.2: 상점 5칸 이어 스트립에서 엄격 매칭된 챔피언 한글 이름(슬롯 순서). */
    val shopOffers: List<String> = emptyList(),
    /** v3.2: 우측 기물 정보창(대기석/보드 기물 탭)에서 읽은 기물 한글 이름. */
    val unitInfoName: String? = null,
    /** v3.2: 조각 모루 4지선다에서 엄격 매칭된 조각 이름(예: 거인의 허리띠/연습용 장갑/쇠사슬 조끼/곡궁). 2개 이상일 때만 채운다. */
    val componentAnvilOffers: List<String> = emptyList(),
    /** 스카우팅으로 관찰한 상대 보드/특성 (v2 ContestTracker 입력). */
    val opponents: List<OpponentObservation> = emptyList(),
    /** 0.0~1.0 인식 신뢰도(선택). */
    val confidence: Float = 0f,
    /** 인식 출처/분석기 이름 (예: "데모 분석기"). */
    val source: String = "unknown",
    /** 오버레이 상태줄에 표시할 짧은 메모(예: 데모 시나리오 이름). */
    val notes: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = units.isEmpty() && items.isEmpty() && components.isEmpty() && stage == null && level == null && gold == null

    fun toPlayerState(): PlayerState = PlayerState(
        units = units,
        items = items,
        components = components,
        stage = stage,
        level = level,
    )
}

/**
 * 프레임 분석기 계약. 캡처 스레드/작업 스레드에서 호출될 수 있으므로 구현은 스레드 안전해야 한다.
 *
 * @param frame 캡처된 전체 화면 비트맵. 데모 분석기처럼 프레임이 없을 수 있어 nullable 이다.
 * @param rois  검증된 ROI 프로파일(실패 시 null). 필요할 때 [RoiProfile.crop] 으로 잘라 쓴다.
 */
interface FrameAnalyzer {
    val name: String

    fun analyze(frame: Bitmap?, rois: RoiProfile?): DetectedGameState

    /** 리소스(ML Kit recognizer 등) 정리. */
    fun release() {}
}

/**
 * 데모 시나리오 한 개. TFT를 켜지 않고도 오버레이·[com.tfthelper.matcher.MetaMatcher] 를
 * 바로 끝까지 테스트할 수 있도록 한국어 별칭 입력을 담아 둔다(별칭 해석 검증도 겸함).
 */
data class DemoScenario(
    val label: String,
    val state: DetectedGameState,
)

/**
 * 즉시 동작 확인용 분석기. 프레임이 없어도 미리 정의한 데모 상태를 순서대로 돌려준다.
 *
 * @param cycle true 면 호출할 때마다 다음 시나리오로 넘어간다(수동 새로고침을 누르면 추천이 바뀜).
 */
class DemoFrameAnalyzer(
    private val cycle: Boolean = true,
    private val scenarios: List<DemoScenario> = DEFAULT_SCENARIOS,
) : FrameAnalyzer {

    override val name: String = "데모 분석기"

    private var nextIndex: Int = 0

    @Volatile
    var lastScenarioLabel: String = scenarios.firstOrNull()?.label ?: ""
        private set

    @Synchronized
    override fun analyze(frame: Bitmap?, rois: RoiProfile?): DetectedGameState {
        if (scenarios.isEmpty()) {
            return DetectedGameState(source = name, notes = listOf("데모 시나리오 없음"))
        }
        val index = nextIndex % scenarios.size
        val scenario = scenarios[index]
        lastScenarioLabel = scenario.label
        if (cycle) nextIndex = (index + 1) % scenarios.size
        return scenario.state.copy(
            source = name,
            notes = listOf("시나리오: ${scenario.label}"),
        )
    }

    @Synchronized
    fun reset() {
        nextIndex = 0
    }

    companion object {
        /**
         * 8개 데모 시나리오.
         *  1~5: v1에서 검증한 5개 오프너(점수는 assets/meta_comps_cache.json 기준 그대로) + v2 필드(골드·상대 관찰·특성)
         *  6  : v2 증강 선택 팝업(3장) + 겹침 상대 데모
         *  7  : v3.1 하위 캐리 → 해금 → 템 넘기기 → 초밥 우선도 풀 코스 데모(재즈 케일 스미치, Lv.8 · 4-1)
         *  8  : v3.1 모루(유물) 3지선다 평가 데모 — 재주꾼 카이사 드레이븐(물리 캐리)에 유물 3장 제시
         * 상대 닉네임/기물은 v2 ContestTracker · CounterAdvisor 데모용으로 넣은 시뮬레이션 데이터다.
         */
        val DEFAULT_SCENARIOS: List<DemoScenario> = listOf(
            DemoScenario(
                label = "드레이븐 오프너 (⚠️ 2명 겹침)",
                state = DetectedGameState(
                    units = listOf("드레이븐", "카이사", "올라프", "스웨인"),
                    items = listOf("무한의 대검", "푸른 파수꾼"),
                    components = listOf("B.F. 대검", "연습용 장갑", "여신의 눈물"),
                    stage = "3-2",
                    level = 6,
                    gold = 32,
                    traits = listOf("Trickshot"),
                    opponents = listOf(
                        OpponentObservation(
                            nickname = "모정글",
                            units = listOf("카이사", "드레이븐", "브라움", "스웨인"),
                            traits = listOf("Bodyguard", "Juggernaut"),
                            level = 6,
                            stage = "3-2",
                            hyperroll = false,
                        ),
                        OpponentObservation(
                            nickname = "Craker",
                            units = listOf("카이사", "베인", "트위스티드 페이트", "자크"),
                            traits = listOf("Trickshot"),
                            level = 6,
                            stage = "3-2",
                            hyperroll = true,
                        ),
                    ),
                    confidence = 1.0f,
                ),
            ),
            DemoScenario(
                label = "진/블라디미르 (⚠️ 1명 겹침·리롤 로비)",
                state = DetectedGameState(
                    units = listOf("블라디미르", "진", "멜", "쓰레쉬"),
                    items = listOf("모렐로노미콘", "푸른 파수꾼"),
                    components = listOf("거인의 허리띠", "쓸데없이 큰 지팡이"),
                    stage = "4-1",
                    level = 8,
                    gold = 54,
                    traits = listOf("Classical"),
                    opponents = listOf(
                        OpponentObservation(
                            nickname = "진장인",
                            units = listOf("진", "블라디미르", "스미치", "쓰레쉬"),
                            traits = listOf("Classical"),
                            level = 8,
                            stage = "4-1",
                        ),
                        OpponentObservation(
                            nickname = "팝스타",
                            units = listOf("직스", "세라핀", "티모", "룰루"),
                            traits = listOf("Hyperpop"),
                            level = 7,
                            stage = "4-1",
                            hyperroll = true,
                        ),
                        OpponentObservation(
                            nickname = "애쉬선점",
                            units = listOf("애쉬", "룰루", "애니", "직스"),
                            traits = listOf("Hyperpop", "Swiftstriker"),
                            level = 7,
                            stage = "4-1",
                            hyperroll = true,
                        ),
                    ),
                    confidence = 1.0f,
                ),
            ),
            DemoScenario(
                label = "애쉬 리롤 (⚠️ 1명 겹침·카운터 템 조합 가능)",
                state = DetectedGameState(
                    units = listOf("애쉬", "룰루", "애니", "직스"),
                    items = listOf("최후의 속삭임", "크라켄의 분노"),
                    components = listOf("곡궁", "연습용 장갑"),
                    stage = "3-5",
                    level = 6,
                    gold = 41,
                    traits = listOf("Hyperpop"),
                    opponents = listOf(
                        OpponentObservation(
                            nickname = "애쉬선점",
                            units = listOf("애쉬", "룰루", "애니", "직스"),
                            traits = listOf("Hyperpop"),
                            level = 6,
                            stage = "3-5",
                            hyperroll = true,
                        ),
                        OpponentObservation(
                            nickname = "탱커왕",
                            units = listOf("자크", "크산테", "레오나", "갈리오"),
                            traits = listOf("Bodyguard", "Juggernaut"),
                            level = 6,
                            stage = "3-5",
                        ),
                    ),
                    confidence = 1.0f,
                ),
            ),
            DemoScenario(
                label = "초반 혼합 (✅ 빈집)",
                state = DetectedGameState(
                    units = listOf("올라프", "가렌", "룰루", "트위스티드 페이트"),
                    items = emptyList(),
                    components = emptyList(),
                    stage = "2-5",
                    level = 5,
                    gold = 18,
                    opponents = listOf(
                        OpponentObservation(
                            nickname = "에코장인",
                            units = listOf("에코", "케넨", "그라가스", "아칼리"),
                            traits = listOf("KDA"),
                            level = 5,
                            stage = "2-5",
                        ),
                        OpponentObservation(
                            nickname = "탱커왕",
                            units = listOf("크산테", "레오나", "갈리오", "아무무"),
                            traits = listOf("Bodyguard"),
                            level = 5,
                            stage = "2-5",
                        ),
                    ),
                    confidence = 1.0f,
                ),
            ),
            DemoScenario(
                label = "하이퍼팝 (✅ 빈집·조합 가능)",
                state = DetectedGameState(
                    units = listOf("직스", "세라핀", "티모", "룰루"),
                    items = listOf("공허의 지팡이", "모렐로노미콘"),
                    components = listOf("B.F. 대검", "여신의 눈물"),
                    stage = "2-5",
                    level = 5,
                    gold = 14,
                    traits = listOf("Hyperpop"),
                    opponents = listOf(
                        OpponentObservation(
                            nickname = "탱탱",
                            units = listOf("자크", "크산테", "갈리오", "타릭"),
                            traits = listOf("Bodyguard", "Juggernaut"),
                            level = 5,
                            stage = "2-5",
                        ),
                        OpponentObservation(
                            nickname = "루시안형",
                            units = listOf("애쉬", "루시안", "세나", "아칼리"),
                            traits = listOf("TrueDamage"),
                            level = 5,
                            stage = "2-5",
                        ),
                    ),
                    confidence = 1.0f,
                ),
            ),
            DemoScenario(
                label = "증강 선택 3장 (3-2)",
                state = DetectedGameState(
                    units = listOf("블라디미르", "진", "멜", "쓰레쉬"),
                    items = listOf("최후의 속삭임"),
                    components = listOf("곡궁", "연습용 장갑"),
                    stage = "3-2",
                    level = 6,
                    gold = 41,
                    traits = listOf("Classical"),
                    augmentOffers = listOf("Level Up!", "Baron's Lair", "Component Buffet"),
                    opponents = listOf(
                        OpponentObservation(
                            nickname = "진장인",
                            units = listOf("진", "블라디미르", "스미치"),
                            traits = listOf("Classical"),
                            level = 6,
                            stage = "3-2",
                        ),
                    ),
                    confidence = 1.0f,
                ),
            ),
            DemoScenario(
                label = "v3.1 하위캐리→해금 이행 (재즈 케일 스미치 · Lv.8)",
                state = DetectedGameState(
                    units = listOf("케넨", "룰루", "갈리오", "요릭", "올라프", "스웨인", "바드"),
                    items = listOf("구인수의 격노검"),
                    components = listOf("곡궁", "쓸데없이 큰 지팡이", "거인의 허리띠", "연습용 장갑"),
                    stage = "4-1",
                    level = 8,
                    gold = 42,
                    traits = listOf("Jazz", "Frontman", "Juggernaut"),
                    opponents = listOf(
                        OpponentObservation(
                            nickname = "재즈선점",
                            units = listOf("케일", "바드", "요릭", "갈리오"),
                            traits = listOf("Jazz", "Swiftstriker"),
                            level = 8,
                            stage = "4-1",
                        ),
                    ),
                    confidence = 1.0f,
                ),
            ),
            DemoScenario(
                label = "v3.1 모루 유물 3지선다 (물리 캐리 · 카이사/드레이븐)",
                state = DetectedGameState(
                    units = listOf("드레이븐", "카이사", "올라프", "스웨인"),
                    items = listOf("무한의 대검", "푸른 파수꾼"),
                    components = listOf("곡궁", "연습용 장갑"),
                    stage = "4-1",
                    level = 7,
                    gold = 36,
                    traits = listOf("Trickshot"),
                    anvilOffers = listOf("은빛 여명", "새벽의 방패", "금지된 우상"),
                    opponents = listOf(
                        OpponentObservation(
                            nickname = "모정글",
                            units = listOf("카이사", "드레이븐", "브라움"),
                            traits = listOf("Bodyguard"),
                            level = 7,
                            stage = "4-1",
                        ),
                    ),
                    confidence = 1.0f,
                ),
            ),
        )
    }
}

/**
 * ML Kit Korean OCR 연동 훅.
 *
 * 기본 구현: [KoreanMlKitOcrHooks] 가 [MlKitOcrEngine] (Google ML Kit Korean Text Recognition) 으로
 * `stage_round` · `level_xp` · `gold_streak` · `synergy_panel` · `augment_cards` 크롭을 읽는다.
 * 각 메서드는 실패 시 null/빈 목록을 돌려주고, 인식 결과는 [MlKitFrameAnalyzer] 가 [DetectedGameState] 로 합친다.
 */
interface OcrHooks {
    /** `stage_round` 크롭에서 "3-2" 같은 스테이지 문자열 추출. 없으면 null. */
    fun readStageRound(crop: Bitmap): String?

    /** `level_xp` 크롭에서 현재 레벨(1~10) 추출. */
    fun readLevel(crop: Bitmap): Int?

    /** `gold_streak` 크롭에서 현재 골드(0~999) 추출. */
    fun readGold(crop: Bitmap): Int? = null

    /** `synergy_panel` 크롭에서 활성 특성 key 목록. */
    fun readTraits(crop: Bitmap): List<String> = emptyList()

    /** `synergy_panel` 크롭에서 한글 시너지/기물 이름 후보를 읽는다. 예: "카이사", "드레이븐". */
    fun readUnitsFromSynergy(crop: Bitmap): List<String>

    /** `item_bench` 크롭에서 아이템/조각 이름 후보를 OCR 로 읽는다(템플릿 매칭 보조용). */
    fun readItemBenchText(crop: Bitmap): List<String>

    /** `augment_cards` 크롭(증강 선택 3장)에서 증강 이름을 읽는다. */
    fun readAugmentOffers(crop: Bitmap): List<String> = emptyList()

    /** v3.1: `anvil_cards` 크롭(모루/빛나는 아이템 3~4지선다)에서 엄격 매칭된 아이템 이름. */
    fun readAnvilOffers(crop: Bitmap): List<String> = emptyList()

    /** v3.2: `anvil_cards` 크롭 한 번의 OCR 로 (유물/빛나는 아이템, 조각 모루 4지선다) 를 함께 읽는다. */
    fun readAnvilOffersBoth(crop: Bitmap): Pair<List<String>, List<String>> =
        readAnvilOffers(crop) to emptyList()

    /** v3.2: `shop_cards` 크롭(상점 5칸 이어 스트립)에서 엄격 매칭된 챔피언 한글 이름. */
    fun readShopOffers(crop: Bitmap): List<String> = emptyList()

    /** v3.2: `unit_info_panel` 크롭(기물 정보창 이어 스트립)에서 엄격 매칭된 기물 한글 이름 1개. */
    fun readUnitInfoName(crop: Bitmap): String? = null

    /** v3.2: `anvil_cards` 크롭(조각 모루 4지선다)에서 엄격 매칭된 조각 이름. */
    fun readComponentOffers(crop: Bitmap): List<String> = emptyList()

    /** v3: 피해량 창 헤더(닉네임/체력) 크롭의 텍스트. 패널 소유자 판별([PanelOwnershipResolver])에 쓴다. */
    fun readHeaderText(crop: Bitmap): String? = null

    object Empty : OcrHooks {
        override fun readStageRound(crop: Bitmap): String? = null
        override fun readLevel(crop: Bitmap): Int? = null
        override fun readUnitsFromSynergy(crop: Bitmap): List<String> = emptyList()
        override fun readItemBenchText(crop: Bitmap): List<String> = emptyList()
    }
}

/**
 * 초상화/아이콘 템플릿 매칭 훅.
 *
 * v3 에서 [com.tfthelper.vision.AndroidIconHooks] 가 [BoardIconExtractor] + [IconTemplateMatcher] 로
 * 2D 초상화(`damage_right`/`damage_left`)와 아이템 아이콘(`item_bench`)을 실제 매칭한다.
 * 기본 구현([Empty])은 비어 있으며, 그 경우 OCR(스테이지·레벨·골드·특성·증강)만으로 동작한다.
 */
interface PortraitHooks {
    /** `damage_right` 크롭: 내 팀 기물 이름 목록. */
    fun matchOwnBoard(crop: Bitmap): List<String>

    /** `damage_left` 크롭: 상대 팀 기물 이름 목록(참고/노트용). */
    fun matchOpponentBoard(crop: Bitmap): List<String>

    /** `item_bench` 크롭: 보유 완성 아이템 이름 목록. */
    fun matchItems(crop: Bitmap): List<String>

    /** `item_bench` 크롭: 보유 조각(component) 이름 목록. */
    fun matchComponents(crop: Bitmap): List<String>

    /** v3: 마지막 스캔 요약(매칭 점수/개수 등, 상태줄·로그용). 기본 null. */
    fun scanSummary(): String? = null

    object Empty : PortraitHooks {
        override fun matchOwnBoard(crop: Bitmap): List<String> = emptyList()
        override fun matchOpponentBoard(crop: Bitmap): List<String> = emptyList()
        override fun matchItems(crop: Bitmap): List<String> = emptyList()
        override fun matchComponents(crop: Bitmap): List<String> = emptyList()
    }
}

/**
 * OCR 훅 + 템플릿 매칭 훅을 검증된 ROI 에 연결하는 기본 분석기.
 *
 * v3 에서 쓰는 ROI 매핑:
 *  - `stage_round`   → [OcrHooks.readStageRound]
 *  - `level_xp`      → [OcrHooks.readLevel]
 *  - `gold_streak`   → [OcrHooks.readGold]
 *  - `synergy_panel` → [OcrHooks.readTraits] + [OcrHooks.readUnitsFromSynergy]
 *  - `augment_cards` → [OcrHooks.readAugmentOffers]  (heuristic ROI, 증강 선택 화면 3장)
 *  - `damage_header_left` / `damage_header_right` → [OcrHooks.readHeaderText] → [PanelOwnershipResolver]
 *      (헤더 OCR 로 `내 팀 = 어느 열` 인지 판별 — 실패 시 기본 배치: 우측=내 팀, 좌측=상대)
 *  - 내 팀 열       → [PortraitHooks.matchOwnBoard]      (v3: 2D 초상화 템플릿 매칭 → MatchEngine 기물)
 *  - 상대 팀 열     → [PortraitHooks.matchOpponentBoard] (v3: 상대 닉네임과 함께 ContestTracker 로 전달)
 *  - `item_bench`    → [PortraitHooks.matchItems]/[PortraitHooks.matchComponents] + OCR 보조
 *  - `shop_5_slots` 는 사용자 결정으로 MVP 에서 제외(프로파일에도 pending).
 */
class MlKitFrameAnalyzer(
    private val ocrHooks: OcrHooks = OcrHooks.Empty,
    private val portraitHooks: PortraitHooks = PortraitHooks.Empty,
    private val nicknameProvider: () -> String = { PanelOwnershipResolver.DEFAULT_NICKNAME },
) : FrameAnalyzer {

    override val name: String = "ML Kit OCR/템플릿 분석기"

    override fun analyze(frame: Bitmap?, rois: RoiProfile?): DetectedGameState {
        if (frame == null) {
            return DetectedGameState(source = name, notes = listOf("프레임 없음"))
        }
        if (rois == null) {
            return DetectedGameState(source = name, notes = listOf("ROI 프로파일 없음"))
        }
        val notes = ArrayList<String>()
        val confidences = ArrayList<Float>()

        val stage = rois.crop(frame, RoiNames.STAGE_ROUND)?.let { ocrHooks.readStageRound(it) }
        if (stage != null) confidences.add(0.8f) else notes.add("stage_round 미인식")

        // v3.2: 레벨은 좌하단 레벨 배지 숫자 원(level_badge)을 우선, 없으면 기존 level_xp 크롭으로 폴백
        val level = (rois.crop(frame, RoiNames.LEVEL_BADGE)?.let { ocrHooks.readLevel(it) })
            ?: rois.crop(frame, RoiNames.LEVEL_XP)?.let { ocrHooks.readLevel(it) }
        if (level != null) confidences.add(0.8f) else notes.add("level_xp 미인식")

        // v3.2: 골드는 우하단 동전 숫자(gold_value)를 우선, 없으면 기존 gold_streak 크롭으로 폴백
        val gold = (rois.crop(frame, RoiNames.GOLD_VALUE)?.let { ocrHooks.readGold(it) })
            ?: rois.crop(frame, RoiNames.GOLD_STREAK)?.let { ocrHooks.readGold(it) }
        if (gold != null) confidences.add(0.7f) else notes.add("gold_streak 미인식")

        val synergyCrop = rois.crop(frame, RoiNames.SYNERGY_PANEL)
        val traits = synergyCrop?.let { ocrHooks.readTraits(it) } ?: emptyList()
        val synergyUnits = synergyCrop?.let { ocrHooks.readUnitsFromSynergy(it) } ?: emptyList()
        if (traits.isNotEmpty() || synergyUnits.isNotEmpty()) confidences.add(0.6f) else notes.add("synergy_panel 미인식")

        // v3: 피해량 창 패널 소유자 판별 — 헤더 OCR 로 내 닉네임이 어느 쪽에 있는지 확인, 실패 시 기본 배치(우측=내 팀)
        val leftHeaderText = rois.crop(frame, RoiNames.DAMAGE_HEADER_LEFT)?.let { ocrHooks.readHeaderText(it) }
        val rightHeaderText = rois.crop(frame, RoiNames.DAMAGE_HEADER_RIGHT)?.let { ocrHooks.readHeaderText(it) }
        val ownership = PanelOwnershipResolver.resolve(leftHeaderText, rightHeaderText, nicknameProvider())
        val ownRoi = if (ownership.ownSide == PanelSide.RIGHT) RoiNames.DAMAGE_RIGHT else RoiNames.DAMAGE_LEFT
        val oppRoi = if (ownership.opponentSide == PanelSide.LEFT) RoiNames.DAMAGE_LEFT else RoiNames.DAMAGE_RIGHT
        notes.add(
            when (ownership.basis) {
                PanelOwnershipResolver.BASIS_HEADER_RIGHT, PanelOwnershipResolver.BASIS_HEADER_LEFT ->
                    "패널 판별: 헤더 OCR 확인 (${if (ownership.ownSide == PanelSide.RIGHT) "우측" else "좌측"} = 내 팀)"
                else -> "패널 판별: 헤더 OCR 미확인 → 기본 배치(우측=내 팀) 가정"
            }
        )

        val boardUnits = rois.crop(frame, ownRoi)
            ?.let { portraitHooks.matchOwnBoard(it) }
            ?: emptyList()
        val ownScanSummary = portraitHooks.scanSummary()
        if (boardUnits.isNotEmpty()) {
            confidences.add(0.7f)
            notes.add("내 보드(2D 초상화): ${boardUnits.joinToString(", ")}")
        } else {
            notes.add(ownScanSummary ?: "damage_right 템플릿 미연결(선택 기능)")
        }

        val items = rois.crop(frame, RoiNames.ITEM_BENCH)?.let { crop ->
            val matched = portraitHooks.matchItems(crop)
            if (matched.isEmpty()) ocrHooks.readItemBenchText(crop) else matched
        } ?: emptyList()
        val components = rois.crop(frame, RoiNames.ITEM_BENCH)
            ?.let { portraitHooks.matchComponents(it) }
            ?: emptyList()
        val benchSummary = portraitHooks.scanSummary()
        if (items.isNotEmpty() || components.isNotEmpty()) {
            confidences.add(0.7f)
            notes.add("아이템 창(2D): ${(items + components).distinct().joinToString(", ")}")
        } else if (benchSummary != null) {
            notes.add(benchSummary)
        }

        val opponentUnits = rois.crop(frame, oppRoi)
            ?.let { portraitHooks.matchOpponentBoard(it) }
            ?: emptyList()
        val oppScanSummary = portraitHooks.scanSummary()
        if (opponentUnits.isNotEmpty()) {
            notes.add("상대 보드(2D 초상화): ${opponentUnits.joinToString(", ")}")
        } else if (oppScanSummary != null) {
            notes.add(oppScanSummary)
        }

        // v3.2: 증강 선택 화면(3장) — v3.1 의 스테이지(2-1/3-2/4-2) 제한은 톡톡이의 시험(1-5 증강)을 놓쳐서 제거하고,
        // 카드 영역이 어두운 모달 배경인지(픽셀 게이트)로만 거른다. 모달이 없으면 OCR 자체를 하지 않는다.
        val augmentCrop = rois.crop(frame, RoiNames.AUGMENT_CARDS)
        val augmentOffers = if (augmentCrop != null && VisionGates.looksLikeAugmentModal(augmentCrop.toRgbImage())) {
            ocrHooks.readAugmentOffers(augmentCrop)
        } else {
            emptyList()
        }
        if (augmentOffers.isNotEmpty()) {
            confidences.add(0.65f)
            notes.add("증강 선택 감지: ${augmentOffers.joinToString(", ")}")
        }

        // v3.2: 모루 모달(상단 하프, 65263) — 한 번의 OCR 로 유물/빛나는 아이템(엄격)과 조각 모루 4지선다(엄격)를 함께 읽는다.
        // 픽셀 게이트(어두운 모달 배경)를 통과하고, 증강 모달이 아닐 때만 시도.
        var anvilOffers: List<String> = emptyList()
        var componentAnvilOffers: List<String> = emptyList()
        if (augmentOffers.isEmpty()) {
            val anvilCrop = rois.crop(frame, RoiNames.ANVIL_CARDS)
            if (anvilCrop != null && VisionGates.looksLikeAnvilModal(anvilCrop.toRgbImage())) {
                val (specialRaw, componentRaw) = ocrHooks.readAnvilOffersBoth(anvilCrop)
                anvilOffers = if (specialRaw.size >= 2) specialRaw else emptyList()
                componentAnvilOffers = if (componentRaw.size >= 2) componentRaw else emptyList()
            }
        }
        if (anvilOffers.isNotEmpty()) {
            confidences.add(0.6f)
            notes.add("모루/빛나는 아이템 선택 감지: ${anvilOffers.joinToString(", ")}")
        }
        if (componentAnvilOffers.isNotEmpty()) {
            confidences.add(0.6f)
            notes.add("조각 모루 선택 감지: ${componentAnvilOffers.joinToString(", ")}")
        }

        // v3.2: 상점 5칸 이어 스트립(65255) — 픽셀 게이트 통과 시에만 엄격 한국어 챔피언 이름 OCR
        val shopCrop = rois.crop(frame, RoiNames.SHOP_CARDS)
        val shopOffers = if (shopCrop != null && VisionGates.looksLikeShopStrip(shopCrop.toRgbImage())) {
            ocrHooks.readShopOffers(shopCrop)
        } else {
            emptyList()
        }
        if (shopOffers.isNotEmpty()) {
            confidences.add(0.6f)
            notes.add("상점 감지: ${shopOffers.joinToString(", ")}")
        }

        // v3.2: 우측 기물 정보창(대기석/보드 기물 탭, 65271/65273) — 픽셀 게이트 통과 시에만 엄격 이름 OCR
        val unitInfoCrop = rois.crop(frame, RoiNames.UNIT_INFO_PANEL)
        val unitInfoName = if (unitInfoCrop != null && VisionGates.looksLikeUnitInfoStrip(unitInfoCrop.toRgbImage())) {
            ocrHooks.readUnitInfoName(unitInfoCrop)
        } else {
            null
        }
        if (unitInfoName != null) {
            confidences.add(0.65f)
            notes.add("기물 정보창 감지: $unitInfoName")
        }

        val units = (synergyUnits + boardUnits).distinct()
        val confidence = if (confidences.isEmpty()) 0f else confidences.average().toFloat()

        if (units.isEmpty() && items.isEmpty() && components.isEmpty() && stage == null && level == null && gold == null) {
            notes.add("OCR 결과가 비어 있어요 — 화면을 TFT로 전환하거나 데모 모드를 확인하세요")
        }

        // v3.2: 상대 보드 관찰은 상대 닉네임이 실제로 읽혔을 때만(진짜 PvP).
        // 양쪽 헤더가 '가한 피해량'뿐인 PvE/연습 모드(65265 등)의 좌우 열을 상대 보드로 오인하지 않는다.
        val opponentNickname = ownership.opponentNickname?.takeIf { it.isNotBlank() }
        val opponents = if (opponentUnits.isEmpty() || opponentNickname == null) {
            if (opponentUnits.isNotEmpty()) {
                notes.add("상대 닉네임 미감지 → 상대 보드 관찰에서 제외 (PvE/연습 모드 추정)")
            }
            emptyList()
        } else {
            listOf(
                OpponentObservation(
                    nickname = opponentNickname,
                    units = opponentUnits,
                    stage = stage,
                )
            )
        }

        return DetectedGameState(
            units = units,
            items = items.distinct(),
            components = components.distinct(),
            stage = stage,
            level = level,
            gold = gold,
            traits = traits.distinct(),
            augmentOffers = augmentOffers.distinct(),
            anvilOffers = anvilOffers.distinct(),
            shopOffers = shopOffers.distinct(),
            unitInfoName = unitInfoName,
            componentAnvilOffers = componentAnvilOffers.distinct(),
            opponents = opponents,
            confidence = confidence,
            source = name,
            notes = notes,
        )
    }

    companion object {
        val AUGMENT_STAGES = setOf("2-1", "3-2", "4-2")
    }
}
