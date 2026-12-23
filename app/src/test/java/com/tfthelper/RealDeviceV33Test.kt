package com.tfthelper

import com.tfthelper.augment.AugmentAction
import com.tfthelper.augment.AugmentAdvisor
import com.tfthelper.augment.AugmentBook
import com.tfthelper.augment.AugmentFallbackContext
import com.tfthelper.augment.AugmentFallbackEvaluator
import com.tfthelper.augment.AugmentFallbackKind
import com.tfthelper.guide.BuildGuide
import com.tfthelper.guide.PillActionFormatter
import com.tfthelper.guide.PositioningGrid
import com.tfthelper.guide.PositioningGridBuilder
import com.tfthelper.guide.TransitionAdvisor
import com.tfthelper.guide.UnitChecklistAdvisor
import com.tfthelper.guide.UnlockBridgeAdvisor
import com.tfthelper.item.ItemCatalog
import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.MetaRepository
import com.tfthelper.matcher.PlayerState
import com.tfthelper.vision.AugmentModalConfirm
import com.tfthelper.vision.AugmentSlotReading
import com.tfthelper.vision.BoardIconExtractor
import com.tfthelper.vision.DetectedGameState
import com.tfthelper.vision.IconTemplateLibrary
import com.tfthelper.vision.IconTemplateMatcher
import com.tfthelper.vision.OcrTextParser
import com.tfthelper.vision.RgbImage
import com.tfthelper.vision.RoiNames
import com.tfthelper.vision.RoiProfile
import com.tfthelper.vision.StateStabilizer
import com.tfthelper.vision.VisionGates
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v3.3 JVM 단위 테스트 — **실기기 v3.2 스크린샷 5장(65276/65278/65280/65282/65284, 2048×945)** 기반.
 *
 *  - 65276/65278: 1-3 준비 화면, 우측 `키아나` 기물 정보창, 좌측 아이템 창 1열 5칸(첫 칸 금색 큐브 포함)
 *  - 65280: 1-5 증강 3장 모달(`경호대 훈련 / 안전 요원 근무 중 / 후방 설계도`) — 가운데 카드는 DB 미등록
 *  - 65282: 펼친 오버레이가 왼쪽 증강 2장을 가린 상태(자체 가림) — `증강 1장 감지`로 무너지던 화면
 *  - 65284: 증강 **선택 후 단일 팝업**(`증강` + `후방 설계도`) — v3.2에서 오탐으로 `✨ 증강: #1`이 뜨던 화면
 *
 *  픽스처는 `src/test/resources/fixtures/v33/` (provenance.json 에 출처·ROI·픽셀 박스 기록).
 */
class RealDeviceV33Test {

    private val assetsDir: File = listOf(File("src/main/assets"), File("app/src/main/assets"))
        .firstOrNull { it.isDirectory } ?: error("assets 폴더를 찾을 수 없음")

    private fun asset(name: String): String = File(assetsDir, name).readText(Charsets.UTF_8)

    private val roiProfile: RoiProfile by lazy { RoiProfile.parse(asset("roi_profile_2048x945.json")) }
    private val library: IconTemplateLibrary by lazy {
        IconTemplateLibrary.loadFromFiles(
            File(assetsDir, IconTemplateLibrary.INDEX_ASSET),
            File(assetsDir, IconTemplateLibrary.BIN_ASSET),
        )
    }
    private val matcher: IconTemplateMatcher by lazy { IconTemplateMatcher(library) }
    private val extractor: BoardIconExtractor by lazy { BoardIconExtractor(matcher) }

    private val cacheDoc by lazy {
        MetaRepository.fromJson(asset("meta_comps_cache.json"), "테스트", "meta_comps_cache.json").document
    }
    private val guide by lazy { BuildGuide.parse(asset("build_guides_19_2.json")) }
    private val catalog by lazy { ItemCatalog.parse(asset("item_catalog_19_2.json")) }
    private val book by lazy { AugmentBook.parse(asset("augments_19_2.json")) }
    private val augmentAdvisor by lazy { AugmentAdvisor(book) }
    private val itemAdvisor by lazy { ItemPriorityAdvisor(catalog, guide) }

    private fun fixture(name: String): RgbImage {
        val stream = javaClass.getResourceAsStream("/fixtures/v33/$name")
            ?: error("v3.3 픽스처 없음: $name")
        return TestPng.decode(stream.use { it.readBytes() })
    }

    private fun comp(name: String): CompDefinition = cacheDoc.comps.first { it.nameKo == name }

    private fun describe(m: com.tfthelper.vision.IconMatch): String =
        "${m.kind}/${m.nameKo} ${"%.3f".format(java.util.Locale.ROOT, m.score)} (2위 ${m.secondNameKo} ${"%.3f".format(java.util.Locale.ROOT, m.secondScore)})"

    // ------------------------------------------------------------------ ROI / 게이트

    @Test
    fun v33_roiProfile_addsAugmentHeader_andStageBoxContainsStageText() {
        val header = roiProfile.roi(RoiNames.AUGMENT_HEADER)?.box ?: error("augment_header ROI 없음")
        assertEquals(listOf(0.46f, 0.05f, 0.60f, 0.115f), listOf(header.left, header.top, header.right, header.bottom))
        assertTrue(roiProfile.verifiedNames.contains(RoiNames.AUGMENT_HEADER))
        // 65280 의 "하나 선택" 글씨(x 1044~1184 px = 0.510~0.578, y 63~93 px = 0.067~0.098)가 박스 안에 들어온다
        assertTrue(header.left <= 0.510f && header.right >= 0.578f)
        assertTrue(header.top <= 0.067f && header.bottom >= 0.098f)
        // 스테이지 "1-3"/"1-5" 글씨(x 753~788 px = 0.368~0.385)가 stage_round 박스 안에 들어온다
        val stage = roiProfile.roi(RoiNames.STAGE_ROUND)?.box ?: error("stage_round 없음")
        assertTrue(stage.left <= 0.368f && stage.right >= 0.385f)
    }

    @Test
    fun v33_gates_65278_unitInfoPasses_65284_selectedPopupFailsAugmentGate() {
        // 65276/65278: 우측 기물 정보창("키아나") — 어두운 패널 + 흰 이름 → 게이트 통과
        assertTrue(VisionGates.looksLikeUnitInfoStrip(fixture("65278_unit_info_panel.png")))
        assertTrue(VisionGates.looksLikeUnitInfoStrip(fixture("65276_unit_info_panel.png")))

        // 65280/65282: 진짜 증강 3장 모달 → 어두운 모달 게이트 통과
        assertTrue(VisionGates.looksLikeAugmentModal(fixture("65280_augment_cards.png")))
        assertTrue(VisionGates.looksLikeAugmentModal(fixture("65282_augment_cards.png")))
        // 65284: 선택 후 단일 "증강" 팝업 — 모달 배경 비율이 0.55 미만이라 게이트 차단
        assertFalse(VisionGates.looksLikeAugmentModal(fixture("65284_augment_cards.png")))
    }

    @Test
    fun v33_augmentModalConfirm_rejectsSingleCardWithoutHeader() {
        assertTrue(AugmentModalConfirm.confirm(readableSlots = 3, headerSeen = false))
        assertTrue(AugmentModalConfirm.confirm(readableSlots = 2, headerSeen = false))
        assertTrue(AugmentModalConfirm.confirm(readableSlots = 1, headerSeen = true))
        assertFalse(AugmentModalConfirm.confirm(readableSlots = 1, headerSeen = false))
        assertFalse(AugmentModalConfirm.confirm(readableSlots = 0, headerSeen = true))
    }

    // ------------------------------------------------------------------ 아이템 창 (첫 칸 금색 큐브 누락 수정)

    @Test
    fun v33_itemBench_65278_singleColumn_allFiveSlotsDetected() {
        val res = extractor.scanItemBench(fixture("65278_item_bench.png"))
        assertEquals(5, res.slots.size)
        // 첫 칸(금색 큐브)이 이제 슬롯으로 잡힌다 — 내부 금색 세로줄 때문에 짝짓기가 깨지던 버그 수정
        assertEquals(50, res.slots.first().left)
        assertEquals(18, res.slots.first().top)
        assertEquals(86, res.slots.first().width)
        // v3.6: 금색 큐브 → 황금 아이템 제거기 0.96, 미등록 구슬 → 하급 챔피언 복제기 0.95 로 분류(소모품)
        assertEquals(listOf("음전자 망토", "거인의 허리띠", "여신의 눈물"), res.componentNames)
        assertEquals(listOf("황금 아이템 제거기", "하급 챔피언 복제기"), res.consumableNames)
        assertEquals(0, res.rejectedCount)
        assertTrue(res.accepted.all { it.score >= 0.90f })
        println("65278 bench: " + res.matches.joinToString(" | ") { describe(it) })
    }

    @Test
    fun v33_itemBench_65284_twoColumns_allTenSlotsDetected() {
        val res = extractor.scanItemBench(fixture("65284_item_bench.png"))
        assertEquals(10, res.slots.size)
        val names = res.componentNames
        println("65284 bench: " + res.matches.joinToString(" | ") { describe(it) })
        assertEquals(7, names.size)
        assertTrue(names.containsAll(listOf("음전자 망토", "거인의 허리띠", "쓸데없이 큰 지팡이", "쇠사슬 조끼", "여신의 눈물")))
        // v3.6: 금색 큐브(황금 아이템 제거기 0.96) · 미등록 구슬(하급 챔피언 복제기 0.95) · 소형 복제기 0.83 → 소모품 3칸
        assertEquals(listOf("황금 아이템 제거기", "하급 챔피언 복제기", "소형 챔피언 복제기"), res.consumableNames)
        assertEquals(0, res.rejectedCount)
        // 65280(증강 모달로 어두워진 아이템 창)은 게이트가 아니라 슬롯이 0 — 정직하게 미검출
        assertTrue(extractor.scanItemBench(fixture("65280_item_bench.png")).slots.isEmpty())
    }

    // ------------------------------------------------------------------ 증강 슬롯 파싱 (화면 위치 1/2/3)

    private fun line(text: String, left: Int, top: Int, right: Int, bottom: Int = top + 18) =
        OcrTextParser.PositionedLine(text, left, top, right, bottom)

    /** 65280 실스샷(1214×217 픽셀 크롭)의 3장 카드 제목·본문을 ML Kit 이 줄+박스로 읽은 형태. */
    private fun lines65280(): List<OcrTextParser.PositionedLine> = listOf(
        // 왼쪽 카드 — 경호대 훈련
        line("경호대 훈련", 120, 42, 290),
        line("아군이 방어력 및 마법 저항력을 15", 60, 88, 350),
        line("얻습니다. 이 수치는 플레이어 레벨당", 60, 108, 350),
        line("2 증가합니다.", 60, 128, 200),
        line("2022 기계와 장치 챔피언십", 70, 178, 300),
        // 가운데 카드 — 안전 요원 근무 중 (DB 미등록)
        line("안전 요원 근무 중", 540, 42, 720),
        line("레넥톤을 획득합니다. 가장 강한", 480, 88, 760),
        line("아군 레넥톤이 공격력 전사가 되어", 480, 108, 760),
        line("일광욕을 하며 전투를 시작하고", 480, 128, 760),
        line("아군이 위험에 처하면 출동합니다.", 480, 148, 760),
        // 오른쪽 카드 — 후방 설계도
        line("후방 설계도", 990, 42, 1140),
        line("3단계 비탱커 챔피언 및 해당", 930, 88, 1210),
        line("챔피언의 직업 특성과 동일한", 930, 108, 1210),
        line("상징을 획득합니다.", 930, 128, 1120),
    )

    @Test
    fun v33_parseAugmentSlots_65280_threeCards_screenOrder_withUnknownCardKept() {
        val matcher = { raw: String -> augmentAdvisor.matchOne(raw, strict = true)?.nameKo }
        val slots = OcrTextParser.parseAugmentSlots(lines65280(), 1214, matcher)
        assertEquals(3, slots.size)
        assertEquals(listOf(1, 2, 3), slots.map { it.slot })

        // #1 왼쪽 — 경호대 훈련 (DB에 있음)
        assertEquals("경호대 훈련", slots[0].title)
        assertEquals("경호대 훈련", slots[0].matchedName)
        assertTrue(slots[0].effectText.contains("방어력"))
        assertFalse(slots[0].effectText.contains("챔피언십")) // 카드 하단 문구는 효과에서 제외

        // #2 가운데 — 안전 요원 근무 중 (DB 미등록이지만 절대 사라지지 않는다)
        assertEquals("안전 요원 근무 중", slots[1].title)
        assertNull(slots[1].matchedName)
        assertTrue(slots[1].effectText.contains("레넥톤을 획득"))
        assertTrue(slots[1].effectText.contains("출동"))

        // #3 오른쪽 — 후방 설계도
        assertEquals("후방 설계도", slots[2].title)
        assertEquals("후방 설계도", slots[2].matchedName)

        // DB 미등록이어도 augmentOffers 에 제목이 포함되어 3장이 유지된다
        assertEquals(
            listOf("경호대 훈련", "안전 요원 근무 중", "후방 설계도"),
            slots.mapNotNull { it.matchedName ?: it.title },
        )
    }

    @Test
    fun v33_parseAugmentSlots_65282_overlayCovered_singleReadableCard() {
        // 65282: 펼친 오버레이가 왼쪽·가운데 카드를 덮어 오른쪽 "후방 설계도"만 읽힘
        val onlyRight = lines65280().filter { it.left >= 800 }
        val matcher = { raw: String -> augmentAdvisor.matchOne(raw, strict = true)?.nameKo }
        val slots = OcrTextParser.parseAugmentSlots(onlyRight, 1214, matcher)
        assertEquals(3, slots.size)
        assertEquals(1, slots.count { it.readable })
        assertNull(slots[0].title)
        assertNull(slots[1].title)
        assertEquals("후방 설계도", slots[2].matchedName)
        // 헤더를 못 봤으므로(오버레이가 "하나 선택"을 가림) 1칸만으로는 모달 확정하지 않는다
        assertFalse(AugmentModalConfirm.confirm(slots.count { it.readable }, headerSeen = false))
    }

    // ------------------------------------------------------------------ 상태 안정화 (팝업 오탐 · 리롤 즉시 갱신 · 가림 유지)

    private fun slotState(offers: List<AugmentSlotReading>) = DetectedGameState(
        stage = "1-5",
        level = 4,
        augmentModalVisible = true,
        augmentGateDark = true,
        augmentSlots = offers,
        augmentOffers = offers.mapNotNull { it.matchedName ?: it.title },
    )

    private fun slots65280Full(): List<AugmentSlotReading> = listOf(
        AugmentSlotReading(1, "경호대 훈련", "경호대 훈련", "아군이 방어력 및 마법 저항력을 15 얻습니다."),
        AugmentSlotReading(2, "안전 요원 근무 중", null, "레넥톤을 획득합니다. 가장 강한 아군 레넥톤이 공격력 전사가 되어"),
        AugmentSlotReading(3, "후방 설계도", "후방 설계도", "3단계 비탱커 챔피언 및 해당 챔피언의 직업 특성과 동일한 상징을 획득합니다."),
    )

    @Test
    fun v33_selectedAugmentPopup_65284_doesNotKeepStaleAugments() {
        val st = StateStabilizer()
        val f1 = st.merge(slotState(slots65280Full()), nowMs = 0L)
        assertEquals(3, f1.augmentSlots.size)
        assertEquals(3, f1.augmentOffers.size)
        assertTrue(f1.augmentModalVisible)

        // 65284: 증강을 선택한 뒤 뜨는 단일 "증강" 팝업 — 모달 게이트 실패(augmentGateDark=false)
        val f2 = st.merge(DetectedGameState(stage = "1-5", level = 4, gold = 8), nowMs = 1500L)
        assertFalse(f2.augmentModalVisible)
        assertTrue("팝업 프레임에서 이전 증강이 남으면 안 된다", f2.augmentSlots.isEmpty())
        assertTrue(f2.augmentOffers.isEmpty())
    }

    @Test
    fun v33_reroll_insideOpenModal_updatesSlotsAndAdviceImmediately() {
        val st = StateStabilizer()
        st.merge(slotState(slots65280Full()), nowMs = 0L)

        // 왼쪽 카드를 리롤해서 "3단계 군단"이 나온 같은 모달(1.5초 뒤)
        val rerolled = listOf(
            AugmentSlotReading(1, "3단계 군단", "3단계 군단", "아군 3단계 챔피언 및 상징을 장착한 모든 아군이 체력을 150 얻습니다."),
            AugmentSlotReading(2, "안전 요원 근무 중", null, "레넥톤을 획득합니다."),
            AugmentSlotReading(3, "후방 설계도", "후방 설계도", "3단계 비탱커 챔피언 및 해당 챔피언의 직업 특성과 동일한 상징을 획득합니다."),
        )
        val f2 = st.merge(slotState(rerolled), nowMs = 1500L)
        assertEquals("3단계 군단", f2.augmentSlots[0].matchedName)
        assertEquals(listOf("3단계 군단", "안전 요원 근무 중", "후방 설계도"), f2.augmentOffers)

        // 같은 프레임에서 추천도 즉시 새 카드로 바뀐다
        val plan = augmentAdvisor.planSlotsDetailed(f2.augmentSlots, "slowroll", "1-5")
        assertEquals(3, plan.slots.size)
        assertEquals("3단계 군단", plan.slots[0].titleKo)
        assertTrue(plan.slots[0].action != AugmentAction.REROLL || plan.slots[0].conclusionKo.isNotBlank())
    }

    @Test
    fun v33_overlayOccludedModal_65282_keepsPreviousSlots() {
        val st = StateStabilizer()
        st.merge(slotState(slots65280Full()), nowMs = 0L)

        // 65282: 모달은 그대로인데(어두운 게이트 ✓) 오버레이가 왼쪽 2칸을 가려 확인 부족
        val occludedFrame = DetectedGameState(
            stage = "1-5",
            level = 4,
            augmentModalVisible = false,
            augmentGateDark = true,
            augmentSlots = listOf(
                AugmentSlotReading(1, null, null, occluded = true),
                AugmentSlotReading(2, null, null, occluded = true),
                AugmentSlotReading(3, "후방 설계도", "후방 설계도", "3단계 비탱커…"),
            ),
        )
        val f2 = st.merge(occludedFrame, nowMs = 1500L)
        assertEquals(3, f2.augmentSlots.size)
        assertEquals("경호대 훈련", f2.augmentSlots[0].matchedName)
        assertEquals("안전 요원 근무 중", f2.augmentSlots[1].title)
        assertEquals("후방 설계도", f2.augmentSlots[2].matchedName)
        assertEquals(3, f2.augmentOffers.size)
    }

    // ------------------------------------------------------------------ [추정] fallback + 3칸 전부 표시

    @Test
    fun v33_fallbackEvaluator_combat_and_championSpecific() {
        val kiana = comp("무법자 키아나 리롤")
        val ctx = fallbackContext(kiana)

        // 65280 #1 경호대 훈련: "아군이 방어력 및 마법 저항력을 15 얻습니다…"
        val combat = AugmentFallbackEvaluator.evaluate(
            title = "경호대 훈련",
            effectText = "아군이 방어력 및 마법 저항력을 15 얻습니다. 이 수치는 플레이어 레벨당 2 증가합니다.",
            activeCompUnitNamesKo = ctx.compUnitNamesKo,
            activeCompTraitNamesKo = ctx.compTraitNamesKo,
            championTraitsByNameKo = ctx.championTraitsByNameKo,
            archetype = "slowroll",
        )
        assertEquals(AugmentFallbackKind.COMBAT, combat.kind)
        assertEquals(AugmentAction.HOLD, combat.action)
        assertTrue(combat.conclusionKo.contains("전투력 무난 상승"))
        assertTrue(combat.conclusionKo.contains("[추정]"))

        // 65280 #2 안전 요원 근무 중: "레넥톤을 획득합니다…" — 무법자 덱은 그레이브즈가 비치팝을 공유 → 차선/전용
        val renektonEffect = "레넥톤을 획득합니다. 가장 강한 아군 레넥톤이 공격력 전사가 되어 일광욕을 하며 전투를 시작하고 아군이 위험에 처하면 출동합니다."
        val champ = AugmentFallbackEvaluator.evaluate(
            title = "안전 요원 근무 중",
            effectText = renektonEffect,
            activeCompUnitNamesKo = ctx.compUnitNamesKo,
            activeCompTraitNamesKo = ctx.compTraitNamesKo,
            championTraitsByNameKo = ctx.championTraitsByNameKo,
            archetype = "slowroll",
        )
        assertEquals(AugmentFallbackKind.CHAMPION_SPECIFIC, champ.kind)
        assertEquals("레넥톤", champ.championNameKo)
        assertEquals(AugmentAction.HOLD, champ.action)
        assertTrue(champ.conclusionKo, champ.conclusionKo.contains("레넥톤"))

        // 목표 덱이 레넥톤과 특성을 전혀 공유하지 않으면 리롤 고려
        val other = AugmentFallbackEvaluator.evaluate(
            title = "안전 요원 근무 중",
            effectText = renektonEffect,
            activeCompUnitNamesKo = setOf("애쉬", "룰루"),
            activeCompTraitNamesKo = setOf("하이퍼팝"),
            championTraitsByNameKo = { emptyList() },
            archetype = "slowroll",
        )
        assertEquals(AugmentAction.REROLL, other.action)
        assertTrue(other.conclusionKo.contains("리롤 고려"))

        // 경제/운영 · 아이템 계열
        assertEquals(
            AugmentFallbackKind.ECON,
            AugmentFallbackEvaluator.evaluate("돈벌이", "즉시 7골드를 획득하고 매 스테이지 시작 시 경험치를 얻습니다.").kind,
        )
        assertEquals(
            AugmentFallbackKind.ITEM,
            AugmentFallbackEvaluator.evaluate("전리품", "유물 1개를 선택합니다.").kind,
        )
    }

    @Test
    fun v33_planSlotsDetailed_65280_allThreeRows_withScreenPositions() {
        val kiana = comp("무법자 키아나 리롤")
        val plan = augmentAdvisor.planSlotsDetailed(
            slots = slots65280Full(),
            compArchetype = "slowroll",
            stage = "1-5",
            fallbackContext = fallbackContext(kiana),
        )
        assertEquals(3, plan.slots.size)
        assertEquals(listOf(1, 2, 3), plan.slots.map { it.slot })

        // #1 경호대 훈련 (A) — 차선(킵)
        val s1 = plan.slots[0]
        assertEquals("경호대 훈련", s1.titleKo)
        assertEquals("A", s1.tierLabelKo)
        assertFalse(s1.estimated)
        assertEquals(AugmentAction.HOLD, s1.action)
        assertTrue(s1.conclusionKo.isNotBlank())
        assertTrue(s1.effectLineKo.contains("방어력"))

        // #2 안전 요원 근무 중 — DB 미등록이어도 행이 보인다 ([추정])
        val s2 = plan.slots[1]
        assertEquals("안전 요원 근무 중", s2.titleKo)
        assertEquals("DB 미등록 · 추정", s2.tierLabelKo)
        assertTrue(s2.estimated)
        assertFalse(s2.dbMatched)
        assertTrue(s2.conclusionKo.contains("[추정]"))
        assertEquals(AugmentAction.HOLD, s2.action)

        // #3 후방 설계도 — 오른쪽(3) 카드가 keep
        assertEquals("후방 설계도", plan.slots[2].titleKo)
        assertEquals(3, plan.keepSlot)
        assertTrue("route=${plan.routeKo}", plan.routeKo.contains("오른쪽(3)"))
        assertFalse("route=${plan.routeKo}", plan.routeKo.contains("#1 "))

        // 리롤 시 화면 위치(왼쪽(1) · 오른쪽(3))로 안내한다 — 순위 번호와 섞지 않는다
        val rerollPlan = augmentAdvisor.planSlotsDetailed(
            slots = listOf(
                AugmentSlotReading(1, "피냐타", "피냐타", "체력을 얻습니다."),
                AugmentSlotReading(2, null, null, "", occluded = true),
                AugmentSlotReading(3, "3단계 군단", "3단계 군단", "체력을 얻습니다."),
            ),
            compArchetype = "slowroll",
            stage = "4-2",
            fallbackContext = fallbackContext(kiana),
        )
        assertEquals(3, rerollPlan.slots.size)
        assertFalse(rerollPlan.slots[1].readable)
        assertTrue(rerollPlan.slots[1].occluded)
        assertTrue(rerollPlan.slots[1].conclusionKo.contains("가려짐"))
        assertTrue("route=${rerollPlan.routeKo}", rerollPlan.routeKo.contains("왼쪽(1)"))
        assertTrue("route=${rerollPlan.routeKo}", rerollPlan.routeKo.contains("오른쪽(3)"))
    }

    private fun fallbackContext(c: CompDefinition): AugmentFallbackContext {
        val units = (c.coreUnits + c.allUnits).distinct().mapNotNull { guide.champion(it) }
        return AugmentFallbackContext(
            compUnitNamesKo = units.map { it.nameKo }.toSet(),
            compTraitNamesKo = units.flatMap { it.traits }.distinct().map { guide.traitNameKo(it) }.toSet(),
            championTraitsByNameKo = { name ->
                guide.data.champions.values.firstOrNull { it.nameKo == name }?.traits?.map { guide.traitNameKo(it) } ?: emptyList()
            },
            knownChampionNamesKo = guide.data.champions.values.map { it.nameKo }.toSet(),
        )
    }

    // ------------------------------------------------------------------ 접힌 알약 · 체크리스트 · 배치도

    @Test
    fun v33_pillActionFormatter_priorityAndNoMidWordClipping() {
        val kiana = comp("무법자 키아나 리롤")
        val state = DetectedGameState(
            units = listOf("Qiyana", "Ekko"),
            stage = "1-5",
            level = 4,
        )
        val itemReport = itemAdvisor.analyze(kiana, PlayerState(units = listOf("Qiyana", "Ekko"), stage = "1-5", level = 4), cacheDoc)
        val transition = TransitionAdvisor(guide).build(kiana, itemReport, PlayerState(units = listOf("Qiyana", "Ekko")), emptyList())
        val unlock = UnlockBridgeAdvisor(guide).build(kiana, PlayerState(units = listOf("Qiyana", "Ekko")), emptyList(), null)
        val checklist = UnitChecklistAdvisor(guide).build(kiana, PlayerState(units = listOf("Qiyana", "Ekko"), stage = "1-5", level = 4), transition, unlock, itemReport)

        // 기본(준비/전투): v3.4 Line 2 = 순수 🎯 노릴 기물 (초밥은 Line 3 로 분리 — MiniHudFormatter)
        val pill = PillActionFormatter.compose(state, null, null, null, null, "초밥: 지팡이×3 > 허리띠×3 | 템홀더: 럭스 → 이블린", checklist.pillLineKo)
        assertNotNull(pill)
        assertTrue(pill!!, pill.startsWith("🎯 노릴 기물: "))
        assertTrue(pill, pill.length <= 30)
        assertFalse("단어 중간 잘림 없음: $pill", pill.contains("...") || pill.endsWith("…"))
        assertFalse("v3.4: 초밥은 3번째 줄로 이동: $pill", pill.contains("초밥"))

        // 증강 모달 → 화면 위치 슬롯(#3)과 리롤 안내
        val plan = augmentAdvisor.planSlotsDetailed(slots65280Full(), "slowroll", "1-5", fallbackContext = fallbackContext(kiana))
        val augState = DetectedGameState(augmentOffers = listOf("경호대 훈련", "안전 요원 근무 중", "후방 설계도"))
        val pillAug = PillActionFormatter.compose(augState, plan, null, null, null, null, checklist.pillLineKo)
        assertNotNull(pillAug)
        assertTrue(pillAug!!, pillAug.startsWith("✨ 증강: #3 후방 설계도"))
        assertTrue(pillAug, pillAug.contains("리롤 아껴두기") || pillAug.contains("리롤:"))

        // 상점 → 🛒 상점: …
        val shopPlan = com.tfthelper.guide.ShopPickAdvisor(guide).evaluate(listOf("니코", "올라프", "카타리나", "케인", "케넨"), kiana)
        val shopState = DetectedGameState(shopOffers = listOf("니코", "올라프", "카타리나", "케인", "케넨"))
        assertEquals("🛒 상점: 케넨", PillActionFormatter.compose(shopState, null, null, null, shopPlan, null, checklist.pillLineKo))
    }

    @Test
    fun v33_checklist_missingVsOwned_andThreeStepCard() {
        val kiana = comp("무법자 키아나 리롤")
        val owned = PlayerState(units = listOf("Qiyana", "Ekko"), stage = "1-5", level = 4)
        val itemReport = itemAdvisor.analyze(kiana, owned, cacheDoc)
        val transition = TransitionAdvisor(guide).build(kiana, itemReport, owned, emptyList())
        val unlock = UnlockBridgeAdvisor(guide).build(kiana, owned, emptyList(), null)
        val checklist = UnitChecklistAdvisor(guide).build(kiana, owned, transition, unlock, itemReport)

        // 미보유 핵심 (코스트 높은 순): 오로라(4) · 이블린(3)
        assertTrue(checklist.missingCoreKo.containsAll(listOf("오로라", "이블린")))
        assertFalse(checklist.missingCoreKo.contains("키아나"))
        // 보유: 키아나 ✅ · 에코 ✅ (목표 덱 기물)
        assertTrue(checklist.ownedKo.containsAll(listOf("키아나", "에코")))
        // 임시/징검다리 or 해금 징검다리 후보
        val text = checklist.checklistLinesKo.joinToString("\n")
        assertTrue(text, text.contains("🛒 노릴 기물 체크리스트"))
        assertTrue(text, text.contains("❌ 미보유: "))
        assertTrue(text, text.contains("✅ 보유: "))
        assertTrue(text, text.contains("1. 집기: "))
        assertTrue(text, text.contains("2. 해금: "))
        assertTrue(text, text.contains("3. 배치: "))
        assertEquals(3, checklist.stepsLinesKo.size)
        val pillLine = checklist.pillLineKo!!
        assertTrue(pillLine.startsWith("🎯 노릴 기물: "))
        assertTrue(pillLine.length <= UnitChecklistAdvisor.MAX_PILL_CHARS)
        println("checklist:\n" + checklist.checklistLinesKo.joinToString("\n"))
    }

    @Test
    fun v33_positioningGrid_tanksFrontRow_carriesBackRow_andLabelHonest() {
        val kiana = comp("무법자 키아나 리롤")
        val units = kiana.allUnits.mapNotNull { guide.champion(it) }
        val grid = PositioningGridBuilder.build(units)
        assertEquals(PositioningGrid.ROWS, grid.rows.size)
        assertTrue(grid.rows.all { it.size == PositioningGrid.COLS })

        // 탱커(에코·크산테·케넨·그라가스)는 앞줄(1행)
        val front = grid.rows[0].filter { it.isNotBlank() }
        assertTrue(front.containsAll(listOf("에코", "크산테", "케넨", "그라가스")))
        // 원거리 캐스터/캐리(오로라)는 뒷줄(4행) 구석
        val back = grid.rows[3].filter { it.isNotBlank() }
        assertTrue(back.contains("오로라"))
        assertTrue(grid.rows[3][0] == "오로라" || grid.rows[3][6] == "오로라")
        // 근접 전사(키아나/이블린/그레이브즈)는 2행
        val second = grid.rows[1].filter { it.isNotBlank() }
        assertTrue(second.containsAll(listOf("키아나", "이블린", "그레이브즈")))
        // 정직한 라벨
        assertTrue(grid.labelKo.contains("역할군 기반"))
        assertTrue(grid.summaryLineKo.contains("앞줄:"))
        println(grid.toTextKe())
    }

    @Test
    fun v33_unitInfo_championIndex_containsQiyana_from65278() {
        // 65278 우측 정보창 "키아나" 가 엄격 일치로 해석된다 (DB 94명 · 템플릿 104명과 별개로 가이드 목록에 존재)
        val idx = guide.championNameIndex().map { (norm, key) -> norm to (guide.champion(key)?.nameKo ?: key) }
        assertEquals(listOf("키아나"), OcrTextParser.parseStrictNameOffers(listOf("키아나"), idx))
        assertEquals(listOf("키아나"), OcrTextParser.parseStrictNameOffers(listOf("키아나 2"), idx))
        assertEquals(listOf("타릭"), OcrTextParser.parseStrictNameOffers(listOf("타릭"), idx))
    }

    @Test
    fun v33_augmentsDB_missingMiddleCard_isHonestlyAbsent() {
        // 65280 가운데 카드 "안전 요원 근무 중" 은 augments_19_2.json(149개)에 없다 — 지어내지 않고 [추정] 으로 안내한다.
        assertNotNull(augmentAdvisor.matchOne("경호대 훈련", strict = true))
        assertNotNull(augmentAdvisor.matchOne("후방 설계도", strict = true))
        assertNull(augmentAdvisor.matchOne("안전 요원 근무 중", strict = true))
    }

    @Test
    fun v33_fixtures_matchProvenanceSizes() {
        val stream = javaClass.getResourceAsStream("/fixtures/v33/provenance.json") ?: error("v33 provenance 없음")
        val prov = JSONObject(stream.use { it.readBytes().toString(Charsets.UTF_8) })
        val names = prov.keys()
        var checked = 0
        while (names.hasNext()) {
            val fn = names.next()
            val o = prov.getJSONObject(fn)
            val img = fixture(fn)
            assertEquals(fn, o.getJSONArray("size").getInt(0), img.width)
            assertEquals(fn, o.getJSONArray("size").getInt(1), img.height)
            checked++
        }
        assertTrue(checked >= 14)
    }
}
