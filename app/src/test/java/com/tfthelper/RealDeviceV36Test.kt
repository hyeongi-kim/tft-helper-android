package com.tfthelper

import com.tfthelper.augment.AugmentAdvisor
import com.tfthelper.augment.AugmentBook
import com.tfthelper.guide.BuildGuide
import com.tfthelper.guide.CraftableEquipAdvisor
import com.tfthelper.guide.PillActionFormatter
import com.tfthelper.guide.TempoAdvisor
import com.tfthelper.item.ComponentAnvilAdvisor
import com.tfthelper.item.ItemCatalog
import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.MetaRepository
import com.tfthelper.matcher.PlayerState
import com.tfthelper.vision.AugmentModalConfirm
import com.tfthelper.vision.BoardIconExtractor
import com.tfthelper.vision.DetectedGameState
import com.tfthelper.vision.IconKind
import com.tfthelper.vision.IconMatch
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
 * v3.6 JVM 단위 테스트 — 실기기 스크린샷 12장(65404~65426, 2048×945)에서 잘라낸 픽스처
 * (`src/test/resources/fixtures/v36/`, provenance.json) 로 6개 버그 수정을 검증한다.
 *
 *  1. 아이템 창: 소모품(황금 아이템 제거기·복제기·재조합기) 인식 · 장착 슬롯 `공허의 지팡이`(65412)
 *  2. 조각 모루 4지선다(65408) 파서/게이트 + 알약 `🧰 모루: …`
 *  3. `흡수한 피해량` 패널 4/4 인식(65422/65424) — 이전 2/4
 *  4. 보유 칩/새 판 초기화(StateStabilizer.reset 로 소유·장착·증강·상점 스냅샷 전부 비움)
 *  5. 스테이지 1 PVE 운영 문구(1-9 · Lv.4 에서 "슬로우롤 구간" 금지)
 *  6. 칩 줄바꿈(FlowChipLayout)은 XML 레이아웃 정적 검사로 확인
 */
class RealDeviceV36Test {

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
    private val costLookup: (String) -> Int = { name ->
        guide.data.champions.values.firstOrNull { BuildGuide.normalize(it.nameKo) == BuildGuide.normalize(name) }?.cost ?: 0
    }

    private fun fixture(name: String): RgbImage {
        val stream = javaClass.getResourceAsStream("/fixtures/v36/$name")
            ?: error("v3.6 픽스처 없음: $name")
        return TestPng.decode(stream.use { it.readBytes() })
    }

    private fun describe(m: IconMatch): String {
        val pct = { f: Float -> String.format(java.util.Locale.ROOT, "%.2f", f) }
        return "${m.nameKo} ${pct(m.score)}${if (m.accepted) "" else "✗"}"
    }

    private fun comp(name: String): CompDefinition = cacheDoc.comps.first { it.nameKo == name }

    // ------------------------------------------------------------------ 1-a. 아이템 창: 소모품 분류 · 미인식 0

    @Test
    fun v36_itemBench_65414_65422_65426_consumablesClassified_noRejected() {
        // 65426 / 65422 (1-9, 2열 10칸): 조각 6 + 소모품 4, 완성 아이템 없음, 거부 0
        for (name in listOf("65426_item_bench.png", "65422_item_bench.png")) {
            val res = extractor.scanItemBench(fixture(name))
            assertEquals(name, 10, res.slots.size)
            assertEquals(name, 0, res.rejectedCount)
            assertTrue(name, res.acceptedItems.isEmpty())
            assertEquals(
                name,
                listOf("쇠사슬 조끼", "B.F. 대검", "뒤집개", "거인의 허리띠", "곡궁", "여신의 눈물"),
                res.componentNames,
            )
            assertEquals(
                name,
                listOf("황금 아이템 제거기", "소형 챔피언 복제기", "하급 챔피언 복제기", "재조합기"),
                res.consumableNames,
            )
            assertTrue(name, res.accepted.all { it.score >= 0.80f })
            assertTrue(name, res.acceptedConsumables.all { it.kind == IconKind.CONSUMABLE })
            println("$name: " + res.matches.joinToString(" | ") { "${it.nameKo}(${it.kind})" })
        }

        // 65414 (1-4): 조각 4 + 소모품 2
        val b14 = extractor.scanItemBench(fixture("65414_item_bench.png"))
        assertEquals(6, b14.slots.size)
        assertEquals(0, b14.rejectedCount)
        assertEquals(listOf("여신의 눈물", "쇠사슬 조끼", "B.F. 대검", "거인의 허리띠"), b14.componentNames)
        assertEquals(listOf("황금 아이템 제거기", "하급 챔피언 복제기"), b14.consumableNames)

        // 65408 (1-3 조각 모루 모달): 조각 3 + 소모품 2
        val b08 = extractor.scanItemBench(fixture("65408_item_bench.png"))
        assertEquals(5, b08.slots.size)
        assertEquals(0, b08.rejectedCount)
        assertEquals(listOf("쇠사슬 조끼", "곡궁", "여신의 눈물"), b08.componentNames)
        assertEquals(listOf("황금 아이템 제거기", "하급 챔피언 복제기"), b08.consumableNames)

        // 템플릿 라이브러리에 소모품 10종이 추가됐고 기존 아이템·조각 풀과 분리
        assertEquals(10, library.consumableTemplates.size)
        assertEquals(50, library.itemTemplates.size)
        assertEquals("재조합기", library.entry("consumable:재조합기")?.nameKo)
    }

    // ------------------------------------------------------------------ 1-b. 니코 정보창 · 장착 공허의 지팡이

    @Test
    fun v36_unitInfo_gatePasses_65412_nico_and_65414_taric() {
        // v3.6: 이름이 짧은 니코 정보창(이름 스트립 bright(190) 0.012)도 게이트를 통과한다
        assertTrue(VisionGates.looksLikeUnitInfoStrip(fixture("65412_unit_info_panel.png")))
        assertTrue(VisionGates.looksLikeUnitInfoStrip(fixture("65414_unit_info_panel.png")))
        // 비-정보창(65261 상점 열림 등)은 여전히 차단
        val neg = javaClass.getResourceAsStream("/fixtures/v32/65261_unit_info_panel.png")!!
            .use { TestPng.decode(it.readBytes()) }
        assertFalse(VisionGates.looksLikeUnitInfoStrip(neg))
        // 이름 strip OCR 결과가 실제 챔피언 이름과 엄격 일치하는지(파서)
        val champs = guide.championNameIndex().map { (norm, key) -> norm to (guide.champion(key)?.nameKo ?: key) }
        assertEquals(listOf("니코"), OcrTextParser.parseStrictNameOffers(listOf("니코"), champs))
        assertEquals(listOf("타릭"), OcrTextParser.parseStrictNameOffers(listOf("타릭"), champs))
    }

    @Test
    fun v36_equippedSlot_65412_nico_detectsVoidStaff_65414_taric_empty() {
        // 확장 ROI(세로 0.452~0.572) 로 잘라낸 65412 니코 정보창 장착 3칸
        val s1 = fixture("65412_unit_equipped_slot1.png")
        val s2 = fixture("65412_unit_equipped_slot2.png")
        val s3 = fixture("65412_unit_equipped_slot3.png")
        val m1 = extractor.scanEquippedSlot(s1)
        assertNotNull("65412 slot1 공허의 지팡이 인식", m1)
        assertEquals("공허의 지팡이", m1!!.nameKo)
        assertTrue("score=${m1.score}", m1.accepted && m1.score >= 0.85f)
        assertTrue(m1.margin >= 0.10f)
        // 빈 슬롯 2칸은 오탐 없음
        assertFalse(extractor.looksLikeEquippedIcon(s2))
        assertNull(extractor.scanEquippedSlot(s2))
        assertFalse(extractor.looksLikeEquippedIcon(s3))
        assertNull(extractor.scanEquippedSlot(s3))
        println("65412 nico slot1: " + describe(m1) + " (2위 ${m1.secondNameKo} ${"%.2f".format(m1.secondScore)})")

        // 65414 타릭: 장착 0/3
        for (slot in listOf("1", "2", "3")) {
            val img = fixture("65414_unit_equipped_slot$slot.png")
            assertFalse("65414 slot$slot 빈 슬롯", extractor.looksLikeEquippedIcon(img))
            assertNull(extractor.scanEquippedSlot(img))
        }

        // v3.4 검증본(65299 올라프 2칸 · 빈 슬롯 9칸)도 확장 ROI/밴드 로직에서 그대로 유지되는지
        val st1 = extractor.scanEquippedSlot(
            TestPng.decode(javaClass.getResourceAsStream("/fixtures/v34/65299_equipped_slot1.png")!!.use { it.readBytes() })
        )
        val st2 = extractor.scanEquippedSlot(
            TestPng.decode(javaClass.getResourceAsStream("/fixtures/v34/65299_equipped_slot2.png")!!.use { it.readBytes() })
        )
        assertEquals("최후의 속삭임", st1?.nameKo)
        assertEquals("굳건한 심장", st2?.nameKo)
    }

    @Test
    fun v36_stateStabilizer_equippedVoidStaff_tracked_andSubtractedFromPriorityAndCraftable() {
        val st = StateStabilizer(costLookup = costLookup)
        // 65412: 니코 정보창(장착 1번 칸 = 공허의 지팡이) + 1-3 조각(쇠사슬 조끼)
        val f1 = st.merge(
            DetectedGameState(
                stage = "1-3", level = 3,
                unitInfoName = "니코",
                equippedSlots = listOf("공허의 지팡이", null, null),
                components = listOf("쇠사슬 조끼"),
            ),
            1_000L,
        )
        assertEquals(listOf("공허의 지팡이"), f1.equippedItemsByUnit["니코"])
        assertTrue("장착 템이 items 에 합쳐진다: ${f1.items}", f1.items.contains("공허의 지팡이"))
        assertEquals(1, f1.ownedCountsByUnit["니코"])
        // 같은 프레임 반복 → 중복 없음
        val f1b = st.merge(
            DetectedGameState(
                stage = "1-3", level = 3,
                unitInfoName = "니코",
                equippedSlots = listOf("공허의 지팡이", null, null),
            ),
            2_000L,
        )
        assertEquals(1, f1b.items.count { it == "공허의 지팡이" })
        assertEquals(1, f1b.ownedCountsByUnit["니코"] ?: 0)

        // 65426(1-9) 조각 6종 + 장착 공허의 지팡이 → 공허의 지팡이는 이미 보유(held=true) 라서
        // "조합 가능"에서 빠지고, 아직 없는 쇼진의 창만 조합 가능으로 남는다.
        val compKiana = comp("무법자 키아나 리롤")
        val withEquip = PlayerState(
            units = f1b.units,
            items = f1b.items,
            components = listOf("쇠사슬 조끼", "B.F. 대검", "뒤집개", "거인의 허리띠", "곡궁", "여신의 눈물"),
            stage = "1-9", level = 4,
        )
        val report = itemAdvisor.analyze(compKiana, withEquip, cacheDoc)
        val void = report.targets.first { it.nameKo == "공허의 지팡이" && it.held }
        assertTrue("장착한 공허의 지팡이는 held", void.held)
        assertFalse("이미 장착한 공허의 지팡이는 조합 가능이 아니다", void.craftableNow)
        val craftableNames = report.targets.filter { it.craftableNow }.map { it.nameKo }
        assertTrue("조합 가능에 공허의 지팡이가 빠진다: $craftableNames", "공허의 지팡이" !in craftableNames)
        val plans = CraftableEquipAdvisor.build(report, null, ownedUnitKeys = setOf("Neeko"), ownedUnitNamesKo = setOf("니코"))
        assertTrue(
            "CraftableEquipAdvisor 에서도 공허의 지팡이 제외: ${plans.map { it.itemNameKo }}",
            plans.none { it.itemNameKo == "공허의 지팡이" },
        )
        // 대조: 장착 사실이 없으면(같은 상태에서 items 에서 공허의 지팡이만 빼면) held 가 아니다
        val reportNoEquip = itemAdvisor.analyze(
            compKiana,
            PlayerState(
                units = listOf("니코"),
                items = emptyList(),
                components = withEquip.components,
                stage = "1-9", level = 4,
            ),
            cacheDoc,
        )
        val voidNoEquip = reportNoEquip.targets.first { it.nameKo == "공허의 지팡이" }
        assertFalse("장착 전에는 held 가 아니다", voidNoEquip.held)
    }

    // ------------------------------------------------------------------ 2. 조각 모루 4지선다 (65408)

    @Test
    fun v36_componentAnvil_65408_gate_parser_evaluator_andPillLine() {
        val anvil = fixture("65408_anvil_cards.png")
        // 1) 상단 하프 4카드 모달 게이트 통과 (실픽셀)
        assertTrue(VisionGates.looksLikeAnvilModal(anvil))
        // 2) ML Kit OCR 이 카드 이름을 읽어 왔을 때 — 4개 모두 엄격 일치(조각 10종)
        val compIdx = catalog.components.map { ItemCatalog.normalize(it.nameKo) to it.nameKo }.filter { it.first.isNotEmpty() }
        val lines = listOf(
            "하나 선택",
            "쓸데없이 큰 지팡이", "조합표 힌트",
            "여신의 눈물", "조합표 힌트",
            "음전자 망토", "조합표 힌트",
            "연습용 장갑", "조합표 힌트",
        )
        val parsed = OcrTextParser.parseStrictNameOffers(lines, compIdx)
        assertEquals(listOf("쓸데없이 큰 지팡이", "여신의 눈물", "음전자 망토", "연습용 장갑"), parsed)

        // 3) 카드 이름이 두 줄로 쪼개져 읽혀도(인접 줄 병합) 찾는다 — 65408 보완
        val splitLines = listOf("하나선택", "쓸데없이 큰", "지팡이", "여신의", "눈물", "음전자 망토", "연습용 장갑")
        val splitParsed = OcrTextParser.parseStrictNameOffers(splitLines, compIdx)
        assertTrue("쪼개진 이름 병합 파싱: $splitParsed", splitParsed.containsAll(listOf("쓸데없이 큰 지팡이", "여신의 눈물", "연습용 장갑")))

        // 4) 평가기 — K/D/A 니코 리롤(조각 수요) 기준 #1 선택 + 알약 2번째 줄
        val compKiana = comp("무법자 키아나 리롤")
        val report = itemAdvisor.analyze(compKiana, PlayerState(stage = "1-3", level = 3), cacheDoc)
        val plan = ComponentAnvilAdvisor(catalog).evaluate(parsed, report)
        assertNotNull(plan)
        plan!!
        assertEquals(4, plan.choices.size)
        assertEquals(plan.choices.first().nameKo, plan.pickNameKo)
        assertTrue("pick=${plan.pickNameKo}", plan.pickNameKo in parsed)
        val st = DetectedGameState(componentAnvilOffers = parsed)
        val pill = PillActionFormatter.compose(st, null, null, plan, null, "🎯 노릴 기물: 세라핀")
        assertNotNull(pill)
        assertTrue(
            "pill=$pill",
            pill!!.startsWith("🧰 모루: " + ItemPriorityAdvisor.shortKo(plan.pickNameKo!!)),
        )
        println("65408 component anvil pick: " + plan.choices.joinToString(" | ") { "#${it.rank} ${it.nameKo} (${it.reasonKo})" })
        println("65408 pill Line2: $pill")
    }

    // ------------------------------------------------------------------ 3. 흡수한 피해량 패널 4/4 (65422/65424)

    @Test
    fun v36_damagePanel_absorbed_65422_65424_matchesAllFourChampions() {
        // 65422 (1-9, 흡수한 피해량): 그라가스 0.84 · 에코 0.85 · 니코 0.87 · 릴리아 0.89 (이전 2/4)
        val r22 = extractor.scanDamagePanel(fixture("65422_damage_right.png"))
        assertTrue("65422 흡수한 피해량 헤더 게이트", r22.panelPresent)
        assertEquals(4, r22.boxes.size) // 5행 중 1행은 K/DA 상징(아이템)이라 초상화 아님
        assertEquals(listOf("그라가스", "에코", "니코", "릴리아"), r22.acceptedNames)
        assertTrue("전부 0.80 이상: ${r22.accepted.map { it.score }}", r22.accepted.all { it.score >= 0.80f })
        assertTrue("전부 마진 0.15 이상", r22.accepted.all { it.margin >= 0.15f })

        // 65424 (같은 1-9, 피해량 순서가 바뀐 패널): 릴리아 0.91 · 에코 0.83
        val r24 = extractor.scanDamagePanel(fixture("65424_damage_right.png"))
        assertTrue(r24.panelPresent)
        assertEquals(listOf("그라가스", "릴리아", "니코", "에코"), r24.acceptedNames)

        // 65416 (1-5): 3/3
        val r16 = extractor.scanDamagePanel(fixture("65416_damage_right.png"))
        assertEquals(listOf("니코", "릴리아", "그라가스"), r16.acceptedNames)

        // 65420 (1-5): 3/3
        val r20 = extractor.scanDamagePanel(fixture("65420_damage_right.png"))
        assertEquals(listOf("니코", "릴리아", "그라가스"), r20.acceptedNames)
        println("65422: " + r22.matches.joinToString(" | ") { describe(it) })
    }

    // ------------------------------------------------------------------ 4. 보유/장착/증강/상점 스냅샷 — 새 판(1탭) 초기화

    @Test
    fun v36_resetMatch_clearsOwnedEquippedAugmentsAndShopSnapshot() {
        val st = StateStabilizer(costLookup = costLookup)
        // 상점 스냅샷(5칸) + 정보창 탭(니코·타릭) + 장착템 + 증강 팝업
        st.merge(
            DetectedGameState(
                stage = "1-3", level = 3, gold = 20,
                shopSlots = listOf("바드", "니코", "케넨", "이즈리얼", "타릭"),
            ),
            0L,
        )
        st.merge(
            DetectedGameState(
                stage = "1-3", level = 3, gold = 20,
                shopSlots = listOf(null, "니코", "케넨", "이즈리얼", "타릭"),
                unitInfoName = "타릭",
                equippedSlots = listOf("공허의 지팡이", null, null),
                chosenAugmentName = "참는 자에게 복을",
            ),
            1_500L,
        )
        val before = st.merge(
            DetectedGameState(
                stage = "1-4", level = 3, gold = 19,
                shopSlots = listOf(null, "니코", "케넨", "이즈리얼", "타릭"),
                unitInfoName = "니코",
                equippedSlots = listOf(null, null, null),
            ),
            3_000L,
        )
        assertTrue("초기화 전 보유 목록", before.ownedCountsByUnit.isNotEmpty())
        assertTrue("초기화 전 장착/증강", before.equippedItemsByUnit.isNotEmpty() && before.ownedAugments.isNotEmpty())

        // 1탭 `새 판` → StateStabilizer.reset()
        st.reset()
        assertTrue(st.ownedCounts().isEmpty())
        assertTrue(st.tappedUnits().isEmpty())
        assertTrue(st.equippedItemsByUnit().isEmpty())
        assertTrue(st.ownedAugments().isEmpty())
        assertNull(st.currentState())
        // 상점 스냅샷도 비워져서, 다음 프레임의 같은 5칸이 '구매'로 오인되지 않는다
        val after = st.merge(
            DetectedGameState(
                stage = "1-1", level = 2, gold = 2,
                shopSlots = listOf(null, "니코", "케넨", "이즈리얼", "타릭"),
            ),
            5_000L,
        )
        assertTrue("상점 스냅샷 초기화(오탐 구매 0): ${after.ownedCountsByUnit}", after.ownedCountsByUnit.isEmpty())
        assertTrue(after.units.isEmpty())
        assertTrue(after.equippedItemsByUnit.isEmpty())
        assertTrue(after.ownedAugments.isEmpty())
    }

    // ------------------------------------------------------------------ 5. 스테이지 1 PVE 운영 문구

    @Test
    fun v36_tempoAdvisor_stage1pve_neverSaysSlowrollReroll() {
        // 65426: 1-9 · Lv.4 · 골드 42 · slowroll 덱 → 이전엔 "Lv.4 슬로우롤 구간 · 핵심 기물 3성 리롤"
        val t = TempoAdvisor.tip("1-9", 4, 42, "slowroll")
        assertTrue(t.text, t.text.contains("1-9"))
        assertTrue(t.text, t.text.contains("Lv.4"))
        assertTrue(t.text, t.text.contains("초반 PVE"))
        assertFalse("스테이지 1 에서 슬로우롤 구간 금지: ${t.text}", t.text.contains("슬로우롤 구간"))
        assertFalse("스테이지 1 에서 3성 리롤 금지: ${t.text}", t.text.contains("3성 리롤"))
        assertTrue("골드 힌트는 유지: ${t.text}", t.text.contains("골드 42"))
        // 다른 아키타입·라운드(1-1 / 1-10) 도 동일하게 초반 PVE 문구
        for (stage in listOf("1-1", "1-3", "1-10")) {
            for (arch in listOf("slowroll", "hyperroll", "fast8", "standard")) {
                val tip = TempoAdvisor.tip(stage, 3, 4, arch)
                assertTrue("$stage/$arch -> ${tip.text}", tip.text.contains("초반 PVE"))
                assertFalse(tip.text, tip.text.contains("슬로우롤"))
                assertFalse(tip.text, tip.text.contains("하이퍼롤"))
            }
        }
        // 스테이지 3-2 슬로우롤은 기존 문구 그대로
        val t32 = TempoAdvisor.tip("3-2", 6, 32, "slowroll")
        assertTrue(t32.text, t32.text.contains("슬로우롤 구간") && t32.text.contains("3-2"))
        // 1-9 처럼 두 자리 라운드도 스테이지로 인식(예전엔 파싱 실패로 major=null 이 됐다)
        val t10 = TempoAdvisor.tip("1-10", 4, 12, "slowroll")
        assertTrue(t10.text, t10.text.contains("1-10") && t10.text.contains("초반 PVE"))
    }

    // ------------------------------------------------------------------ 6. UI 잘림 수정 (칩 줄바꿈)

    @Test
    fun v36_chipRow_wrapsInsteadOfClipping() {
        // 레이아웃 XML: 펼친 패널의 칩 줄이 HorizontalScrollView 가 아니라 줄바꿈 FlowChipLayout 이다
        val layout = listOf(File("src/main/res/layout/overlay_panel.xml"), File("app/src/main/res/layout/overlay_panel.xml"))
            .first { it.exists() }.readText(Charsets.UTF_8)
        assertTrue("FlowChipLayout 사용", layout.contains("com.tfthelper.service.FlowChipLayout"))
        assertFalse("칩 줄에 HorizontalScrollView 제거", layout.contains("HorizontalScrollView"))
        assertTrue("chipScroll 래퍼 유지", layout.contains("android:id=\"@+id/chipScroll\""))
        assertTrue("chipContainer 유지", layout.contains("android:id=\"@+id/chipContainer\""))
        // FlowChipLayout 클래스가 측정/배치(줄바꿈)를 구현한다
        val flow = listOf(
            File("src/main/java/com/tfthelper/service/FlowChipLayout.kt"),
            File("app/src/main/java/com/tfthelper/service/FlowChipLayout.kt"),
        ).first { it.exists() }.readText(Charsets.UTF_8)
        assertTrue(flow.contains("override fun onMeasure") && flow.contains("override fun onLayout"))
        // v3.4 펼침 캡처 정지 게이트는 그대로 (isExpanded → canAnalyze=false)
        assertFalse(com.tfthelper.vision.OverlayCaptureGate.canAnalyze(isExpanded = true, nowMs = 0L, resumeAtMs = 0L))
    }

    // ------------------------------------------------------------------ 8. 증강 3장(65416/65418) 게이트 유지 확인

    @Test
    fun v36_augmentModal_65416_65418_gateAndHeader() {
        assertTrue(VisionGates.looksLikeAugmentModal(fixture("65416_augment_cards.png")))
        assertTrue(VisionGates.looksLikeAugmentModal(fixture("65418_augment_cards.png")))
        // 65416: 펼친 패널이 카드 #1 을 가려도 "하나 선택" 헤더 + 2칸(가운데/오른)으로 모달 확정 가능
        val header = fixture("65416_augment_header.png")
        assertTrue(OcrTextParser.isAugmentSelectHeader("하나 선택"))
        assertFalse(OcrTextParser.isAugmentSelectHeader("증강"))
        assertTrue(AugmentModalConfirm.confirm(readableSlots = 2, headerSeen = true))
        // 65418 카드 제목 3장(추가 버클 / 참는 자에게 복을 / 신중한 제작) — 실제 증강 DB 매칭 확인
        val offers = listOf("추가 버클", "참는 자에게 복을", "신중한 제작")
        val plan = augmentAdvisor.planSlots(offers, "slowroll", "1-5", rerollAvailable = true)
        assertTrue(plan.slots.isNotEmpty())
        assertTrue(header.width > 0 && header.height > 0)
        assertNotNull(plan.keepSlot)
    }
}
