package com.tfthelper.guide

import com.tfthelper.matcher.CompDefinition

/** 상점 5칸 중 한 칸의 평가. */
data class ShopOfferEval(
    val slot: Int,
    val nameKo: String,
    val unitKey: String?,
    val cost: Int?,
    /** 0 이면 살 이유 없음(현재 덱/템홀더/해금 루트와 무관). */
    val priority: Int,
    val tagsKo: List<String>,
    val ownedAlready: Boolean,
    val reasonKo: String,
)

/** v3.2 상점 5칸 구매 가이드 결과. */
data class ShopPickPlan(
    val offers: List<ShopOfferEval>,
    val buyNamesKo: List<String>,
    /** 접힌 알약용 1줄: "🛒 집기: 올라프·케넨" 또는 "🛒 패스". */
    val lineKo: String,
    /** 펼친 추천 탭용 상세. */
    val detailKo: String,
)

/**
 * v3.2 상점 5칸 이름 매칭 → "뭘 집을지" 가이드.
 *
 * - 입력은 `shop_cards` ROI OCR 로 **엄격 매칭된** Set 19 챔피언 한글 이름(슬롯 순서).
 * - 평가 기준(규칙 기반, 공식 승률 통계 아님):
 *     · 현재 1위 덱의 핵심 기물(+100) / 목표 덱 궁합 기물(+40)
 *     · TransitionAdvisor 최종 캐리(+90) / 템홀더 후보(+70)
 *     · UnlockBridgeAdvisor 해금 징검다리 기물(+60)
 * - 합산 점수가 0이면 "패스".
 */
class ShopPickAdvisor(private val guide: BuildGuide?) {

    fun evaluate(
        shopOffers: List<String>,
        comp: CompDefinition?,
        transition: TransitionReport? = null,
        unlock: UnlockBridgeReport? = null,
        ownedUnits: List<String> = emptyList(),
    ): ShopPickPlan? {
        val g = guide ?: return null
        if (shopOffers.isEmpty()) return null
        val nameIndex = g.championNameIndex()
        val byNorm = HashMap<String, String>()
        for ((norm, key) in nameIndex) {
            if (norm.length >= 2) byNorm.putIfAbsent(norm, key)
        }

        val ownedKeys = HashSet<String>()
        for (raw in ownedUnits) resolveKey(g, raw, byNorm)?.let { ownedKeys.add(it) }

        val targetKeys = HashSet<String>()
        val holderKeys = HashSet<String>()
        transition?.plans?.forEach { p ->
            targetKeys.add(p.targetUnitKey)
            p.holder?.let { holderKeys.add(it.unitKey) }
            p.alternatives.forEach { holderKeys.add(it.unitKey) }
        }
        val bridgeKeys = HashSet<String>()
        unlock?.entries?.forEach { e -> e.bridgeUnits.forEach { bridgeKeys.add(it.unitKey) } }

        val compCore = comp?.coreUnits?.toSet() ?: emptySet()
        val compAll = comp?.allUnits?.toSet() ?: emptySet()

        val evals = ArrayList<ShopOfferEval>(shopOffers.size)
        shopOffers.forEachIndexed { i, raw ->
            val key = resolveKey(g, raw, byNorm) ?: return@forEachIndexed
            val ch = g.champion(key) ?: return@forEachIndexed
            val tags = ArrayList<String>()
            var priority = 0
            if (key in compCore) {
                priority += 100
                tags.add("핵심 기물")
            } else if (key in compAll) {
                priority += 40
                tags.add("목표 덱 궁합")
            }
            if (key in targetKeys) {
                priority += 90
                tags.add("최종 캐리")
            }
            if (key in holderKeys) {
                priority += 70
                tags.add("템홀더 추천")
            }
            if (key in bridgeKeys) {
                priority += 60
                tags.add("해금 징검다리")
            }
            val owned = key in ownedKeys
            if (owned) tags.add("이미 보유")
            evals.add(
                ShopOfferEval(
                    slot = i + 1,
                    nameKo = ch.nameKo,
                    unitKey = key,
                    cost = ch.cost,
                    priority = priority,
                    tagsKo = tags,
                    ownedAlready = owned,
                    reasonKo = if (tags.isEmpty()) "지금 1위 덱·템홀더·해금 루트와 무관" else tags.joinToString(" · "),
                )
            )
        }
        if (evals.isEmpty()) return null

        val buys = evals.filter { it.priority > 0 }
            .sortedWith(compareByDescending<ShopOfferEval> { it.priority }.thenBy { it.slot })
        val line = if (buys.isEmpty()) "🛒 패스" else "🛒 집기: " + buys.joinToString("·") { it.nameKo }

        val detailSb = StringBuilder()
        detailSb.append(line)
        for (e in evals) {
            val mark = if (e.priority > 0) "✅" else "➖"
            val cost = e.cost?.let { " (${it}코)" } ?: ""
            detailSb.append("\n").append("$mark 슬롯${e.slot} ${e.nameKo}$cost — ${e.reasonKo}")
        }
        if (buys.isEmpty()) detailSb.append("\n· 상점 5칸 모두 현재 덱과 무관 → 골드 아끼고 패스")
        return ShopPickPlan(
            offers = evals,
            buyNamesKo = buys.map { it.nameKo },
            lineKo = line,
            detailKo = detailSb.toString(),
        )
    }

    private fun resolveKey(g: BuildGuide, raw: String, byNorm: Map<String, String>): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        if (g.champion(t) != null) return t
        val norm = BuildGuide.normalize(t)
        if (norm.isEmpty()) return null
        byNorm[norm]?.let { return it }
        // "타릭 1" 처럼 OCR 꼬리표(1자)가 붙은 경우 허용
        for ((name, key) in byNorm) {
            if (name.length >= 2 && norm.startsWith(name) && norm.length - name.length <= 1) return key
        }
        return null
    }
}
