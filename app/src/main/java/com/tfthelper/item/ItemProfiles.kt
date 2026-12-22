package com.tfthelper.item

import com.tfthelper.guide.ChampionInfo
import java.util.Locale
import kotlin.math.max

/**
 * 캐리/탱커 아이템 프로필(아키타입). 규칙 기반 추정이며 Riot 공식 통계가 아니다.
 */
enum class CarryArchetype(val labelKo: String, val shortKo: String) {
    AD_AS("물리/공속 캐리", "물리"),
    AP_MANA("마법/마나 캐리", "마법"),
    BRUISER_FIGHTER("전사/브루저", "전사"),
    TANK("탱커", "탱커"),
}

/**
 * [ItemStats.normalized] 와 같은 11차원 벡터(ad, ap, as, crit, health, armor, mr, mana, omnivamp, dmgAmp, dr)에
 * 대한 아키타입별 가중치. 역할군 적합도(0~99) 산정에 쓴다.
 */
object ItemProfileWeights {

    private val AD_AS = doubleArrayOf(1.0, 0.25, 0.9, 0.9, 0.15, 0.10, 0.10, 0.35, 0.40, 1.00, 0.10)
    private val AP_MANA = doubleArrayOf(0.25, 1.0, 0.45, 0.5, 0.20, 0.10, 0.10, 0.95, 0.35, 0.95, 0.10)
    private val BRUISER = doubleArrayOf(0.70, 0.6, 0.60, 0.45, 0.85, 0.55, 0.55, 0.40, 0.95, 0.60, 0.50)
    private val TANK = doubleArrayOf(0.10, 0.15, 0.15, 0.10, 1.00, 1.00, 1.00, 0.45, 0.60, 0.10, 1.00)

    fun weights(archetype: CarryArchetype): DoubleArray = when (archetype) {
        CarryArchetype.AD_AS -> AD_AS
        CarryArchetype.AP_MANA -> AP_MANA
        CarryArchetype.BRUISER_FIGHTER -> BRUISER
        CarryArchetype.TANK -> TANK
    }

    /** 정규화 능력치 벡터와 가중치의 내적(원점수). */
    fun rawFit(stats: ItemStats, archetype: CarryArchetype): Double {
        val n = stats.normalized()
        val w = weights(archetype)
        var acc = 0.0
        for (i in n.indices) acc += n[i] * w[i]
        return acc
    }

    /** 0~99 적합도 점수 (포화 곡선: raw 2.5 → 56, raw 4.4 → 69, raw 7.7 → 79). */
    fun fitScore(stats: ItemStats, archetype: CarryArchetype): Int =
        ItemCatalog.approximateScore100(rawFit(stats, archetype))

    /** 물리/마법/탱커 성향 요약값 (아이템 통계만으로 프로필 추정용). */
    fun damageRaw(stats: ItemStats, archetype: CarryArchetype): Double = rawFit(stats, archetype)

    /**
     * 아이템 실데이터로 캐리 아키타입을 추정한다.
     *  1) 챔피언이 탱커(isTank)면 TANK
     *  2) 아이템 능력치(물리/마법/탱커) + 챔피언 역할군/피해 유형을 함께 본다
     *  3) 정보가 부족하면 역할군 문자열로 폴백
     */
    fun inferArchetype(champion: ChampionInfo?, stats: ItemStats?): CarryArchetype {
        if (champion?.isTank == true) return CarryArchetype.TANK
        val s = stats ?: ItemStats()
        val role = champion?.role?.lowercase(Locale.ROOT) ?: ""
        val isFighter = role.endsWith("fighter")
        val damageType = champion?.damageType?.lowercase(Locale.ROOT) ?: ""

        if (s.isEmpty) {
            // 아이템 정보가 없으면 챔피언 역할군/피해 유형으로만 추정
            return when {
                isFighter -> CarryArchetype.BRUISER_FIGHTER
                damageType == "ad" -> CarryArchetype.AD_AS
                damageType == "ap" -> CarryArchetype.AP_MANA
                else -> CarryArchetype.AD_AS
            }
        }
        val ad = rawFit(s, CarryArchetype.AD_AS)
        val ap = rawFit(s, CarryArchetype.AP_MANA)
        val tank = rawFit(s, CarryArchetype.TANK)
        val bruiser = rawFit(s, CarryArchetype.BRUISER_FIGHTER)

        // 아이템이 순수 생존 계열로 압도적이면 탱커
        if (tank > max(ad, ap) * 1.35 && !isFighter) return CarryArchetype.TANK
        // 전사/브루저: 역할군이 Fighter 이거나 아이템이 브루저 가중치에서 가장 높고 딜 아이템도 있는 경우
        if (isFighter && tank >= max(ad, ap) * 0.72) return CarryArchetype.BRUISER_FIGHTER
        if (bruiser > max(ad, ap) * 1.15 && tank >= max(ad, ap) * 0.62) return CarryArchetype.BRUISER_FIGHTER
        if (ad >= ap * 1.08) {
            if (isFighter && tank >= ad * 0.55) return CarryArchetype.BRUISER_FIGHTER
            return CarryArchetype.AD_AS
        }
        if (ap > ad * 1.08) {
            if (isFighter && tank >= ap * 0.55) return CarryArchetype.BRUISER_FIGHTER
            return CarryArchetype.AP_MANA
        }
        // 근소하게 비슷하면 챔피언 피해 유형/역할군으로 보정
        return when {
            damageType == "ad" -> if (isFighter) CarryArchetype.BRUISER_FIGHTER else CarryArchetype.AD_AS
            damageType == "ap" -> if (isFighter) CarryArchetype.BRUISER_FIGHTER else CarryArchetype.AP_MANA
            isFighter -> CarryArchetype.BRUISER_FIGHTER
            tank > max(ad, ap) -> CarryArchetype.TANK
            ap > ad -> CarryArchetype.AP_MANA
            else -> CarryArchetype.AD_AS
        }
    }

    /** 한 줄 이유: "물리/공속 캐리 · 주문력 +60% · 공격력 +30%" 처럼. */
    fun fitReason(item: CatalogItem, archetype: CarryArchetype): String {
        val score = fitScore(item.stats, archetype)
        val grade = when {
            score >= 60 -> "매우 잘 맞음"
            score >= 45 -> "잘 맞음"
            score >= 35 -> "무난"
            score >= 22 -> "약한 적합"
            else -> "어긋남"
        }
        return "적합도 $score($grade) · ${item.stats.summaryKo(2)}"
    }

    data class RoleFit(
        val roleKo: String,
        val archetype: CarryArchetype,
        val score: Int,
        val reasonKo: String,
    )

    /**
     * 유물/빛나는 아이템 하나가 현재 덱의 메인 캐리·서브 캐리·탱커 중 어디에 가장 맞는지 평가한다.
     * 메인 캐리/탱커에 조금 더 가산(각 1.0 / 0.92), 서브 캐리는 0.85.
     */
    fun bestRoleFit(
        item: CatalogItem,
        mainCarry: Pair<String, CarryArchetype>?,
        subCarries: List<Pair<String, CarryArchetype>>,
        tank: Pair<String, CarryArchetype>?,
    ): RoleFit {
        data class Cand(val roleKo: String, val unitName: String, val arch: CarryArchetype, val score: Int)
        val list = ArrayList<Cand>()
        mainCarry?.let { list.add(Cand("메인 캐리", it.first, it.second, fitScore(item.stats, it.second))) }
        tank?.let { list.add(Cand("탱커", it.first, it.second, (fitScore(item.stats, it.second) * 0.78).toInt().coerceAtLeast(0))) }
        for (sub in subCarries) {
            list.add(Cand("서브 캐리", sub.first, sub.second, (fitScore(item.stats, sub.second) * 0.80).toInt().coerceAtLeast(0)))
        }
        if (list.isEmpty()) {
            return RoleFit("덱 프로필 없음", CarryArchetype.AD_AS, fitScore(item.stats, CarryArchetype.AD_AS), "프로필 정보 없음")
        }
        val best = list.sortedWith(
            compareByDescending<Cand> { it.score }.thenBy { if (it.roleKo == "메인 캐리") 0 else if (it.roleKo == "탱커") 1 else 2 }
        ).first()
        val reason = "적합도 ${best.score}(${fitGrade(best.score)}) · ${item.stats.summaryKo(2)}"
        return RoleFit(best.roleKo, best.arch, best.score, reason)
    }

    private fun fitGrade(score: Int): String = when {
        score >= 60 -> "매우 잘 맞음"
        score >= 45 -> "잘 맞음"
        score >= 35 -> "무난"
        score >= 22 -> "약한 적합"
        else -> "어긋남"
    }
}
