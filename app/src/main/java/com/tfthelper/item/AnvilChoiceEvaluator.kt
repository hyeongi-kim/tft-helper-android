package com.tfthelper.item

/** 모루 3~4지선다 평가 결과 종류. */
enum class AnvilVerdict {
    PICK_NOW,
    SITUATIONAL,
    CONSIDER_REROLL,
    NO_REROLL_BEST,
}

/** 선택지 한 장의 순위/적합도. */
data class AnvilChoice(
    val rank: Int,
    val itemKey: String,
    val nameKo: String,
    val kindLabelKo: String,
    val roleKo: String,
    val unitNameKo: String,
    val archetype: CarryArchetype,
    val fitScore: Int,
    /** 메인 캐리 아키타입 기준 적합도(리롤 판단의 핵심 지표). */
    val mainCarryFit: Int,
    val reasonKo: String,
)

/** 모루(유물/빛나는 아이템) 선택지 평가 + 리롤 판단. */
data class AnvilEvaluation(
    val modalTitleKo: String,
    val choices: List<AnvilChoice>,
    val verdict: AnvilVerdict,
    val verdictKo: String,
    val headlineKo: String,
    val detailKo: String,
    val rerollAdviceKo: String,
    val sourceNoteKo: String,
) {
    /** 추천 탭/배너용 한두 줄 요약. */
    fun bannerTextKo(): String {
        val top = choices.firstOrNull() ?: return ""
        val runnerUp = choices.drop(1).take(2).joinToString(" · ") { "#${it.rank} ${it.nameKo}(${it.fitScore})" }
        val tail = if (runnerUp.isNotEmpty()) " | $runnerUp" else ""
        return "🛠️ $modalTitleKo: #1 ${top.nameKo}(${top.kindLabelKo}, 적합 ${top.fitScore}) · $verdictKo$tail"
    }
}

/**
 * v3.1 모루 3~4지선다 평가기.
 *
 * - OCR/데모로 읽은 후보 이름은 **롤체지지 실데이터 유물 32종 · 빛나는 아이템 36종**의 한국어 이름과
 *   엄격 일치할 때만 채택한다(오매칭 방지). 2개 미만이면 모루 선택지가 아니라고 보고 null 을 돌려준다.
 * - 각 후보의 적합도 = 현재 1위 덱의 메인 캐리/탱커/서브 캐리 아키타입에 대한 능력치 가중 점수(0~99).
 *   공식 승률 통계가 아니다.
 * - 리롤 판단:
 *     · 최고 적합도 ≥ [HIGH_FIT] (메인 캐리/탱커) → ✅ 바로 선택 (리롤 아껴두기)
 *     · 최고 적합도 < [LOW_FIT] → 🔄 리롤 고려 (현재 덱 핵심 역할군과 어긋남)
 *     · 그 사이 → 🟡 차선 (리롤 가능하면 재시도 고려)
 */
class AnvilChoiceEvaluator(private val catalog: ItemCatalog?) {

    fun evaluate(
        offered: List<String>,
        report: ItemPriorityReport,
        rerollAvailable: Boolean = true,
    ): AnvilEvaluation? {
        val c = catalog ?: return null
        if (offered.isEmpty()) return null

        val matched = ArrayList<CatalogItem>()
        val seen = HashSet<String>()
        for (raw in offered) {
            for (part in raw.split('\n')) {
                val item = c.matchStrictSpecialItem(part.trim()) ?: continue
                if (seen.add(item.key)) matched.add(item)
            }
        }
        if (matched.size < 2) return null

        val main = report.mainCarry
        val tank = report.tank
        val subs = report.subCarries

        data class Scored(val item: CatalogItem, val fit: ItemProfileWeights.RoleFit, val mainFit: Int)

        val scored = matched.map { item ->
            val fit = ItemProfileWeights.bestRoleFit(
                item = item,
                mainCarry = main?.let { it.unitNameKo to it.archetype },
                subCarries = subs.map { it.unitNameKo to it.archetype },
                tank = tank?.let { it.unitNameKo to it.archetype },
            )
            val mainFit = main?.let { ItemProfileWeights.fitScore(item.stats, it.archetype) } ?: fit.score
            Scored(item, fit, mainFit)
        }.sortedWith(
            compareByDescending<Scored> { it.fit.score }
                .thenByDescending { it.mainFit }
                .thenBy { if (it.fit.roleKo == "메인 캐리") 0 else if (it.fit.roleKo == "탱커") 1 else 2 }
                .thenBy { it.item.nameKo }
        )

        val choices = scored.mapIndexed { i, s ->
            val unitName = when (s.fit.roleKo) {
                "메인 캐리" -> main?.unitNameKo ?: ""
                "탱커" -> tank?.unitNameKo ?: ""
                "서브 캐리" -> subs.firstOrNull { it.archetype == s.fit.archetype }?.unitNameKo ?: (subs.firstOrNull()?.unitNameKo ?: "")
                else -> ""
            }
            AnvilChoice(
                rank = i + 1,
                itemKey = s.item.key,
                nameKo = s.item.nameKo,
                kindLabelKo = s.item.kind.labelKo,
                roleKo = s.fit.roleKo,
                unitNameKo = unitName,
                archetype = s.fit.archetype,
                fitScore = s.fit.score,
                mainCarryFit = s.mainFit,
                reasonKo = "${s.fit.roleKo} ${unitName}(${s.fit.archetype.labelKo}) · ${s.fit.reasonKo}",
            )
        }

        val top = choices.first()
        val kindCounts = matched.groupingBy { it.kind }.eachCount()
        val modalTitle = when {
            kindCounts.getOrDefault(ItemKind.ARTIFACT, 0) == matched.size -> "유물 모루 선택"
            kindCounts.getOrDefault(ItemKind.RADIANT, 0) == matched.size -> "빛나는 아이템 선택"
            else -> "유물·빛나는 아이템 선택"
        }

        // 리롤 판단은 **메인 캐리 적합도**를 기준으로 한다.
        // (순수 탱커 유물만 나온 경우처럼, 탱커에는 맞아도 메인 캐리가 어긋나면 리롤 고려)
        val topMainFit = choices.maxOfOrNull { it.mainCarryFit } ?: top.mainCarryFit
        val verdict: AnvilVerdict
        val verdictKo: String
        val advice: String
        val mainArch = main?.archetype?.labelKo ?: "덱 핵심"
        val mainUnit = main?.unitNameKo ?: "메인 캐리"
        if (!rerollAvailable) {
            if (topMainFit >= HIGH_FIT) {
                verdict = AnvilVerdict.PICK_NOW
                verdictKo = "✅ 바로 선택"
                advice = "리롤 불가 · #1 ${top.nameKo} 바로 선택 추천 (메인 캐리 적합 $topMainFit)"
            } else {
                verdict = AnvilVerdict.NO_REROLL_BEST
                verdictKo = "리롤 불가 — 차선 선택"
                advice = "리롤 불가 — 남은 선택지 중 #1 ${top.nameKo} 선택 (메인 캐리 적합 $topMainFit)"
            }
        } else when {
            topMainFit >= HIGH_FIT -> {
                verdict = AnvilVerdict.PICK_NOW
                verdictKo = "✅ 바로 선택"
                advice = "리롤 아껴두기 — #1 ${top.nameKo} 바로 선택 추천 (메인 캐리 $mainUnit 적합 $topMainFit)"
            }
            topMainFit < LOW_FIT -> {
                verdict = AnvilVerdict.CONSIDER_REROLL
                verdictKo = "🔄 리롤 고려"
                advice = "제시된 선택지가 전부 $mainArch 메인 캐리($mainUnit)와 어긋납니다(최고 메인 캐리 적합 $topMainFit < 기준 $LOW_FIT) — " +
                    "리롤 가능하면 $mainArch 유물/빛나는 템 재시도 권장. 리롤 불가 시 #1 ${top.nameKo} 차선."
            }
            else -> {
                verdict = AnvilVerdict.SITUATIONAL
                verdictKo = "🟡 차선 — 리롤 고려 가능"
                advice = "메인 캐리 적합 ${topMainFit}점으로 애매합니다 — 리롤 가능하면 $mainArch 재시도, 아끼려면 #1 ${top.nameKo} 선택"
            }
        }

        val headline = "#1 ${top.nameKo} (${top.kindLabelKo}) — ${top.roleKo} ${top.unitNameKo} ${top.archetype.labelKo} 적합 ${top.fitScore} (메인 캐리 적합 $topMainFit)"
        val detail = choices.joinToString(" | ") { c2 ->
            "#${c2.rank} ${c2.nameKo}(${c2.kindLabelKo}, ${c2.fitScore}) ${c2.roleKo}"
        }
        return AnvilEvaluation(
            modalTitleKo = modalTitle,
            choices = choices,
            verdict = verdict,
            verdictKo = verdictKo,
            headlineKo = headline,
            detailKo = detail,
            rerollAdviceKo = advice,
            sourceNoteKo = SOURCE_NOTE_KO,
        )
    }

    companion object {
        /** 이 점수 이상이면 "바로 선택" 권장(능력치 가중 규칙 점수 기준). */
        const val HIGH_FIT = 50
        /** 이 점수 미만이면 "리롤 고려". */
        const val LOW_FIT = 32
        const val SOURCE_NOTE_KO =
            "후보는 lolchess.gg Set 19 itemRefs 실데이터(유물 32·빛나는 아이템 36) 한국어 이름과 엄격 일치할 때만 표시합니다. " +
                "적합도는 아이템 능력치 기반 규칙 점수이며 공식 승률 통계가 아닙니다."
    }
}
