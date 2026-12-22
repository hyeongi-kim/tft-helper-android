package com.tfthelper.item

/** 걸작 업그레이드(→ 빛나는 아이템) 우선순위 한 건. */
data class MasterworkPick(
    val rank: Int,
    val targetItemKey: String,
    val targetItemNameKo: String,
    val radiantItemKey: String,
    val radiantItemNameKo: String,
    val unitKey: String,
    val unitNameKo: String,
    val role: CarryRole,
    val roleLabelKo: String,
    val score: Double,
    val reasonKo: String,
)

/** 유물 / 빛나는 아이템 추천 한 건. */
data class SpecialItemPick(
    val rank: Int,
    val itemKey: String,
    val nameKo: String,
    val kindLabelKo: String,
    val targetRoleKo: String,
    val archetype: CarryArchetype,
    val fitScore: Int,
    val statLineKo: String,
    val reasonKo: String,
)

/** v3.1 특수 아이템(유물 · 빛나는 아이템 · 걸작 업그레이드) 보고서. */
data class SpecialItemReport(
    val masterworkPicks: List<MasterworkPick>,
    val artifactPicksMainCarry: List<SpecialItemPick>,
    val artifactPicksTank: List<SpecialItemPick>,
    val radiantPicksMainCarry: List<SpecialItemPick>,
    val radiantPicksTank: List<SpecialItemPick>,
    val masterworkNoteKo: String,
    val disclaimerKo: String,
) {
    val isEmpty: Boolean
        get() = masterworkPicks.isEmpty() && artifactPicksMainCarry.isEmpty() && artifactPicksTank.isEmpty()
}

/**
 * v3.1 특수 아이템 추천기.
 *
 * - 걸작 업그레이드(Masterwork Upgrade): 실제 lolchess itemRefs 의 `MasterworkUpgrade` 설명처럼
 *   대상 챔피언의 제작 가능 완성 아이템 1개를 찬란한 형태로 승급한다. 그래서 "지어낸 새 아이템"이 아니라
 *   [ItemPriorityReport.targets] 의 실제 목표 3신기 중 빛나는 대응 아이템이 있는 것만 순위 매긴다.
 *   순위 규칙: 메인 캐리 1번 아이템 > 메인 캐리 2번 > 메인 탱커 생존 아이템 > 메인 캐리 3번 > 서브 캐리.
 * - 유물/빛나는 아이템 직접 선택: 32개 유물 · 36개 빛나는 아이템 실데이터 능력치를
 *   캐리 아키타입(물리/공속 · 마법/마나 · 전사/브루저 · 탱커) 가중치로만 채점한 참고 추천이다.
 *   **공식 승률/픽률 통계가 아니다.**
 */
class SpecialItemAdvisor(private val catalog: ItemCatalog?) {

    fun analyze(report: ItemPriorityReport): SpecialItemReport {
        val c = catalog
        if (c == null) {
            return SpecialItemReport(
                emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
                masterworkNoteKo = "",
                disclaimerKo = DISCLAIMER_KO,
            )
        }
        val masterwork = rankMasterwork(report, 3)
        val main = report.mainCarry
        val tank = report.tank
        val artifactMain = if (main != null) rankArtifacts(main.archetype, 3) else emptyList()
        val artifactTank = if (tank != null) rankArtifacts(CarryArchetype.TANK, 3) else emptyList()
        val radiantMain = if (main != null) rankRadiants(main.archetype, 3) else emptyList()
        val radiantTank = if (tank != null) rankRadiants(CarryArchetype.TANK, 3) else emptyList()
        val mw = c.masterwork
        val mwNote = if (mw != null) {
            "${mw.nameKo}: ${mw.descKo.replace('\n', ' ')}"
        } else ""
        return SpecialItemReport(
            masterworkPicks = masterwork,
            artifactPicksMainCarry = artifactMain,
            artifactPicksTank = artifactTank,
            radiantPicksMainCarry = radiantMain,
            radiantPicksTank = radiantTank,
            masterworkNoteKo = mwNote,
            disclaimerKo = DISCLAIMER_KO,
        )
    }

    /** 걸작 업그레이드 1·2·3순위. 빛나는 대응이 없는 아이템(전략가의 지팡이 등)은 제외. */
    fun rankMasterwork(report: ItemPriorityReport, max: Int = 3): List<MasterworkPick> {
        val c = catalog ?: return emptyList()
        val carriesByUnit = report.carries.associateBy { it.unitKey }
        val picks = ArrayList<MasterworkPick>()
        for (t in report.targets) {
            val radiant = c.radiantFor(t.itemKey) ?: continue
            val group = carriesByUnit[t.unitKey]
            val archetype = group?.archetype ?: CarryArchetype.AD_AS
            val roleBase = when (t.role) {
                CarryRole.MAIN_CARRY -> 100.0
                CarryRole.TANK -> 65.0
                CarryRole.SUB_CARRY -> 40.0
            }
            val slotFactor = when (t.slotIndex) {
                0 -> 1.0
                1 -> 0.78
                else -> 0.58
            }
            val baseStats = c.statsOf(t.itemKey) ?: ItemStats()
            val fitBonus = minOf(15.0, ItemProfileWeights.rawFit(baseStats, archetype) * 4.0)
            val score = Math.round((roleBase * slotFactor + fitBonus) * 10.0) / 10.0

            val reason = buildString {
                when (t.role) {
                    CarryRole.MAIN_CARRY -> when (t.slotIndex) {
                        0 -> append("메인 캐리 ${t.unitNameKo}의 핵심 1번 아이템(${archetype.labelKo}) — 딜/마나/스케일 증폭 효율 최우선")
                        1 -> append("메인 캐리 ${t.unitNameKo}의 2번째 아이템 — #1 다음 우선")
                        else -> append("메인 캐리 ${t.unitNameKo}의 3번째 아이템 — 앞의 두 아이템 다음")
                    }
                    CarryRole.TANK -> if (t.slotIndex == 0) {
                        append("메인 탱커 ${t.unitNameKo}의 핵심 생존 아이템 — 후반 유지력 우선")
                    } else {
                        append("탱커 ${t.unitNameKo}의 보조 생존 아이템")
                    }
                    CarryRole.SUB_CARRY -> append("서브 캐리 ${t.unitNameKo}의 아이템 — 메인 캐리 다음 순위")
                }
                if (!t.held) append(" (아직 미완성 — 완성 후 업그레이드)")
            }
            picks.add(
                MasterworkPick(
                    rank = 0,
                    targetItemKey = t.itemKey,
                    targetItemNameKo = t.nameKo,
                    radiantItemKey = radiant.key,
                    radiantItemNameKo = radiant.nameKo,
                    unitKey = t.unitKey,
                    unitNameKo = t.unitNameKo,
                    role = t.role,
                    roleLabelKo = t.roleLabelKo,
                    score = score,
                    reasonKo = reason,
                )
            )
        }
        return picks.sortedWith(compareByDescending<MasterworkPick> { it.score }.thenBy { it.targetItemNameKo })
            .take(max)
            .mapIndexed { i, p -> p.copy(rank = i + 1) }
    }

    fun rankArtifacts(archetype: CarryArchetype, max: Int = 3): List<SpecialItemPick> {
        val c = catalog ?: return emptyList()
        return rankPicks(c.artifacts, "유물", archetype, max)
    }

    fun rankRadiants(archetype: CarryArchetype, max: Int = 3): List<SpecialItemPick> {
        val c = catalog ?: return emptyList()
        return rankPicks(c.radiants, "빛나는 아이템", archetype, max)
    }

    private fun rankPicks(
        pool: List<CatalogItem>,
        kindLabel: String,
        archetype: CarryArchetype,
        max: Int,
    ): List<SpecialItemPick> {
        return pool.map { item ->
            val score = ItemProfileWeights.fitScore(item.stats, archetype)
            SpecialItemPick(
                rank = 0,
                itemKey = item.key,
                nameKo = item.nameKo,
                kindLabelKo = kindLabel,
                targetRoleKo = archetype.labelKo,
                archetype = archetype,
                fitScore = score,
                statLineKo = item.stats.summaryKo(3),
                reasonKo = "${archetype.labelKo} 적합도 $score · ${item.stats.summaryKo(2)}",
            )
        }.sortedWith(compareByDescending<SpecialItemPick> { it.fitScore }.thenBy { it.nameKo })
            .take(max)
            .mapIndexed { i, p -> p.copy(rank = i + 1) }
    }

    companion object {
        const val DISCLAIMER_KO =
            "특수 아이템 추천은 lolchess 실데이터(아이템 능력치·조각) 기반 역할군 적합도 규칙 점수입니다. 공식 승률/픽률 통계가 아닙니다."
    }
}
