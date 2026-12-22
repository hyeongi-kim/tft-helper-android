package com.tfthelper.vision

/**
 * v3.4: 골드 OCR 오독 보정.
 *
 * 실기기 65287/65291: 우하단 골드 원에 동전 주머니 아이콘과 숫자 `7` 이 나란히 있는데
 * ML Kit 이 주머니 아이콘을 `9` 로 읽어 **`97`** 로 읽었다(실제 골드 7).
 *  - ROI 를 숫자 영역만 남기도록 좁혀 1차 방어한다(`roi_profile_2048x945.json` 의 gold_value).
 *  - 그래도 들어온 값에 대해 2차 방어: 직전 골드와 비교해 **앞에 9가 붙은 불가능한 점프**
 *    (예: 7 → 97, 26 → 926) 는 직전 값을 유지한다.
 *  - 라운드 보상·판매로 인한 정상 증가(예: 7 → 27, 7 → 12)는 건드리지 않는다.
 */
object GoldMisreadGuard {

    fun correct(incoming: Int?, prev: Int?): Int? {
        if (incoming == null) return null
        if (prev == null) return incoming
        if (incoming == prev) return incoming
        // 동전 아이콘을 '9' 로 잘못 붙인 패턴: 7 → 97, 12 → 912
        if (prev in 0..9 && incoming == 90 + prev) return prev
        if (prev in 10..99 && incoming == 900 + prev) return prev
        // 일반 불가능 점프: +60 이상, 끝자리 동일, 앞자리 9
        if (incoming > prev && incoming - prev >= 60 && incoming % 10 == prev % 10 && incoming / 10 == 9) return prev
        return incoming
    }

    /** 보정이 실제로 일어났는지(진단/테스트용). */
    fun wasCorrected(incoming: Int?, prev: Int?): Boolean = incoming != null && correct(incoming, prev) != incoming
}
