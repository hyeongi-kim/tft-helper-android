package com.tfthelper.augment

import java.util.Locale

/** v3.3: DB(`augments_19_2.json`)에 없는 증강을 카드 본문(OCR 효과문)으로 분류한 종류. */
enum class AugmentFallbackKind { CHAMPION_SPECIFIC, ECON, COMBAT, ITEM, UNKNOWN }

/**
 * v3.3: DB 미등록 증강의 **[추정] 차선 추천** 결과.
 *
 * 편집자 티어(S/A/B/C) 는 절대 지어내지 않는다. 카드에 적힌 효과문만 읽어
 * "전용/운영/전투/아이템" 계열로 나누고, 목표 덱과 맞는지에 따라 집기/킵/리롤을 제안한다.
 */
data class AugmentFallbackVerdict(
    val kind: AugmentFallbackKind,
    val championNameKo: String?,
    val action: AugmentAction,
    val conclusionKo: String,
    val reasonKo: String,
    val effectSummaryKo: String,
)

/** v3.3: DB 미등록 증강의 [추정] 판단에 필요한 현재 목표 덱 문맥. */
class AugmentFallbackContext(
    val compUnitNamesKo: Set<String> = emptySet(),
    val compTraitNamesKo: Set<String> = emptySet(),
    val championTraitsByNameKo: (String) -> List<String> = { emptyList() },
    /** 가이드에 실재하는 챔피언 한글 이름 — 있으면 전용 증강 후보를 이 목록으로 검증한다. */
    val knownChampionNamesKo: Set<String> = emptySet(),
)

/**
 * v3.3 fallback 증강 평가기 (순수 Kotlin · JVM 테스트 가능).
 *
 * 규칙 (사용자 요청: "DB에 없어도 최선은 아니어도 차선은 추천해줄 수 있는 거잖아"):
 *  1. **전용 증강** — `"<챔피언>을/를 획득"` · `"가장 강한 아군 <챔피언>"` → 그 챔피언이 목표 덱에 있거나
 *     목표 덱 기물과 특성을 공유하면 `🟡 차선/전용 픽`, 아니면 `🔄 리롤 고려`.
 *  2. **경제/운영** — 골드 · 이자 · 경험치 · 새로고침 · 리롤 → `🟡 운영 증강` (아키타입에 맞춰 문구).
 *  3. **전투/방어** — 방어력 · 마법 저항력 · 체력 · 공격력 · 주문력 · 공격 속도 · 피해량 · 보호막 → `🟡 전투 차선`.
 *  4. **아이템/유물/상징** — 유물 · 빛나는 · 상징 · 완성 아이템 · 재조합기 → `🟡 템/상징 차선`.
 *  5. 그 밖 → `🟡 효과 직접 확인`.
 *
 * 모든 문구에는 `[추정]` 표시가 붙고, 티어(S/A/B/C)는 매기지 않는다.
 */
object AugmentFallbackEvaluator {

    private val CHAMPION_OBTAIN_RE = Regex("([가-힣]{2,6})\\s*(?:을|를)\\s*획득")
    private val STRONGEST_ALLY_RE = Regex("가장\\s*강한\\s*아군\\s*([가-힣]{2,6})")
    private val CHAMPION_SUBJECT_RE = Regex("([가-힣]{2,6})(?:이|가)\\s*(?:공격력|주문력|방어력|마법|전투를\\s*시작|합류)")

    private val ECON_KEYWORDS = listOf("골드", "이자", "경험치", "새로고침", "리롤", "레벨업")
    private val REROLL_KEYWORDS = listOf("새로고침", "리롤")
    private val COMBAT_KEYWORDS = listOf("방어력", "마법 저항력", "체력", "공격력", "주문력", "공격 속도", "피해량", "보호막", "치명타", "흡혈")
    private val ITEM_KEYWORDS = listOf("유물", "빛나는", "상징", "완성 아이템", "조합 아이템", "재조합기", "조합", "아이템")

    fun evaluate(
        title: String?,
        effectText: String,
        activeCompUnitNamesKo: Set<String> = emptySet(),
        activeCompTraitNamesKo: Set<String> = emptySet(),
        championTraitsByNameKo: (String) -> List<String> = { emptyList() },
        archetype: String? = null,
        knownChampionNamesKo: Set<String> = emptySet(),
    ): AugmentFallbackVerdict {
        val text = effectText.ifBlank { title.orEmpty() }
        val summary = summarize(text, 46)

        // 1) 특정 챔피언 전용 증강 — 챔피언 목록이 있으면 실재 이름인지 확인("골드를 획득" 같은 문구 오판 방지)
        val champ = findChampionName(text)?.takeIf { knownChampionNamesKo.isEmpty() || it in knownChampionNamesKo }
        if (champ != null) {
            val inComp = activeCompUnitNamesKo.any { it == champ }
            val champTraits = championTraitsByNameKo(champ)
            val shared = champTraits.filter { it in activeCompTraitNamesKo }
            if (inComp || shared.isNotEmpty()) {
                val why = if (inComp) "목표 덱 기물" else "목표 덱과 특성 공유(${shared.joinToString("/")})"
                return AugmentFallbackVerdict(
                    kind = AugmentFallbackKind.CHAMPION_SPECIFIC,
                    championNameKo = champ,
                    action = AugmentAction.HOLD,
                    conclusionKo = "🟡 차선/전용 픽 [추정] — ${champ} 쓰는 덱이라 시너지 있음",
                    reasonKo = "[추정] ${champ} 전용 증강 · $why — 전용 카드라 아껴두는 차선",
                    effectSummaryKo = summary,
                )
            }
            return AugmentFallbackVerdict(
                kind = AugmentFallbackKind.CHAMPION_SPECIFIC,
                championNameKo = champ,
                action = AugmentAction.REROLL,
                conclusionKo = "🔄 리롤 고려 [추정] — 내 목표 덱과 다른 전용 증강(${champ})",
                reasonKo = "[추정] ${champ} 전용 증강 · 목표 덱에 ${champ} 없음·특성 공유 없음",
                effectSummaryKo = summary,
            )
        }

        // 2) 경제/운영 — 아키타입에 맞춰 문구를 고른다
        if (ECON_KEYWORDS.any { it in text }) {
            val isRerollType = REROLL_KEYWORDS.any { it in text }
            val arch = archetype?.lowercase(Locale.ROOT).orEmpty()
            val fitKo = when {
                isRerollType && (arch == "slowroll" || arch == "hyperroll") -> "리롤 덱이라 궁합 좋음"
                isRerollType -> "리롤 보강용 운영 차선"
                arch == "fast8" -> "렙업·골드 보강용 — 패스트8 운영에 좋음"
                else -> "렙업·골드 보강용 운영 차선"
            }
            return AugmentFallbackVerdict(
                kind = AugmentFallbackKind.ECON,
                championNameKo = null,
                action = AugmentAction.HOLD,
                conclusionKo = "🟡 차선 [추정] 운영 증강 — $fitKo",
                reasonKo = "[추정] 효과문에 골드·경험치·새로고침 계열 표현 — $fitKo",
                effectSummaryKo = summary,
            )
        }

        // 3) 전투/방어
        if (COMBAT_KEYWORDS.any { it in text }) {
            return AugmentFallbackVerdict(
                kind = AugmentFallbackKind.COMBAT,
                championNameKo = null,
                action = AugmentAction.HOLD,
                conclusionKo = "🟡 차선 [추정] 전투력 무난 상승 — 덱 상관없이 쓸만함",
                reasonKo = "[추정] 효과문에 방어력·체력·공격력 등 전투 스탯 상승 표현",
                effectSummaryKo = summary,
            )
        }

        // 4) 아이템/유물/상징
        if (ITEM_KEYWORDS.any { it in text }) {
            return AugmentFallbackVerdict(
                kind = AugmentFallbackKind.ITEM,
                championNameKo = null,
                action = AugmentAction.HOLD,
                conclusionKo = "🟡 차선 [추정] 템/상징 보강 — 덱 유연성 높음",
                reasonKo = "[추정] 효과문에 유물·상징·아이템 보강 표현",
                effectSummaryKo = summary,
            )
        }

        // 5) 판단 보류
        return AugmentFallbackVerdict(
            kind = AugmentFallbackKind.UNKNOWN,
            championNameKo = null,
            action = AugmentAction.HOLD,
            conclusionKo = "🟡 차선 [추정] 카드 효과를 직접 보고 리롤 판단",
            reasonKo = "[추정] 효과문에서 익숙한 계열(전투·운영·아이템·전용)을 찾지 못함",
            effectSummaryKo = summary,
        )
    }

    /** 효과문에서 전용 챔피언 이름을 찾는다. */
    fun findChampionName(text: String): String? {
        if (text.isBlank()) return null
        CHAMPION_OBTAIN_RE.find(text)?.let { m ->
            val name = m.groupValues[1]
            if (name.isNotBlank() && !NON_CHAMPION_WORDS.contains(name)) return name
        }
        STRONGEST_ALLY_RE.find(text)?.let { m ->
            val name = m.groupValues[1]
            if (name.isNotBlank() && !NON_CHAMPION_WORDS.contains(name)) return name
        }
        CHAMPION_SUBJECT_RE.find(text)?.let { m ->
            val name = m.groupValues[1]
            if (name.isNotBlank() && !NON_CHAMPION_WORDS.contains(name)) return name
        }
        return null
    }

    private val NON_CHAMPION_WORDS = setOf(
        "아군", "적군", "상대", "플레이어", "챔피언", "기물", "전체", "모든", "자신", "팀원", "상징",
        "골드", "경험치", "경험", "아이템", "유물", "보상", "효과", "확률", "기회", "카드", "선택",
        "체력", "공격력", "주문력", "방어력", "마나", "전투", "라운드", "스테이지", "레벨", "강화",
    )

    /** 긴 OCR 효과문을 단어 경계에서 max 자 이하로 줄인다(중간 잘림 없음). */
    fun summarize(text: String, max: Int = 46): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return ""
        if (clean.length <= max) return clean
        val cut = clean.take(max + 1)
        val lastSpace = cut.lastIndexOf(' ')
        val end = if (lastSpace >= max * 6 / 10) lastSpace else max
        return clean.take(end).trimEnd('.', ',', '·', ' ') + "…"
    }
}
