package com.tfthelper

import com.tfthelper.guide.OverlayOverlapGuard
import com.tfthelper.guide.OverlapRect
import com.tfthelper.guide.OverlapSeverity
import com.tfthelper.guide.PillDodgePlanner
import com.tfthelper.vision.RoiNames
import com.tfthelper.vision.RoiProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v3.5 JVM 단위 테스트 — 접힌 알약 ROI 가림 경고 + 1탭 안전 자리 복귀(`OverlayOverlapGuard`).
 *
 * 기준 좌표: `roi_profile_2048x945.json` (2048×945). 접힌 알약 실측(65291): 708~1172 × 580~692 px
 * (464×112 px, 왼쪽 0.346 · 위 0.614). v3.5 ⌂ 버튼이 붙어 폭이 조금 늘어난 경우(≈520px)와
 * 실기기 3120×1440 환산까지 함께 확인한다.
 */
class OverlapGuardV35Test {

    private val assetsDir: File = listOf(File("src/main/assets"), File("app/src/main/assets"))
        .firstOrNull { it.isDirectory } ?: error("assets 폴더를 찾을 수 없음")

    private val profile: RoiProfile by lazy {
        RoiProfile.parse(File(assetsDir, "roi_profile_2048x945.json").readText(Charsets.UTF_8))
    }

    private val refW = 2048
    private val refH = 945

    /** 65291 실측 접힌 알약 크기 (2048×945 기준) */
    private val pillW = 464
    private val pillH = 112

    private fun pillAt(xPx: Int, yPx: Int, wPx: Int = pillW, hPx: Int = pillH): OverlapRect =
        OverlayOverlapGuard.normalizedPill(xPx, yPx, wPx, hPx, refW, refH)!!

    // ------------------------------------------------------------------ 1. 기본 스위트 스팟 = 0 가림

    @Test
    fun v35_defaultSweetSpot_hasZeroAlwaysOnOverlaps() {
        val def = PillDodgePlanner.defaultSpot(refW, refH)
        assertEquals(708, def.x) // 2048 × 0.346
        assertEquals(580, def.y) // 945 × 0.614

        // v3.4 실측 폭(464) · v3.5 ⌂ 버튼 포함 여유 폭(520) 모두 0 가림
        for (w in listOf(pillW, 520)) {
            val pill = pillAt(def.x, def.y, w, pillH)
            val report = OverlayOverlapGuard.check(pill, profile)
            assertTrue("기본 스위트 스팟(w=$w) 가림 0이어야 함: ${report.warningTextKo}", report.isClear)
            assertEquals(OverlapSeverity.NONE, report.severity)
            assertNull(report.warningTextKo)
            assertTrue(report.labelsKo.isEmpty())
        }
        val report = OverlayOverlapGuard.check(pillAt(def.x, def.y), profile)
        println("default sweet spot 708,580 (464×112) → hits=${report.hits.size} / always-on=${OverlayOverlapGuard.ALWAYS_ON_ROIS}")
    }

    @Test
    fun v35_realPhone3120x1440_defaultSpot_zeroOverlaps_withHomeButtonWidth() {
        val sw = 3120
        val sh = 1440
        // 2048×945 실측 464×112 를 3120×1440 로 환산 + ⌂ 버튼 폭 여유(≈60px)
        val w = (464 * sw / 2048f).toInt() + 60
        val h = (112 * sh / 945f).toInt()
        val spot = PillDodgePlanner.defaultSpot(sw, sh, w, h)
        val rect = OverlayOverlapGuard.normalizedPill(spot.x, spot.y, w, h, sw, sh)!!
        val report = OverlayOverlapGuard.check(rect, profile)
        assertTrue("3120×1440 기본 자리 가림 0: ${report.warningTextKo}", report.isClear)
        println("3120×1440 default pill ${w}×${h} at ${spot.x},${spot.y} → rect=$rect hits=${report.hits.size}")
    }

    // ------------------------------------------------------------------ 2. ROI 위에 올리면 정확한 한글 경고

    @Test
    fun v35_overlapOnItemBench_stageRound_damageRight_shop_gold_givesExactKoreanWarning() {
        // item_bench [0.03,0.12,0.16,0.64] 위 (좌측 창: synergy_panel 박스와 겹쳐 있지만 '아이템 창' 하나로 표시)
        val onItemBench = OverlayOverlapGuard.check(pillAt(62, 300), profile)
        assertFalse(onItemBench.isClear)
        assertTrue(onItemBench.hits.any { it.roiName == RoiNames.ITEM_BENCH })
        assertEquals("아이템 창", onItemBench.hits.first { it.roiName == RoiNames.ITEM_BENCH }.labelKo)
        assertEquals(listOf("아이템 창"), onItemBench.labelsKo)
        assertEquals("⚠ 아이템 창 가림", onItemBench.warningTextKo)
        assertEquals(OverlapSeverity.WARN, onItemBench.severity)
        // 겹침 면적은 픽셀 기준으로도 의미 있게 커야 한다 (2048×945 기준)
        val benchHit = onItemBench.hits.first { it.roiName == RoiNames.ITEM_BENCH }
        assertTrue(benchHit.overlapWidthPx > 200f && benchHit.overlapHeightPx > 80f)
        assertTrue(benchHit.fractionOfRoi > 0.1f && benchHit.fractionOfPill > 0.1f)

        // stage_round [0.36,0.0,0.67,0.08] 위
        val onStage = OverlayOverlapGuard.check(pillAt(820, 0), profile)
        assertTrue(onStage.hits.any { it.roiName == RoiNames.STAGE_ROUND })
        assertEquals(listOf("스테이지"), onStage.labelsKo)
        assertEquals("⚠ 스테이지 가림", onStage.warningTextKo)

        // damage_right [0.878,0.195,0.992,0.7] 위 — 상점 줄(y 0.32~0.362)·정보창(y 0.185~0.225)을 피한 아래쪽
        val onDamageRight = OverlayOverlapGuard.check(pillAt(1798, 360), profile)
        assertTrue(onDamageRight.hits.any { it.roiName == RoiNames.DAMAGE_RIGHT })
        assertEquals(listOf("피해량 창"), onDamageRight.labelsKo)
        assertEquals("⚠ 피해량 창 가림", onDamageRight.warningTextKo)

        // shop_cards [0.335,0.32,0.995,0.362] 위
        val onShop = OverlayOverlapGuard.check(pillAt(686, 290), profile)
        assertTrue(onShop.hits.any { it.roiName == RoiNames.SHOP_CARDS })
        assertEquals("⚠ 상점 가림", onShop.warningTextKo)

        // gold_value [0.9493,0.874,0.977,0.916] 위
        val onGold = OverlayOverlapGuard.check(pillAt(1900, 800), profile)
        assertTrue(onGold.hits.any { it.roiName == RoiNames.GOLD_VALUE })
        assertEquals("⚠ 골드 가림", onGold.warningTextKo)
    }

    @Test
    fun v35_multiRoiOverlap_isDanger_andCombinesLabels() {
        // 피해량 창 왼/오른쪽 + 상점을 한꺼번에 덮는 자리 (x 0.80~1.0, y 0.30~0.4185)
        val rect = OverlapRect(0.80f, 0.30f, 1.0f, 0.4185f)
        val report = OverlayOverlapGuard.check(rect, profile)
        assertTrue(report.hits.any { it.roiName == RoiNames.DAMAGE_LEFT })
        assertTrue(report.hits.any { it.roiName == RoiNames.DAMAGE_RIGHT })
        assertTrue(report.hits.any { it.roiName == RoiNames.SHOP_CARDS })
        // 피해량 창 좌/우는 같은 라벨 하나로 합친다
        assertEquals(listOf("피해량 창", "상점"), report.labelsKo)
        assertEquals("⚠ 피해량 창·상점 가림", report.warningTextKo)
        assertEquals(OverlapSeverity.DANGER, report.severity)

        // 세 곳 이상이면 "외 N"
        assertEquals("⚠ 스테이지·상점 외 1 가림", OverlayOverlapGuard.warningTextFor(listOf("스테이지", "상점", "골드")))
        assertNull(OverlayOverlapGuard.warningTextFor(emptyList()))
    }

    @Test
    fun v35_tinyGraze_ignored_meaningfulOverlapWarned() {
        // stage_round 아래 끝(0.08 = 75.6px)에 1.6px 만 스치게 → 무시
        val graze = OverlayOverlapGuard.check(pillAt(820, 74), profile)
        assertTrue("1~2px 스침은 무시: ${graze.warningTextKo}", graze.isClear)
        // 15px 이상 들어가면 경고
        val real = OverlayOverlapGuard.check(pillAt(820, 60), profile)
        assertFalse(real.isClear)
        assertEquals("⚠ 스테이지 가림", real.warningTextKo)
        // 0 크기/화면 밖 보정
        assertNull(OverlayOverlapGuard.normalizedPill(0, 0, 0, 10, refW, refH))
        assertNull(OverlayOverlapGuard.normalizedPill(0, 0, 10, 10, 0, 0))
        val clamped = OverlayOverlapGuard.normalizedPill(2000, 900, 464, 112, refW, refH)!!
        assertEquals(1f, clamped.x2, 1e-4f)
        assertEquals(1f, clamped.y2, 1e-4f)
    }

    // ------------------------------------------------------------------ 3. 1탭 복귀 = 안전 자리 · 0 가림

    @Test
    fun v35_oneTapReturn_landsBackAtSafeSpot_withZeroOverlaps() {
        val sw = 2048
        val sh = 945
        // 사용자가 왼쪽 아이템 창 위로 잘못 옮겨 둔 상태
        val bad = pillAt(62, 300)
        assertFalse(OverlayOverlapGuard.check(bad, profile).isClear)

        // ⌂ 1탭 복귀 대상 = PillDodgePlanner.defaultSpot (v3.4 기본 바닥-중앙 스위트 스팟)
        val safe = PillDodgePlanner.defaultSpot(sw, sh, pillW, pillH)
        assertEquals((sw * PillDodgePlanner.DEFAULT_X_FRAC).toInt(), safe.x)
        assertEquals((sh * PillDodgePlanner.DEFAULT_Y_FRAC).toInt(), safe.y)
        val after = OverlayOverlapGuard.normalizedPill(safe.x, safe.y, pillW, pillH, sw, sh)!!
        val report = OverlayOverlapGuard.check(after, profile)
        assertTrue("1탭 복귀 뒤 가림 0", report.isClear)
        assertEquals(OverlapSeverity.NONE, report.severity)
        assertNull(report.warningTextKo)
    }

    // ------------------------------------------------------------------ 4. 모달 ROI · 라벨 · 상수 점검

    @Test
    fun v35_modalRois_onlyCheckedWhenModalActive_andDodgeSpotIsClear() {
        val def = PillDodgePlanner.defaultSpot(refW, refH)
        val pill = pillAt(def.x, def.y)
        // 항상 쓰는 ROI 기준으로는 0 겹침
        assertTrue(OverlayOverlapGuard.check(pill, profile, includeModalRois = false).isClear)
        // 증강 3장 모달이 떠 있을 때 같은 자리는 augment_cards(0.228~0.82, 0.42~0.648)를 덮는다
        val withModal = OverlayOverlapGuard.check(pill, profile, includeModalRois = true)
        assertTrue(withModal.hits.any { it.roiName == RoiNames.AUGMENT_CARDS })
        assertEquals("⚠ 증강 카드 가림", withModal.warningTextKo)

        // v3.4 자동 비킴 자리(왼쪽-아래)는 모달 ROI 까지 확인해도 0 가림
        val dodge = PillDodgePlanner.dodgeSpot(refW, refH, pillW, pillH)
        val dodgeRect = OverlayOverlapGuard.normalizedPill(dodge.x, dodge.y, pillW, pillH, refW, refH)!!
        assertTrue(
            "자동 비킴 자리 가림 0",
            OverlayOverlapGuard.check(dodgeRect, profile, includeModalRois = true).isClear,
        )
    }

    @Test
    fun v35_alwaysOnRois_labelsAndProfileBoxes_areComplete() {
        val required = listOf(
            RoiNames.STAGE_ROUND,
            RoiNames.ITEM_BENCH,
            RoiNames.DAMAGE_LEFT,
            RoiNames.DAMAGE_RIGHT,
            RoiNames.SYNERGY_PANEL,
            RoiNames.UNIT_INFO_PANEL,
            RoiNames.GOLD_VALUE,
        )
        for (name in required) {
            assertTrue("항상 쓰는 ROI 에 $name 포함", OverlayOverlapGuard.ALWAYS_ON_ROIS.contains(name))
        }
        assertTrue(OverlayOverlapGuard.ALWAYS_ON_ROIS.contains(RoiNames.SHOP_CARDS))
        assertTrue(OverlayOverlapGuard.MODAL_ROIS.contains(RoiNames.AUGMENT_CARDS))
        assertTrue(OverlayOverlapGuard.MODAL_ROIS.contains(RoiNames.ANVIL_CARDS))
        for (name in OverlayOverlapGuard.ALWAYS_ON_ROIS + OverlayOverlapGuard.MODAL_ROIS) {
            assertNotNull("$name 한글 라벨", OverlayOverlapGuard.LABELS_KO[name])
            assertNotNull("$name ROI 박스", profile.roi(name)?.box)
        }
        assertEquals("스테이지", OverlayOverlapGuard.LABELS_KO[RoiNames.STAGE_ROUND])
        assertEquals("아이템 창", OverlayOverlapGuard.LABELS_KO[RoiNames.ITEM_BENCH])
        assertEquals("피해량 창", OverlayOverlapGuard.LABELS_KO[RoiNames.DAMAGE_LEFT])
        assertEquals("피해량 창", OverlayOverlapGuard.LABELS_KO[RoiNames.DAMAGE_RIGHT])
        assertEquals("상점", OverlayOverlapGuard.LABELS_KO[RoiNames.SHOP_CARDS])
        assertEquals("기물 정보창", OverlayOverlapGuard.LABELS_KO[RoiNames.UNIT_INFO_PANEL])

        // 직접 만든 이름→박스 맵으로도 같은 판정 (순수 계산 경로)
        val boxes = mapOf(
            RoiNames.STAGE_ROUND to OverlapRect(0.36f, 0f, 0.67f, 0.08f),
        )
        val hit = OverlayOverlapGuard.check(OverlapRect(0.40f, 0f, 0.60f, 0.05f), boxes)
        assertEquals("⚠ 스테이지 가림", hit.warningTextKo)
    }
}
