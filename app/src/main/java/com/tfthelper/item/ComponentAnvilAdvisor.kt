package com.tfthelper.item

/**
 * 조각 모루 4지선다(예: 거인의 허리띠 / 연습용 장갑 / 쇠사슬 조끼 / 곡궁) 선택지 1개.
 */
data class ComponentChoice(
    val rank: Int,
    val nameKo: String,
    val componentKey: String?,
    /** ItemPriorityAdvisor.componentRanks 의 부족 수요(현재 덱 목표 아이템 기준). */
    val demand: Double,
    val forItemsKo: List<String>,
    val reasonKo: String,
)

/** v3.2 조각 모루 4지선다 평가 결과. */
data class ComponentAnvilPlan(
    val modalTitleKo: String,
    val choices: List<ComponentChoice>,
    val pickNameKo: String?,
    val headlineKo: String,
    /** 접힌 알약용 1줄: "🧰 집기: 거인의 허리띠". */
    val lineKo: String,
    val sourceNoteKo: String,
)

/**
 * v3.2 조각(컴포넌트) 모루 4지선다 평가기.
 *
 * - 후보는 Set 19 실제 조각 10종(`item_catalog_19_2.json` components) 한국어 이름과 **엄격 일치**할 때만 채택.
 * - 현재 1위 덱의 [ItemPriorityReport.componentRanks] (목표 아이템을 분해해 보유분을 뺀 부족 조각 수요)와
 *   대조해 수요가 가장 큰 조각을 #1 로 고른다. 수요가 없으면 제시 순서를 유지하며 "부족 수요 없음"으로 표시.
 *   공식 승률 통계 아니다.
 */
class ComponentAnvilAdvisor(private val catalog: ItemCatalog?) {

    fun evaluate(
        offered: List<String>,
        report: ItemPriorityReport?,
        docTitleKo: String = "조각 모루 4지선다",
    ): ComponentAnvilPlan? {
        val c = catalog ?: return null
        if (offered.isEmpty()) return null
        val matched = ArrayList<CatalogItem>()
        val seen = HashSet<String>()
        for (raw in offered) {
            for (part in raw.split('\n')) {
                val item = matchStrictComponent(c, part.trim()) ?: continue
                if (seen.add(item.key)) matched.add(item)
            }
        }
        if (matched.size < 2) return null

        val ranks = report?.componentRanks ?: emptyList()
        data class Scored(val item: CatalogItem, val rank: ComponentRank?)

        val scored = matched.map { item ->
            val norm = ItemCatalog.normalize(item.nameKo)
            val rank = ranks.firstOrNull {
                ItemCatalog.normalize(it.nameKo) == norm || ItemCatalog.normalize(it.shortNameKo) == norm
            }
            Scored(item, rank)
        }.sortedWith(
            compareByDescending<Scored> { it.rank?.demand ?: -1.0 }
                .thenBy { matched.indexOf(it.item) }
        )

        val choices = scored.mapIndexed { i, s ->
            val r = s.rank
            ComponentChoice(
                rank = i + 1,
                nameKo = s.item.nameKo,
                componentKey = r?.componentKey ?: s.item.key,
                demand = r?.demand ?: 0.0,
                forItemsKo = r?.forItemsKo ?: emptyList(),
                reasonKo = if (r != null && r.forItemsKo.isNotEmpty()) {
                    "부족 수요 ${fmt(r.demand)} · ${r.forItemsKo.joinToString("/")}"
                } else {
                    "현재 덱 목표 아이템에 부족 수요 없음"
                },
            )
        }
        val pick = choices.first()
        val headline = "#1 ${pick.nameKo} — ${pick.reasonKo}"
        val line = "🧰 집기: ${pick.nameKo}"
        return ComponentAnvilPlan(
            modalTitleKo = docTitleKo,
            choices = choices,
            pickNameKo = pick.nameKo,
            headlineKo = headline,
            lineKo = line,
            sourceNoteKo = "조각 이름은 Set 19 실데이터 조각 10종과 엄격 일치 · 순위는 현재 덱 부족 조각 수요(규칙 계산) 기준",
        )
    }

    private fun matchStrictComponent(catalog: ItemCatalog, raw: String): CatalogItem? {
        val n = ItemCatalog.normalize(raw)
        if (n.length < 2) return null
        var exact: CatalogItem? = null
        var prefixBest: CatalogItem? = null
        var prefixLen = 0
        for (item in catalog.components) {
            val name = ItemCatalog.normalize(item.nameKo)
            if (name.length < 2) continue
            if (n == name) exact = item
            if (n.startsWith(name) && n.length - name.length <= 1 && name.length > prefixLen) {
                prefixBest = item
                prefixLen = name.length
            }
        }
        return exact ?: prefixBest
    }

    private fun fmt(v: Double): String =
        if (v == Math.floor(v)) v.toInt().toString() else String.format(java.util.Locale.US, "%.1f", v)
}
