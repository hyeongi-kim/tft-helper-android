package com.tfthelper

import com.tfthelper.augment.AugmentAction
import com.tfthelper.augment.AugmentAdvisor
import com.tfthelper.augment.AugmentBook
import com.tfthelper.guide.BuildGuide
import com.tfthelper.guide.NextActionHint
import com.tfthelper.guide.TransitionAdvisor
import com.tfthelper.guide.UnlockBridgeAdvisor
import com.tfthelper.item.AnvilChoiceEvaluator
import com.tfthelper.item.AnvilVerdict
import com.tfthelper.item.CarryArchetype
import com.tfthelper.item.CarryRole
import com.tfthelper.item.ItemCatalog
import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.item.SpecialItemAdvisor
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.MetaRepository
import com.tfthelper.matcher.PlayerState
import com.tfthelper.meta.MetaUpdater
import com.tfthelper.vision.DemoFrameAnalyzer
import com.tfthelper.vision.OcrTextParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v3.1 JVM 단위 테스트 (Android 기기 불필요).
 *
 *  - 캐리별 3신기 · 초밥(회전초밥) 조각 1·2·3순위: 실제 lolchess 슬롯 아이템(`unit_items`) + 제작 조각 차감
 *  - 하위 캐리(템 홀더) → 최종 캐리 이행: 보유 기물 우선 · 프로필(AD/AP/탱커) 매칭
 *  - 상위 해금 징검다리: 실제 Set 19 해금 원문(스미치·케일·알리스타·소나) 파싱 · 진행도 · 정직한 미측정 표시
 *  - 특수 아이템: 걸작 업그레이드(→ 빛나는 아이템) 우선순위 · 유물/빛나는 아이템 프로필 적합도
 *  - 모루 3지선다: 바로 선택 / 리롤 고려 / 잡음 무시
 *  - 증강 슬롯별 집기·보험·리롤 + 리롤 우선순위 루트
 *  - 41개 캐시 · 8개 데모 시나리오 · MetaUpdater unit_items 출력 통합 검증
 */
class TransitionV31Test {

    private val assetsDir: File = listOf(File("src/main/assets"), File("app/src/main/assets"))
        .firstOrNull { it.isDirectory } ?: error("assets 폴더를 찾을 수 없음")

    private fun asset(name: String): String = File(assetsDir, name).readText(Charsets.UTF_8)

    private val cacheDoc by lazy {
        MetaRepository.fromJson(asset("meta_comps_cache.json"), "테스트", "meta_comps_cache.json").document
    }
    private val guide by lazy { BuildGuide.parse(asset("build_guides_19_2.json")) }
    private val catalog by lazy { ItemCatalog.parse(asset("item_catalog_19_2.json")) }
    private val book by lazy { AugmentBook.parse(asset("augments_19_2.json")) }
    private val augmentAdvisor by lazy { AugmentAdvisor(book) }
    private val itemAdvisor by lazy { ItemPriorityAdvisor(catalog, guide) }

    private fun comp(name: String): CompDefinition = cacheDoc.comps.first { it.nameKo == name }

    private fun analyze(comp: CompDefinition, state: PlayerState) =
        itemAdvisor.analyze(comp, state, cacheDoc)

    // ------------------------------------------------------------------ 초밥 조각 · 3신기

    @Test
    fun itemPriority_realCompCarriesRecipeBreakdownAndHeldSubtraction() {
        val comp = comp("무법자 키아나 리롤")
        // 실제 lolchess slots[].items (중복 아이템 보존: 정의의 손길 ×2)
        assertEquals(listOf("HandofJustice", "GuardianAngel", "HandofJustice"), comp.unitItems["Qiyana"])

        val state = PlayerState(
            items = listOf("라바돈의 죽음모자"),
            components = listOf("여신의 눈물", "B.F. 대검", "곡궁"),
            stage = "4-1",
            level = 8,
        )
        val report = analyze(comp, state)
        assertTrue(report.hasPerUnitData)
        // 기물별 슬롯 아이템에서 역할 분류: 에블린(메인 캐리 AP) · 에코(탱커) · 키아나/오로라(서브)
        assertEquals("Evelynn", report.mainCarry?.unitKey)
        assertEquals(CarryArchetype.AP_MANA, report.mainCarry?.archetype)
        assertEquals(CarryRole.MAIN_CARRY, report.mainCarry?.role)
        assertEquals("Ekko", report.tank?.unitKey)
        assertEquals(CarryRole.TANK, report.tank?.role)
        assertTrue(report.subCarries.any { it.unitKey == "Qiyana" })
        assertEquals(listOf("RabadonsDeathcap", "NashorsTooth", "Guardbreaker"), report.mainCarry?.itemKeys)

        // 보유 완성 아이템(라바돈)은 보유 처리되고 조각 수요에서 빠진다
        val rabadon = report.targets.first { it.itemKey == "RabadonsDeathcap" }
        assertTrue(rabadon.held)
        assertTrue(rabadon.missingComponentsKo.isEmpty())
        assertTrue(report.heldTargetsKo.contains("라바돈의 죽음모자"))

        // 내셔의 이빨 = 거인의 허리띠 + 곡궁 → 보유 곡궁을 먼저 차감 → 거인의 허리띠만 부족
        val nashor = report.targets.first { it.itemKey == "NashorsTooth" }
        assertEquals(listOf("Giant's Belt", "Recurve Bow"), nashor.components)
        assertEquals(listOf("거인의 허리띠"), nashor.missingComponentsKo)

        // 타격대의 철퇴 = 거인의 허리띠 + 연습용 장갑 → 둘 다 부족
        val gb = report.targets.first { it.itemKey == "Guardbreaker" }
        assertEquals(listOf("거인의 허리띠", "연습용 장갑"), gb.missingComponentsKo)

        // 초밥 조각 우선순위: 수요 내림차순, 보유 처리된 라바돈은 기여하지 않음
        assertTrue(report.componentRanks.isNotEmpty())
        val names = report.componentRanks.map { it.nameKo }
        assertTrue("거인의 허리띠 포함", names.contains("거인의 허리띠"))
        assertTrue("연습용 장갑 포함", names.contains("연습용 장갑"))
        assertFalse(report.componentRanks.any { it.forItemsKo.contains("라바돈의 죽음모자") })
        for (i in 1 until report.componentRanks.size) {
            assertTrue(report.componentRanks[i - 1].demand >= report.componentRanks[i].demand)
        }
        assertNotNull(report.carouselShortKo)
        assertTrue(report.carouselShortKo!!.startsWith("초밥: "))
    }

    @Test
    fun itemPriority_syntheticCarouselSubtractsHeldComponentsAndMarksCraftable() {
        val synthetic = CompDefinition(
            id = "test_comp",
            nameKo = "테스트 덱",
            coreUnits = listOf("Draven", "Braum"),
            allUnits = listOf("Draven", "Braum"),
            coreItems = listOf("InfinityEdge", "Bloodthirster", "WarmogsArmor"),
            unitItems = mapOf(
                "Draven" to listOf("InfinityEdge", "Bloodthirster"),
                "Braum" to listOf("WarmogsArmor"),
            ),
            unitStars = mapOf("Draven" to 2, "Braum" to 2),
        )
        // 무한의 대검 = B.F. 대검 + 연습용 장갑
        // 피바라기 = B.F. 대검 + 음전자 망토
        // 워모그의 갑옷 = 거인의 허리띠 ×2
        val state = PlayerState(
            items = emptyList(),
            components = listOf("B.F. 대검", "연습용 장갑", "음전자 망토"),
            stage = "3-2",
            level = 6,
        )
        val report = analyze(synthetic, state)
        assertEquals(2, report.carries.size)
        assertEquals("Draven", report.mainCarry?.unitKey)
        assertEquals("Braum", report.tank?.unitKey)
        // 무한의 대검은 보유 조각(B.F. 대검+연습용 장갑)으로 지금 조합 가능 → 수요에서 제외
        assertEquals(listOf("무한의 대검"), report.craftableNowKo)
        val ie = report.targets.first { it.itemKey == "InfinityEdge" }
        assertTrue(ie.craftableNow)
        assertTrue(ie.missingComponentsKo.isEmpty())
        // 피바라기: 음전자 망토는 보유, B.F. 대검은 무한의 대검에 먼저 쓰여 부족
        val bt = report.targets.first { it.itemKey == "Bloodthirster" }
        assertEquals(listOf("B.F. 대검"), bt.missingComponentsKo)
        // 워모그: 거인의 허리띠 2개 모두 부족 (중복 카운트)
        val warmog = report.targets.first { it.itemKey == "WarmogsArmor" }
        assertEquals(listOf("거인의 허리띠", "거인의 허리띠"), warmog.missingComponentsKo)

        // 1순위 거인의 허리띠×2(탱커 워모그) → 2순위 B.F. 대검(메인 캐리 피바라기)
        assertEquals("거인의 허리띠", report.componentRanks[0].nameKo)
        assertEquals(2, report.componentRanks[0].count)
        assertEquals("B.F. 대검", report.componentRanks[1].nameKo)
        assertEquals("초밥: 허리띠×2 > 대검", report.carouselShortKo)
    }

    // ------------------------------------------------------------------ 하위 캐리 이행

    @Test
    fun transitionAdvisor_prefersOwnedMatchingHoldersForApCarryAndTank() {
        val comp = comp("재즈 케일 스미치")
        val state = PlayerState(
            units = listOf("케넨", "룰루", "갈리오", "요릭", "올라프", "스웨인", "바드"),
            items = listOf("구인수의 격노검"),
            components = listOf("곡궁", "쓸데없이 큰 지팡이", "거인의 허리띠", "연습용 장갑"),
            stage = "4-1",
            level = 8,
        )
        val report = analyze(comp, state)
        assertEquals("Kayle", report.mainCarry?.unitKey)
        assertEquals(CarryArchetype.AP_MANA, report.mainCarry?.archetype)

        val tr = TransitionAdvisor(guide).build(comp, report, state, stateTraits = listOf("Jazz", "Frontman", "Juggernaut"))
        val mainPlan = tr.mainPlan!!
        assertEquals("Kayle", mainPlan.targetUnitKey)
        assertEquals(CarryArchetype.AP_MANA, mainPlan.archetype)
        assertFalse("케일은 아직 미보유", mainPlan.targetOwned)
        val holder = mainPlan.holder!!
        assertTrue("현재 보유 기물을 우선 추천해야 한다", holder.owned)
        assertTrue("AP 캐리 홀더는 AP 논탱커: ${holder.unitKey}", holder.unitKey in listOf("Lulu", "Bard"))
        assertEquals("현재 보유 기물", mainPlan.holderKindKo)
        val hc = guide.champion(holder.unitKey)!!
        assertFalse(hc.isTank)
        assertEquals("ap", hc.damageType)
        assertTrue("패스트8 타이밍에 4-2 롤다운 언급", mainPlan.timingKo.contains("4-2"))
        assertTrue(mainPlan.swapKo.isNotBlank())
        assertTrue(mainPlan.alternatives.isNotEmpty())

        // 탱커 플랜: 요릭(탱커)은 이미 보드에 보유 중 → 바로 템 몰아주기
        val tankPlan = tr.plans.first { it.role == CarryRole.TANK }
        assertEquals("Yorick", tankPlan.targetUnitKey)
        assertTrue("요릭은 이미 보드에 있음", tankPlan.targetOwned)
        assertNull(tankPlan.holder)
        assertTrue(tankPlan.swapKo.contains("이미 보드에 있음"))

        assertTrue(tr.shortKo!!.startsWith("템홀더: "))
        assertTrue(tr.disclaimerKo.contains("규칙"))
    }

    @Test
    fun transitionAdvisor_recommendsLowCostHolderWhenNoneOwnedAndMatchesProfile() {
        val comp = comp("재주꾼 카이사 드레이븐")
        // 보드가 전부 탱커(올라프/갈리오/스웨인) → 물리 캐리 홀더가 보드에 없음
        val state = PlayerState(
            units = listOf("올라프", "갈리오", "스웨인"),
            stage = "3-2",
            level = 6,
        )
        val report = analyze(comp, state)
        val tr = TransitionAdvisor(guide).build(comp, report, state)
        val plan = tr.mainPlan!!
        assertEquals(CarryArchetype.AD_AS, plan.archetype)
        assertEquals("추천 저코 기물", plan.holderKindKo)
        val h = plan.holder!!
        assertFalse(h.owned)
        val champ = guide.champion(h.unitKey)!!
        assertFalse(champ.isTank)
        assertEquals("ad", champ.damageType)
        assertTrue("1~3코스트", champ.cost in 1..3)
        assertTrue(plan.alternatives.isNotEmpty())
    }

    // ------------------------------------------------------------------ 해금 징검다리

    @Test
    fun unlockBridge_parsesRealSet19UnlockConditionsAndProgress() {
        val comp = comp("재즈 케일 스미치")
        val state = PlayerState(
            units = listOf("케넨", "룰루", "갈리오", "요릭", "올라프", "스웨인", "바드"),
            stage = "4-1",
            level = 8,
        )
        val report = UnlockBridgeAdvisor(guide).build(comp, state, stateTraits = listOf("Jazz", "Frontman", "Juggernaut"))
        assertEquals(2, report.entries.size) // 케일, 스미치

        // 스미치: "고유 특성이 아닌 특성 9개 이상 활성화 + 요구 사항: 9레벨"
        val smeech = report.entries.first { it.unlock.key == "Smeech" }
        assertTrue(smeech.measurable)
        assertEquals(false, smeech.achieved)
        assertEquals("진행 중", smeech.statusKo)
        assertTrue(smeech.conditionLinesKo.any { it.contains("Lv.8 / Lv.9") })
        // 보드: 전쟁기계(2) · 프론트맨(2) · 재즈(2) 활성 = 3/9
        assertTrue(
            "conditionLines=${smeech.conditionLinesKo}",
            smeech.conditionLinesKo.any { it.contains("비고유 특성 활성화: 3/9개") },
        )
        assertTrue("스미치 징검다리 제안", smeech.bridgeUnits.isNotEmpty())
        assertTrue(smeech.bridgeUnits.all { it.cost in 1..3 })
        // 원문이 전부 측정 가능한 조건으로 설명되므로 '그 외 조건' 줄이 없어야 한다
        assertFalse(smeech.conditionLinesKo.any { it.startsWith("그 외 조건") })

        // 케일: "서로 다른 펜타킬 또는 신속타격대 챔피언 4명 + 요구 사항: 7레벨"
        val kayle = report.entries.first { it.unlock.key == "Kayle" }
        assertTrue(kayle.measurable)
        assertEquals(false, kayle.achieved)
        assertEquals("진행 중", kayle.statusKo)
        assertTrue(kayle.conditionLinesKo.any { it.contains("Lv.8 / Lv.7") })
        // 보유: 요릭(펜타킬) · 올라프(펜타킬) · 바드(신속타격대) = 3/4명
        assertTrue(
            "conditionLines=${kayle.conditionLinesKo}",
            kayle.conditionLinesKo.any { it.contains("3/4명") && it.contains("펜타킬 또는 신속타격대") },
        )
        assertTrue(kayle.bridgeUnits.isNotEmpty())
        assertFalse(kayle.conditionLinesKo.any { it.startsWith("그 외 조건") })

        assertTrue(report.topSummaryKo!!.contains("스미치"))
    }

    @Test
    fun unlockBridge_marksUnmeasurableConditionsHonestly() {
        val synthetic = CompDefinition(
            id = "test_unlock",
            nameKo = "해금 테스트",
            coreUnits = listOf("Alistar", "Sona"),
            allUnits = listOf("Alistar", "Sona"),
            coreItems = listOf("Morellonomicon"),
        )
        val state = PlayerState(units = listOf("세라핀"), stage = "4-2", level = 8)
        val report = UnlockBridgeAdvisor(guide).build(synthetic, state)

        // 알리스타: "마법사 또는 원거리 딜러에게 쇠사슬 조끼 1개 장착 + 요구 사항: 7레벨"
        // 레벨(8≥7)은 충족하지만 아이템 장착 조건은 자동 측정 불가 → "달성"으로 단정하지 않는다
        val ali = report.entries.first { it.unlock.key == "Alistar" }
        assertEquals("부분 달성 — 나머지 직접 확인", ali.statusKo)
        assertNull(ali.achieved)
        assertTrue(ali.conditionLinesKo.any { it.startsWith("그 외 조건") })
        assertTrue(ali.conditionLinesKo.any { it.contains("Lv.8 / Lv.7") })

        // 소나: "콜라보 챔피언이 … 20회 영감을 받음 + 요구 사항: 10레벨" → 레벨 미달 + 카운터 조건
        val sona = report.entries.first { it.unlock.key == "Sona" }
        assertEquals(false, sona.achieved)
        assertTrue(sona.conditionLinesKo.any { it.contains("Lv.8 / Lv.10") })
        assertTrue(sona.conditionLinesKo.any { it.startsWith("그 외 조건") })
        assertTrue(sona.statusKo == "진행 중" || sona.statusKo == "미달성")
    }

    // ------------------------------------------------------------------ 특수 아이템

    @Test
    fun specialItems_masterworkRanksMainCarryBeforeTankAndSecondary() {
        val comp = comp("재주꾼 카이사 드레이븐")
        val report = analyze(
            comp,
            PlayerState(items = listOf("구인수의 격노검"), components = listOf("곡궁", "연습용 장갑"), stage = "3-2", level = 6),
        )
        val advisor = SpecialItemAdvisor(catalog)
        val special = advisor.analyze(report)
        assertEquals(3, special.masterworkPicks.size)

        // core_units[0]=카이사(메인 캐리)의 실제 슬롯 아이템 1·2순위 → 브라움(탱커) 아이템 3순위
        assertEquals("KaiSa", report.mainCarry?.unitKey)
        assertEquals(CarryRole.MAIN_CARRY, special.masterworkPicks[0].role)
        assertEquals(CarryRole.MAIN_CARRY, special.masterworkPicks[1].role)
        assertEquals(CarryRole.TANK, special.masterworkPicks[2].role)
        assertEquals("GuinsoosRageblade", special.masterworkPicks[0].targetItemKey)
        assertEquals("구인수의 격노검", special.masterworkPicks[0].targetItemNameKo)
        assertEquals("찬란한 구인수의 격노검", special.masterworkPicks[0].radiantItemNameKo)
        assertEquals("Braum", special.masterworkPicks[2].unitKey)
        assertTrue(special.masterworkPicks[0].reasonKo.contains("메인 캐리"))
        assertTrue(special.masterworkPicks[2].reasonKo.contains("탱커"))
        assertFalse("보유 중인 구인수의 격노검은 미완성 표시가 없어야", special.masterworkPicks[0].reasonKo.contains("미완성"))

        // 전체 순위에서 서브 캐리 업그레이드는 메인 캐리/탱커보다 뒤
        val all = advisor.rankMasterwork(report, 10)
        val lastMain = all.indexOfLast { it.role == CarryRole.MAIN_CARRY }
        val firstSub = all.indexOfFirst { it.role == CarryRole.SUB_CARRY }
        assertTrue("firstSub=$firstSub lastMain=$lastMain", firstSub < 0 || firstSub > lastMain)
        assertTrue(all.all { it.radiantItemNameKo.startsWith("찬란한 ") })
        assertTrue(special.masterworkNoteKo.contains("걸작 업그레이드"))

        // 아직 안 만든 목표 아이템에는 미완성 안내가 붙는다
        val noneHeld = analyze(comp, PlayerState(stage = "3-2", level = 6))
        val picks = advisor.analyze(noneHeld).masterworkPicks
        assertTrue(picks[0].reasonKo.contains("아직 미완성"))
    }

    @Test
    fun specialItems_artifactAndRadiantProfileMatching() {
        // lolchess itemRefs 실데이터 개수/매핑 (Set 19)
        assertEquals(32, catalog.artifacts.size)
        assertEquals(36, catalog.radiants.size)
        assertEquals(39, catalog.normal.size)
        assertEquals(10, catalog.components.size)
        assertEquals("걸작 업그레이드", catalog.masterwork?.nameKo)
        for (r in catalog.radiants) {
            assertNotNull("빛나는 아이템 ${r.nameKo} 의 원본 없음", catalog.entry(r.baseKey!!))
            assertTrue(r.nameKo.startsWith("찬란한 "))
        }

        val advisor = SpecialItemAdvisor(catalog)
        // 물리/공속 캐리: 공격력/공속 계열 유물이 상위
        val ad = advisor.rankArtifacts(CarryArchetype.AD_AS, 3)
        assertEquals("은빛 여명", ad[0].nameKo)
        assertEquals("유물", ad[0].kindLabelKo)
        assertTrue(ad[0].fitScore >= 60)
        val adRadiant = advisor.rankRadiants(CarryArchetype.AD_AS, 3)
        assertEquals("찬란한 무한의 대검", adRadiant[0].nameKo)

        // 마법/마나 캐리: AP/마나 계열 유물이 높은 적합도
        val apAll = advisor.rankArtifacts(CarryArchetype.AP_MANA, 32).associateBy { it.itemKey }
        assertTrue(apAll.getValue("LudensTempest").fitScore > 40)
        assertTrue(apAll.getValue("LichBane").fitScore >= 45)
        assertTrue(
            "AP 캐리: 주문력 계열이 순수 방어 유물보다 높아야",
            apAll.getValue("LichBane").fitScore > apAll.getValue("Hullcrusher").fitScore,
        )

        // 탱커: 체력/방어/마저 계열 유물이 상위
        val tank = advisor.rankArtifacts(CarryArchetype.TANK, 3)
        assertTrue(tank.any { it.itemKey in listOf("Hullcrusher", "AegisOfDusk", "LightshieldCrest", "IndomitableGauntlet", "AegisOfDawn") })
        assertTrue(tank[0].fitScore >= 55)

        // 실제 덱(재즈 케일 스미치) 메인 캐리(마법) 기준으로 채워진다
        val comp = comp("재즈 케일 스미치")
        val report = analyze(comp, PlayerState(level = 8, stage = "4-1"))
        val special = advisor.analyze(report)
        assertTrue(special.artifactPicksMainCarry.isNotEmpty())
        assertTrue(special.artifactPicksTank.isNotEmpty())
        assertTrue(special.radiantPicksMainCarry.isNotEmpty())
        assertTrue(special.disclaimerKo.contains("승률"))
    }

    // ------------------------------------------------------------------ 모루 3지선다

    @Test
    fun anvilChoice_fittingPickNow_mismatchedTankOnlyReroll() {
        val comp = comp("재즈 케일 스미치") // 메인 캐리 케일 = 마법/마나 캐리
        val report = analyze(comp, PlayerState(level = 8, stage = "4-1"))
        assertEquals(CarryArchetype.AP_MANA, report.mainCarry?.archetype)
        val evaluator = AnvilChoiceEvaluator(catalog)

        // 마법 캐리에 맞는 유물이 포함된 선택지 → 바로 선택 + #1 루덴의 폭풍
        val fitting = evaluator.evaluate(listOf("루덴의 폭풍", "황금 징수의 총", "거물의 갑옷"), report)!!
        assertEquals(AnvilVerdict.PICK_NOW, fitting.verdict)
        assertEquals("✅ 바로 선택", fitting.verdictKo)
        assertEquals("유물 모루 선택", fitting.modalTitleKo)
        assertEquals("루덴의 폭풍", fitting.choices[0].nameKo)
        assertEquals(1, fitting.choices[0].rank)
        assertTrue(fitting.choices[0].mainCarryFit >= AnvilChoiceEvaluator.HIGH_FIT)
        assertTrue(fitting.choices.map { it.rank }.containsAll(listOf(1, 2, 3)))
        assertTrue(fitting.bannerTextKo().contains("바로 선택"))
        assertTrue(fitting.bannerTextKo().contains("루덴의 폭풍"))

        // 순수 탱커 유물만 → 메인 캐리(마법)와 어긋나 "리롤 고려"
        val tankOnly = evaluator.evaluate(listOf("선체분쇄자", "불굴", "새벽의 방패"), report)!!
        assertEquals(AnvilVerdict.CONSIDER_REROLL, tankOnly.verdict)
        assertEquals("🔄 리롤 고려", tankOnly.verdictKo)
        assertTrue(tankOnly.rerollAdviceKo.contains("리롤"))
        assertTrue(tankOnly.choices.all { it.mainCarryFit < AnvilChoiceEvaluator.LOW_FIT })

        // 리롤 불가 상태에서는 차선 선택 안내
        val noReroll = evaluator.evaluate(listOf("선체분쇄자", "불굴", "새벽의 방패"), report, rerollAvailable = false)!!
        assertEquals(AnvilVerdict.NO_REROLL_BEST, noReroll.verdict)
        assertTrue(noReroll.verdictKo.contains("리롤 불가"))

        // 빛나는 아이템 선택도 같은 규칙으로 동작
        val radiant = evaluator.evaluate(listOf("찬란한 라바돈의 죽음모자", "찬란한 크라운가드", "찬란한 덤불 조끼"), report)!!
        assertTrue(radiant.modalTitleKo.contains("빛나는 아이템"))
        assertEquals(AnvilVerdict.PICK_NOW, radiant.verdict)

        // 비-모루 OCR 잡음은 선택지로 인정하지 않는다 (2개 미만 매칭 → null)
        assertNull(evaluator.evaluate(listOf("무한의 대검", "공격력 +35%", "골드 32"), report))
        assertNull(evaluator.evaluate(listOf("생선대가리"), report))
        assertNull(evaluator.evaluate(emptyList(), report))
    }

    @Test
    fun ocrStrictAnvilMatching_ignoresNormalGameplayText() {
        val index = catalog.strictSpecialNameIndex()
        val lines = listOf("은빛 여명", "새벽의 방패", "금지된 우상", "유물 모루", "선택", "골드 32")
        assertEquals(listOf("은빛 여명", "새벽의 방패", "금지된 우상"), OcrTextParser.parseAnvilOffers(lines, index))

        // 일반 아이템 · 증강 · 스테이지 · 설명문 · 긴 잡문은 매칭되지 않는다
        val noise = listOf("무한의 대검", "라바돈의 죽음모자", "서사적 새로고침", "3-2", "공격력 +35%", "골드 32", "생선대가리 정말 맛있음")
        assertTrue(OcrTextParser.parseAnvilOffers(noise, index).isEmpty())

        // OCR 꼬리표 2자 이하만 허용
        assertEquals(listOf("은빛 여명"), OcrTextParser.parseAnvilOffers(listOf("은빛 여명 (유물)"), index))
        assertTrue(OcrTextParser.parseAnvilOffers(listOf("생선대가리 정말 맛있음"), index).isEmpty())
    }

    // ------------------------------------------------------------------ 증강 집기/보험/리롤

    @Test
    fun augmentPlan_mixedStrong1AndWeak3_keeps1Rerolls3() {
        // #1 서사적 새로고침(S, slowroll 궁합) · #2 무작위 상자 II(B, 안전 대체) · #3 피냐타(C, 약함)
        val plan = augmentAdvisor.planSlots(listOf("서사적 새로고침", "무작위 상자 II", "피냐타"), "slowroll", "3-2")
        assertEquals(3, plan.slots.size)
        assertEquals(AugmentAction.PICK, plan.slots[0].action)
        assertEquals("✅ 집기", plan.slots[0].action.labelKo)
        assertEquals(AugmentAction.HOLD, plan.slots[1].action)
        assertEquals("🟡 보험", plan.slots[1].action.labelKo)
        assertEquals(AugmentAction.REROLL, plan.slots[2].action)
        assertEquals("🔄 리롤", plan.slots[2].action.labelKo)
        assertEquals(listOf(3), plan.rerollSlots)
        assertEquals(1, plan.keepSlot)
        assertTrue(plan.routeKo, plan.routeKo.contains("#1 냅두고"))
        assertTrue(plan.routeKo, plan.routeKo.contains("#3"))
        assertTrue(plan.routeKo, plan.routeKo.contains("리롤"))
    }

    @Test
    fun augmentPlan_allWeak_rerollsFrom3First() {
        val plan = augmentAdvisor.planSlots(listOf("피냐타", "전기 충전 II", "무법자 머리띠"), "slowroll", "3-2")
        assertTrue(plan.slots.all { it.action == AugmentAction.REROLL })
        assertEquals(listOf(1, 2, 3), plan.rerollSlots)
        assertNull(plan.keepSlot)
        assertTrue("route=${plan.routeKo}", plan.routeKo.startsWith("3개 전부 약함"))
        assertTrue("route=${plan.routeKo}", plan.routeKo.contains("#3 → #2 → #1 순서대로 리롤 추천"))
    }

    @Test
    fun augmentPlan_allStrongS_picksImmediatelyWithoutWastingReroll() {
        val plan = augmentAdvisor.planSlots(listOf("서사적 새로고침", "부스터 팩+", "남작의 소굴"), "slowroll", "3-2")
        assertTrue(plan.slots.all { it.action == AugmentAction.PICK })
        assertTrue(plan.rerollSlots.isEmpty())
        assertEquals(1, plan.keepSlot)
        assertTrue("route=${plan.routeKo}", plan.routeKo.contains("바로 선택 추천"))
        assertTrue("route=${plan.routeKo}", plan.routeKo.contains("리롤 아껴 두기"))
    }

    // ------------------------------------------------------------------ 통합 · 자산 · 메타 갱신 출력

    @Test
    fun v31_assetsDemoScenariosAndMetaUpdaterEndToEnd() {
        // v3.6: 2026-12-23 일일 메타 갱신(5eda71b) 후 롤체지지 /meta 덱 40개 — 모두 실제 슬롯 아이템 배정 포함
        //       (이전 41덱 중 폴백 1덱 lc_f3899d5ee4 는 lolchess 쪽에서 사라졌다)
        assertEquals(40, cacheDoc.comps.size)
        assertEquals(cacheDoc.comps.size, cacheDoc.comps.count { it.unitItems.isNotEmpty() })
        // 기물별 아이템 배정이 없는 덱(폴백)은 데이터에서 사라졌으므로 사본으로 폴백 경로 자체를 검증한다
        val legacy = cacheDoc.comps.first().copy(unitItems = emptyMap())
        assertTrue(legacy.unitItems.isEmpty())
        val legacyReport = analyze(legacy, PlayerState(level = 8, stage = "4-1"))
        assertFalse(legacyReport.hasPerUnitData)
        assertNotNull(legacyReport.mainCarry)
        assertTrue(legacyReport.notesKo.any { it.contains("기물별 아이템 배정 데이터가 없어") })
        assertTrue(legacyReport.targets.isNotEmpty())

        // 데모 시나리오 8개(기존 6 + v3.1 2개)
        val scenarios = DemoFrameAnalyzer.DEFAULT_SCENARIOS
        assertEquals(8, scenarios.size)

        // 시나리오 7: 하위캐리 → 해금 → 템 넘기기 → 초밥 우선도 풀 코스
        val s7 = scenarios[6].state
        val res7 = MetaMatcher.recommend(s7.toPlayerState(), cacheDoc, topN = 3)
        assertEquals("재즈 케일 스미치", res7.recommendations[0].nameKo)
        val comp7 = comp("재즈 케일 스미치")
        val canonical7 = PlayerState(
            res7.input.units, res7.input.items, res7.input.components, res7.input.stage, res7.input.level,
        )
        val item7 = itemAdvisor.analyze(comp7, canonical7, cacheDoc)
        val tr7 = TransitionAdvisor(guide).build(comp7, item7, canonical7, s7.traits)
        val un7 = UnlockBridgeAdvisor(guide).build(comp7, canonical7, s7.traits, null)
        val next7 = NextActionHint.compose(item7, tr7, un7)
        assertTrue("next=$next7", next7.contains("초밥:"))
        assertTrue("next=$next7", next7.contains("템홀더:"))
        assertTrue("next=$next7", next7.contains("해금:"))
        assertEquals(true, tr7.mainPlan?.holder?.owned)
        assertTrue(item7.carouselShortKo != null)

        // 시나리오 8: 모루 유물 3지선다 → 물리 캐리(카이사/드레이븐)에 은빛 여명 1순위 + 바로 선택
        val s8 = scenarios[7].state
        val res8 = MetaMatcher.recommend(s8.toPlayerState(), cacheDoc, topN = 3)
        assertEquals("재주꾼 카이사 드레이븐", res8.recommendations[0].nameKo)
        val comp8 = comp("재주꾼 카이사 드레이븐")
        val canonical8 = PlayerState(
            res8.input.units, res8.input.items, res8.input.components, res8.input.stage, res8.input.level,
        )
        val item8 = itemAdvisor.analyze(comp8, canonical8, cacheDoc)
        val anvil8 = AnvilChoiceEvaluator(catalog).evaluate(s8.anvilOffers, item8)!!
        assertEquals(AnvilVerdict.PICK_NOW, anvil8.verdict)
        assertEquals("은빛 여명", anvil8.choices[0].nameKo)
        assertEquals(3, anvil8.choices.size)

        // 기존 6개 데모 시나리오에서도 v3.1 분석기가 예외 없이 동작한다
        for (i in 0 until 6) {
            val st = scenarios[i].state
            val res = MetaMatcher.recommend(st.toPlayerState(), cacheDoc, topN = 1)
            val c = cacheDoc.comps.first { it.id == res.recommendations[0].compId }
            val canonical = PlayerState(
                res.input.units, res.input.items, res.input.components, res.input.stage, res.input.level,
            )
            val item = itemAdvisor.analyze(c, canonical, cacheDoc)
            val tr = TransitionAdvisor(guide).build(c, item, canonical, st.traits)
            val un = UnlockBridgeAdvisor(guide).build(c, canonical, st.traits, null)
            val next = NextActionHint.compose(item, tr, un)
            assertTrue("시나리오 ${i + 1}: $next", next.contains("초밥:"))
        }

        // MetaUpdater 가 생성하는 문서에도 unit_items / unit_stars 가 실제 슬롯 그대로 실린다
        val html = listOf(
            File("src/test/resources/fixtures/lolchess_meta_sample.html"),
            File("app/src/test/resources/fixtures/lolchess_meta_sample.html"),
        ).firstOrNull { it.isFile }
        assertNotNull("lolchess_meta_sample.html 픽스처 필요", html)
        val json = MetaUpdater.buildMetaJsonFromHtml(html!!.readText(Charsets.UTF_8), "2026-12-23T00:00:00Z")
        val doc = JSONObject(json)
        assertTrue(MetaMatcher.validateMetaJson(doc).ok)
        val firstComp = doc.getJSONArray("comps").getJSONObject(0)
        assertTrue(firstComp.has("unit_items"))
        val qiyana = firstComp.getJSONObject("unit_items").optJSONArray("Qiyana")
        assertNotNull("Qiyana 슬롯 아이템 누락", qiyana)
        assertEquals(3, qiyana!!.length()) // 정의의 손길, 밤의 끝자락, 정의의 손길 (순서·중복 보존)
        assertEquals("HandofJustice", qiyana.getString(0))
        assertEquals("GuardianAngel", qiyana.getString(1))
        assertEquals("HandofJustice", qiyana.getString(2))
        assertNotNull(firstComp.optJSONObject("unit_stars"))
    }
}
