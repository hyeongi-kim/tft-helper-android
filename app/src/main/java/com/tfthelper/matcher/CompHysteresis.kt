package com.tfthelper.matcher

/**
 * v3.2: 1위 추천 덱 전환 히스테리시스(깜빡임 방지).
 *
 * 규칙
 *  - 처음 계산된 1위 덱을 `currentTopId` 로 고정한다.
 *  - 새 프레임에서 다른 덱이 1위가 되면:
 *      · 점수 차이가 [switchLead] 이상(의미 있는 우위)이면 즉시 전환,
 *      · 그보다 작으면 **연속 [confirmFrames] 프레임** 동안 같은 도전자가 1위일 때만 전환한다.
 *  - 그 전까지는 직전 1위 덱을 목록 맨 앞으로 유지하고 rank 를 다시 매긴다.
 *  - `새 판` 또는 새 게임 시작 시 [reset] 으로 초기화한다.
 */
class CompHysteresis(
    private val switchLead: Double = DEFAULT_SWITCH_LEAD,
    private val confirmFrames: Int = DEFAULT_CONFIRM_FRAMES,
) {
    var currentTopId: String? = null
        private set

    private var challengerId: String? = null
    private var challengerStreak: Int = 0

    fun reset() {
        currentTopId = null
        challengerId = null
        challengerStreak = 0
    }

    /**
     * 새 추천 목록(점수 내림차순, 1위부터)을 받아 히스테리시스를 적용한 목록을 돌려준다.
     * 전환이 보류되면 직전 1위 덱이 맨 앞으로 온다(목록에 없으면 도전자 유지).
     */
    fun choose(recommendations: List<ScoredComp>): List<ScoredComp> {
        if (recommendations.isEmpty()) return recommendations
        val top = recommendations.first()

        val current = currentTopId
        if (current == null) {
            currentTopId = top.compId
            challengerId = null
            challengerStreak = 0
            return recommendations
        }
        if (top.compId == current) {
            challengerId = null
            challengerStreak = 0
            return recommendations
        }

        val incumbent = recommendations.firstOrNull { it.compId == current }
        if (incumbent != null && top.score - incumbent.score >= switchLead) {
            currentTopId = top.compId
            challengerId = null
            challengerStreak = 0
            return recommendations
        }

        // 도전자 연속 프레임 수 누적
        if (challengerId == top.compId) {
            challengerStreak += 1
        } else {
            challengerId = top.compId
            challengerStreak = 1
        }
        if (challengerStreak >= confirmFrames) {
            currentTopId = top.compId
            challengerId = null
            challengerStreak = 0
            return recommendations
        }

        if (incumbent == null) return recommendations // 직전 1위가 상위 목록 밖 → 도전자 표시 유지

        // 직전 1위를 맨 앞으로 고정
        val reordered = ArrayList<ScoredComp>(recommendations.size)
        reordered.add(incumbent)
        for (r in recommendations) {
            if (r.compId != incumbent.compId) reordered.add(r)
        }
        return reordered.mapIndexed { index, rec -> rec.copy(rank = index + 1) }
    }

    companion object {
        /** 즉시 전환을 허용하는 최소 점수 차이. */
        const val DEFAULT_SWITCH_LEAD = 4.0
        /** 작은 차이일 때 전환 전에 요구하는 연속 프레임 수. */
        const val DEFAULT_CONFIRM_FRAMES = 2
    }
}
