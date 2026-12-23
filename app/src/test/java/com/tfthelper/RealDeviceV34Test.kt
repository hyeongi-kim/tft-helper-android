package com.tfthelper

import com.tfthelper.augment.AugmentAdvisor
import com.tfthelper.augment.AugmentBook
import com.tfthelper.guide.BuildGuide
import com.tfthelper.guide.CraftableEquipAdvisor
import com.tfthelper.guide.MiniHudFormatter
import com.tfthelper.guide.PillActionFormatter
import com.tfthelper.guide.PillDodgePlanner
import com.tfthelper.guide.PillSpot
import com.tfthelper.guide.PivotRouteAdvisor
import com.tfthelper.guide.PositioningGridBuilder
import com.tfthelper.guide.ShopPickAdvisor
import com.tfthelper.guide.TransitionAdvisor
import com.tfthelper.guide.UnlockBridgeAdvisor
import com.tfthelper.guide.UnitChecklistAdvisor
import com.tfthelper.item.AnvilChoiceEvaluator
import com.tfthelper.item.ItemCatalog
import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.MetaRepository
import com.tfthelper.matcher.PlayerState
import com.tfthelper.shop.ShopPurchaseTracker
import com.tfthelper.shop.UnitCopyStars
import com.tfthelper.vision.AugmentSlotReading
import com.tfthelper.vision.BoardIconExtractor
import com.tfthelper.vision.DemoFrameAnalyzer
import com.tfthelper.vision.DetectedGameState
import com.tfthelper.vision.GoldMisreadGuard
import com.tfthelper.vision.IconTemplateLibrary
import com.tfthelper.vision.IconTemplateMatcher
import com.tfthelper.vision.OcrTextParser
import com.tfthelper.vision.OverlayCaptureGate
import com.tfthelper.vision.OwnUiTextGuard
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
 * v3.4 JVM 단위 테스트 — 실기기 스크린샷 65278/65271/65273/65284/65291(2048×945) 픽스처 +
 * 새 v3.4 순수 모듈(캡처 게이트·자기글자 가드·골드 보정·장착 3칸·상점 구매/판매·증강 필수/보유·
 * 미니 HUD·홀더 이행 타이밍·조합 가능 장착 대상·1/2루트 전환 IF).
 */
class RealDeviceV34Test {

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
        val stream = javaClass.getResourceAsStream("/fixtures/v34/$name")
            ?: error("v3.4 픽스처 없음: $name")
        return TestPng.decode(stream.use { it.readBytes() })
    }

    private fun comp(name: String): CompDefinition = cacheDoc.comps.first { it.nameKo == name }

    private fun box(name: String) = roiProfile.roi(name)?.box ?: error("$name ROI 없음")

    private fun stabilizer() = StateStabilizer(costLookup = costLookup)

    // ------------------------------------------------------------------ 1. 캡처 게이트 · 자기글자 가드

    @Test
    fun v34_captureGate_pausesWhileExpanded_andSettles400msAfterCollapse() {
        // 펼침 = 분석 금지 (어떤 시각이든)
        assertFalse(OverlayCaptureGate.canAnalyze(isExpanded = true, nowMs = 0L, resumeAtMs = 0L))
        assertFalse(OverlayCaptureGate.canAnalyze(isExpanded = true, nowMs = 9_999_999L, resumeAtMs = 0L))
        // 접힘 = 즉시 분석 가능
        assertTrue(OverlayCaptureGate.canAnalyze(isExpanded = false, nowMs = 0L, resumeAtMs = 0L))
        // 접은 직후 400ms 동안은 닫힘 애니메이션 캡처 방지로 정지
        val collapsedAt = 1_000L
        val resumeAt = OverlayCaptureGate.resumeAtAfterCollapse(collapsedAt)
        assertEquals(collapsedAt + OverlayCaptureGate.SETTLE_MS, resumeAt)
        assertFalse(OverlayCaptureGate.canAnalyze(false, collapsedAt, resumeAt))
        assertFalse(OverlayCaptureGate.canAnalyze(false, collapsedAt + 399L, resumeAt))
        assertTrue(OverlayCaptureGate.canAnalyze(false, collapsedAt + 400L, resumeAt))
    }

    @Test
    fun v34_ownUiKeywordSafeguard_rejectsFakeAugmentTitles() {
        // 펼친 오버레이 탭 버튼이 OCR 로 들어온 65287/65289 재현
        for (kw in listOf("추천", "증강", "빌드업", "우회", "카운터", "체크리스트", "TFT 메타")) {
            assertTrue(kw, OwnUiTextGuard.isOwnUiText(kw))
        }
        assertTrue(OwnUiTextGuard.isOwnUiText("#1 추천 (DB 미등록 · 추정)"))
        assertTrue(OwnUiTextGuard.isOwnUiText("효과: 노릴 기물 체크리스트"))
        assertTrue(OwnUiTextGuard.isOwnUiText("우회카운터"))
        // 진짜 증강 이름은 통과
        for (ok in listOf("후방 설계도", "경호대 훈련", "안전 요원 근무 중", "3단계 군단")) {
            assertFalse(ok, OwnUiTextGuard.isOwnUiText(ok))
        }
        // 3칸 모달 파서: 자기 UI 줄만 있으면 슬롯 0 (가짜 모달 확정 불가)
        fun line(text: String, left: Int) = OcrTextParser.PositionedLine(text, left, 20, left + 150, 40)
        val fake = listOf(
            line("추천", 40), line("노릴 기물 체크리스트", 40),
            line("증강", 420), line("빌드업해금", 420),
            line("우회카운터", 800), line("TFT 메타 추천", 800),
        )
        val slots = OcrTextParser.parseAugmentSlots(fake, 1214) { raw ->
            augmentAdvisor.matchOne(raw, strict = true)?.nameKo
        }
        assertTrue(slots.isEmpty())
        assertFalse(com.tfthelper.vision.AugmentModalConfirm.confirm(slots.count { it.readable }, false))

        // 진짜 카드 1장 + 자기 UI 1장이 섞여도 자기 UI 쪽은 버린다
        val mixed = listOf(line("후방 설계도", 990), line("추천", 40), line("증강", 420))
        val mixedSlots = OcrTextParser.parseAugmentSlots(mixed, 1214) { raw ->
            augmentAdvisor.matchOne(raw, strict = true)?.nameKo
        }
        assertEquals(1, mixedSlots.count { it.readable })
        assertEquals("후방 설계도", mixedSlots.first { it.readable }.title)
    }

    // ------------------------------------------------------------------ 2. 골드 97 → 7 수정

    @Test
    fun v34_goldRoi_excludesCoinPouch_andKeepsDigits_65291_65271() {
        val b = box(RoiNames.GOLD_VALUE)
        assertEquals(listOf(0.9493f, 0.874f, 0.977f, 0.916f), listOf(b.left, b.top, b.right, b.bottom))
        // 65291 실제 7: 새 ROI 에는 동전 주머니(베이지) 픽셀이 0, 흰 숫자 픽셀은 존재
        val new7 = fixture("65291_gold_value.png")
        val old7 = fixture("65291_gold_value_old_roi.png")
        fun pouchPixels(img: RgbImage): Int = img.pixels.count { p ->
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val bl = p and 0xFF
            r > 150 && g > 130 && bl < 170 && r - bl > 30
        }
        fun whitePixels(img: RgbImage): Int = img.pixels.count { p ->
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val bl = p and 0xFF
            r > 190 && g > 190 && bl > 190
        }
        assertTrue("옛 ROI 는 주머니 아이콘을 포함했다(97 오독 원인)", pouchPixels(old7) > 20)
        assertEquals("새 ROI 는 주머니 아이콘을 제외", 0, pouchPixels(new7))
        assertTrue("새 ROI 에 숫자 7 은 남아 있다", whitePixels(new7) > 40)
        // 65271 (26): 두 자리 숫자가 새 ROI 안에 온전히 들어온다(흰 픽셀 폭 ≥ 40px)
        val new26 = fixture("65271_gold_value.png")
        assertEquals(0, pouchPixels(new26))
        val w = new26.width
        var minX = w; var maxX = -1
        for (y in 0 until new26.height) for (x in 0 until w) {
            val p = new26.pixels[y * w + x]
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val bl = p and 0xFF
            if (r > 190 && g > 190 && bl > 190) { if (x < minX) minX = x; if (x > maxX) maxX = x }
        }
        assertTrue("두 자리 숫자 폭=${maxX - minX + 1}", maxX - minX + 1 >= 40)
        println("gold 65291 white=${whitePixels(new7)} pouch new=${pouchPixels(new7)} old=${pouchPixels(old7)} · 26 white span=${maxX - minX + 1}px")
    }

    @Test
    fun v34_goldParser_andMisreadGuard_7not97() {
        assertEquals(7, OcrTextParser.parseGold(listOf("7")))
        assertEquals(97, OcrTextParser.parseGold(listOf("97")))
        // 2차 방어: 7 → 97, 26 → 926 같은 9 접두 점프는 직전 값 유지
        assertEquals(7, GoldMisreadGuard.correct(97, 7))
        assertEquals(8, GoldMisreadGuard.correct(98, 8))
        assertEquals(26, GoldMisreadGuard.correct(926, 26))
        assertTrue(GoldMisreadGuard.wasCorrected(97, 7))
        // 정상 증가/첫 프레임은 건드리지 않는다
        assertEquals(97, GoldMisreadGuard.correct(97, null))
        assertEquals(27, GoldMisreadGuard.correct(27, 7))
        assertEquals(12, GoldMisreadGuard.correct(12, 7))
        assertEquals(26, GoldMisreadGuard.correct(26, 26))
        assertEquals(null, GoldMisreadGuard.correct(null, 7))

        // StateStabilizer: stage 1-4 에서 7 → 97 프레임이 와도 골드는 7 유지 + note
        val st = stabilizer()
        val f1 = st.merge(DetectedGameState(stage = "1-4", level = 3, gold = 7), 0L)
        assertEquals(7, f1.gold)
        val f2 = st.merge(DetectedGameState(stage = "1-4", level = 3, gold = 97), 1500L)
        assertEquals("97 오독을 7 로 보정", 7, f2.gold)
        assertTrue(f2.notes.any { it.contains("골드 오독 보정") })
        // 다음 정상 라운드 보상(7 → 27)은 그대로 반영
        val f3 = st.merge(DetectedGameState(stage = "1-4", level = 3, gold = 27), 3000L)
        assertEquals(27, f3.gold)
    }

    // ------------------------------------------------------------------ 3. 장착 아이템 3칸

    @Test
    fun v34_equippedSlotsROI_valid_andEmptySlotsZeroFalsePositives_65278_65271_65273() {
        val s1 = box(RoiNames.UNIT_EQUIPPED_SLOT1)
        val s2 = box(RoiNames.UNIT_EQUIPPED_SLOT2)
        val s3 = box(RoiNames.UNIT_EQUIPPED_SLOT3)
        // v3.6 확장: 세로 0.452~0.572 (니코처럼 특성이 많은 정보창은 아이콘이 더 아래에 온다)
        assertEquals(listOf(0.848f, 0.452f, 0.886f, 0.572f), listOf(s1.left, s1.top, s1.right, s1.bottom))
        assertEquals(listOf(0.899f, 0.452f, 0.937f, 0.572f), listOf(s2.left, s2.top, s2.right, s2.bottom))
        assertEquals(listOf(0.949f, 0.452f, 0.987f, 0.572f), listOf(s3.left, s3.top, s3.right, s3.bottom))
        // 3칸이 같은 높이·비슷한 폭으로 왼→오 순서, 우측 정보창(x 0.84~0.99 · y 0.45~0.58) 안
        assertTrue(s1.left < s2.left && s2.left < s3.left)
        assertTrue(kotlin.math.abs(s1.top - s2.top) < 1e-4f && kotlin.math.abs(s2.top - s3.top) < 1e-4f)
        val w1 = s1.right - s1.left
        assertTrue(kotlin.math.abs((s2.right - s2.left) - w1) < 0.005f)
        assertTrue("s1=$s1 s3=$s3", s1.left >= 0.84f && s3.right <= 0.99f && s1.top >= 0.45f && s3.bottom <= 0.58f)
        for (n in listOf(RoiNames.UNIT_EQUIPPED_SLOT1, RoiNames.UNIT_EQUIPPED_SLOT2, RoiNames.UNIT_EQUIPPED_SLOT3)) {
            assertTrue(roiProfile.verifiedNames.contains(n))
        }
        // 65278(키아나) · 65271(타릭) · 65273(일라오이) 의 빈 어두운 슬롯 9칸 → 오탐 0
        var checked = 0
        for (src in listOf("65278", "65271", "65273")) {
            for (slot in listOf("slot1", "slot2", "slot3")) {
                val img = fixture("${src}_equipped_$slot.png")
                assertFalse("$src $slot 은 빈 슬롯으로 판정", extractor.looksLikeEquippedIcon(img))
                assertNull("$src $slot 빈 슬롯 오탐 금지", extractor.scanEquippedSlot(img))
                checked++
            }
        }
        assertEquals(9, checked)
        println("equipped empty-slot false positives = 0 / $checked")

        // 65299 올라프: 실제 장착 아이템 2개(최후의 속삭임 · 굳건한 심장) + 빈 슬롯 1개 → 진짜 정답률 2/2, 빈 칸 오탐 0
        val real1 = fixture("65299_equipped_slot1.png")
        val real2 = fixture("65299_equipped_slot2.png")
        val real3 = fixture("65299_equipped_slot3.png")
        val m1 = extractor.scanEquippedSlot(real1)
        val m2 = extractor.scanEquippedSlot(real2)
        assertNotNull("65299 slot1 장착 아이템 인식", m1)
        assertEquals("최후의 속삭임", m1!!.nameKo)
        assertTrue("slot1 score=${m1.score}", m1.score >= 0.80f && m1.accepted)
        assertNotNull("65299 slot2 장착 아이템 인식", m2)
        assertEquals("굳건한 심장", m2!!.nameKo)
        assertTrue("slot2 score=${m2.score}", m2.score >= 0.80f && m2.accepted)
        assertFalse("65299 slot3 빈 슬롯은 게이트 실패", extractor.looksLikeEquippedIcon(real3))
        assertNull("65299 slot3 빈 슬롯 오탐 0", extractor.scanEquippedSlot(real3))
        println("65299 equipped TP: slot1=${m1.nameKo} ${"%.3f".format(m1.score)} (2위 ${m1.secondNameKo} ${"%.3f".format(m1.secondScore)}) · slot2=${m2.nameKo} ${"%.3f".format(m2.score)} (2위 ${m2.secondNameKo} ${"%.3f".format(m2.secondScore)}) · slot3=null(빈 슬롯)")
    }

    @Test
    fun v34_equippedSlots_trackedPerUnit_deduped_andItemAdvisorSubtractsThem() {
        val st = stabilizer()
        val comp = comp("무법자 키아나 리롤")
        // 먼저 어떤 아이템이 목표(target)인지 실제 계산으로 얻는다
        val baseReport = itemAdvisor.analyze(comp, PlayerState(units = listOf("Qiyana", "Ekko"), stage = "1-5", level = 4), cacheDoc)
        val target = baseReport.targets.first()
        val itemName = target.nameKo
        assertTrue("목표 아이템 이름 있음: $itemName", itemName.isNotBlank())

        val f1 = st.merge(
            DetectedGameState(
                stage = "1-5", level = 4, unitInfoName = "키아나",
                equippedSlots = listOf(itemName, null, null),
            ),
            0L,
        )
        assertTrue("장착 아이템이 state.items 에 포함: ${f1.items}", f1.items.contains(itemName))
        assertEquals(mapOf("키아나" to listOf(itemName)), f1.equippedItemsByUnit)
        // 같은 프레임을 3번 더 반복해도 (기물, 슬롯) 1회만 — 중복 누적 없음
        var last = f1
        for (t in 1..3) {
            last = st.merge(
                DetectedGameState(
                    stage = "1-5", level = 4, unitInfoName = "키아나",
                    equippedSlots = listOf(itemName, null, null),
                ),
                t * 1500L,
            )
        }
        assertEquals(1, last.items.count { it == itemName })
        assertEquals(1, last.ownedCountsByUnit["키아나"])

        // ItemPriorityAdvisor 가 이미 끼운 템을 보유로 차감한다
        val withEquip = PlayerState(
            units = last.units, items = last.items, components = last.components,
            stage = last.stage, level = last.level,
        )
        val afterReport = itemAdvisor.analyze(comp, withEquip, cacheDoc)
        val targetAfter = afterReport.targets.first { it.unitKey == target.unitKey && it.nameKo == itemName }
        assertTrue("끼운 아이템은 held=true 로 차감", targetAfter.held)

        // 다른 기물에 다른 슬롯 장착 → 기물별로 따로 저장
        val f2 = st.merge(
            DetectedGameState(
                stage = "1-5", level = 4, unitInfoName = "에코",
                equippedSlots = listOf(null, itemName, "여신의 눈물"),
            ),
            8000L,
        )
        assertEquals(listOf(itemName), f2.equippedItemsByUnit["에코"]?.take(1))
        assertTrue(f2.equippedItemsByUnit["에코"]!!.contains("여신의 눈물"))
        assertEquals(listOf(itemName), f2.equippedItemsByUnit["키아나"])

        // 새 판(스테이지 하락 4-1 → 1-1) 에서 장착/보유 초기화
        val st2 = stabilizer()
        st2.merge(DetectedGameState(stage = "4-1", unitInfoName = "키아나", equippedSlots = listOf(itemName, null, null)), 0L)
        val reset = st2.merge(DetectedGameState(stage = "1-1", level = 2), 1500L)
        assertTrue(reset.equippedItemsByUnit.isEmpty())
        assertTrue(reset.items.isEmpty())
        assertTrue(reset.ownedCountsByUnit.isEmpty())
    }

    // ------------------------------------------------------------------ 4. 상점 구매 · 판매 · 복사 장수 · 수동 제거

    private fun shopFrame(slots: List<String?>, gold: Int?, cue: Int? = null, tapped: String? = null) =
        DetectedGameState(stage = "2-1", level = 4, gold = gold, shopSlots = slots, sellGoldCue = cue, unitInfoName = tapped)

    @Test
    fun v34_shopPurchaseTracker_slotDisappears_goldDrops_recordsPurchase() {
        val nicoCost = costLookup("니코")
        assertTrue(nicoCost > 0)
        val tracker = ShopPurchaseTracker()
        val slots1 = listOf("니코", "올라프", "카타리나", "케인", "케넨")
        val o1 = tracker.observe(ShopPurchaseTracker.Observation(slots1, gold = 20, nowMs = 0L), costLookup)
        assertTrue(o1.purchases.isEmpty())
        // 슬롯0(니코)만 사라지고 골드가 니코 코스트만큼 떨어짐
        val slots2 = listOf(null, "올라프", "카타리나", "케인", "케넨")
        val o2 = tracker.observe(ShopPurchaseTracker.Observation(slots2, gold = 20 - nicoCost, nowMs = 1500L), costLookup)
        assertEquals(listOf("니코"), o2.purchases)
        assertEquals(nicoCost, o2.goldDrop)

        // StateStabilizer 를 통해 보유 장수/유닛 목록에 반영
        val st = stabilizer()
        st.merge(shopFrame(slots1, 20), 0L)
        val f2 = st.merge(shopFrame(slots2, 20 - nicoCost), 1500L)
        assertTrue(f2.units.contains("니코"))
        assertEquals(1, f2.ownedCountsByUnit["니코"])
        assertTrue(f2.notes.any { it.contains("상점 구매: 니코") })

        // 골드 변화가 코스트와 너무 다르면(±1 밖) 구매로 기록하지 않는다
        val tracker2 = ShopPurchaseTracker()
        tracker2.observe(ShopPurchaseTracker.Observation(slots1, gold = 20, nowMs = 0L), costLookup)
        val o3 = tracker2.observe(ShopPurchaseTracker.Observation(slots2, gold = 20 - nicoCost - 3, nowMs = 1500L), costLookup)
        assertTrue(o3.purchases.isEmpty())
    }

    @Test
    fun v34_shopTracker_reroll_multipleNewNames_noFalsePurchase() {
        val tracker = ShopPurchaseTracker()
        val slots1 = listOf("니코", "올라프", "카타리나", "케인", "케넨")
        tracker.observe(ShopPurchaseTracker.Observation(slots1, gold = 20, nowMs = 0L), costLookup)
        // 리롤: 여러 칸이 새 이름으로 바뀌고 골드 2 감소 (우연히 니코 코스트 2 와 같아도 구매 아님)
        val slots2 = listOf("애쉬", "룰루", "요릭", "직스", "애니")
        val o2 = tracker.observe(ShopPurchaseTracker.Observation(slots2, gold = 18, nowMs = 1500L), costLookup)
        assertTrue(o2.rerollDetected)
        assertTrue("리롤은 구매 기록 금지: ${o2.purchases}", o2.purchases.isEmpty())

        val st = stabilizer()
        st.merge(shopFrame(slots1, 20), 0L)
        val f2 = st.merge(shopFrame(slots2, 18), 1500L)
        assertTrue(f2.ownedCountsByUnit.isEmpty())
        assertTrue(f2.units.isEmpty())
        assertTrue(f2.notes.any { it.contains("리롤") })
    }

    @Test
    fun v34_infoPanel_sameQiyana10Frames_staysOneCopy() {
        val st = stabilizer()
        var last: DetectedGameState? = null
        for (i in 0 until 10) {
            last = st.merge(
                DetectedGameState(stage = "1-5", level = 4, unitInfoName = "키아나", equippedSlots = listOf(null, null, null)),
                i * 1500L,
            )
        }
        assertEquals(1, last!!.ownedCountsByUnit["키아나"])
        assertEquals(1, last.units.count { it == "키아나" })
        assertEquals(1, st.tappedUnits().count { it == "키아나" })
        assertEquals(1, UnitCopyStars.starOf(1))
        assertEquals(1, UnitCopyStars.starOf(2))
        assertEquals(2, UnitCopyStars.starOf(3))
        assertEquals(2, UnitCopyStars.starOf(8))
        assertEquals(3, UnitCopyStars.starOf(9))
        assertEquals("룰루×2", UnitCopyStars.badgeKo("룰루", 2))
        assertEquals("올라프 2★", UnitCopyStars.badgeKo("올라프", 3))
        assertEquals("키아나 3★", UnitCopyStars.badgeKo("키아나", 12))
    }

    @Test
    fun v34_manualRemoveOneCopy_decrementsAndRemovesCleanly() {
        val nicoCost = costLookup("니코")
        val st = stabilizer()
        val slots = listOf("니코", "올라프", "카타리나", "케인", "케넨")
        // 정보창으로 1장 + 상점 구매 2번 → 3장(2★)
        st.merge(DetectedGameState(stage = "2-1", level = 4, gold = 30, unitInfoName = "니코", equippedSlots = listOf(null, null, null)), 0L)
        st.merge(shopFrame(slots, 30), 1500L)
        st.merge(shopFrame(listOf(null, "올라프", "카타리나", "케인", "케넨"), 30 - nicoCost), 3000L) // 구매1
        st.merge(shopFrame(slots, 30), 4500L)
        val f = st.merge(shopFrame(listOf(null, "올라프", "카타리나", "케인", "케넨"), 30 - nicoCost), 6000L) // 구매2
        assertEquals(3, f.ownedCountsByUnit["니코"])
        assertEquals("니코 2★", UnitCopyStars.badgeKo("니코", 3))

        val afterOne = st.removeOneCopy("니코")!!
        assertEquals(2, afterOne.ownedCountsByUnit["니코"])
        assertTrue(afterOne.units.contains("니코"))
        val afterTwo = st.removeOneCopy("니코")!!
        assertEquals(1, afterTwo.ownedCountsByUnit["니코"])
        val afterThree = st.removeOneCopy("니코")!!
        assertNull(afterThree.ownedCountsByUnit["니코"])
        assertFalse("0장이 되면 units 에서도 제거", afterThree.units.contains("니코"))
        assertNull(st.removeOneCopy("없는기물")) // 없는 기물 제거도 안전
    }

    @Test
    fun v34_sellDetection_cueThenGoldIncrease_removesOneCopy_onlyWithCue() {
        val luluCost = costLookup("룰루")
        assertTrue(luluCost > 0)
        val st = stabilizer()
        // 룰루 2장 확보: 정보창 1장 + 구매 1장
        st.merge(DetectedGameState(stage = "2-1", level = 4, gold = 20, unitInfoName = "룰루", equippedSlots = listOf(null, null, null)), 0L)
        val slots = listOf("룰루", "올라프", "카타리나", "케인", "케넨")
        st.merge(shopFrame(slots, 20), 1500L)
        val two = st.merge(shopFrame(listOf(null, "올라프", "카타리나", "케인", "케넨"), 20 - luluCost), 3000L)
        assertEquals(2, two.ownedCountsByUnit["룰루"])
        val goldBeforeSell = 20 - luluCost

        // cue 없이 골드만 오르면(이자·전리품) 판매 아님
        val noCue = st.merge(shopFrame(emptyList(), goldBeforeSell + luluCost), 4500L)
        assertEquals(2, noCue.ownedCountsByUnit["룰루"])

        // 판매 안내 `N골드` cue 등장(드래그 중) → 같은 프레임엔 아직 판매 아님
        val cueFrame = st.merge(shopFrame(emptyList(), goldBeforeSell, cue = luluCost, tapped = "룰루"), 6000L)
        assertEquals(2, cueFrame.ownedCountsByUnit["룰루"])
        // 다음 프레임 골드가 정확히 N 만큼 증가 → 판매 1장 차감
        val sold = st.merge(shopFrame(emptyList(), goldBeforeSell + luluCost), 7500L)
        assertEquals(1, sold.ownedCountsByUnit["룰루"])
        assertTrue(sold.notes.any { it.contains("판매 감지") })
        assertTrue(sold.units.contains("룰루"))
    }

    // ------------------------------------------------------------------ 5. 기본 위치 + 스마트 자동 비킴

    @Test
    fun v34_pillDodgePlanner_defaultBottomCenter_autoDodgeOnModal_andRestore() {
        val sw = 2048; val sh = 945
        val def = PillDodgePlanner.defaultSpot(sw, sh)
        // 65291 실측 알약 왼쪽 0.346 · 위 0.614
        assertEquals((sw * 0.346f).toInt(), def.x)
        assertEquals((sh * 0.614f).toInt(), def.y)
        assertTrue(def.x in (sw * 0.33).toInt()..(sw * 0.36).toInt())
        assertTrue(def.y in (sh * 0.60).toInt()..(sh * 0.63).toInt())

        // 증강 3장 모달 감지 → 왼쪽 아래로 비킴, saved 는 원래 자리 유지
        val d1 = PillDodgePlanner.transition(def, def, dodgeActive = false, suppressed = false, modal = PillDodgePlanner.modalKind(true, false), screenW = sw, screenH = sh)
        assertTrue(d1.changed && d1.dodgeActive)
        assertNotNull(d1.spot)
        assertEquals(def, d1.savedSpot)
        val dodge = d1.spot!!
        assertEquals((sw * 0.015f).toInt(), dodge.x)
        assertEquals((sh * 0.80f).toInt(), dodge.y)
        // 모달이 열려 있는 동안 다음 프레임은 그대로 유지(변경 없음)
        val d2 = PillDodgePlanner.transition(dodge, d1.savedSpot, d1.dodgeActive, d1.suppressed, PillDodgePlanner.modalKind(true, false), sw, sh)
        assertFalse(d2.changed)
        // 모달이 닫히면 저장해 둔 자리로 복귀
        val d3 = PillDodgePlanner.transition(dodge, d2.savedSpot, d2.dodgeActive, d2.suppressed, PillDodgePlanner.modalKind(false, false), sw, sh)
        assertTrue(d3.changed && !d3.dodgeActive)
        assertEquals(def, d3.spot)

        // 상단 하프 모루 모달도 비킴
        val anvil = PillDodgePlanner.modalKind(false, true)
        assertEquals(com.tfthelper.guide.HudModalKind.ANVIL, anvil)
        val d4 = PillDodgePlanner.transition(def, def, false, false, anvil, sw, sh)
        assertTrue(d4.changed && d4.spot == dodge)

        // 사용자가 드래그(suppressed)하면 모달이 떠 있어도 강제로 비키지 않는다
        val d5 = PillDodgePlanner.transition(def, def, dodgeActive = false, suppressed = true, modal = PillDodgePlanner.modalKind(true, false), screenW = sw, screenH = sh)
        assertFalse(d5.changed)
        assertNull(d5.spot)

        // 회전(가로/세로 교체) 및 작은 화면에서도 화면 밖으로 안 나간다
        val rotated = PillDodgePlanner.dodgeSpot(sw, sh, pillH = 200)
        assertTrue(rotated.y <= sh - 200)
        val tiny = PillDodgePlanner.defaultSpot(300, 200, pillW = 380, pillH = 120)
        assertEquals(0, tiny.x) // 화면보다 큰 알약도 음수 좌표 금지
        assertTrue(tiny.y >= 0)
    }

    // ------------------------------------------------------------------ 6. 선택 증강 팝업(65284) · 필수 증강

    @Test
    fun v34_chosenAugmentPopup_gate_andParser_65284() {
        assertTrue(VisionGates.looksLikeChosenAugmentPopup(fixture("65284_augment_pick_popup.png")))
        assertFalse(VisionGates.looksLikeChosenAugmentPopup(fixture("65280_augment_pick_popup.png")))
        assertFalse(VisionGates.looksLikeChosenAugmentPopup(fixture("65291_augment_pick_popup.png")))

        val m: (String) -> String? = { raw -> augmentAdvisor.matchOne(raw, strict = true)?.nameKo }
        // 65284 실제 OCR 형태: 헤더 "증강" + 제목 "후방 설계도"
        assertEquals("후방 설계도", OcrTextParser.parseChosenAugment(listOf("증강", "후방 설계도"), m))
        // 헤더가 없으면 팝업 아님
        assertNull(OcrTextParser.parseChosenAugment(listOf("후방 설계도"), m))
        // 자기 UI 문구는 제목으로 채택하지 않는다
        assertNull(OcrTextParser.parseChosenAugment(listOf("증강", "추천", "빌드업·해금"), m))
        // DB 미등록 증강도 제목 원문 유지(필수 증강 비교에 쓸 수 있게)
        assertEquals("새로운 전용 증강", OcrTextParser.parseChosenAugment(listOf("증강", "새로운 전용 증강")) { null })

        val st = stabilizer()
        val f1 = st.merge(DetectedGameState(stage = "1-5", level = 4, chosenAugmentName = "후방 설계도"), 0L)
        assertTrue(f1.ownedAugments.contains("후방 설계도"))
        // 같은 팝업 반복 → 중복 없음
        val f2 = st.merge(DetectedGameState(stage = "1-5", level = 4, chosenAugmentName = "후방 설계도"), 1500L)
        assertEquals(1, f2.ownedAugments.count { it == "후방 설계도" })
        // 1탭 체크 토글
        assertFalse(st.toggleOwnedAugment("후방 설계도"))
        assertTrue(st.ownedAugments().none { it == "후방 설계도" })
        assertTrue(st.toggleOwnedAugment("후방 설계도"))
        // 새 판 reset
        st.reset()
        assertTrue(st.ownedAugments().isEmpty())
    }

    @Test
    fun v34_mandatoryAugment_realData_flagsPenaltyAndBoost() {
        val renekton = comp("[안전요원 근무중] 레넥톤")
        assertEquals("Renekton19HeroAugment", renekton.requiredAugmentKey)
        assertEquals("안전 요원 근무 중", renekton.requiredAugmentNameKo)
        assertTrue(renekton.requiredAugmentBasisKo.contains("lolchess"))
        assertTrue(renekton.recommendedAugmentsKo.contains("안전 요원 근무 중"))
        // 일반 덱은 필수 증강 없음 + 추천 증강만 있음
        val kiana = comp("무법자 키아나 리롤")
        assertNull(kiana.requiredAugmentKey)
        assertTrue(kiana.recommendedAugmentsKo.isNotEmpty())
        // 필수 증강 표시는 실제 근거가 있는 10개 덱에만
        val requiredComps = cacheDoc.comps.filter { it.requiredAugmentKey != null }
        assertEquals(10, requiredComps.size)
        assertTrue(requiredComps.all { !it.requiredAugmentNameKo.isNullOrBlank() && it.requiredAugmentBasisKo.isNotBlank() })

        // 시나리오 3 (룰루 애쉬 리롤): 레넥톤 덱은 필수 증강 미보유 → 경고 + -12점, 보유 시 경고 해제 + 3점
        val s3 = DemoFrameAnalyzer.DEFAULT_SCENARIOS[2].state
        val missingRes = MetaMatcher.recommend(s3.toPlayerState(), cacheDoc, topN = null)
        val missingRec = missingRes.recommendations.first { it.compId == renekton.id }
        assertTrue(missingRec.missingRequiredAugment)
        assertEquals(12.0, missingRec.augmentPenalty, 0.001)
        assertEquals(0.0, missingRec.augmentBonus, 0.001)
        assertEquals(missingRec.score - 12.0, missingRec.effectiveScore, 0.001)
        val missingRank = missingRec.rank

        val ownedState = s3.toPlayerState().copy(ownedAugments = listOf("안전 요원 근무 중"))
        val ownedRes = MetaMatcher.recommend(ownedState, cacheDoc, topN = null)
        val ownedRec = ownedRes.recommendations.first { it.compId == renekton.id }
        assertFalse(ownedRec.missingRequiredAugment)
        assertTrue(ownedRec.requiredAugmentOwned)
        assertEquals(0.0, ownedRec.augmentPenalty, 0.001)
        assertEquals(3.0, ownedRec.augmentBonus, 0.001)
        assertEquals(ownedRec.score + 3.0, ownedRec.effectiveScore, 0.001)
        assertTrue("보유 시 순위 상승 ($missingRank → ${ownedRec.rank})", ownedRec.rank < missingRank)
        // 추천 탭/미니 HUD 문구
        val chip = MiniHudFormatter.statusChip(missingRec.missingRequiredAugment, "✅ 빈집")
        assertEquals("⚠ 필수증강", chip)

        // 일반 덱은 절대 필수로 오인되지 않는다
        val allNormal = missingRes.recommendations.filter { cacheDoc.comps.first { c -> c.id == it.compId }.requiredAugmentKey == null }
        assertTrue(allNormal.isNotEmpty())
        assertTrue(allNormal.none { it.missingRequiredAugment || it.requiredAugmentNameKo != null })
    }

    // ------------------------------------------------------------------ 7. 3줄 미니 HUD

    @Test
    fun v34_miniHudFormatter_threeLines_allModes_cleanNoMidWordClipping() {
        val kiana = comp("무법자 키아나 리롤")
        val ownedState = PlayerState(units = listOf("Qiyana", "Ekko"), stage = "1-5", level = 4)
        val report = itemAdvisor.analyze(kiana, ownedState, cacheDoc)
        val transition = TransitionAdvisor(guide).build(kiana, report, ownedState, emptyList())
        val unlock = UnlockBridgeAdvisor(guide).build(kiana, ownedState, emptyList(), null)
        val checklist = UnitChecklistAdvisor(guide).build(kiana, ownedState, transition, unlock, report)
        val state = DetectedGameState(units = listOf("Qiyana", "Ekko"), stage = "1-5", level = 4)

        // Line 2 기본 (노릴 기물) + Line 3 요약
        val line2Default = PillActionFormatter.compose(state, null, null, null, null, "초밥: 여눈 | 템홀더: 케넨 → 키아나", checklist.pillLineKo)
        assertNotNull(line2Default)
        assertTrue(line2Default!!.startsWith("🎯 노릴 기물: "))
        assertTrue(line2Default.length <= 30 && !line2Default.contains("..."))
        val line3Default = MiniHudFormatter.composeLine3(report, transition, unlock, checklist.positioning)
        assertNotNull(line3Default)
        assertTrue("line3=$line3Default", line3Default!!.length <= MiniHudFormatter.MAX_LINE3_CHARS)
        assertFalse("단어 중간 잘림 없음: $line3Default", line3Default.contains("...") || line3Default.endsWith("…"))
        assertTrue(line3Default.contains("초밥:") || line3Default.contains("→") || line3Default.contains("배치:"))

        // Line 1 상태 칩
        assertEquals("✅ 빈집", MiniHudFormatter.statusChip(false, "✅ 빈집"))
        assertEquals("⚠ 필수증강", MiniHudFormatter.statusChip(true, "✅ 빈집"))
        assertNull(MiniHudFormatter.statusChip(false, null))

        // 상점 모드
        val shopPlan = ShopPickAdvisor(guide).evaluate(listOf("니코", "올라프", "카타리나", "케인", "케넨"), kiana)
        val shopState = DetectedGameState(shopOffers = listOf("니코", "올라프", "카타리나", "케인", "케넨"))
        val line2Shop = PillActionFormatter.compose(shopState, null, null, null, shopPlan, null, checklist.pillLineKo)
        assertEquals("🛒 상점: 케넨", line2Shop)
        assertNotNull(MiniHudFormatter.composeLine3(report, transition, unlock, checklist.positioning))

        // 모루 모드 (데모 시나리오 8)
        val s8 = DemoFrameAnalyzer.DEFAULT_SCENARIOS[7].state
        val r8 = MetaMatcher.recommend(s8.toPlayerState(), cacheDoc, topN = 1)
        val c8 = cacheDoc.comps.first { it.id == r8.recommendations[0].compId }
        val rep8 = itemAdvisor.analyze(c8, PlayerState(r8.input.units, r8.input.items, r8.input.components, r8.input.stage, r8.input.level), cacheDoc)
        val anvil = AnvilChoiceEvaluator(catalog).evaluate(s8.anvilOffers, rep8)
        val line2Anvil = PillActionFormatter.compose(s8, null, anvil, null, null, null)
        assertNotNull(line2Anvil)
        assertTrue(line2Anvil!!, line2Anvil.startsWith("🧰 모루: "))
        assertTrue(line2Anvil.length <= 32 && !line2Anvil.contains("..."))

        // 증강 모드
        val slots = listOf(
            AugmentSlotReading(1, "경호대 훈련", "경호대 훈련", "아군이 방어력을 얻습니다."),
            AugmentSlotReading(2, "안전 요원 근무 중", null, "레넥톤을 획득합니다."),
            AugmentSlotReading(3, "후방 설계도", "후방 설계도", "3단계 비탱커 챔피언 상징을 획득합니다."),
        )
        val plan = augmentAdvisor.planSlotsDetailed(slots, "slowroll", "1-5")
        val augState = DetectedGameState(augmentOffers = listOf("경호대 훈련", "안전 요원 근무 중", "후방 설계도"))
        val line2Aug = PillActionFormatter.compose(augState, plan, null, null, null, null, checklist.pillLineKo)
        assertNotNull(line2Aug)
        assertTrue(line2Aug!!, line2Aug.startsWith("✨ 증강: #3 후방 설계도"))
        assertTrue(line2Aug.length <= 32 && !line2Aug.contains("..."))
        println("MiniHUD line2 default='$line2Default' shop='$line2Shop' anvil='$line2Anvil' aug='$line2Aug'")
        println("MiniHUD line3='$line3Default'")
    }

    // ------------------------------------------------------------------ 8. 홀더 이행 (누가 어떤 템 · 언제 · 누구로)

    @Test
    fun v34_transitionLine_showsHolderItemsTimingAndFinalCarry() {
        val kiana = comp("무법자 키아나 리롤")
        val owned = PlayerState(units = listOf("Ekko"), components = listOf("Sparring Gloves", "Tear of the Goddess"), stage = "1-5", level = 4)
        val report = itemAdvisor.analyze(kiana, owned, cacheDoc)
        val transition = TransitionAdvisor(guide).build(kiana, report, owned, emptyList())
        val plan = transition.mainPlan
        assertNotNull(plan)
        assertNotNull("홀더 후보가 있어야 함", plan!!.holder)
        assertFalse(plan.targetOwned)
        assertTrue("홀더 아이템 목록", plan.holderItemsKo.isNotEmpty())
        assertTrue(plan.holderTopItemKo!!.isNotBlank())
        // slowroll 아키타입 실제 타이밍 (build_guides level_plans: 3-2 / Lv.6)
        assertEquals("3-2(Lv.6)", plan.timingShortKo)
        assertEquals("3-2", plan.timingStageKo)
        assertTrue(plan.timingDetailKo, plan.timingDetailKo.contains("3-2 / Lv.6"))
        assertTrue(plan.timingDetailKo, plan.timingDetailKo.contains(plan.targetNameKo))
        assertTrue(plan.timingDetailKo, plan.timingDetailKo.contains("이관"))
        // 컴팩트 줄: 홀더[템]→타이밍 최종캐리
        val compact = MiniHudFormatter.transitionCompact(plan)
        assertNotNull(compact)
        assertTrue("compact=$compact", compact!!.contains(plan.holder!!.nameKo))
        assertTrue("compact=$compact", compact.contains("["))
        assertTrue("compact=$compact", compact.contains("→3-2(Lv.6)"))
        assertTrue("compact=$compact", compact.endsWith(plan.targetNameKo))

        // fast8 덱은 4-2 / Lv.8 롤다운 타이밍
        val fast8Comp = cacheDoc.comps.first { MetaMatcher.compArchetype(it) == "fast8" && it.unitItems.isNotEmpty() }
        val f8Owned = PlayerState(level = 7, stage = "3-5")
        val f8Report = itemAdvisor.analyze(fast8Comp, f8Owned, cacheDoc)
        val f8Tr = TransitionAdvisor(guide).build(fast8Comp, f8Report, f8Owned, emptyList())
        val f8Plan = f8Tr.mainPlan!!
        if (!f8Plan.targetOwned) {
            assertEquals("4-2(Lv.8)", f8Plan.timingShortKo)
            assertTrue(f8Plan.timingDetailKo, f8Plan.timingDetailKo.contains("4-2 / Lv.8 롤다운"))
        }
    }

    // ------------------------------------------------------------------ 9. 지금 조합 가능 → 누구에게

    @Test
    fun v34_craftableEquipAdvisor_picksFinalWhenOwned_andHolderWhenNotOwned() {
        val kiana = comp("무법자 키아나 리롤")
        val probe = itemAdvisor.analyze(kiana, PlayerState(stage = "2-1", level = 4), cacheDoc)
        val target = probe.targets.first()
        val recipe = target.components
        assertTrue("레시피 존재: ${target.nameKo} $recipe", recipe.isNotEmpty())

        // A) 최종 대상 기물 보유 → 바로 장착
        val ownedFinal = PlayerState(units = listOf(target.unitKey), components = recipe, stage = "2-1", level = 4)
        val repA = itemAdvisor.analyze(kiana, ownedFinal, cacheDoc)
        assertTrue("조합 가능해야 함: ${repA.craftableNowKo}", repA.craftableNowKo.contains(target.nameKo))
        val trA = TransitionAdvisor(guide).build(kiana, repA, ownedFinal, emptyList())
        val planA = CraftableEquipAdvisor.build(repA, trA, ownedFinal.units.toSet()).firstOrNull { it.itemNameKo == target.nameKo }
        assertNotNull(planA)
        assertTrue(planA!!.onFinal)
        assertFalse(planA.onHolder)
        assertEquals(target.unitNameKo, planA.targetNameKo)
        assertTrue(planA.lineKo, planA.lineKo.contains("바로 장착"))
        assertTrue(planA.shortLineKo, planA.shortLineKo.contains("(장착)"))

        // B) 최종 대상 미보유 → 홀더에게 임시
        val notOwned = PlayerState(components = recipe, stage = "2-1", level = 4)
        val repB = itemAdvisor.analyze(kiana, notOwned, cacheDoc)
        val trB = TransitionAdvisor(guide).build(kiana, repB, notOwned, emptyList())
        val planB = CraftableEquipAdvisor.build(repB, trB, notOwned.units.toSet()).firstOrNull { it.itemNameKo == target.nameKo }
        assertNotNull(planB)
        assertFalse(planB!!.onFinal)
        if (planB.onHolder) {
            assertTrue(planB.lineKo, planB.lineKo.contains("임시"))
            assertTrue(planB.lineKo, planB.lineKo.contains("이관"))
            assertTrue(planB.lineKo, planB.lineKo.contains(planB.finalUnitNameKo))
            assertTrue(planB.shortLineKo, planB.shortLineKo.contains("(임시)"))
        }
        assertNotNull("추천 탭 한 줄 조합: ${CraftableEquipAdvisor.composeLine(listOf(planA, planB))}", CraftableEquipAdvisor.composeLine(listOf(planA, planB)))
    }

    // ------------------------------------------------------------------ 10. 1루트 vs 2루트 전환 IF · 판매 후보

    @Test
    fun v34_pivotRouteAdvisor_keepCommon_sellCandidates_andIfCondition() {
        val r1 = comp("무법자 키아나 리롤")
        val r1Units = (r1.coreUnits + r1.allUnits).toSet()
        val r2 = cacheDoc.comps.first { c ->
            c.id != r1.id && (c.coreUnits + c.allUnits).any { it in r1Units } && (c.coreUnits + c.allUnits).any { it !in r1Units }
        }
        val r2Units = (r2.coreUnits + r2.allUnits).toSet()
        val commonKey = r1Units.first { it in r2Units }
        val only1Key = r1Units.first { it !in r2Units }
        val commonName = guide.champion(commonKey)?.nameKo ?: commonKey
        val only1Name = guide.champion(only1Key)?.nameKo ?: only1Key
        val owned = listOf(commonKey, only1Key)

        val advice = PivotRouteAdvisor.build(
            guide = guide, ownedUnits = owned, ownedCounts = mapOf(commonName to 1, only1Name to 1),
            route1 = r1, route1Score = 40.0, route1MissingRequiredAugment = false, route1Contested = false,
            route2 = r2, route2Score = 36.0,
        )
        assertNotNull(advice)
        assertTrue("공통 기물은 킵: ${advice!!.keepCommonKo}", advice.keepCommonKo.contains(commonName))
        assertTrue("1루트 전용은 판매 후보: ${advice.sellCandidatesKo}", advice.sellCandidatesKo.contains(only1Name))
        assertFalse(advice.sellCandidatesKo.contains(commonName))
        val ifLine = advice.ifConditionKo!!
        assertTrue(ifLine, ifLine.startsWith("IF "))
        assertTrue(ifLine, ifLine.contains(r2.nameKo))
        assertTrue(ifLine, ifLine.contains("전환"))
        assertTrue("격차 4 ≤ 6 → 전환 고려 신호: $ifLine", ifLine.contains("격차"))
        assertTrue(ifLine, ifLine.contains(only1Name)) // 팔면 되는 기물 안내
        assertTrue(advice.linesKo.any { it.startsWith("🔒 킵 (공통): ") })
        assertTrue(advice.linesKo.any { it.startsWith("💰 틀 때 판매 후보: ") })

        // 격차가 크고 필수증강도 있으면 조건 문구는 유지하되 '지금' 신호는 붙지 않는다
        val far = PivotRouteAdvisor.build(guide, owned, emptyMap(), r1, 55.0, false, false, r2, 30.0)!!
        assertFalse(far.ifConditionKo!!.contains("격차"))
        // 2루트 없음(1덱 목록) · 빈 보유 · route1 null 안전
        val noR2 = PivotRouteAdvisor.build(guide, owned, emptyMap(), r1, 40.0, false, false, null, 0.0)!!
        assertNull(noR2.ifConditionKo)
        assertNull(PivotRouteAdvisor.build(guide, emptyList(), emptyMap(), r1, 40.0, false, false, r2, 36.0))
        assertNull(PivotRouteAdvisor.build(guide, owned, emptyMap(), null, 40.0, false, false, r2, 36.0))
    }

    @Test
    fun v34_sellGoldCue_parser_onlyMatchesNGold() {
        assertEquals(2, OcrTextParser.parseSellGold(listOf("2골드")))
        assertEquals(3, OcrTextParser.parseSellGold(listOf("쓰레기통", "3 골드")))
        assertNull(OcrTextParser.parseSellGold(listOf("경험치 구매", "4")))
        assertNull(OcrTextParser.parseSellGold(listOf("골드")))
        assertNull(OcrTextParser.parseSellGold(listOf("0골드")))
        assertNull(OcrTextParser.parseSellGold(emptyList()))
        // 65278 판매 모드 하단 크롭 픽스처 존재(실제 '2골드' 글자 포함)
        val cue = fixture("65278_gold_cue.png")
        assertTrue(cue.width > 100 && cue.height > 50)
    }

    @Test
    fun v34_checklist_copyBadges_andRerollPairHint_withOwnedCounts() {
        val kiana = comp("무법자 키아나 리롤")
        val owned = PlayerState(units = listOf("Qiyana", "Ekko"), stage = "1-5", level = 4)
        val report = itemAdvisor.analyze(kiana, owned, cacheDoc)
        val transition = TransitionAdvisor(guide).build(kiana, report, owned, emptyList())
        val unlock = UnlockBridgeAdvisor(guide).build(kiana, owned, emptyList(), null)
        val checklist = UnitChecklistAdvisor(guide).build(
            kiana, owned, transition, unlock, report,
            ownedCounts = mapOf("키아나" to 3, "에코" to 2),
        )
        val text = checklist.checklistLinesKo.joinToString("\n")
        assertTrue("보유 줄에 성급 배지: $text", text.contains("키아나 2★ ✅"))
        assertTrue("보유 줄에 장수 배지: $text", text.contains("에코×2 ✅"))
        assertTrue("페어 힌트: $text", text.contains("🧩 페어:"))
        assertTrue("리롤 덱 페어 힌트: $text", text.contains("리롤 덱"))
        assertNotNull(checklist.pairHintKo)
        // 같은 보유 장수 정보가 없으면(기본) 예전처럼 이름만
        val plain = UnitChecklistAdvisor(guide).build(kiana, owned, transition, unlock, report)
        assertNull(plain.pairHintKo)
        assertTrue(plain.checklistLinesKo.joinToString("\n").contains("키아나 ✅"))
    }

    @Test
    fun v34_shopOffersOnly_withoutSlotPositions_neverRecordsPurchase() {
        // v3.4 보수성: 위치별 shopSlots 없이 shopOffers 만 오는 구 훅/게이트 실패 프레임은 구매를 추정하지 않는다
        val st = stabilizer()
        st.merge(DetectedGameState(stage = "2-1", level = 4, gold = 20, shopOffers = listOf("니코", "올라프", "카타리나", "케인", "케넨")), 0L)
        val f2 = st.merge(DetectedGameState(stage = "2-1", level = 4, gold = 18, shopOffers = listOf("올라프", "카타리나", "케인", "케넨")), 1500L)
        assertTrue(f2.ownedCountsByUnit.isEmpty())
        assertTrue(f2.units.isEmpty())
    }

    // ------------------------------------------------------------------ 11. 크래시 방어 · 픽스처

    @Test
    fun v34_defensiveGuards_emptyAndOutOfRangeInputs_doNotCrash() {
        // GoldMisreadGuard
        assertNull(GoldMisreadGuard.correct(null, null))
        assertEquals(0, GoldMisreadGuard.correct(0, null))
        assertEquals(7, GoldMisreadGuard.correct(7, 7))
        assertEquals(6, GoldMisreadGuard.correct(96, 6))
        assertEquals(45, GoldMisreadGuard.correct(45, 45))
        // ShopPurchaseTracker: 빈 슬롯/널 골드/이상한 이름/5칸 초과
        val tracker = ShopPurchaseTracker()
        assertTrue(tracker.observe(ShopPurchaseTracker.Observation(), costLookup).purchases.isEmpty())
        assertTrue(tracker.observe(ShopPurchaseTracker.Observation(listOf(null, null, null, null, null), null, null, "", 0L), costLookup).purchases.isEmpty())
        tracker.observe(ShopPurchaseTracker.Observation(listOf("", " ", "이름", null, "x", "여섯번째"), gold = 10, nowMs = 1000L), costLookup)
        assertTrue(tracker.observe(ShopPurchaseTracker.Observation(listOf("", " ", "이름", null, "x"), gold = 8, nowMs = 2000L), costLookup).purchases.isEmpty())
        tracker.reset()
        // UnitCopyStars 경계
        assertEquals(0, UnitCopyStars.starOf(0))
        assertEquals(0, UnitCopyStars.starOf(-3))
        assertEquals(3, UnitCopyStars.starOf(1000))
        assertNull(UnitCopyStars.copiesToNextStar(0))
        assertNull(UnitCopyStars.copiesToNextStar(9))
        assertEquals(1, UnitCopyStars.copiesToNextStar(2))
        // v3.4: 65313 실스샷의 두 자리 라운드 `1-10` 파싱 + 기존 `1-1, 2-1 → 2-1` 선호 유지
        assertEquals("1-10", OcrTextParser.parseStageRound(listOf("1-10")))
        assertEquals("2-1", OcrTextParser.parseStageRound(listOf("1-1", "2-1")))
        assertNull(OcrTextParser.parseStageRound(listOf("9-9")))
        // CaptureGate 음수/큰 시각
        assertFalse(OverlayCaptureGate.canAnalyze(true, Long.MAX_VALUE, Long.MIN_VALUE))
        assertTrue(OverlayCaptureGate.canAnalyze(false, 0L, 0L))
        // MiniHud / Craftable 빈 입력
        assertNull(MiniHudFormatter.composeLine3(null, null, null, null))
        assertTrue(CraftableEquipAdvisor.build(null, null, emptySet(), emptySet()).isEmpty())
        assertNull(CraftableEquipAdvisor.composeLine(emptyList()))
        assertEquals(null, MiniHudFormatter.transitionCompact(null))
        // PositioningGridBuilder 빈 목록도 안전
        val emptyGrid = PositioningGridBuilder.build(emptyList())
        assertEquals(4, emptyGrid.rows.size)
        assertTrue(emptyGrid.rows.all { it.size == 7 })
        // StateStabilizer: 완전히 빈 상태 반복 + 이상한 증강/이름
        val st = stabilizer()
        repeat(5) { i ->
            st.merge(DetectedGameState(chosenAugmentName = if (i % 2 == 0) "  " else "?", ownedAugments = emptyList()), i * 1000L)
        }
        val m = st.merge(DetectedGameState(), 9000L)
        assertTrue(m.units.isEmpty() && m.items.isEmpty())
    }

    @Test
    fun v34_fixtures_matchProvenanceSizes() {
        val stream = javaClass.getResourceAsStream("/fixtures/v34/provenance.json") ?: error("v34 provenance 없음")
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
        assertTrue(checked >= 15)
    }
}
