package com.tfthelper.vision

/**
 * v3.2: OCR 전에 싸게 거르는 픽셀 게이트(순수 Kotlin · JVM 테스트 가능).
 *
 * 실기기 2048×945 스크린샷 10장에서 측정한 값으로 정했다:
 *  - 증강 3장 카드 영역: 모달이 떠 있으면 어두운 배경 비율(dark, max<90) ≈ 0.79~0.80, 평소 ≈ 0.29~0.34
 *  - 모루 상단 하프 영역: 조각 모루 모달(65263) 0.87, 증강 모달 0.74~0.76, 평소 0.55~0.61
 *  - 상점 이름 스트립: 상점 열림(65255) dark 0.79 + bright 0.031, 평소 dark ≤0.52 또는 bright ≈ 0
 *  - 기물 정보창 이름 스트립: 정보창(65271/65273) dark 0.85/0.79 + bright 0.018/0.026, 그 외 bright ≤0.013
 */
object VisionGates {

    fun darkFraction(roi: RgbImage, maxChannelBelow: Int = 90): Float {
        val n = roi.pixels.size
        if (n == 0) return 0f
        var c = 0
        for (p in roi.pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (maxOf(r, g, b) < maxChannelBelow) c++
        }
        return c.toFloat() / n
    }

    fun brightFraction(roi: RgbImage, minChannelAbove: Int = 190): Float {
        val n = roi.pixels.size
        if (n == 0) return 0f
        var c = 0
        for (p in roi.pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (minOf(r, g, b) > minChannelAbove) c++
        }
        return c.toFloat() / n
    }

    /** 증강 3장 모달 영역이 어두운 모달 배경인지. */
    fun looksLikeAugmentModal(roi: RgbImage): Boolean = darkFraction(roi) >= 0.55f

    /** 모루(상단 하프) 모달 영역이 어두운 모달 배경인지. */
    fun looksLikeAnvilModal(roi: RgbImage): Boolean = darkFraction(roi) >= 0.70f

    /** 상점 5칸 이름 스트립(어두운 카드 배경 + 흰 이름 글자)인지. */
    fun looksLikeShopStrip(roi: RgbImage): Boolean =
        darkFraction(roi) >= 0.70f && brightFraction(roi) >= 0.015f

    /**
     * 우측 기물 정보창 이름 스트립(어두운 패널 + 흰 이름 글자)인지.
     * v3.6: 65412 `니코` 정보창처럼 이름이 짧은 정보창은 흰 글자(min>190) 비율이 0.012 로
     *       기존 임계 0.015 에 걸려 통째로 빠졌다. 실측: 정보창 0.031~0.054 / 비-정보창 ≤0.001
     *       (min>140 기준) → 임계 0.02 로 낮춰도 여유가 크다.
     */
    fun looksLikeUnitInfoStrip(roi: RgbImage): Boolean =
        darkFraction(roi) >= 0.70f && brightFraction(roi, 140) >= 0.02f

    /**
     * v3.4: 증강 선택 후 단일 `증강` 팝업(65284) 영역인지.
     * 실측(65284 vs 65280/65291): 어둡고(max<45) 비율 0.838 vs 0.303/0.029, max<90 비율 0.915 vs 0.557/0.698.
     */
    fun looksLikeChosenAugmentPopup(roi: RgbImage): Boolean =
        darkFraction(roi, 45) >= 0.70f && darkFraction(roi, 90) >= 0.80f && brightFraction(roi, 140) >= 0.002f
}
