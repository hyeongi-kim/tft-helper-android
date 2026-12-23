package com.tfthelper

import com.tfthelper.vision.BoardIconExtractor
import com.tfthelper.vision.IconKind
import com.tfthelper.vision.IconTemplateLibrary
import com.tfthelper.vision.IconTemplateMatcher
import com.tfthelper.vision.PanelOwnershipResolver
import com.tfthelper.vision.PanelSide
import com.tfthelper.vision.RgbImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * v3: 2D 초상화/아이템 자동 매칭 JVM 단위 테스트 (Android 기기·에뮬레이터 없이 실행).
 *
 * - 템플릿 asset(`icon_templates_19_2.json` + `.bin`) 로드·구조 검증
 * - `RgbImage` 리샘플/특징 벡터
 * - **실제 TFT 모바일 스크린샷**(2048×945, `/workspace/attachments/2026-12-22/`)에서 잘라낸 ROI 픽스처
 *   `src/test/resources/fixtures` 의 PNG 들로 검출·매칭 결과를 그대로 검증
 *   (픽스처 출처·픽셀 박스는 `fixtures/provenance.json`)
 * - 패널 소유자 판별([PanelOwnershipResolver]) 규칙
 */
class IconMatchingV3Test {

    private val assetsDir: File = listOf(File("src/main/assets"), File("app/src/main/assets"))
        .firstOrNull { it.isDirectory } ?: error("assets 폴더를 찾을 수 없음")

    private val library: IconTemplateLibrary by lazy {
        IconTemplateLibrary.loadFromFiles(
            File(assetsDir, IconTemplateLibrary.INDEX_ASSET),
            File(assetsDir, IconTemplateLibrary.BIN_ASSET),
        )
    }
    private val matcher: IconTemplateMatcher by lazy { IconTemplateMatcher(library) }
    private val extractor: BoardIconExtractor by lazy { BoardIconExtractor(matcher) }

    private fun fixture(name: String): RgbImage {
        val stream = javaClass.getResourceAsStream("/fixtures/$name")
            ?: error("픽스처 없음: $name")
        return TestPng.decode(stream.use { it.readBytes() })
    }

    // ------------------------------------------------------------ 템플릿 라이브러리

    @Test
    fun templateLibrary_loadsAndIsComplete() {
        val champs = library.championTemplates
        val items = library.itemTemplates.filter { it.kind == IconKind.ITEM }
        val comps = library.itemTemplates.filter { it.kind == IconKind.COMPONENT }
        val consumables = library.consumableTemplates
        assertEquals(104, champs.size)
        assertEquals(40, items.size)
        assertEquals(10, comps.size)
        assertEquals(10, consumables.size)
        assertEquals(19, library.set)
        assertEquals("19.2b", library.patch)
        assertEquals(8, library.featureSize)
        assertEquals(192, library.bytesPerVariant)
        // 104*3*192 + 50*192 + 10*192(소모품 v3.6) = 69,504 + 1,920 = 71,424 bytes
        assertEquals(71424, library.bin.size)
        assertEquals(champs.size + items.size + comps.size + consumables.size, library.templates.size)
        assertEquals(library.templates.size, library.templates.map { it.id }.toSet().size)
        assertTrue(champs.all { it.variants == 3 })
        assertTrue(items.all { it.variants == 1 })
        // 실스샷으로 튜닝한 임계값
        assertEquals(0.68f, library.championMinScore, 1e-4f)
        assertEquals(0.07f, library.championMinMargin, 1e-4f)
        assertEquals(0.80f, library.itemMinScore, 1e-4f)
        assertEquals(0.05f, library.itemMinMargin, 1e-4f)
        // 이름/출처가 실제 lolchess 값인지
        assertEquals("스웨인", library.entry("champion:Swain")?.nameKo)
        assertEquals("여신의 눈물", library.entry("component:Tear of the Goddess")?.nameKo)
        assertEquals("무한의 대검", library.entry("item:InfinityEdge")?.nameKo)
        assertEquals("재조합기", library.entry("consumable:재조합기")?.nameKo)
        assertTrue(library.entry("champion:Swain")!!.sourceUrl.startsWith("https://cdn.lolchess.gg/"))
        // 모든 템플릿 범위가 bin 안에 있고 겹치지 않는다
        val sorted = library.templates.sortedBy { it.offset }
        var cursor = 0
        for (t in sorted) {
            assertEquals("offset 연속", cursor, t.offset)
            cursor += t.bytes
        }
        assertEquals(library.bin.size, cursor)
    }

    @Test
    fun templateKoreanNames_matchMetaAliases() {
        val meta = com.tfthelper.matcher.MetaRepository.fromJson(
            File(assetsDir, "meta_comps_cache.json").readText(Charsets.UTF_8),
            "테스트",
            "meta_comps_cache.json",
        ).document
        val unitAliases = meta.aliases.units
        for (t in library.championTemplates) {
            val ko = unitAliases[t.key] ?: emptyList()
            assertTrue("${t.id} 한글명 ${t.nameKo} 이 메타 별칭 $ko 에 없음", ko.contains(t.nameKo))
        }
        for (t in library.itemTemplates) {
            if (t.kind == IconKind.ITEM) {
                assertTrue(t.nameKo in (meta.aliases.items[t.aliasKey] ?: emptyList()))
            } else {
                assertTrue(t.aliasKey in meta.aliases.components.keys)
            }
        }
    }

    // ------------------------------------------------------------ 기초 연산

    @Test
    fun featureVector_isMeanCenteredUnitLength() {
        val img = fixture("damage_left_220.png").crop(123, 67, 40, 25)
        val v = IconTemplateMatcher.featureVector(img, 8)
        assertEquals(8 * 8 * 3, v.size)
        assertEquals(1.0f, IconTemplateMatcher.dot(v, v), 1e-4f)
        assertEquals(0f, v.sum(), 1e-4f)
        val solid = RgbImage.solid(20, 20, 100, 100, 100)
        val z = IconTemplateMatcher.featureVector(solid, 8)
        assertTrue(z.all { it == 0f }) // 단색 → 분산 0 → 0벡터 (NaN 없음)
    }

    @Test
    fun resampleArea_preservesSolidColorAndSize() {
        val img = RgbImage.solid(12, 9, 255, 128, 0)
        val f = img.resampleArea(1f, 1f, 11f, 7f, 4, 4)
        assertEquals(4 * 4 * 3, f.size)
        assertEquals(1.0f, f[0], 1e-3f)
        assertEquals(128f / 255f, f[1], 1e-3f)
        assertEquals(0f, f[2], 1e-3f)
    }

    // ------------------------------------------------------------ 실스샷: 피해량 창 초상화

    @Test
    fun detectPortraitBoxes_realScreenshots() {
        // 220 좌(상대) 6개 / 우(내 팀) 6개, 222 좌 6개 / 우 5개
        val l220 = extractor.detectPortraitBoxes(fixture("damage_left_220.png"))
        assertEquals(6, l220.size)
        assertEquals(listOf(123, 67, 167, 112), l220[0].let { listOf(it.left, it.top, it.right, it.bottom) })
        assertEquals(listOf(123, 360, 167, 395), l220[5].let { listOf(it.left, it.top, it.right, it.bottom) })

        assertEquals(6, extractor.detectPortraitBoxes(fixture("damage_right_220.png")).size)
        assertEquals(6, extractor.detectPortraitBoxes(fixture("damage_left_222.png")).size)
        // 222 우측은 애니메이션 중이라 행 높이가 35~47px 로 다르고 5개만 보인다
        val r222 = extractor.detectPortraitBoxes(fixture("damage_right_222.png"))
        assertEquals(5, r222.size)
        assertTrue(r222.map { it.height }.distinct().size >= 2)
    }

    @Test
    fun scanDamagePanel_220_left_acceptedMatches() {
        val res = extractor.scanDamagePanel(fixture("damage_left_220.png"))
        assertEquals(6, res.matches.size)
        // v3.6: 채택(점수≥0.68 & 마진≥0.07) — 1행 스웨인 / 3행 유나라 / 4행 브라이어 + 5행 애니(0.80)
        assertEquals(listOf("스웨인", "유나라", "브라이어", "애니"), res.acceptedNames)
        assertEquals(2, res.rejected.size)
        // 점수·마진 확인(실측: 스웨인 0.88 / 유나라 0.98 / 브라이어 0.95 / 애니 0.80)
        assertTrue(res.accepted[0].score >= 0.85f)
        assertTrue(res.accepted[1].score >= 0.95f)
        assertTrue(res.accepted[2].score >= 0.90f)
        assertTrue(res.accepted.all { it.margin >= 0.07f })
        // 6행은 어떤 챔피언도 임계값을 넘지 못했다
        assertTrue(res.matches[5].score < 0.65f)
        assertTrue(!res.matches[5].accepted)
    }

    @Test
    fun scanDamagePanel_220_right_onlyHighConfidenceRowAccepted() {
        val res = extractor.scanDamagePanel(fixture("damage_right_220.png"))
        assertEquals(6, res.matches.size)
        // v3.6: 1행 세라핀 (슈퍼스타) 0.88 · 2행 케넨 0.91 · 6행 릴리아 0.90 채택.
        //      3·4행(타릭 추정 0.62/0.61)·5행(올라프 추정 0.73, 마진 0.02)은 여전히 거부.
        assertEquals(listOf("세라핀 (슈퍼스타)", "케넨", "릴리아"), res.acceptedNames)
        assertEquals(3, res.rejected.size)
        assertTrue(res.matches[2].score < library.championMinScore)
    }

    @Test
    fun scanDamagePanel_222_left_acceptedMatches() {
        val res = extractor.scanDamagePanel(fixture("damage_left_222.png"))
        assertEquals(6, res.matches.size)
        // v3.6: 2행 베인 0.95 도 채택되어 6/6
        assertEquals(
            listOf("드레이븐", "베인", "카이사", "브라움", "일라오이", "지옥의 우상"),
            res.acceptedNames,
        )
        assertEquals(0, res.rejected.size)
        assertTrue(res.accepted[3].score >= 0.90f) // 브라움 0.96
    }

    @Test
    fun scanDamagePanel_222_right_acceptedMatches() {
        val res = extractor.scanDamagePanel(fixture("damage_right_222.png"))
        assertEquals(5, res.matches.size)
        // v3.6: 1행 레오나 0.76 · 4행 케넨 0.91 · 5행 릴리아 0.90 도 채택 (3행 유나라는 마진 0.03 로 거부)
        assertEquals(listOf("레오나", "세라핀 (슈퍼스타)", "케넨", "릴리아"), res.acceptedNames)
        assertEquals(1, res.rejected.size)
        assertTrue(res.matches[1].score >= 0.80f) // 2행 세라핀 슈퍼스타 0.83
        assertTrue(res.matches[3].score >= 0.90f) // 4행 케넨 0.91
    }

    @Test
    fun scanDamagePanel_rowOrderStableBetweenScreenshots() {
        // 222 좌 1행(드레이븐 2★ 744)과 220 우 5행(3★ 1,190)·222 우 3행(3★ 298)은 다른 챔피언이다
        val l222 = extractor.scanDamagePanel(fixture("damage_left_222.png"))
        val r222 = extractor.scanDamagePanel(fixture("damage_right_222.png"))
        assertEquals("Draven", l222.matches[0].key)
        assertEquals("드레이븐", l222.matches[0].nameKo)
        // 222 우 3행은 220 우 5행과 같은 초상화(픽셀 상관 0.998) → 같은 1순위가 나와야 한다
        val r220 = extractor.scanDamagePanel(fixture("damage_right_220.png"))
        assertEquals(r220.matches[4].key, r222.matches[2].key)
        assertTrue(abs(r220.matches[4].score - r222.matches[2].score) < 0.01f)
    }

    // ------------------------------------------------------------ 실스샷: 아이템 창

    @Test
    fun scanItemBench_220_and_222_matchGroundTruth() {
        for (name in listOf("item_bench_220.png", "item_bench_222.png")) {
            val res = extractor.scanItemBench(fixture(name))
            assertEquals(6, res.slots.size)
            // 1행1열은 소모품(ItemRemover) → 임계값 아래로 거부
            assertEquals(1, res.rejectedCount)
            assertTrue(res.acceptedItems.isEmpty())
            // 여신의 눈물, 거인의 허리띠, 연습용 장갑, 쇠사슬 조끼, 쓸데없이 큰 지팡이
            assertEquals(
                listOf("여신의 눈물", "거인의 허리띠", "연습용 장갑", "쇠사슬 조끼", "쓸데없이 큰 지팡이"),
                res.componentNames,
            )
            assertTrue(res.accepted.all { it.score >= 0.95f })
        }
    }

    @Test
    fun scanItemBench_218_croppedScreenshot() {
        // 218 은 2048×871(위 74px 잘림) → 보정된 ROI 픽스처
        val res = extractor.scanItemBench(fixture("item_bench_218.png"))
        assertEquals(6, res.slots.size)
        assertEquals(1, res.rejectedCount) // 소모품(ItemRemover) 1칸
        assertEquals(
            listOf("음전자 망토", "거인의 허리띠", "거인의 허리띠", "연습용 장갑", "여신의 눈물"),
            res.componentNames,
        )
        assertTrue(res.accepted.all { it.score >= 0.85f })
    }

    @Test
    fun scanItemBench_216_noBench_noSlots() {
        // 216 은 시너지 패널이 열려 있어 아이템 창이 없다 → 슬롯 0개 (오탐 없음)
        val res = extractor.scanItemBench(fixture("item_bench_216.png"))
        assertEquals(0, res.slots.size)
        assertEquals(0, res.matches.size)
    }

    // ------------------------------------------------------------ 오탐 방지(빈 ROI)

    @Test
    fun blankRoi_noBoxesNoSlots() {
        val dark = RgbImage.solid(266, 491, 18, 33, 36)
        assertTrue(extractor.detectPortraitBoxes(dark).isEmpty())
        assertTrue(extractor.detectItemSlots(dark).isEmpty())
        val white = RgbImage.solid(266, 491, 240, 240, 240)
        assertTrue(extractor.detectPortraitBoxes(white).isEmpty())
        assertTrue(extractor.detectItemSlots(white).isEmpty())
    }

    @Test
    fun matchChampion_rejectsSolidNoise() {
        val noise = RgbImage.solid(40, 25, 120, 90, 60)
        val m = matcher.matchChampion(listOf(noise, noise, noise))
        assertNotNull(m)
        assertTrue(!m!!.accepted) // 분산 없는 단색은 점수 0 → 거부
    }

    // ------------------------------------------------------------ 패널 소유자 판별

    @Test
    fun panelOwnership_headerRightHasUserNickname() {
        val o = PanelOwnershipResolver.resolve("모정글", "난쟁이 ✓ 85", "난쟁이")
        assertEquals(PanelSide.RIGHT, o.ownSide)
        assertEquals(PanelSide.LEFT, o.opponentSide)
        assertEquals("모정글", o.opponentNickname)
        assertEquals(PanelOwnershipResolver.BASIS_HEADER_RIGHT, o.basis)
        assertTrue(o.fromHeaderOcr)
    }

    @Test
    fun panelOwnership_englishNicknameAndLeftSwap() {
        val a = PanelOwnershipResolver.resolve("Craker", "난쟁이", "난쟁이")
        assertEquals("Craker", a.opponentNickname)
        assertEquals(PanelSide.RIGHT, a.ownSide)

        val b = PanelOwnershipResolver.resolve("난쟁이", "상대닉", "난쟁이")
        assertEquals(PanelSide.LEFT, b.ownSide)
        assertEquals(PanelSide.RIGHT, b.opponentSide)
        assertEquals("상대닉", b.opponentNickname)
        assertEquals(PanelOwnershipResolver.BASIS_HEADER_LEFT, b.basis)
    }

    @Test
    fun panelOwnership_fallbackWhenHeaderMissingOrUnreadable() {
        val o = PanelOwnershipResolver.resolve(null, null, "난쟁이")
        assertEquals(PanelSide.RIGHT, o.ownSide)
        assertEquals(PanelSide.LEFT, o.opponentSide)
        assertNull(o.opponentNickname)
        assertEquals(PanelOwnershipResolver.BASIS_FALLBACK, o.basis)
        assertTrue(!o.fromHeaderOcr)

        val p = PanelOwnershipResolver.resolve("• 41", "✓ 85", "난쟁이")
        assertEquals(PanelOwnershipResolver.BASIS_FALLBACK, p.basis)
        assertNull(p.opponentNickname)
    }

    @Test
    fun extractNickname_dropsNumbersAndSymbols() {
        assertNull(PanelOwnershipResolver.extractNickname("✓ 85"))
        assertNull(PanelOwnershipResolver.extractNickname("  "))
        assertEquals("Craker", PanelOwnershipResolver.extractNickname("Craker 7"))
        assertEquals("모정글", PanelOwnershipResolver.extractNickname("모정글\n✗ -5"))
        assertNull(PanelOwnershipResolver.extractNickname("난쟁이 85", exclude = "난쟁이"))
    }
}
