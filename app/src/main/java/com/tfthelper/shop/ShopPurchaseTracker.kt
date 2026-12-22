package com.tfthelper.shop

/**
 * v3.4: 상점 빈 칸 구매 추적 + 판매 감지 (순수 로직 · JVM 테스트 가능).
 *
 * ## 구매 추적 (conservative)
 *  - 직전 프레임의 상점 5칸(`shopSlots`, index 0..4, null = 빈 칸/미인식)을 기억한다.
 *  - 상점이 계속 열려 있고 **정확히 슬롯 k 하나가 사라졌고**(빈 칸) 다른 칸이 새 기물로 바뀌지 않았으며,
 *    골드가 그 기물 코스트만큼(±1) 떨어졌을 때만 구매 1건으로 기록한다.
 *  - **리롤**(여러 칸이 새 이름으로 바뀜)은 스냅샷만 초기화하고 구매로 기록하지 않는다.
 *  - 레벨업(경험치 구매, 4골드)처럼 슬롯이 그대로인 골드 감소는 구매가 아니다.
 *
 * ## 판매 감지 (conservative)
 *  - 마지막으로 탭한 기물(`tappedUnit`)을 기억한다.
 *  - 하단 판매 안내 `N골드`(`sellGoldCue`)가 보인 뒤, 다음 프레임에서 골드가 정확히 N 만큼 증가하면
 *    그 기물 1장을 판매한 것으로 본다. (이자·전리품 골드와 겹칠 수 있어 cue→증가가 연속될 때만)
 *  - 아무 cue 없이 골드만 오르는 경우는 절대 판매로 보지 않는다.
 */
class ShopPurchaseTracker(
    private val sellTtlMs: Long = DEFAULT_SELL_TTL_MS,
) {

    data class Observation(
        /** 상점 5칸 (index 0..4, null = 빈 칸). 비어 있으면 상점이 닫힌/게이트 실패 프레임. */
        val shopSlots: List<String?> = emptyList(),
        val gold: Int? = null,
        /** 하단 판매 안내 `N골드` OCR 값 (판매 모드가 아닐 때 null). */
        val sellGoldCue: Int? = null,
        /** 이번 프레임 기물 정보창에서 읽은 이름(탭한 기물). */
        val tappedUnit: String? = null,
        val nowMs: Long = 0L,
    )

    data class Outcome(
        val purchases: List<String> = emptyList(),
        val soldUnit: String? = null,
        val rerollDetected: Boolean = false,
        /** 구매 판정에 쓰인 골드 감소量 (진단용, 없으면 null). */
        val goldDrop: Int? = null,
    )

    private data class PendingSell(val unit: String, val gold: Int, val atMs: Long)

    private var prevSlots: List<String?> = emptyList()
    private var prevGold: Int? = null
    private var prevShopOpen: Boolean = false
    private var lastTappedUnit: String? = null
    private var pendingSell: PendingSell? = null

    fun reset() {
        prevSlots = emptyList()
        prevGold = null
        prevShopOpen = false
        lastTappedUnit = null
        pendingSell = null
    }

    fun lastTapped(): String? = lastTappedUnit

    fun observe(obs: Observation, costOf: (String) -> Int): Outcome {
        if (obs.tappedUnit != null && obs.tappedUnit.isNotBlank()) lastTappedUnit = obs.tappedUnit

        val purchases = ArrayList<String>()
        var soldUnit: String? = null
        var rerollDetected = false
        var goldDrop: Int? = null

        // ---- 판매: 직전에 본 판매 cue 가 있고, 이번 프레임 골드가 정확히 그 값만큼 올랐을 때 ----
        val pending = pendingSell
        if (pending != null) {
            val prevG = prevGold
            val curG = obs.gold
            if (prevG != null && curG != null && curG - prevG == pending.gold) {
                soldUnit = pending.unit
                pendingSell = null
            } else if (obs.nowMs - pending.atMs > sellTtlMs) {
                pendingSell = null
            }
        }
        // 이번 프레임에 판매 cue 가 새로 보이면 다음 프레임을 기다린다
        if (obs.sellGoldCue != null && obs.sellGoldCue > 0) {
            val unit = lastTappedUnit
            if (unit != null) pendingSell = PendingSell(unit, obs.sellGoldCue, obs.nowMs)
        }

        // ---- 상점 구매 ----
        val slots = normalizeSlots(obs.shopSlots)
        if (slots.isEmpty()) {
            // 상점이 닫혔거나 게이트 실패 → 스냅샷 폐기 (구매 판정 없음)
            prevShopOpen = false
            prevSlots = emptyList()
            if (obs.gold != null) prevGold = obs.gold
            return Outcome(purchases, soldUnit, rerollDetected = false, goldDrop = null)
        }

        if (prevShopOpen && prevSlots.size == SLOT_COUNT) {
            var changedNew = 0
            var appeared = 0
            val disappeared = ArrayList<Int>()
            for (k in 0 until SLOT_COUNT) {
                val before = prevSlots[k]
                val now = slots[k]
                when {
                    before != null && now != null && before != now -> changedNew++
                    before == null && now != null -> appeared++
                    before != null && now == null -> disappeared.add(k)
                }
            }
            if (changedNew + appeared >= 2) {
                // 리롤: 스냅샷만 새로 잡고 구매 기록 없음
                rerollDetected = true
            } else if (disappeared.isNotEmpty() && changedNew == 0 && appeared == 0) {
                val prevG = prevGold
                val curG = obs.gold
                if (prevG != null && curG != null) {
                    val drop = prevG - curG
                    goldDrop = drop
                    if (disappeared.size == 1) {
                        val unit = prevSlots[disappeared[0]]
                        val cost = unit?.let { costOf(it) } ?: 0
                        if (unit != null && cost > 0 && kotlin.math.abs(drop - cost) <= 1) {
                            purchases.add(unit)
                        }
                    } else {
                        val units = disappeared.mapNotNull { prevSlots[it] }
                        if (units.size == disappeared.size) {
                            val costs = units.map { costOf(it) }
                            if (costs.all { it > 0 } && kotlin.math.abs(drop - costs.sum()) <= 1) {
                                purchases.addAll(units)
                            }
                        }
                    }
                }
            }
        }

        prevSlots = slots
        prevShopOpen = true
        if (obs.gold != null) prevGold = obs.gold

        return Outcome(purchases = purchases, soldUnit = soldUnit, rerollDetected = rerollDetected, goldDrop = goldDrop)
    }

    /** 5칸으로 정규화(모자라면 null 로 채움). 비어 있으면 빈 목록(= 상점 닫힘). */
    private fun normalizeSlots(raw: List<String?>): List<String?> {
        if (raw.isEmpty()) return emptyList()
        return (0 until SLOT_COUNT).map { i -> raw.getOrNull(i)?.takeIf { it.isNotBlank() } }
    }

    companion object {
        const val SLOT_COUNT = 5
        const val DEFAULT_SELL_TTL_MS = 5_000L
    }
}

/** v3.4: 보유 장수 → 성급(보수적 기준) + 짧은 표시. */
object UnitCopyStars {
    /** 1~2장 = 1★, 3~8장 = 2★, 9장 이상 = 3★ (TFT 실제 합성 규칙). */
    fun starOf(count: Int): Int = when {
        count <= 0 -> 0
        count <= 2 -> 1
        count <= 8 -> 2
        else -> 3
    }

    /** 예: 1장 "올라프" · 2장 "룰루×2" · 3장 "올라프 2★" */
    fun badgeKo(nameKo: String, count: Int): String = when {
        count <= 1 -> nameKo
        count <= 2 -> "$nameKo×$count"
        else -> "$nameKo ${starOf(count)}★"
    }

    /** 다음 성급까지 남은 장수(3★ 완성 이후면 null). */
    fun copiesToNextStar(count: Int): Int? = when {
        count <= 0 -> null
        count < 3 -> 3 - count
        count < 9 -> 9 - count
        else -> null
    }
}
