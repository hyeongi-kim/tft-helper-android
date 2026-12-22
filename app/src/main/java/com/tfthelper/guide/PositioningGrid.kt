package com.tfthelper.guide

/**
 * v3.3: 미니 배치도 — 4줄 × 7칸.
 *
 * 줄 의미: 1행 = 앞줄(탱커) · 2행 = 근접 전사(브루저) · 3행 = 유틸/전문가 · 4행 = 뒷줄(원거리 캐리·캐스터).
 * 칸 값은 챔피언 한글 이름(빈 칸은 "").
 */
data class PositioningGrid(
    /** 4행 × 7열. index 0 = 앞줄(전방), index 3 = 뒷줄(후방). */
    val rows: List<List<String>>,
    /** 한 줄 요약: "앞줄: 에코·크산테 / 뒷줄 구석: 오로라" */
    val summaryLineKo: String,
    val labelKo: String = LABEL_KO,
) {
    /** 텍스트 테스트/디버그용 4줄 문자열. */
    fun toTextKe(): String = rows.joinToString("\n") { r ->
        r.joinToString(" | ") { it.ifBlank { "·" } }
    }

    companion object {
        const val LABEL_KO = "역할군 기반 추천 배치 (참고 — 실제 보드 상황에 맞게 조정)"
        const val ROWS = 4
        const val COLS = 7
    }
}

/**
 * v3.3: `build_guides_19_2.json` 의 역할(`role`)·`is_tank`·코스트로 미니 배치도를 만든다.
 *
 * 정직하게: 실제 lolchess 배치 슬롯 좌표 데이터는 없으므로 **역할군 기반 추천**이다.
 *  - 탱커(is_tank) → 1행(앞줄) 중앙부터
 *  - 전사(Fighter/Reaper) → 2행
 *  - 전문가(Specialist) → 3행
 *  - 캐리·캐스터(ADCarry/APCarry/ADCaster/APCaster) → 4행(뒷줄) 구석부터
 */
object PositioningGridBuilder {

    private val FRONT_ORDER = intArrayOf(2, 3, 4, 1, 5, 0, 6)
    private val BRUISER_ORDER = intArrayOf(1, 2, 4, 5, 0, 3, 6)
    private val UTIL_ORDER = intArrayOf(2, 3, 4, 1, 5, 0, 6)
    private val BACK_ORDER = intArrayOf(0, 6, 1, 5, 2, 4, 3)

    fun build(units: List<ChampionInfo>): PositioningGrid {
        val grid = Array(PositioningGrid.ROWS) { Array(PositioningGrid.COLS) { "" } }
        val buckets = Array(PositioningGrid.ROWS) { ArrayList<ChampionInfo>() }
        for (u in units) {
            buckets[rowOf(u)].add(u)
        }
        // 각 줄 안 정렬: 탱커는 고코스트 먼저(메인 탱커 중앙), 캐리는 고코스트 먼저(구석), 나머지는 코스트 내림차순
        for (r in 0 until PositioningGrid.ROWS) {
            val sorted = buckets[r].sortedWith(compareByDescending<ChampionInfo> { it.cost }.thenBy { it.nameKo })
            val colOrder = when (r) {
                0 -> FRONT_ORDER
                1 -> BRUISER_ORDER
                2 -> UTIL_ORDER
                else -> BACK_ORDER
            }
            var idx = 0
            for (u in sorted) {
                if (idx >= colOrder.size) break
                grid[r][colOrder[idx]] = u.nameKo
                idx++
            }
        }
        val rows = grid.map { it.toList() }
        val front = rows[0].filter { it.isNotBlank() }
        val mid = rows[1].filter { it.isNotBlank() }
        val back = rows[3].filter { it.isNotBlank() }
        val parts = ArrayList<String>()
        if (front.isNotEmpty()) parts.add("앞줄: " + front.take(4).joinToString("·"))
        if (mid.isNotEmpty()) parts.add("2줄: " + mid.take(3).joinToString("·"))
        if (back.isNotEmpty()) parts.add("뒷줄: " + back.take(3).joinToString("·"))
        val summary = if (parts.isEmpty()) "배치할 기물 정보가 없어요" else parts.joinToString(" / ")
        return PositioningGrid(rows = rows, summaryLineKo = summary)
    }

    fun rowOf(u: ChampionInfo): Int {
        val role = u.role.uppercase()
        return when {
            u.isTank || role.endsWith("TANK") -> 0
            role.endsWith("FIGHTER") || role.endsWith("REAPER") -> 1
            role.endsWith("SPECIALIST") -> 2
            role.endsWith("CARRY") || role.endsWith("CASTER") -> 3
            else -> if (u.damageType == "ad" && u.cost <= 2) 1 else 3
        }
    }
}
