package com.tfthelper

import com.tfthelper.augment.AugmentAdvisor
import com.tfthelper.augment.AugmentBook
import com.tfthelper.contest.ContestTracker
import com.tfthelper.contest.CounterAdvisor
import com.tfthelper.contest.OpponentObservation
import com.tfthelper.guide.BuildGuide
import com.tfthelper.guide.TempoAdvisor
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
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * v2 로직 JVM 단위 테스트 (Android 기기 없이 실행).
 *  - `MetaUpdater` : 라이브 lolchess HTML(__NEXT_DATA__) → meta_comps_cache.json 스키마 변환
 *  - `AugmentAdvisor` : 증강 이름 매칭 + 티어/희귀도/아키타입/스테이지 점수화
 *  - `TempoAdvisor` : 스테이지·레벨·골드 한 줄 힌트
 *  - `ContestTracker` / `CounterAdvisor` : 겹침 감지·페널티·빈집 우회·구조적 카운터 팁
 *  - `OcrTextParser` : 스테이지/레벨/골드/특성/증강 OCR 문자열 해석
 *  - v1 골든 회귀: 데모 5개 시나리오의 Top3 점수(README 표) 그대로 유지
 */
class V2LogicTest {

    private val assetsDir: File = listOf(File("src/main/assets"), File("app/src/main/assets"))
        .firstOrNull { it.isDirectory } ?: error("assets 폴더를 찾을 수 없음")

    private fun asset(name: String): String = File(assetsDir, name).readText(Charsets.UTF_8)

    private val cacheDoc = MetaRepository.fromJson(asset("meta_comps_cache.json"), "테스트", "meta_comps_cache.json").document
    private val guide by lazy { BuildGuide.parse(asset("build_guides_19_2.json")) }
    private val book by lazy { AugmentBook.parse(asset("augments_19_2.json")) }
    private val advisor by lazy { AugmentAdvisor(book) }
    private val externalStats by lazy { CounterAdvisor.parseExternalStats(asset("external_comp_stats.json")) }

    // ---------------------------------------------------------------- MetaUpdater

    @Test
    fun metaUpdater_parsesLiveHtmlToSameSchema() {
        val html = File("/workspace/.lolchess_meta.html")
        assumeTrue("라이브 lolchess HTML 스냅샷이 있을 때만 실행", html.isFile)
        val json = MetaUpdater.buildMetaJsonFromHtml(html.readText(Charsets.UTF_8), "2026-12-22T00:00:00Z")
        val doc = JSONObject(json)
        val validation = MetaMatcher.validateMetaJson(doc)
        assertTrue("검증 실패: ${validation.message}", validation.ok)
        assertTrue(doc.getJSONArray("comps").length() >= 30)
        assertEquals(19, doc.getInt("set"))
        assertTrue(doc.getString("patch").startsWith("19."))

        // Python fetch_meta.py 결과(참조 JSON)와 핵심 필드 비교 (있다면 전체 덱 비교)
        val refFile = File("/workspace/.toolchain-tmp/py_meta_cache.json")
        if (refFile.isFile) {
            val ref = JSONObject(refFile.readText(Charsets.UTF_8))
            val ktComps = doc.getJSONArray("comps")
            val pyComps = ref.getJSONArray("comps")
            assertEquals("덱 개수", pyComps.length(), ktComps.length())
            for (i in 0 until pyComps.length()) {
                val p = pyComps.getJSONObject(i)
                val k = ktComps.getJSONObject(i)
                assertEquals("id[$i]", p.getString("id"), k.getString("id"))
                assertEquals("name_ko[$i]", p.getString("name_ko"), k.getString("name_ko"))
                assertEquals("tier[$i]", p.getString("tier"), k.getString("tier"))
                assertEquals("archetype[$i]", p.getString("archetype"), k.getString("archetype"))
                assertEquals("playstyle[$i]", p.getString("playstyle"), k.getString("playstyle"))
                assertEquals("core_units[$i]", p.getJSONArray("core_units").toString(), k.getJSONArray("core_units").toString())
                assertEquals("all_units[$i]", p.getJSONArray("all_units").toString(), k.getJSONArray("all_units").toString())
                assertEquals("core_items[$i]", p.getJSONArray("core_items").toString(), k.getJSONArray("core_items").toString())
                assertEquals("notes_ko[$i]", p.getString("notes_ko"), k.getString("notes_ko"))
                assertEquals("name_en[$i]", p.getString("name_en"), k.getString("name_en"))
                assertEquals("source_id[$i]", p.optString("source_id"), k.optString("source_id"))
                // components_hint 비교
                val ph = p.getJSONObject("components_hint")
                val kh = k.getJSONObject("components_hint")
                assertEquals("components_hint keys[$i]", ph.keySet(), kh.keySet())
                for (key in ph.keySet()) {
                    assertEquals("components_hint[$i][$key]", ph.opt(key).toString(), kh.opt(key).toString())
                }
            }
            // aliases 비교
            for (section in listOf("units", "items", "components")) {
                val pa = ref.getJSONObject("aliases").getJSONObject(section)
                val ka = doc.getJSONObject("aliases").getJSONObject(section)
                assertEquals("aliases.$section keys", pa.keySet(), ka.keySet())
                for (key in pa.keySet()) {
                    assertEquals("aliases.$section[$key]", pa.getJSONArray(key).toString(), ka.getJSONArray(key).toString())
                }
            }
            // source_meta 비교
            val pm = ref.getJSONObject("source_meta")
            val km = doc.getJSONObject("source_meta")
            for (key in listOf("patch_number", "revision", "season_raw", "stats_matches", "stats_source_days", "stats_shard", "guide_decks_in_source")) {
                assertEquals("source_meta.$key", pm.opt(key).toString(), km.opt(key).toString())
            }
            assertEquals("patch", ref.getString("patch"), doc.getString("patch"))
            assertEquals("patch_base", ref.getString("patch_base"), doc.getString("patch_base"))
        }
    }

    @Test
    fun metaUpdater_rejectsPageWithoutNextData() {
        var threw = false
        try {
            MetaUpdater.buildMetaJsonFromHtml("<html><body>blocked</body></html>", "2026-12-22T00:00:00Z")
        } catch (e: MetaUpdater.MetaUpdateException) {
            threw = e.kind == "parse"
        }
        assertTrue(threw)
    }

    // ---------------------------------------------------------------- AugmentAdvisor

    @Test
    fun augmentBook_hasExpectedSizesAndTiers() {
        assertEquals(19, book.set)
        assertEquals("19.2b", book.patch)
        assertEquals(149, book.items.size)
        val sTier = book.items.filter { it.tier == "S" }
        assertEquals(18, sTier.size)
        val names = sTier.map { it.nameEn }.toSet()
        for (expected in listOf("Baron's Lair", "Epic Rolldown", "Level Up!", "Portable Forge", "The Trait Tree+", "Tactician's Kitchen", "Bronze For Life II")) {
            assertTrue("S 티어에 $expected 없음", expected in names)
        }
        // 희귀도/스테이지는 lolchess 실데이터
        val baron = book.items.first { it.id == "BaronsLair" }
        assertEquals("prismatic", baron.rarity)
        assertEquals("남작의 소굴", baron.nameKo)
        assertTrue(baron.stages.containsAll(listOf("3-2", "4-2")))
        // A/B/C 티어도 존재
        assertTrue(book.items.any { it.tier == "A" } && book.items.any { it.tier == "B" })
    }

    @Test
    fun augmentAdvisor_matchesEnglishKoreanAndFuzzy() {
        assertEquals("BaronsLair", advisor.matchOne("Baron's Lair")?.id)
        assertEquals("BaronsLair", advisor.matchOne("Barons Lair")?.id)
        assertEquals("BaronsLair", advisor.matchOne("남작의 소굴")?.id)
        assertEquals("EpicRolldown", advisor.matchOne("서사적 새로고침")?.id)
        assertEquals("LevelUp", advisor.matchOne("level up!")?.id)
        assertEquals("TwinGuardians", advisor.matchOne("Twin Guardans")?.id) // 오타 1글자
        assertNull("노이즈는 매칭되면 안 됨", advisor.matchOne("ㅋㅋㅋㅋ", strict = true))
        assertNull(advisor.matchOne("???", strict = true))
    }

    @Test
    fun augmentAdvisor_ranksByTierRarityStageAndArchetype() {
        val recs = advisor.recommend(
            listOf("Level Up!", "Baron's Lair", "Component Buffet"),
            compArchetype = "fast8",
            stage = "3-2",
            topN = 3,
        )
        assertEquals(3, recs.size)
        assertEquals(1, recs[0].rank)
        assertEquals(3, recs[2].rank)
        // 점수 내림차순
        assertTrue(recs[0].score >= recs[1].score && recs[1].score >= recs[2].score)
        val top = recs[0]
        assertNotNull(top.augment)
        assertTrue("이유에 티어 표기", top.reasonKo.contains("S티어"))
        // S 티어 > A 티어 (Component Buffet 은 A)
        val buffet = recs.first { it.augment?.nameEn == "Component Buffet" }
        assertTrue(recs[0].score > buffet.score)
        // 알 수 없는 증강은 중립 3.0 점 + 안내
        val unknown = advisor.recommend(listOf("완전히 없는 증강 이름"), "slowroll", "2-1")
        assertEquals(1, unknown.size)
        assertNull(unknown[0].augment)
        assertEquals(3.0, unknown[0].score, 0.0001)
        assertTrue(unknown[0].reasonKo.contains("목록에 없는"))
        // 스테이지가 다르면 희귀도 짝 점수가 달라진다 (4-2 의 실버 vs 프리즘)
        assertEquals(1.0, AugmentAdvisor.rarityParityScore("prismatic", "4-2"), 0.0001)
        assertEquals(0.4, AugmentAdvisor.rarityParityScore("silver", "4-2"), 0.0001) // 인접(골드 기대)
        assertEquals(0.4, AugmentAdvisor.rarityParityScore("silver", "3-2"), 0.0001)
        assertEquals(0.0, AugmentAdvisor.rarityParityScore("mythic", "4-2"), 0.0001)
    }

    // ---------------------------------------------------------------- TempoAdvisor

    @Test
    fun tempoAdvisor_oneLineHints() {
        val t1 = TempoAdvisor.tip("3-2", 6, 32, "slowroll")
        assertTrue(t1.text, t1.text.contains("3-2") && t1.text.contains("Lv.6") && t1.text.contains("슬로우롤"))
        assertTrue(t1.text, t1.text.contains("골드 32"))
        val t2 = TempoAdvisor.tip("4-2", 8, 48, "fast8")
        assertTrue(t2.text, t2.text.contains("4-2") && t2.text.contains("롤다운"))
        assertTrue(t2.text, t2.text.contains("50까지 2 남음"))
        val t3 = TempoAdvisor.tip("2-1", 4, 50, "fast8")
        assertTrue(t3.text, t3.text.contains("50+ 이자 최대 유지"))
        val t4 = TempoAdvisor.tip("2-1", 4, null, "hyperroll")
        assertTrue(t4.text, t4.text.contains("하이퍼롤") || t4.text.contains("1코스트 리롤"))
        assertFalse(t4.text.contains("골드"))
        // 골드 단계별
        assertEquals("골드 9 · 이자 전 단계", TempoAdvisor.goldPart(9))
        assertTrue(TempoAdvisor.goldPart(30).contains("이자 3"))
        assertTrue(TempoAdvisor.goldPart(20).contains("이자 2"))
        assertTrue(TempoAdvisor.goldPart(15).contains("이자 1"))
    }

    // ---------------------------------------------------------------- ContestTracker

    @Test
    fun contestTracker_detectsHeavyContestAndBadge() {
        val tracker = ContestTracker(cacheDoc.aliases.units)
        tracker.observe(
            OpponentObservation(
                nickname = "모정글",
                units = listOf("카이사", "드레이븐", "브라움", "스웨인"),
                traits = listOf("Bodyguard", "Juggernaut"),
            )
        )
        tracker.observe(
            OpponentObservation(
                nickname = "Craker",
                units = listOf("카이사", "베인", "트위스티드 페이트", "자크"),
                traits = listOf("Trickshot"),
                hyperroll = true,
            )
        )
        assertEquals(2, tracker.opponentCount())
        val comp = cacheDoc.comps.first { it.nameKo == "재주꾼 카이사 드레이븐" }
        val report = tracker.analyze(comp)
        assertEquals(2, report.contestCount)
        assertEquals(2, report.heavyContestants.size)
        assertEquals(10.0, report.penalty, 0.0001)
        assertEquals("⚠️ 2명 겹침 (모정글, Craker)", report.badge())
        assertFalse(report.isUncontested)

        // 페널티 끄기
        assertEquals(0.0, tracker.analyze(comp, penaltyEnabled = false).penalty, 0.0001)

        // 상대가 하나도 겹치지 않는 덱은 빈집
        val hyperpop = cacheDoc.comps.first { it.nameKo == "하이퍼팝 직스 세라핀" }
        val clean = tracker.analyze(hyperpop)
        assertTrue(clean.isUncontested)
        assertEquals("✅ 빈집", clean.badge())
        assertEquals(0.0, clean.penalty, 0.0001)

        // 최대 페널티 상한(-15) 확인: 무거운 겹침 4명
        val capTracker = ContestTracker(cacheDoc.aliases.units)
        for (i in 1..4) {
            capTracker.observe(OpponentObservation(nickname = "적$i", units = listOf("카이사", "드레이븐")))
        }
        assertEquals(15.0, capTracker.analyze(comp).penalty, 0.0001)
        // 같은 닉네임 재관찰은 병합(중복 카운트 없음)
        capTracker.observe(OpponentObservation(nickname = "적1", units = listOf("브라움")))
        assertEquals(4, capTracker.opponentCount())
        assertEquals(3, capTracker.snapshot().first { it.nickname == "적1" }.units.size)

        capTracker.reset()
        assertEquals(0, capTracker.opponentCount())
    }

    // ---------------------------------------------------------------- CounterAdvisor

    @Test
    fun counterAdvisor_buildsPivotsHintsAndExternalStats() {
        val tracker = ContestTracker(cacheDoc.aliases.units)
        // 데모 시나리오 1과 같은 관찰
        tracker.observe(OpponentObservation("모정글", listOf("카이사", "드레이븐", "브라움", "스웨인"), listOf("Bodyguard", "Juggernaut")))
        tracker.observe(OpponentObservation("Craker", listOf("카이사", "베인", "트위스티드 페이트", "자크"), listOf("Trickshot"), hyperroll = true))

        val state = PlayerState(
            units = listOf("드레이븐", "카이사", "올라프", "스웨인"),
            items = listOf("무한의 대검", "푸른 파수꾼"),
            components = listOf("B.F. 대검", "연습용 장갑", "여신의 눈물"),
            stage = "3-2",
            level = 6,
        )
        val report = CounterAdvisor(externalStats, guide, penaltyEnabled = true).build(state, cacheDoc, tracker)
        val top = report.topComp!!
        assertEquals("재주꾼 카이사 드레이븐", top.nameKo)
        assertEquals(10.0, top.penalty, 0.0001)
        assertEquals(56.5 - 10.0, top.adjustedScore, 0.01)
        assertNotNull("외부 통계 매칭", top.externalStat)
        assertEquals("Draven & Braum (Illbeats)", top.externalStat!!.externalName)
        assertTrue(top.externalStat!!.metricsLine().contains("MetaTFT/TFTCodex 19.2b"))

        // 우회 추천은 모두 빈집이어야 한다
        assertTrue(report.pivots.isNotEmpty())
        for (p in report.pivots) {
            assertTrue("우회 추천은 빈집이어야 함: ${p.headlineKo}", p.info.isUncontested)
            assertTrue(p.headlineKo.startsWith("🔀 우회"))
        }
        // 우회 1순위가 1위(top)보다 겹침 페널티 때문에 밀려났는지 확인: top 은 겹침 상태
        assertTrue(top.report.isContested)

        // 카운터 팁: 탱커 특성(경호대/전쟁기계) 감지 → 방깎/마저깎/치유감소
        val hints = report.counterHints
        assertTrue(hints.any { it.icon == "🛡️" && it.textKo.contains("최후의 속삭임") && it.textKo.contains("공허의 지팡이") && it.textKo.contains("모렐로노미콘") })
        assertTrue(report.disclaimerKo.contains("1:1 라운드 상대별 승률"))

        // 페널티 끄면 top adjusted == base
        val off = CounterAdvisor(externalStats, guide, penaltyEnabled = false).build(state, cacheDoc, tracker)
        assertEquals(off.topComp!!.baseScore, off.topComp!!.adjustedScore, 0.0001)
    }

    @Test
    fun counterAdvisor_craftableCounterItemAndRerollLobbyHint() {
        val tracker = ContestTracker(cacheDoc.aliases.units)
        tracker.observe(OpponentObservation("애쉬선점", listOf("애쉬", "룰루", "애니", "직스"), listOf("Hyperpop"), hyperroll = true))
        tracker.observe(OpponentObservation("탱커왕", listOf("자크", "크산테", "레오나", "갈리오"), listOf("Bodyguard", "Juggernaut")))
        tracker.observe(OpponentObservation("팝스타2", listOf("직스", "세라핀", "티모"), listOf("Hyperpop"), hyperroll = true))
        val state = PlayerState(
            units = listOf("애쉬", "룰루", "애니", "직스"),
            items = listOf("최후의 속삭임", "크라켄의 분노"),
            components = listOf("곡궁", "연습용 장갑"), // 최후의 속삭임 = 곡궁 + 연습용 장갑
            stage = "3-5",
            level = 6,
        )
        val report = CounterAdvisor(externalStats, guide, penaltyEnabled = true).build(state, cacheDoc, tracker)
        val tankHint = report.counterHints.first { it.icon == "🛡️" }
        assertTrue(tankHint.itemsKo.contains("최후의 속삭임"))
        assertTrue(tankHint.textKo.contains("지금 조각으로 조합 가능: 최후의 속삭임"))
        // 하이퍼롤 상대 2명 → 리롤 로비 힌트
        val rerollHint = report.counterHints.firstOrNull { it.icon == "⚡" }
        assertNotNull(rerollHint)
        assertTrue(rerollHint!!.textKo.contains("4-2"))
        // 애쉬 덱에 '애쉬선점'이 3핵심 겹침 → 페널티 -5
        assertTrue(report.topComp!!.report.contestants.any { it.nickname == "애쉬선점" && it.heavy })
    }

    @Test
    fun externalStats_hasKnownContestedDelta() {
        val qiyana = cacheDoc.comps.first { it.nameKo == "무법자 키아나 리롤" }
        val stat = externalStats[qiyana.id]
        assertNotNull(stat)
        assertEquals("-1.04", stat!!.contestedDelta)
        assertEquals("5.25", stat.contestedAvg)
        assertTrue(stat.metricsLine().contains("겹침 시 평균 5.25(-1.04)"))
        val jhin = cacheDoc.comps.first { it.nameKo == "클래식 재즈 진" }
        assertNotNull(externalStats[jhin.id])
        // 폴백(meta_comps_19_2) id 도 매칭
        assertNotNull(externalStats["draven_n_bass"])
        assertNotNull(externalStats["classical_jhin"])
    }

    // ---------------------------------------------------------------- BuildGuide

    @Test
    fun buildGuide_unlocksAndSubstitutesAndLevelPlan() {
        assertEquals(32, guide.data.unlocks.size)
        val smeech = guide.unlock("Smeech")
        assertNotNull(smeech)
        assertEquals("스미치", smeech!!.nameKo)
        assertEquals(9, smeech.levelReq)
        assertTrue(smeech.requirementKo.contains("9개 이상"))
        assertTrue(smeech.source.contains("lolchess.gg"))

        // 덱 기물 중 해금 기물 배지
        val comp = cacheDoc.comps.first { it.nameKo == "재즈 케일 스미치" }
        val badges = guide.unlockBadges(comp.allUnits)
        assertTrue(badges.any { it.key == "Smeech" })

        // 7코스트 해금 기물(Smeech)은 코스트 ±1 같은 특성 기물이 없어 대체 후보가 비어 있음(정직한 결과)
        assertTrue(guide.substitutes("Smeech", exclude = comp.allUnits.toSet(), max = 3).isEmpty())

        // 대체 기물: 일반 4코스트 기물(Kayle)은 같은 특성 공유 + 코스트 ±1 + 덱에 없는 기물
        val subs = guide.substitutes("Kayle", exclude = comp.allUnits.toSet(), max = 3)
        assertTrue(subs.isNotEmpty())
        val kayleInfo = guide.champion("Kayle")!!
        for (s in subs) {
            assertFalse(s.key in comp.allUnits)
            assertTrue("같은 특성 공유", s.traits.any { it in kayleInfo.traits })
            assertTrue("코스트 ±1", kotlin.math.abs(s.cost - kayleInfo.cost) <= 1)
        }

        // 레벨 플랜: slowroll 6렙 → 3-2 단계가 현재로 표시
        val lines = guide.levelPlanLines("slowroll", 6, "3-2")
        assertEquals(1, lines.count { it.isCurrent })
        assertEquals(6, lines.first { it.isCurrent }.step.level)
        val plans = guide.levelPlanLines("fast8", 8, "4-2")
        assertEquals(8, plans.first { it.isCurrent }.step.level)
        assertTrue(plans.first { it.isCurrent }.step.tip.contains("8렙"))
    }

    // ---------------------------------------------------------------- OcrTextParser

    @Test
    fun ocrParser_readsStageLevelGoldTraitsAndAugments() {
        assertEquals("3-2", OcrTextParser.parseStageRound(listOf("3 - 2", "라운드")))
        assertEquals("4-2", OcrTextParser.parseStageRound(listOf("스테이지 4-2")))
        assertEquals("2-3", OcrTextParser.parseStageRound(listOf("2-3")))
        assertNull(OcrTextParser.parseStageRound(listOf("9-9", "abc")))
        // 1차 도전 1-1 은(는) stage 로 인정하지 않음 (2~7 스테이지 우선)
        assertEquals("2-1", OcrTextParser.parseStageRound(listOf("1-1", "2-1")))

        assertEquals(6, OcrTextParser.parseLevel(listOf("Lv. 6")))
        assertEquals(8, OcrTextParser.parseLevel(listOf("레벨 8")))
        assertEquals(7, OcrTextParser.parseLevel(listOf("7")))
        assertNull(OcrTextParser.parseLevel(listOf("12/20")))

        assertEquals(32, OcrTextParser.parseGold(listOf("골드 32")))
        assertEquals(54, OcrTextParser.parseGold(listOf("54")))
        assertEquals(0, OcrTextParser.parseGold(listOf("골드 0")))
        assertNull(OcrTextParser.parseGold(listOf("없음")))

        val traitIndex = guide.traitNameIndex()
        val hits = OcrTextParser.parseTraitHits(listOf("하이퍼팝 3/5", "재주꾼 2"), traitIndex) { guide.traitNameKo(it) }
        assertTrue(hits.any { it.key == "Hyperpop" && it.count == 3 })
        assertTrue(hits.any { it.key == "Trickshot" })

        val champs = OcrTextParser.parseChampionHits(listOf("카이사", "드레이븐 2성"), guide.championNameIndex())
        assertTrue("KaiSa" in champs && "Draven" in champs)

        val offers = OcrTextParser.parseAugmentOffers(
            listOf("Level Up!", "남작의 소굴", "Component Buffet", "무관한 문장 ㅁㄴㅇㄹ"),
        ) { raw -> advisor.matchOne(raw, strict = true)?.let { if (it.nameKo.isNotBlank()) it.nameKo else it.nameEn } }
        assertTrue(offers.any { it.contains("레벨 업") })
        assertTrue(offers.any { it.contains("남작의 소굴") })
        assertTrue(offers.any { it.contains("입맛대로") || it.contains("Component Buffet") })
        assertEquals(3, offers.size)
    }

    // ---------------------------------------------------------------- v1 골든 회귀 + 데모 시나리오 통합

    @Test
    fun v1GoldenScores_stillHold() {
        val expected = listOf(
            listOf(Triple("재주꾼 카이사 드레이븐", 56.5, "A"), Triple("비에고 드레이븐", 43.25, "B"), Triple("[도끼 크레센도] 올라프", 37.25, "B")),
            listOf(Triple("클래식 재즈 진", 57.0, "A"), Triple("재즈 징크스미치", 47.75, "B"), Triple("알리스타 오로라", 37.75, "B")),
            listOf(Triple("룰루 애쉬 리롤", 69.5, "A"), Triple("[안전요원 근무중] 레넥톤", 37.25, "B"), Triple("하이퍼팝 직스 세라핀", 33.25, "B")),
            listOf(Triple("재주꾼 베인 트페", 29.75, "B"), Triple("룰루 애쉬 리롤", 29.5, "A"), Triple("[도끼 크레센도] 올라프", 27.25, "B")),
            listOf(Triple("하이퍼팝 직스 세라핀", 77.25, "B"), Triple("잭스 세라핀 리롤", 49.5, "A"), Triple("K/DA 니코 리롤", 47.25, "B")),
        )
        val scenarios = DemoFrameAnalyzer.DEFAULT_SCENARIOS
        assertTrue(scenarios.size >= 5)
        for (i in 0 until 5) {
            // v3.4: 필수 증강 미보유 페널티로 '순위'는 달라질 수 있으므로, 원점수·티어 골든은
            //      전체 덱(topN=null)에서 이름으로 찾아 그대로 검증한다.
            val res = MetaMatcher.recommend(scenarios[i].state.toPlayerState(), cacheDoc, topN = null)
            for (j in 0 until 3) {
                val (name, score, tier) = expected[i][j]
                val rec = res.recommendations.firstOrNull { it.nameKo == name }
                assertNotNull("시나리오 ${i + 1}: $name 없음", rec)
                assertEquals("시나리오 ${i + 1} $name 원점수", score, rec!!.score, 0.0001)
                assertEquals("시나리오 ${i + 1} $name 티어", tier, rec.tier)
            }
            // v3.4 정렬은 실효 점수(effectiveScore = 원점수 - 필수증강 페널티 + 보너스) 내림차순
            val ranked = res.recommendations.take(3)
            for (k in 0 until ranked.size - 1) {
                assertTrue(
                    "시나리오 ${i + 1} 실효점수 정렬",
                    ranked[k].effectiveScore >= ranked[k + 1].effectiveScore - 1e-9,
                )
            }
        }
    }

    @Test
    fun demoScenarios_driveContestPivotCounterAndAugments() {
        val scenarios = DemoFrameAnalyzer.DEFAULT_SCENARIOS
        assertTrue(scenarios.any { it.state.augmentOffers.size == 3 })
        assertTrue(scenarios.all { it.state.gold != null })
        assertTrue(scenarios.all { it.state.opponents.isNotEmpty() })

        // 시나리오 1: ⚠️ 2명 겹침 + 우회 추천 + 카운터 팁
        val s1 = scenarios[0].state
        val tracker = ContestTracker(cacheDoc.aliases.units)
        s1.opponents.forEach { tracker.observe(it) }
        val r1 = CounterAdvisor(externalStats, guide, true).build(s1.toPlayerState(), cacheDoc, tracker)
        assertEquals("⚠️ 2명 겹침 (모정글, Craker)", r1.topComp!!.report.badge())
        assertTrue(r1.pivots.isNotEmpty() && r1.pivots.first().info.isUncontested)
        assertTrue(r1.counterHints.isNotEmpty())

        // 시나리오 3 (애쉬 리롤): 1명 겹침 + 카운터 템 조합 가능(곡궁+연습용 장갑)
        val s3 = scenarios[2].state
        val t3 = ContestTracker(cacheDoc.aliases.units)
        s3.opponents.forEach { t3.observe(it) }
        val r3 = CounterAdvisor(externalStats, guide, true).build(s3.toPlayerState(), cacheDoc, t3)
        assertEquals(1, r3.topComp!!.report.contestCount)
        assertTrue(r3.counterHints.any { it.itemsKo.contains("최후의 속삭임") })

        // 시나리오 4 (초반 혼합): ✅ 빈집
        val s4 = scenarios[3].state
        val t4 = ContestTracker(cacheDoc.aliases.units)
        s4.opponents.forEach { t4.observe(it) }
        val r4 = CounterAdvisor(externalStats, guide, true).build(s4.toPlayerState(), cacheDoc, t4)
        assertTrue(r4.topComp!!.isUncontested)

        // 시나리오 5: 조합 가능 아이템(쇼진의 창) 강조 칩 데이터
        val s5 = scenarios[4].state
        val res5 = MetaMatcher.recommend(s5.toPlayerState(), cacheDoc, topN = 3)
        assertEquals("하이퍼팝 직스 세라핀", res5.recommendations[0].nameKo)
        assertTrue(res5.recommendations[0].craftableItemsKo.isNotEmpty())

        // 시나리오 6: 증강 3장 → 우선순위 추천
        val s6 = scenarios[5].state
        val res6 = MetaMatcher.recommend(s6.toPlayerState(), cacheDoc, topN = 3)
        val recs = advisor.recommend(s6.augmentOffers, res6.recommendations[0].archetype, s6.stage)
        assertEquals(3, recs.size)
        assertTrue(recs.all { it.augment != null })
        // 추천 순위는 점수 내림차순
        assertTrue(recs[0].score >= recs[1].score && recs[1].score >= recs[2].score)
    }
}
