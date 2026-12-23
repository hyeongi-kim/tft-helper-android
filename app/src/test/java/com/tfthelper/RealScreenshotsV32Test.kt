package com.tfthelper

import com.tfthelper.augment.AugmentAdvisor
import com.tfthelper.augment.AugmentBook
import com.tfthelper.augment.AugmentRerollPlan
import com.tfthelper.guide.BuildGuide
import com.tfthelper.guide.NextActionHint
import com.tfthelper.guide.PillActionFormatter
import com.tfthelper.guide.ShopPickAdvisor
import com.tfthelper.guide.TransitionAdvisor
import com.tfthelper.guide.UnlockBridgeAdvisor
import com.tfthelper.item.AnvilChoiceEvaluator
import com.tfthelper.item.AnvilEvaluation
import com.tfthelper.item.ComponentAnvilAdvisor
import com.tfthelper.item.ItemCatalog
import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.item.ItemPriorityReport
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.CompHysteresis
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.MetaRepository
import com.tfthelper.matcher.PlayerState
import com.tfthelper.matcher.ScoredComp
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v3.2 JVM 단위 테스트 — 사용자가 보내 준 **실기기 스크린샷 10장(2048×945)** 기반.
 *
 *  - 65255: 상점 5칸(니코/올라프/카타리나/케인/케넨) + 좌측 시너지(전쟁기계/락/펜타킬)
 *  - 65257: 1-2 전투, 피해량 창 닫힘
 *  - 65259: 1-2 전투, 단일 열(1열) 가한 피해량 (올라프 1명)
 *  - 65261: 1-2 전투, 왼쪽 열 비어 있음 + 오른쪽 2명(나르/올라프)
 *  - 65263: 상단 하프 조각 모루 4지선다(거인의 허리띠/연습용 장갑/쇠사슬 조끼/곡궁) + 1열 아이템 창 5칸
 *  - 65265: 1-4 전투, 4 vs 4 (양쪽 헤더가 "가한 피해량") + 2열 아이템 창 8칸
 *  - 65267: 증강 3장(3단계 군단/휴대용 대장간/돈독) + 어두워진 피해량 창 4명
 *  - 65269: 오버레이 없는 깨끗한 증강 3장
 *  - 65271: 우측 기물 정보창 "타릭"  - 65273: 우측 기물 정보창 "일라오이"
 *
 *  픽스처(`src/test/resources/fixtures/v32/` 의 PNG)는 위 스크린샷에서 새 ROI 프로파일
 *  (`assets/roi_profile_2048x945.json`)로 잘라낸 픽셀 그대로이며 `provenance.json` 에 출처를 남겼다.
 */
class RealScreenshotsV32Test {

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
        val stream = javaClass.getResourceAsStream("/fixtures/v32/$name")
            ?: error("v3.2 픽스처 없음: $name")
        return TestPng.decode(stream.use { it.readBytes() })
    }

    private fun comp(name: String): CompDefinition = cacheDoc.comps.first { it.nameKo == name }

    private fun describe(m: com.tfthelper.vision.IconMatch): String =
        "${m.kind}/${m.nameKo} ${"%.3f".format(java.util.Locale.ROOT, m.score)} (2위 ${m.secondNameKo} ${"%.3f".format(java.util.Locale.ROOT, m.secondScore)})"

    // ------------------------------------------------------------------ ROI 프로파일

    @Test
    fun v32_roiProfile_hasCalibratedBoxesFromRealScreenshots() {
        fun box(name: String): List<Float> {
            val info = roiProfile.roi(name) ?: error("ROI 없음: $name")
            val b = info.box ?: error("box 없음: $name")
            return listOf(b.left, b.top, b.right, b.bottom)
        }
        assertEquals(listOf(0.77f, 0.195f, 0.855f, 0.7f), box(RoiNames.DAMAGE_LEFT))
        assertEquals(listOf(0.878f, 0.195f, 0.992f, 0.7f), box(RoiNames.DAMAGE_RIGHT))
        assertEquals(listOf(0.228f, 0.42f, 0.82f, 0.648f), box(RoiNames.AUGMENT_CARDS))
        assertEquals(listOf(0.3f, 0.03f, 0.98f, 0.47f), box(RoiNames.ANVIL_CARDS))
        assertEquals(listOf(0.335f, 0.32f, 0.995f, 0.362f), box(RoiNames.SHOP_CARDS))
        assertEquals(listOf(0.845f, 0.185f, 0.995f, 0.225f), box(RoiNames.UNIT_INFO_PANEL))
        assertEquals(listOf(0.11f, 0.9f, 0.145f, 0.97f), box(RoiNames.LEVEL_BADGE))
        // v3.4: 우하단 골드 숫자만 남기도록 재보정(왼쪽 동전 주머니 아이콘 제외 — 65291 7→97 오독 수정)
        assertEquals(listOf(0.9493f, 0.874f, 0.977f, 0.916f), box(RoiNames.GOLD_VALUE))
        // 새 ROI 들은 모두 verified 목록에 포함
        for (n in listOf(RoiNames.SHOP_CARDS, RoiNames.UNIT_INFO_PANEL, RoiNames.LEVEL_BADGE, RoiNames.GOLD_VALUE)) {
            assertTrue(n, roiProfile.verifiedNames.contains(n))
        }
        // 접힌 알약이 실제로 놓였던 자리(x 0.317~0.525, y 0.696~0.757)와 새 ROI 가 겹치지 않는다
        fun overlaps(b: List<Float>, l: Float, t: Float, r: Float, bt: Float): Boolean =
            !(b[2] <= l || b[0] >= r || b[3] <= t || b[1] >= bt)
        for (n in listOf(RoiNames.DAMAGE_LEFT, RoiNames.DAMAGE_RIGHT, RoiNames.ITEM_BENCH, RoiNames.AUGMENT_CARDS, RoiNames.ANVIL_CARDS, RoiNames.SHOP_CARDS, RoiNames.UNIT_INFO_PANEL)) {
            assertFalse("접힌 알약 영역과 겹침: $n", overlaps(box(n), 0.317f, 0.696f, 0.525f, 0.757f))
        }
    }

    // ------------------------------------------------------------------ 피해량 창 (단일/양쪽/어두움/게이트)

    @Test
    fun v32_damageRight_singleColumn_65259_olaf() {
        val res = extractor.scanDamagePanel(fixture("65259_damage_right.png"))
        assertTrue(res.panelPresent)
        assertEquals(1, res.boxes.size)
        assertEquals(listOf("올라프"), res.acceptedNames)
        assertTrue("올라프 점수 ${res.accepted[0].score}", res.accepted[0].score >= 0.90f)
        println("65259 R: " + res.matches.joinToString(" | ") { describe(it) })
    }

    @Test
    fun v32_damagePanels_65261_twoUnits_andEmptyLeftColumn() {
        val right = extractor.scanDamagePanel(fixture("65261_damage_right.png"))
        assertTrue(right.panelPresent)
        assertEquals(2, right.boxes.size)
        assertEquals(listOf("나르", "올라프"), right.acceptedNames)
        assertTrue(right.accepted[0].score >= 0.75f)
        assertTrue(right.accepted[1].score >= 0.85f)

        // 왼쪽 열: 패널 헤더는 있지만 초상화 0명(빈 열) → 오검출 없음
        val left = extractor.scanDamagePanel(fixture("65261_damage_left.png"))
        assertTrue(left.panelPresent)
        assertEquals(0, left.boxes.size)
        assertTrue(left.acceptedNames.isEmpty())
        println("65261 R: " + right.matches.joinToString(" | ") { describe(it) })
    }

    @Test
    fun v32_damagePanels_65265_4v4_bothColumns() {
        val right = extractor.scanDamagePanel(fixture("65265_damage_right.png"))
        assertTrue(right.panelPresent)
        assertEquals(4, right.boxes.size)
        // 내 팀(오른쪽 열): 나르 / 카이사 / 올라프 / 바드
        assertEquals(listOf("나르", "카이사", "올라프", "바드"), right.acceptedNames)
        assertTrue(right.accepted[2].score >= 0.90f) // 올라프 0.95+

        // PvE 좌측 열 4명도 검출은 되지만(관찰용) — 상대 닉네임이 없으면 ContestTracker 로 넘기지 않는다(MlKitFrameAnalyzer 규칙)
        // v3.6: 4행이 올라프(0.60)로 잘못 잡히던 것을 니코(0.93, 눈으로 대조)로 바로잡았다 — 인셋 12% + 변형 교차 비교
        val left = extractor.scanDamagePanel(fixture("65265_damage_left.png"))
        assertTrue(left.panelPresent)
        assertEquals(4, left.boxes.size)
        assertEquals(listOf("릴리아", "케넨", "나르", "니코"), left.acceptedNames)
        println("65265 R: " + right.matches.joinToString(" | ") { describe(it) })
        println("65265 L: " + left.matches.joinToString(" | ") { describe(it) })
    }

    @Test
    fun v32_damagePanel_65267_dimmedBehindAugmentModal() {
        val right = extractor.scanDamagePanel(fixture("65267_damage_right.png"))
        assertTrue(right.panelPresent)
        assertEquals(4, right.boxes.size)
        // 어두워진 패널: v3.6 향상된 크롭으로 4명 모두 채택 (2행 나르 0.90)
        assertEquals(listOf("카이사", "나르", "올라프", "바드"), right.acceptedNames)
        assertEquals(0, right.rejected.size)

        // 증강 모달이 덮은 왼쪽 열은 패널이 아니다
        val left = extractor.scanDamagePanel(fixture("65267_damage_left.png"))
        assertFalse(left.panelPresent)
        assertTrue(left.boxes.isEmpty())
        println("65267 R: " + right.matches.joinToString(" | ") { describe(it) })
    }

    @Test
    fun v32_damagePanel_gatesRejectShopScoreboardAndInfoPanel() {
        // 65255 상점 열림: 좌우 모두 패널 없음
        assertFalse(extractor.scanDamagePanel(fixture("65255_damage_right.png")).panelPresent)
        // 65257 피해량 창 닫힘(점수 11,850 판): 없음
        assertFalse(extractor.scanDamagePanel(fixture("65257_damage_right.png")).panelPresent)
        // 65263 모루 모달이 덮음: 없음
        assertFalse(extractor.scanDamagePanel(fixture("65263_damage_right.png")).panelPresent)
        assertFalse(extractor.scanDamagePanel(fixture("65263_damage_left.png")).panelPresent)
        // 65271 기물 정보창(타릭): 없음
        assertFalse(extractor.scanDamagePanel(fixture("65271_damage_right.png")).panelPresent)
        // 65269 깨끗한 증강 모달: 헤더 게이트는 통과하지만 채택되는 초상화 0명
        val r69 = extractor.scanDamagePanel(fixture("65269_damage_right.png"))
        assertTrue(r69.acceptedNames.isEmpty())
        println("65269 R: " + r69.matches.joinToString(" | ") { describe(it) })
    }

    // ------------------------------------------------------------------ 아이템 창 (1열 / 2열)

    @Test
    fun v32_itemBench_1column_65261_and_65263() {
        // 65261: 1열 2칸 — 첫 칸은 소모품(황금 아이템 제거기) + 곡궁 1개 (v3.6: 소모품 인식)
        val b61 = extractor.scanItemBench(fixture("65261_item_bench.png"))
        assertEquals(2, b61.slots.size)
        assertEquals(0, b61.rejectedCount)
        assertTrue(b61.acceptedItems.isEmpty())
        assertEquals(listOf("곡궁"), b61.componentNames)
        assertEquals(listOf("황금 아이템 제거기"), b61.consumableNames)

        // 65263: 1열 5칸 — 황금 아이템 제거기 + 곡궁 + 하급 챔피언 복제기 + B.F. 대검 + 거인의 허리띠
        val b63 = extractor.scanItemBench(fixture("65263_item_bench.png"))
        assertEquals(5, b63.slots.size)
        assertEquals(0, b63.rejectedCount)
        assertEquals(listOf("곡궁", "B.F. 대검", "거인의 허리띠"), b63.componentNames)
        assertEquals(listOf("황금 아이템 제거기", "하급 챔피언 복제기"), b63.consumableNames)
        assertTrue(b63.accepted.all { it.score >= 0.90f })
        println("65263 bench: " + b63.matches.joinToString(" | ") { describe(it) })
    }

    @Test
    fun v32_itemBench_2column_65265_and_65271_matchEightSlots() {
        for (name in listOf("65265_item_bench.png", "65271_item_bench.png")) {
            val res = extractor.scanItemBench(fixture(name))
            assertEquals(name, 8, res.slots.size)
            // v3.6: 거부 0 — 금색 큐브·미등록 구슬은 소모품 2칸(황금 아이템 제거기 / 하급 챔피언 복제기)으로 분류
            assertEquals(name, 0, res.rejectedCount)
            assertTrue(name, res.acceptedItems.isEmpty())
            assertEquals(
                name,
                listOf("곡궁", "곡궁", "여신의 눈물", "연습용 장갑", "B.F. 대검", "거인의 허리띠"),
                res.componentNames,
            )
            assertEquals(name, listOf("황금 아이템 제거기", "하급 챔피언 복제기"), res.consumableNames)
            assertTrue(name, res.accepted.all { it.score >= 0.90f })
        }
        // 65255 상점 열림 → 아이템 창 없음
        assertTrue(extractor.scanItemBench(fixture("65255_item_bench.png")).slots.isEmpty())
    }

    // ------------------------------------------------------------------ 픽셀 게이트

    @Test
    fun v32_visionGates_shopStrip_unitInfoStrip_modals() {
        // 상점 이름 스트립(65255)만 통과, 다른 화면은 거부
        assertTrue(VisionGates.looksLikeShopStrip(fixture("65255_shop_cards.png")))
        assertFalse(VisionGates.looksLikeShopStrip(fixture("65261_shop_cards.png")))

        // 기물 정보창(65271 타릭 / 65273 일라오이)만 통과
        assertTrue(VisionGates.looksLikeUnitInfoStrip(fixture("65271_unit_info_panel.png")))
        assertTrue(VisionGates.looksLikeUnitInfoStrip(fixture("65273_unit_info_panel.png")))
        assertFalse(VisionGates.looksLikeUnitInfoStrip(fixture("65261_unit_info_panel.png")))

        // 모달 게이트
        assertTrue(VisionGates.looksLikeAugmentModal(fixture("65269_augment_cards.png")))
        assertTrue(VisionGates.looksLikeAugmentModal(fixture("65267_augment_cards.png")))
        assertTrue(VisionGates.looksLikeAnvilModal(fixture("65263_anvil_cards.png")))
    }

    // ------------------------------------------------------------------ OCR 텍스트 파싱 (실스샷 글자 그대로)

    private fun championIndex(): List<Pair<String, String>> =
        guide.championNameIndex().map { (norm, key) -> norm to (guide.champion(key)?.nameKo ?: key) }

    private fun componentIndex(): List<Pair<String, String>> =
        catalog.components.map { ItemCatalog.normalize(it.nameKo) to it.nameKo }.filter { it.first.isNotEmpty() }

    @Test
    fun v32_parseShopOffers_65255_fiveNames_strict() {
        val idx = championIndex()
        // ML Kit 이 이름을 한 줄씩 읽었을 때
        val separate = OcrTextParser.parseStrictNameOffers(listOf("니코", "올라프", "카타리나", "케인", "케넨"), idx)
        assertEquals(listOf("니코", "올라프", "카타리나", "케인", "케넨"), separate)
        // 가격 숫자와 한 줄로 붙어 읽혔을 때
        val merged = OcrTextParser.parseStrictNameOffers(listOf("니코 1 올라프 1 카타리나 1 케인 1 케넨 1"), idx)
        assertEquals(listOf("니코", "올라프", "카타리나", "케인", "케넨"), merged)
        // 잡음(스테이지·머리글·가격)은 무시
        assertTrue(OcrTextParser.parseStrictNameOffers(listOf("1-2", "가한 피해량", "1", "골드 26"), idx).isEmpty())
        // OCR 꼬리표 1자 허용("일라오이 2")
        assertEquals(listOf("일라오이"), OcrTextParser.parseStrictNameOffers(listOf("일라오이 2"), idx))
    }

    @Test
    fun v32_parseUnitInfoPanel_65271_taric_and_65273_illaoi() {
        val idx = championIndex()
        assertEquals(listOf("타릭"), OcrTextParser.parseStrictNameOffers(listOf("타릭"), idx))
        assertEquals(listOf("타릭"), OcrTextParser.parseStrictNameOffers(listOf("타릭 1"), idx))
        assertEquals(listOf("일라오이"), OcrTextParser.parseStrictNameOffers(listOf("일라오이"), idx))
        assertEquals(listOf("일라오이"), OcrTextParser.parseStrictNameOffers(listOf("일라오이 2"), idx))
        // 정보창 위 특성 줄은 기물 이름이 아니다
        assertTrue(OcrTextParser.parseStrictNameOffers(listOf("비치 팝", "전쟁기계", "일류 비트", "프론트맨"), idx).isEmpty())
    }

    @Test
    fun v32_parseAugmentCards_65269_threeRealAugments_andPlan() {
        // 65269 실스샷 카드 텍스트(제목 + 본문)를 OCR 이 줄 단위로 읽은 형태
        val lines = listOf(
            "하나 선택",
            "올라프를 조심하세요. 쓰러질 때까지 도끼를",
            "휘두르거든요. 아이템을 장착해 보세요.",
            "3단계 군단",
            "적 증원군을 소환합니다.",
            "아군 3단계 챔피언 및 상징을",
            "장착한 모든 아군이 체력을 150,",
            "공격 속도를 12% 얻습니다.",
            "2021 심판 챔피언십",
            "휴대용 대장간",
            "유물 4개 중 1개를 선택합니다.",
            "유물은 고유한 효과를 지닌 강력한",
            "아이템입니다.",
            "돈독",
            "즉시 7골드를 획득하고, 이후 매",
            "스테이지 시작 시 7골드를",
            "획득합니다. 골드를 획득하면",
            "전략가 크기가 커집니다.",
        )
        val offers = OcrTextParser.parseAugmentOffers(lines) { augmentAdvisor.matchOne(it, strict = true)?.nameKo }
        assertEquals(listOf("3단계 군단", "휴대용 대장간", "돈독"), offers)

        // 같은 3장으로 리롤 루트 계산: 휴대용 대장간(S) 이 #1
        val plan = augmentAdvisor.planSlots(offers, "slowroll", "1-5", rerollAvailable = true)
        assertEquals(3, plan.slots.size)
        assertEquals(2, plan.keepSlot)
        assertEquals("휴대용 대장간", plan.slots.first { it.slot == 2 }.rec.augment?.nameKo)
        assertTrue(plan.routeKo.isNotBlank())
        println("65269 plan: keep=#${plan.keepSlot} reroll=${plan.rerollSlots} route=${plan.routeKo}")

        // 65267(알약이 리롤 버튼을 가린 화면)도 같은 제목 3장이 읽혀야 한다
        val pillCovered = listOf("하나 선택", "3단계 군단", "휴대용 대장간", "돈독")
        assertEquals(
            listOf("3단계 군단", "휴대용 대장간", "돈독"),
            OcrTextParser.parseAugmentOffers(pillCovered) { augmentAdvisor.matchOne(it, strict = true)?.nameKo },
        )
    }

    @Test
    fun v32_parseComponentAnvil_65263_fourChoices_andSpecialParserIgnores() {
        val lines = listOf("하나 선택", "거인의 허리띠", "연습용 장갑", "쇠사슬 조끼", "곡궁", "조합표 힌트", "조합표 힌트")
        val comps = OcrTextParser.parseStrictNameOffers(lines, componentIndex())
        assertEquals(listOf("거인의 허리띠", "연습용 장갑", "쇠사슬 조끼", "곡궁"), comps)
        // 유물/빛나는 아이템 파서에는 걸리지 않는다(일반 조각이므로)
        assertTrue(OcrTextParser.parseAnvilOffers(lines, catalog.strictSpecialNameIndex()).isEmpty())
        // "하나 선택"·"조합표 힌트" 같은 모달 텍스트는 조각 이름이 아니다
        assertEquals(
            listOf("곡궁"),
            OcrTextParser.parseStrictNameOffers(listOf("하나 선택", "조합표 힌트", "곡궁"), componentIndex()),
        )
    }

    // ------------------------------------------------------------------ 조각 모루 4지선다 점수화

    @Test
    fun v32_componentAnvil_scoresOfferedComponentsAgainstMissingDemand() {
        val comp = comp("무법자 키아나 리롤")
        // 65265 아이템 창에서 실제로 읽힌 보유 조각
        val state = PlayerState(
            components = listOf("곡궁", "곡궁", "여신의 눈물", "연습용 장갑", "B.F. 대검", "거인의 허리띠"),
            stage = "1-4",
            level = 4,
        )
        val report = itemAdvisor.analyze(comp, state, cacheDoc)
        val plan = ComponentAnvilAdvisor(catalog).evaluate(
            listOf("거인의 허리띠", "연습용 장갑", "쇠사슬 조끼", "곡궁"),
            report,
        )
        assertNotNull(plan)
        plan!!
        assertEquals(4, plan.choices.size)
        assertEquals("조각 모루 4지선다", plan.modalTitleKo)
        // 수요 내림차순 정렬
        var prev = Double.MAX_VALUE
        for (c in plan.choices) {
            assertTrue(c.demand <= prev + 1e-9)
            prev = c.demand
        }
        // #1 은 실제 부족 수요가 있는 조각이어야 한다
        val top = plan.choices.first()
        assertTrue("pick=${top.nameKo} demand=${top.demand}", top.demand > 0.0)
        assertEquals(top.nameKo, plan.pickNameKo)
        assertEquals("🧰 집기: ${top.nameKo}", plan.lineKo)
        assertTrue(plan.choices.all { it.nameKo in listOf("거인의 허리띠", "연습용 장갑", "쇠사슬 조끼", "곡궁") })
        println("65263 component anvil: " + plan.choices.joinToString(" | ") { "#${it.rank} ${it.nameKo} (${it.demand}) ${it.forItemsKo}" })
        println("65263 component anvil rank from report: " + report.componentRanks.joinToString(" | ") { "${it.rank}.${it.nameKo}(${it.labelKo}, ${it.demand})" })
    }

    // ------------------------------------------------------------------ 상점 5칸 구매 가이드

    @Test
    fun v32_shopPickPlan_matchesTopComp_andPassWhenNoneMatch() {
        val shop = listOf("니코", "올라프", "카타리나", "케인", "케넨")
        val advisor = ShopPickAdvisor(guide)

        // 무법자 키아나 리롤: all_units 에 케넨(궁합)만 포함 → 케넨만 집기
        val kiana = advisor.evaluate(shop, comp("무법자 키아나 리롤"))
        assertNotNull(kiana)
        assertEquals(listOf("케넨"), kiana!!.buyNamesKo)
        assertEquals("🛒 상점: 케넨", kiana.lineKo)
        val kennen = kiana.offers.first { it.nameKo == "케넨" }
        assertTrue(kennen.tagsKo.contains("목표 덱 궁합"))
        assertTrue(kiana.detailKo.contains("➖ 슬롯1 니코"))

        // 재즈 케일 스미치: all_units 에 올라프 → 올라프만 집기
        val jazz = advisor.evaluate(shop, comp("재즈 케일 스미치"))
        assertNotNull(jazz)
        assertEquals(listOf("올라프"), jazz!!.buyNamesKo)
        assertEquals("🛒 상점: 올라프", jazz.lineKo)

        // 이 5명을 하나도 쓰지 않는 덱 → 패스
        val noMatch = cacheDoc.comps.first { c ->
            val all = (c.coreUnits + c.allUnits).mapNotNull { guide.champion(it)?.nameKo }.toSet()
            shop.none { it in all }
        }
        val pass = advisor.evaluate(shop, noMatch)
        assertNotNull(pass)
        assertTrue(pass!!.buyNamesKo.isEmpty())
        assertEquals("🛒 패스", pass.lineKo)
        println("shop pass comp: ${noMatch.nameKo}")

        // 상점 이름이 하나도 매칭되지 않으면 null
        assertNull(advisor.evaluate(listOf("가격", "1", "??"), comp("무법자 키아나 리롤")))
    }

    @Test
    fun v32_shopPickPlan_usesTransitionHolderAndUnlockBridgeTags() {
        val shop = listOf("니코", "올라프", "카타리나", "케인", "케넨")
        val advisor = ShopPickAdvisor(guide)
        // 65265/65261 에서 읽힌 내 팀: 나르·카이사·올라프·바드 / 보유 조각
        val state = PlayerState(
            units = listOf("나르", "카이사", "올라프", "바드"),
            components = listOf("곡궁", "연습용 장갑", "거인의 허리띠", "B.F. 대검"),
            stage = "1-4",
            level = 4,
        )
        // 상점 5명 중 템홀더/해금 징검다리로 태그되는 덱이 하나 이상 있어야 한다(전체 덱 순회로 확인)
        var holderTagged = 0
        var bridgeTagged = 0
        for (c in cacheDoc.comps) {
            val report = itemAdvisor.analyze(c, state, cacheDoc)
            val transition = TransitionAdvisor(guide).build(c, report, state, emptyList())
            val unlock = UnlockBridgeAdvisor(guide).build(c, state, emptyList(), null)
            val plan = advisor.evaluate(shop, c, transition, unlock, state.units) ?: continue
            for (o in plan.offers) {
                if (o.tagsKo.any { it.contains("템홀더") || it.contains("최종 캐리") }) holderTagged++
                if (o.tagsKo.any { it.contains("해금") }) bridgeTagged++
            }
        }
        assertTrue("상점 5명에서 템홀더로 태그된 경우가 있어야 함", holderTagged > 0)
        assertTrue("상점 5명에서 해금 징검다리로 태그된 경우가 있어야 함", bridgeTagged > 0)
        println("shop tags across comps: holder=$holderTagged bridge=$bridgeTagged")
    }

    // ------------------------------------------------------------------ 스티키 상태 (깜빡임 방지)

    private fun baseState() = DetectedGameState(
        units = listOf("나르", "카이사", "올라프", "바드"),
        items = emptyList(),
        components = listOf("곡궁", "곡궁", "여신의 눈물", "연습용 장갑", "B.F. 대검", "거인의 허리띠"),
        stage = "1-4",
        level = 4,
        gold = 2,
        source = "실스샷",
    )

    @Test
    fun v32_stickyState_occludedOrEmptyFrameKeepsUnitsItemsStage() {
        val st = StateStabilizer()
        val f1 = st.merge(baseState(), nowMs = 0L)
        assertEquals(listOf("나르", "카이사", "올라프", "바드"), f1.units)
        assertEquals(5, f1.components.size) // 원본 6칸 중 중복(곡궁×2)은 distinct → 5종

        // 증강/상점 모달처럼 피해량 창이 가려져 units·items 가 비어 온 프레임
        val occluded = DetectedGameState(stage = "1-4", level = 4, gold = 2, augmentOffers = listOf("3단계 군단", "휴대용 대장간", "돈독"))
        val f2 = st.merge(occluded, nowMs = 1500L)
        assertEquals(listOf("나르", "카이사", "올라프", "바드"), f2.units)
        assertEquals(5, f2.components.size)
        assertEquals("1-4", f2.stage)
        assertEquals(4, f2.level)
        assertEquals(2, f2.gold)
        assertTrue(f2.notes.any { it.contains("스티키") })
        assertEquals(listOf("3단계 군단", "휴대용 대장간", "돈독"), f2.augmentOffers)

        // 완전히 빈 프레임(패널 닫힘·전환 순간): stage/level 도 유지
        val empty = DetectedGameState(source = "실스샷")
        val f3 = st.merge(empty, nowMs = 3000L)
        assertEquals(listOf("나르", "카이사", "올라프", "바드"), f3.units)
        assertEquals("1-4", f3.stage)
        assertEquals(4, f3.level)
        assertEquals(2, f3.gold)
        assertEquals(listOf("3단계 군단", "휴대용 대장간", "돈독"), f3.augmentOffers) // TTL 안이라 유지

        // 모달이 닫힌 뒤 TTL(3.2초) 경과 → 증강 신호만 지워진다
        val f4 = st.merge(DetectedGameState(stage = "1-4", level = 4, gold = 2), nowMs = 6300L)
        assertTrue(f4.augmentOffers.isEmpty())
        assertEquals(listOf("나르", "카이사", "올라프", "바드"), f4.units)

        // 새 전투에서 새 유닛이 읽히면 교체된다
        val f5 = st.merge(DetectedGameState(units = listOf("릴리아", "케넨"), stage = "2-1", level = 4), nowMs = 8000L)
        assertEquals(listOf("릴리아", "케넨"), f5.units)
        assertEquals("2-1", f5.stage)
    }

    @Test
    fun v32_stickyState_tappedUnitInfoAccumulates_andStageDropResets() {
        val st = StateStabilizer()
        st.merge(baseState(), nowMs = 0L)
        // 65271: 우측 기물 정보창 "타릭" 을 탭해 읽은 프레임
        val f2 = st.merge(DetectedGameState(stage = "1-4", level = 4, unitInfoName = "타릭"), nowMs = 1500L)
        assertEquals("타릭", f2.unitInfoName)
        assertTrue(f2.units.contains("타릭"))
        assertEquals(listOf("타릭"), st.tappedUnits())

        // 65273: "일라오이" — 누적
        val f3 = st.merge(DetectedGameState(stage = "1-4", level = 4, unitInfoName = "일라오이"), nowMs = 3000L)
        assertTrue(f3.units.containsAll(listOf("타릭", "일라오이")))
        assertTrue(f3.units.containsAll(listOf("나르", "카이사", "올라프", "바드")))

        // 정보창이 닫힌 뒤에도 탭 기물은 계속 보유 목록에 남는다
        val f4 = st.merge(DetectedGameState(stage = "1-4", level = 4), nowMs = 7000L)
        assertNull(f4.unitInfoName)
        assertTrue(f4.units.containsAll(listOf("타릭", "일라오이")))

        // 새 판(스테이지 하락 4-1 → 1-1): 스티키·탭 기물 초기화
        val st2 = StateStabilizer()
        st2.merge(baseState().copy(stage = "4-1"), nowMs = 0L)
        st2.merge(DetectedGameState(stage = "4-1", unitInfoName = "타릭"), nowMs = 1500L)
        val newGame = st2.merge(DetectedGameState(stage = "1-1", level = 2), nowMs = 3000L)
        assertEquals("1-1", newGame.stage)
        assertTrue(newGame.units.isEmpty())
        assertTrue(st2.tappedUnits().isEmpty())
        assertTrue(newGame.components.isEmpty())

        // reset() 도 즉시 초기화
        st.reset()
        assertTrue(st.tappedUnits().isEmpty())
        val fresh = st.merge(DetectedGameState(stage = "1-1"), nowMs = 9000L)
        assertTrue(fresh.units.isEmpty())
    }

    // ------------------------------------------------------------------ 덱 전환 히스테리시스

    private fun recsOf(emptyStateStage: String = "1-2"): List<ScoredComp> {
        val r = MetaMatcher.recommend(PlayerState(stage = emptyStateStage), cacheDoc, topN = 4)
        return r.recommendations
    }

    @Test
    fun v32_rootCause_emptyFrameFallsBackTo17PointSComp() {
        // 기물/아이템이 하나도 없으면 S덱 1개(무법자 키아나 리롤) + 스테이지 보정 = 17점이 1위가 된다.
        val empty = MetaMatcher.recommend(PlayerState(stage = "1-2", level = 2), cacheDoc, topN = 3)
        val top = empty.recommendations.first()
        assertEquals("무법자 키아나 리롤", top.nameKo)
        assertEquals(17.0, top.score, 0.001)
        assertEquals(0.0, top.unitScore, 0.001)
        assertEquals(0.0, top.itemScore, 0.001)
        println("empty-frame top: ${top.nameKo} ${top.score} (unit=${top.unitScore} item=${top.itemScore} meta=${top.metaScore} stage=${top.stageScore})")
    }

    @Test
    fun v32_hysteresis_holdsIncumbentOnSmallSingleFrameLead_switchesWhenConfirmedOrBigLead() {
        val base = recsOf()
        val a = base[0].copy(compId = "compA", nameKo = "덱A", score = 40.0)
        val b = base[1].copy(compId = "compB", nameKo = "덱B", score = 42.0) // +2점 차이
        val c = base[2].copy(compId = "compC", nameKo = "덱C", score = 46.0) // +6점 차이

        val h = CompHysteresis()
        // 1프레임: A 확정
        assertEquals("compA", h.choose(listOf(a, b, c)).first().compId)
        // 2프레임: B 가 +2점으로 앞서도 유지
        val f2 = h.choose(listOf(b, a, c))
        assertEquals("compA", f2.first().compId)
        assertEquals(1, f2.first().rank)
        assertEquals("compA", h.currentTopId)
        // 3프레임: B 가 다시 1위(연속 2회) → 전환
        val f3 = h.choose(listOf(b, a, c))
        assertEquals("compB", f3.first().compId)
        assertEquals("compB", h.currentTopId)
        // 4프레임: C 가 +4점 이상 앞서면 즉시 전환
        val f4 = h.choose(listOf(c, b, a))
        assertEquals("compC", f4.first().compId)
        assertEquals("compC", h.currentTopId)
        // reset 후에는 첫 1위를 그대로 채택
        h.reset()
        assertEquals("compA", h.choose(listOf(a, c)).first().compId)
    }

    @Test
    fun v32_stickyPlusHysteresis_endToEnd_occludedFrameKeepsCompAndScore() {
        // 65265 실스샷에서 읽힌 상태: 내 팀 4명 + 조각 6개, 스테이지 1-4 레벨 4
        val detected = baseState()
        val first = MetaMatcher.recommend(detected.toPlayerState(), cacheDoc, topN = 3)
        val topFirst = first.recommendations.first()
        assertTrue("감지된 상태의 1위는 17점 기본값이 아니어야 함 (${topFirst.score})", topFirst.score > 20.0)
        assertTrue(topFirst.unitScore > 0.0)

        val st = StateStabilizer()
        val h = CompHysteresis()
        st.merge(detected, 0L)
        val listed = h.choose(first.recommendations)
        assertEquals(topFirst.compId, listed.first().compId)

        // 다음 프레임: 피해량 창이 모달에 가려 units/items 가 비고 stage 만 읽힘
        val occluded = DetectedGameState(stage = "1-4", level = 4, gold = 2, augmentOffers = listOf("3단계 군단", "휴대용 대장간", "돈독"))
        val merged = st.merge(occluded, 1500L)
        val second = MetaMatcher.recommend(merged.toPlayerState(), cacheDoc, topN = 3)
        val listed2 = h.choose(second.recommendations)
        assertEquals(topFirst.compId, listed2.first().compId)
        assertEquals(topFirst.score, listed2.first().score, 0.001)
        assertEquals("1위 점수 유지", topFirst.score, second.recommendations.first().score, 0.001)

        // 반대로 스티키 없이 빈 프레임을 그대로 넣으면 17점 S덱으로 떨어지는 것이 원래 버그였음
        val rawEmpty = MetaMatcher.recommend(PlayerState(stage = "1-4", level = 4), cacheDoc, topN = 3)
        assertEquals("무법자 키아나 리롤", rawEmpty.recommendations.first().nameKo)
        assertEquals(17.0, rawEmpty.recommendations.first().score, 0.001)
        println("detected top: ${topFirst.nameKo} ${topFirst.score} unit=${topFirst.unitScore} item=${topFirst.itemScore} stage=${topFirst.stageScore}")
    }

    // ------------------------------------------------------------------ 접힌 알약 1줄 액션

    @Test
    fun v32_collapsedPill_allModes() {
        // 1) 증강 3장 모달(65269/65267)
        val augOffers = listOf("3단계 군단", "휴대용 대장간", "돈독")
        val augmentPlan: AugmentRerollPlan = augmentAdvisor.planSlots(augOffers, "slowroll", "1-5", rerollAvailable = true)
        val stAug = DetectedGameState(augmentOffers = augOffers)
        val pillAug = PillActionFormatter.compose(stAug, augmentPlan, null, null, null, "초밥: 여눈 > 대검")
        assertNotNull(pillAug)
        assertTrue(pillAug!!, pillAug.startsWith("✨ 증강: #2 휴대용 대장간"))
        if (augmentPlan.rerollSlots.isNotEmpty()) {
            assertTrue(pillAug, pillAug.contains("(리롤: #${augmentPlan.rerollSlots.first()})"))
        } else {
            assertTrue(pillAug, pillAug.contains("리롤 아껴두기"))
        }

        // 2) 모루(유물) 3지선다 — 데모 8과 같은 실제 유물 이름
        val compKiana = comp("무법자 키아나 리롤")
        val report = itemAdvisor.analyze(compKiana, PlayerState(stage = "4-1", level = 7), cacheDoc)
        val anvil: AnvilEvaluation? = AnvilChoiceEvaluator(catalog).evaluate(listOf("은빛 여명", "새벽의 방패", "금지된 우상"), report)
        assertNotNull(anvil)
        val stAnvil = DetectedGameState(anvilOffers = listOf("은빛 여명", "새벽의 방패", "금지된 우상"))
        val pillAnvil = PillActionFormatter.compose(stAnvil, null, anvil, null, null, "초밥: 여눈")
        assertTrue(pillAnvil!!, pillAnvil.startsWith("🧰 모루: ${anvil!!.choices.first().nameKo}"))

        // 3) 조각 모루 4지선다(65263)
        val compPlan = ComponentAnvilAdvisor(catalog).evaluate(
            listOf("거인의 허리띠", "연습용 장갑", "쇠사슬 조끼", "곡궁"),
            report,
        )
        assertNotNull(compPlan)
        val stComp = DetectedGameState(componentAnvilOffers = listOf("거인의 허리띠", "연습용 장갑", "쇠사슬 조끼", "곡궁"))
        val pillComp = PillActionFormatter.compose(stComp, null, null, compPlan, null, "초밥: 여눈")
        assertEquals("🧰 모루: ${com.tfthelper.item.ItemPriorityAdvisor.shortKo(compPlan!!.pickNameKo!!)}", pillComp)

        // 4) 상점 5칸(65255)
        val shopPlan = ShopPickAdvisor(guide).evaluate(listOf("니코", "올라프", "카타리나", "케인", "케넨"), compKiana)
        val stShop = DetectedGameState(shopOffers = listOf("니코", "올라프", "카타리나", "케인", "케넨"))
        assertEquals("🛒 상점: 케넨", PillActionFormatter.compose(stShop, null, null, null, shopPlan, "초밥: 여눈"))
        val passPlan = ShopPickAdvisor(guide).evaluate(
            listOf("니코", "올라프", "카타리나", "케인", "케넨"),
            cacheDoc.comps.first { c ->
                val all = (c.coreUnits + c.allUnits).mapNotNull { guide.champion(it)?.nameKo }.toSet()
                listOf("니코", "올라프", "카타리나", "케인", "케넨").none { it in all }
            },
        )
        assertEquals("🛒 패스", PillActionFormatter.compose(stShop, null, null, null, passPlan, "초밥: 여눈"))

        // 5) 기본(전투/준비): 초밥·템홀더·해금 1줄
        val next = NextActionHint.compose(report, null, null)
        assertTrue(next.startsWith("초밥:"))
        assertEquals(next, PillActionFormatter.compose(DetectedGameState(), null, null, null, null, next))
        // 6) 우선순위: 증강 모달이 열려 있으면 상점 신호가 있어도 증강이 먼저
        val both = DetectedGameState(
            augmentOffers = augOffers,
            shopOffers = listOf("니코", "올라프", "카타리나", "케인", "케넨"),
        )
        assertTrue(PillActionFormatter.compose(both, augmentPlan, null, null, shopPlan, next)!!.startsWith("✨ 증강:"))
        // 7) 아무 신호도 없으면 null
        assertNull(PillActionFormatter.compose(DetectedGameState(), null, null, null, null, null))
    }

    // ------------------------------------------------------------------ 피해량 창 헤더/시너지 실스샷 값

    @Test
    fun v32_synergyPanelParsing_65255_realTraitNames() {
        // 65255 좌측 시너지 창 OCR 결과(줄 단위) — 전쟁기계 1/2 · 락 1/3 · 펜타킬 1/3
        val lines = listOf("전쟁기계", "1/2", "락", "1/3", "펜타킬", "1/3")
        val hits = OcrTextParser.parseTraitHits(lines, guide.traitNameIndex()) { key -> guide.traitNameKo(key) }
        val keys = hits.map { it.key }.toSet()
        assertTrue(keys.containsAll(setOf("Juggernaut", "Rock", "Pentakill")))
        println("65255 traits: " + hits.joinToString(", ") { "${it.nameKo}(${it.key}, ${it.count})" })
    }

    @Test
    fun v32_roiFixtures_matchProvenanceAndRoiProfile() {
        // 픽스처가 새 ROI 프로파일로 잘린 크기와 같은지 확인(프로파일과 픽스처가 따로 놀지 않게)
        val stream = javaClass.getResourceAsStream("/fixtures/v32/provenance.json") ?: error("v32 provenance 없음")
        val prov = org.json.JSONObject(stream.use { it.readBytes().toString(Charsets.UTF_8) })
        val names = prov.keys()
        var checked = 0
        while (names.hasNext()) {
            val fn = names.next()
            val o = prov.getJSONObject(fn)
            val roiName = o.getString("roi")
            // JVM 단위 테스트에서는 android.graphics.Rect 가 stub 이라 NormalizedRect 를 직접 계산한다
            val box = roiProfile.roi(roiName)?.box ?: error("ROI 없음: $roiName")
            val l = kotlin.math.floor(box.left * 2048f).toInt()
            val t = kotlin.math.floor(box.top * 945f).toInt()
            val r = kotlin.math.ceil(box.right * 2048f).toInt()
            val b = kotlin.math.ceil(box.bottom * 945f).toInt()
            assertEquals(fn, r - l, o.getJSONArray("size").getInt(0))
            assertEquals(fn, b - t, o.getJSONArray("size").getInt(1))
            val img = fixture(fn)
            assertEquals(fn, r - l, img.width)
            assertEquals(fn, b - t, img.height)
            checked++
        }
        assertTrue(checked >= 20)
    }

    @Test
    fun v32_rgbImage_gateStatistics_areConsistent() {
        // 65255 상점 이름 스트립: 어두운 카드 배경 + 흰 글자
        val shop = fixture("65255_shop_cards.png")
        assertTrue(VisionGates.darkFraction(shop) >= 0.70f)
        assertTrue(VisionGates.brightFraction(shop) >= 0.015f)
        // 65271 정보창: 어두운 패널 + 흰 이름
        val info = fixture("65271_unit_info_panel.png")
        assertTrue(VisionGates.darkFraction(info) >= 0.70f)
        assertTrue(VisionGates.brightFraction(info) >= 0.015f)
        // 빈/단색 이미지는 게이트 모두 false
        val solid = RgbImage.solid(40, 20, 240, 240, 240)
        assertFalse(VisionGates.looksLikeShopStrip(solid))
        assertFalse(VisionGates.looksLikeUnitInfoStrip(solid))
        assertFalse(VisionGates.looksLikeAugmentModal(solid))
        assertFalse(VisionGates.looksLikeAnvilModal(solid))
    }
}
