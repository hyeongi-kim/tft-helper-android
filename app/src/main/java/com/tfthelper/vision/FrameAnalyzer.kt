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
    /** 증강 선택 화면에서 읽은 3장의 증강 이름 (v2). v3.3부터는 슬롯 순서(왼→오) 그대로이며 DB 미등록 제목도 포함한다. */
    val augmentOffers: List<String> = emptyList(),
    /** v3.3: 증강 3장 모달의 화면 위치별 읽기 결과(1=왼·2=가운데·3=오른). 모달이 보일 때 항상 3칸. */
    val augmentSlots: List<AugmentSlotReading> = emptyList(),
    /** v3.3: 3장 선택 모달이 확인된 프레임인지(2칸 이상 제목 읽힘 또는 "하나 선택" 헤더 + 1칸). */
    val augmentModalVisible: Boolean = false,
    /** v3.3: 증강 모달형 어두운 배경 게이트는 통과했는지(확인은 부족 — 가려짐 등으로 이전 상태 유지용). */
    val augmentGateDark: Boolean = false,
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
    /** v3.3: 실기기 진단 한 줄 — 프레임 크기 · 게이트 통과 · OCR 원문 · 잡힌 예외. */
    val diagnostic: String? = null,
    /** v3.4: 우측 기물 정보창의 장착 아이템 3칸 판독 결과(1=왼·2=가운데·3=오른, 빈 칸은 null). */
    val equippedSlots: List<String?> = emptyList(),
    /** v3.4: 증강 선택 후 단일 `증강` 팝업(65284)에서 읽은 이미 선택한 증강 이름. */
    val chosenAugmentName: String? = null,
    /** v3.4: 하단 판매 안내 `N골드` OCR 값(판매 모드가 아닐 때 null). */
    val sellGoldCue: Int? = null,
    /** v3.4: 상점 5칸 위치별 이름(0..4, 빈 칸 null). 게이트 실패·닫힘이면 빈 목록. */
    val shopSlots: List<String?> = emptyList(),
    /** v3.4: StateStabilizer 가 추적한 기물별 보유 장수(한글 이름 → 장수). */
    val ownedCountsByUnit: Map<String, Int> = emptyMap(),
    /** v3.4: StateStabilizer 가 기물 정보창에서 추적한 기물별 장착 아이템. */
    val equippedItemsByUnit: Map<String, List<String>> = emptyMap(),
    /** v3.4: 이미 선택/보유한 증강 이름 목록(팝업 OCR + 사용자 1탭 체크). */
    val ownedAugments: List<String> = emptyList(),
    /** v3.6: 아이템 창에서 읽은 소모품(아이템 제거기 · 챔피언 복제기 · 재조합기 등). 완성 아이템/조각과 분리. */
    val consumables: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = units.isEmpty() && items.isEmpty() && components.isEmpty() && stage == null && level == null && gold == null

    fun toPlayerState(): PlayerState = PlayerState(
        units = units,
        items = items,
        components = components,
        stage = stage,
        level = level,
        ownedAugments = ownedAugments,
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
 * v3.3: 증강 모달 확정 규칙 (순수 함수 — JVM 테스트용).
 *
 * - 3장 중 **2칸 이상 제목이 읽히면** 모달 확정.
 * - 1칸만 읽혔을 때는 상단 "하나 선택" 헤더까지 확인되야 모달 확정(오버레이가 나머지를 가렸을 때).
 * - 선택 후 뜨는 단일 `증강` 팝업(65284)은 카드 1장·헤더 없음 → **모달 아님** (오탐 방지).
 */
object AugmentModalConfirm {
    fun confirm(readableSlots: Int, headerSeen: Boolean): Boolean =
        readableSlots >= 2 || (readableSlots >= 1 && headerSeen)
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

    /**
     * v3.3: `augment_cards` 크롭에서 카드 3칸(화면 위치 1=왼·2=가운데·3=오른)의 제목·본문·DB 매칭을 읽는다.
     * 기본 구현은 빈 목록 → 분석기는 이때 구 `readAugmentOffers` 로 폴백한다.
     */
    fun readAugmentSlots(crop: Bitmap): List<AugmentSlotReading> = emptyList()

    /** v3.3: 증강 모달 상단 제목("하나 선택")이 보이는지. 선택 팝업(단일 카드) 오탐 방지에 쓴다. */
    fun readAugmentHeader(crop: Bitmap): Boolean = false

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

    /** v3.4: 증강 선택 후 단일 `증강` 팝업(65284) 크롭에서 이미 고른 증강 제목 1개. */
    fun readChosenAugment(crop: Bitmap): String? = null

    /** v3.4: 상점 5칸 이름 스트립을 **위치별 5칸**(index 0..4, 빈 칸 null)으로 읽는다. */
    fun readShopSlots(crop: Bitmap): List<String?> = emptyList()

    /** v3.4: 하단 판매 안내 `N골드` 크롭에서 N(판매가)을 읽는다. 판매 모드가 아니면 null. */
    fun readSellGold(crop: Bitmap): Int? = null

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

    /** v3.6: `item_bench` 크롭: 소모품(아이템 제거기·복제기·재조합기·상자) 이름 목록. 기본 빈 목록. */
    fun matchConsumables(crop: Bitmap): List<String> = emptyList()

    /** v3.4: 우측 기물 정보창의 장착 슬롯 1칸 크롭에서 아이템 이름 1개(빈 슬롯·임계 미달이면 null). */
    fun matchEquippedSlot(crop: Bitmap): String? = null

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

    /**
     * v3.3: 우리 오버레이 창이 이번 프레임에서 덮고 있는 화면 영역(정규화 좌표).
     * 펼친 패널이 게임 ROI(스테이지·증강 카드 등)를 가리면 그 안의 OCR 결과는 게임이 아니라 오버레이 글자이므로
     * '가려짐'으로 표시해 상태를 망가뜨리지 않는다 — 실기기 65282 자체 가림(self-occlusion) 대응.
     */
    @Volatile
    var overlayOcclusion: NormalizedRect? = null

    private fun occludedFraction(r: NormalizedRect): Float {
        val o = overlayOcclusion ?: return 0f
        val l = maxOf(r.left, o.left)
        val t = maxOf(r.top, o.top)
        val rr = minOf(r.right, o.right)
        val b = minOf(r.bottom, o.bottom)
        if (rr <= l || b <= t) return 0f
        val area = (r.right - r.left) * (r.bottom - r.top)
        if (area <= 0f) return 0f
        return ((rr - l) * (b - t)) / area
    }

    private fun occludedRoi(rois: RoiProfile, roiName: String, threshold: Float = 0.35f): Boolean {
        val box = rois.roi(roiName)?.box ?: return false
        return occludedFraction(box) >= threshold
    }

    /** 증강 카드 3칸 중 slot(1..3) 열의 가로 밴드 영역. */
    private fun augmentColumnBand(rois: RoiProfile, slot: Int): NormalizedRect? {
        val box = rois.roi(RoiNames.AUGMENT_CARDS)?.box ?: return null
        val w = box.right - box.left
        val l = box.left + w * (slot - 1) / 3f
        val r = box.left + w * slot / 3f
        return NormalizedRect(l, box.top, r, box.bottom)
    }

    override fun analyze(frame: Bitmap?, rois: RoiProfile?): DetectedGameState {
        if (frame == null) {
            return DetectedGameState(source = name, notes = listOf("프레임 없음"))
        }
        if (rois == null) {
            return DetectedGameState(source = name, notes = listOf("ROI 프로파일 없음"))
        }
        val notes = ArrayList<String>()
        val confidences = ArrayList<Float>()
        val diag = ArrayList<String>()
        diag.add("프레임 ${frame.width}×${frame.height}")
        val errors = ArrayList<String>()

        fun <T> safely(label: String, block: () -> T, fallback: T): T = try {
            block()
        } catch (t: Throwable) {
            errors.add("$label:${t.message ?: t.javaClass.simpleName}")
            fallback
        }

        // ---------------- 스테이지 · 레벨 · 골드 ----------------
        val stageOccluded = occludedRoi(rois, RoiNames.STAGE_ROUND, 0.5f)
        val stage = safely("stage", {
            if (stageOccluded) null else rois.crop(frame, RoiNames.STAGE_ROUND)?.let { ocrHooks.readStageRound(it) }
        }, null)
        if (stage != null) confidences.add(0.8f) else notes.add(if (stageOccluded) "stage_round 가림(오버레이)" else "stage_round 미인식")
        diag.add(if (stage != null) "stage $stage" else "stage ✗${if (stageOccluded) "(가림)" else ""}")

        // v3.2: 레벨은 좌하단 레벨 배지 숫자 원(level_badge)을 우선, 없으면 기존 level_xp 크롭으로 폴백
        val level = safely("level", {
            (if (!occludedRoi(rois, RoiNames.LEVEL_BADGE, 0.5f)) rois.crop(frame, RoiNames.LEVEL_BADGE)?.let { ocrHooks.readLevel(it) } else null)
                ?: (if (!occludedRoi(rois, RoiNames.LEVEL_XP, 0.5f)) rois.crop(frame, RoiNames.LEVEL_XP)?.let { ocrHooks.readLevel(it) } else null)
        }, null)
        if (level != null) confidences.add(0.8f) else notes.add("level_xp 미인식")
        diag.add(if (level != null) "lv $level" else "lv ✗")

        // v3.2: 골드는 우하단 동전 숫자(gold_value)를 우선, 없으면 기존 gold_streak 크롭으로 폴백
        val gold = safely("gold", {
            (if (!occludedRoi(rois, RoiNames.GOLD_VALUE, 0.5f)) rois.crop(frame, RoiNames.GOLD_VALUE)?.let { ocrHooks.readGold(it) } else null)
                ?: (if (!occludedRoi(rois, RoiNames.GOLD_STREAK, 0.5f)) rois.crop(frame, RoiNames.GOLD_STREAK)?.let { ocrHooks.readGold(it) } else null)
        }, null)
        if (gold != null) confidences.add(0.7f) else notes.add("gold_streak 미인식")
        diag.add(if (gold != null) "gold $gold" else "gold ✗")

        // ---------------- 시너지 패널 ----------------
        val synergyOccluded = occludedRoi(rois, RoiNames.SYNERGY_PANEL, 0.6f)
        val synergyCrop = if (synergyOccluded) null else rois.crop(frame, RoiNames.SYNERGY_PANEL)
        val traits = safely("traits", { synergyCrop?.let { ocrHooks.readTraits(it) } ?: emptyList() }, emptyList())
        val synergyUnits = safely("synergyUnits", { synergyCrop?.let { ocrHooks.readUnitsFromSynergy(it) } ?: emptyList() }, emptyList())
        if (traits.isNotEmpty() || synergyUnits.isNotEmpty()) confidences.add(0.6f) else notes.add("synergy_panel 미인식")
        diag.add("syn ${traits.size}")

        // ---------------- 피해량 창 (패널 소유자 판별 + 초상화) ----------------
        val leftHeaderText = safely("hdrL", { rois.crop(frame, RoiNames.DAMAGE_HEADER_LEFT)?.let { ocrHooks.readHeaderText(it) } }, null)
        val rightHeaderText = safely("hdrR", { rois.crop(frame, RoiNames.DAMAGE_HEADER_RIGHT)?.let { ocrHooks.readHeaderText(it) } }, null)
        val ownership = safely("ownership", { PanelOwnershipResolver.resolve(leftHeaderText, rightHeaderText, nicknameProvider()) }, PanelOwnershipResolver.resolve(null, null, nicknameProvider()))
        val ownRoi = if (ownership.ownSide == PanelSide.RIGHT) RoiNames.DAMAGE_RIGHT else RoiNames.DAMAGE_LEFT
        val oppRoi = if (ownership.opponentSide == PanelSide.LEFT) RoiNames.DAMAGE_LEFT else RoiNames.DAMAGE_RIGHT
        notes.add(
            when (ownership.basis) {
                PanelOwnershipResolver.BASIS_HEADER_RIGHT, PanelOwnershipResolver.BASIS_HEADER_LEFT ->
                    "패널 판별: 헤더 OCR 확인 (${if (ownership.ownSide == PanelSide.RIGHT) "우측" else "좌측"} = 내 팀)"
                else -> "패널 판별: 헤더 OCR 미확인 → 기본 배치(우측=내 팀) 가정"
            }
        )

        val boardUnits = safely("ownBoard", {
            if (occludedRoi(rois, ownRoi, 0.5f)) emptyList() else rois.crop(frame, ownRoi)?.let { portraitHooks.matchOwnBoard(it) } ?: emptyList()
        }, emptyList())
        val ownScanSummary = portraitHooks.scanSummary()
        if (boardUnits.isNotEmpty()) {
            confidences.add(0.7f)
            notes.add("내 보드(2D 초상화): ${boardUnits.joinToString(", ")}")
        } else {
            notes.add(ownScanSummary ?: "damage_right 템플릿 미연결(선택 기능)")
        }
        diag.add("board ${boardUnits.size}")

        // ---------------- 아이템 창 ----------------
        val itemOccluded = occludedRoi(rois, RoiNames.ITEM_BENCH, 0.6f)
        val benchCrop = if (itemOccluded) null else rois.crop(frame, RoiNames.ITEM_BENCH)
        val items = safely("items", {
            benchCrop?.let { crop ->
                val matched = portraitHooks.matchItems(crop)
                // v3.6: 템플릿 훅이 연결돼 있으면 OCR 원문을 아이템 이름으로 쓰지 않는다.
                //       (이전에는 완성 아이템이 0개인 프레임마다 아이템 창 OCR 원문이 items 로 들어가
                //        `⚠ unknown 3~5` 경고를 만들었다 — 실기기 65404/65410/65414/65426)
                if (matched.isEmpty() && portraitHooks === PortraitHooks.Empty) ocrHooks.readItemBenchText(crop) else matched
            } ?: emptyList()
        }, emptyList())
        val components = safely("components", { benchCrop?.let { portraitHooks.matchComponents(it) } ?: emptyList() }, emptyList())
        val consumables = safely("consumables", { benchCrop?.let { portraitHooks.matchConsumables(it) } ?: emptyList() }, emptyList())
        val benchSummary = portraitHooks.scanSummary()
        if (items.isNotEmpty() || components.isNotEmpty() || consumables.isNotEmpty()) {
            confidences.add(0.7f)
            val parts = ArrayList<String>()
            if (items.isNotEmpty()) parts.add(items.joinToString(", "))
            if (components.isNotEmpty()) parts.add("조각 " + components.joinToString(", "))
            if (consumables.isNotEmpty()) parts.add("소모품 " + consumables.joinToString(", "))
            notes.add("아이템 창(2D): " + parts.joinToString(" / "))
        } else if (benchSummary != null) {
            notes.add(benchSummary)
        }
        diag.add(
            "item ${items.size}+${components.size}조각" + if (consumables.isNotEmpty()) "+${consumables.size}소모품" else ""
        )

        val opponentUnits = safely("oppBoard", {
            if (occludedRoi(rois, oppRoi, 0.5f)) emptyList() else rois.crop(frame, oppRoi)?.let { portraitHooks.matchOpponentBoard(it) } ?: emptyList()
        }, emptyList())
        val oppScanSummary = portraitHooks.scanSummary()
        if (opponentUnits.isNotEmpty()) {
            notes.add("상대 보드(2D 초상화): ${opponentUnits.joinToString(", ")}")
        } else if (oppScanSummary != null) {
            notes.add(oppScanSummary)
        }

        // ---------------- 증강 3장 선택 모달 (v3.3: 화면 위치 1/2/3 고정) ----------------
        val augmentCrop = rois.crop(frame, RoiNames.AUGMENT_CARDS)
        val augmentGateDark = augmentCrop != null && safely("augGate", { VisionGates.looksLikeAugmentModal(augmentCrop.toRgbImage()) }, false)
        var augmentSlots: List<AugmentSlotReading> = emptyList()
        var augmentModalVisible = false
        var augmentOffers: List<String> = emptyList()
        if (augmentCrop != null && augmentGateDark) {
            val headerOccluded = occludedRoi(rois, RoiNames.AUGMENT_HEADER, 0.5f)
            val headerSeen = safely("augHeader", {
                if (headerOccluded) false else rois.crop(frame, RoiNames.AUGMENT_HEADER)?.let { ocrHooks.readAugmentHeader(it) } ?: false
            }, false)
            val raw = safely("augSlots", { ocrHooks.readAugmentSlots(augmentCrop) }, emptyList())
            // 훅이 위치 기반 슬롯 읽기를 구현하지 않은 경우(구 훅·테스트) → 기존 readAugmentOffers 로 폴백
            val slotsFromHook: List<AugmentSlotReading> = if (raw.isNotEmpty()) {
                raw
            } else {
                val legacy = safely("augLegacy", { ocrHooks.readAugmentOffers(augmentCrop) }, emptyList())
                legacy.mapIndexed { i, name ->
                    AugmentSlotReading(slot = i + 1, title = name, matchedName = name)
                }
            }
            // 3칸으로 정리 + 오버레이가 가린 칸은 '가려짐'으로 표시(오버레이 글자를 게임 제목으로 오인하지 않도록)
            // v3.4: 우리 오버레이 라벨(추천·증강·빌드업·우회·카운터·체크리스트·TFT 메타)이 섞인 OCR 줄은
            //       게임 카드가 아니므로 제목·효과에서 버린다(자기 글자 읽기 2차 방어).
            val normalized = (1..3).map { slot ->
                val base = slotsFromHook.firstOrNull { it.slot == slot }
                    ?: AugmentSlotReading(slot = slot, title = null, matchedName = null)
                val occ = (augmentColumnBand(rois, slot)?.let { occludedFraction(it) >= 0.35f } ?: false)
                val titleOwnUi = OwnUiTextGuard.isOwnUiText(base.title)
                val cleaned = when {
                    occ -> base.copy(title = null, matchedName = null, effectText = "", occluded = true)
                    titleOwnUi -> base.copy(title = null, matchedName = null, effectText = "")
                    OwnUiTextGuard.isOwnUiText(base.effectText) -> base.copy(effectText = "")
                    else -> base
                }
                cleaned
            }
            val readable = normalized.count { it.readable }
            val visible = AugmentModalConfirm.confirm(readable, headerSeen)
            if (visible) {
                augmentModalVisible = true
                augmentSlots = normalized
                augmentOffers = normalized.mapNotNull { it.matchedName ?: it.title }.filter { it.isNotBlank() }
                confidences.add(0.65f)
                notes.add("증강 선택 감지: " + normalized.joinToString(", ") { s ->
                    val n = s.matchedName ?: s.title
                    when {
                        s.occluded -> "#${s.slot} 가림"
                        n == null -> "#${s.slot} 미인식"
                        s.matchedName == null -> "#${s.slot} $n(DB미등록)"
                        else -> "#${s.slot} $n"
                    }
                })
            } else {
                notes.add("증강 모달형 배경이지만 카드 확인 부족($readable/3칸${if (headerSeen) ", 헤더✓" else ""}) — 선택 팝업/가림으로 간주")
            }
            diag.add("aug gate✓ $readable/3칸${if (headerSeen) " 헤더✓" else ""}${if (visible) "" else " (미확정)"}")
        } else {
            diag.add("aug gate✗")
        }

        // ---------------- v3.4: 증강 선택 후 단일 `증강` 팝업 (이미 고른 증강 자동 기록) ----------------
        var chosenAugmentName: String? = null
        if (!augmentModalVisible) {
            val pickCrop = rois.crop(frame, RoiNames.AUGMENT_PICK_POPUP)
            val pickGate = pickCrop != null && safely("pickGate", { VisionGates.looksLikeChosenAugmentPopup(pickCrop.toRgbImage()) }, false)
            if (pickCrop != null && pickGate && !occludedRoi(rois, RoiNames.AUGMENT_PICK_POPUP, 0.5f)) {
                chosenAugmentName = safely("pickAug", { ocrHooks.readChosenAugment(pickCrop) }, null)
            }
            if (chosenAugmentName != null) {
                confidences.add(0.55f)
                notes.add("선택된 증강 감지: $chosenAugmentName")
                diag.add("pick $chosenAugmentName")
            }
        }

        // ---------------- 모루 모달 (v3.2) ----------------
        var anvilOffers: List<String> = emptyList()
        var componentAnvilOffers: List<String> = emptyList()
        if (augmentOffers.isEmpty()) {
            val anvilCrop = rois.crop(frame, RoiNames.ANVIL_CARDS)
            if (anvilCrop != null && safely("anvilGate", { VisionGates.looksLikeAnvilModal(anvilCrop.toRgbImage()) }, false)) {
                val (specialRaw, componentRaw) = safely("anvilOcr", { ocrHooks.readAnvilOffersBoth(anvilCrop) }, emptyList<String>() to emptyList())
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

        // ---------------- 상점 5칸 ----------------
        val shopCrop = rois.crop(frame, RoiNames.SHOP_CARDS)
        val shopGateOpen = shopCrop != null && safely("shopGate", { VisionGates.looksLikeShopStrip(shopCrop.toRgbImage()) }, false)
        val shopOffers = safely("shop", {
            if (shopGateOpen) ocrHooks.readShopOffers(shopCrop!!) else emptyList()
        }, emptyList())
        val shopSlots: List<String?> = safely("shopSlots", {
            if (!shopGateOpen || shopCrop == null) emptyList()
            else ocrHooks.readShopSlots(shopCrop).ifEmpty { emptyList() }
        }, emptyList())
        if (shopOffers.isNotEmpty()) {
            confidences.add(0.6f)
            notes.add("상점 감지: ${shopOffers.joinToString(", ")}")
        }
        if (shopOffers.isNotEmpty()) diag.add("shop ${shopOffers.size}")

        // ---------------- v3.4: 판매 안내 `N골드` cue ----------------
        val sellCueCrop = rois.crop(frame, RoiNames.SELL_GOLD_CUE)
        val sellGoldCue = safely("sellCue", {
            if (sellCueCrop != null && !occludedRoi(rois, RoiNames.SELL_GOLD_CUE, 0.5f)) ocrHooks.readSellGold(sellCueCrop) else null
        }, null)
        if (sellGoldCue != null) diag.add("sell ${sellGoldCue}G")

        // ---------------- 우측 기물 정보창 ----------------
        val unitInfoCrop = rois.crop(frame, RoiNames.UNIT_INFO_PANEL)
        val unitInfoGate = unitInfoCrop != null && safely("infoGate", { VisionGates.looksLikeUnitInfoStrip(unitInfoCrop.toRgbImage()) }, false)
        val unitInfoName = safely("unitInfo", {
            if (unitInfoCrop != null && unitInfoGate && !occludedRoi(rois, RoiNames.UNIT_INFO_PANEL, 0.5f)) {
                ocrHooks.readUnitInfoName(unitInfoCrop)
            } else null
        }, null)
        if (unitInfoName != null) {
            confidences.add(0.65f)
            notes.add("기물 정보창 감지: $unitInfoName")
        }
        diag.add("info ${unitInfoName ?: (if (unitInfoGate) "gate✓ OCR✗" else "gate✗")}")

        // ---------------- v3.4: 우측 기물 정보창 장착 아이템 3칸 ----------------
        val equippedSlots: List<String?> = if (unitInfoGate) {
            listOf(RoiNames.UNIT_EQUIPPED_SLOT1, RoiNames.UNIT_EQUIPPED_SLOT2, RoiNames.UNIT_EQUIPPED_SLOT3).map { roiName ->
                safely("equipped", {
                    if (occludedRoi(rois, roiName, 0.5f)) null
                    else rois.crop(frame, roiName)?.let { portraitHooks.matchEquippedSlot(it) }
                }, null)
            }
        } else emptyList()
        val equippedFound = equippedSlots.count { it != null }
        if (equippedSlots.isNotEmpty()) diag.add("equip $equippedFound/3")

        val units = (synergyUnits + boardUnits).distinct()
        val confidence = if (confidences.isEmpty()) 0f else confidences.average().toFloat()

        if (units.isEmpty() && items.isEmpty() && components.isEmpty() && stage == null && level == null && gold == null) {
            notes.add("OCR 결과가 비어 있어요 — 화면을 TFT로 전환하거나 데모 모드를 확인하세요")
        }

        // v3.2: 상대 보드 관찰은 상대 닉네임이 실제로 읽혔을 때만(진짜 PvP).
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

        if (errors.isNotEmpty()) diag.add("⚠ " + errors.joinToString("; "))
        if (augmentGateDark && !augmentModalVisible) diag.add("모달배경✓ 확인부족")

        return DetectedGameState(
            units = units,
            items = items.distinct(),
            components = components.distinct(),
            consumables = consumables.distinct(),
            stage = stage,
            level = level,
            gold = gold,
            traits = traits.distinct(),
            augmentOffers = augmentOffers.distinct(),
            augmentSlots = augmentSlots,
            augmentModalVisible = augmentModalVisible,
            augmentGateDark = augmentGateDark,
            anvilOffers = anvilOffers.distinct(),
            shopOffers = shopOffers.distinct(),
            unitInfoName = unitInfoName,
            componentAnvilOffers = componentAnvilOffers.distinct(),
            opponents = opponents,
            confidence = confidence,
            source = name,
            notes = notes,
            diagnostic = diag.joinToString(" · "),
            equippedSlots = equippedSlots,
            chosenAugmentName = chosenAugmentName,
            sellGoldCue = sellGoldCue,
            shopSlots = shopSlots,
        )
    }

    companion object {
        val AUGMENT_STAGES = setOf("2-1", "3-2", "4-2")
    }
}
