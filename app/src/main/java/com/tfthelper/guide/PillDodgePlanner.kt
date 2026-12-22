package com.tfthelper.guide

/**
 * v3.4: 접힌 알약의 **기본 바닥-중앙 위치** + **스마트 자동 비킴(dodge)** 순수 계산.
 *
 * - 기본 위치: 실기기 65291 에서 측정한 접힌 알약 위치(왼쪽 0.346, 위 0.614 — 화면 2048×945 기준
 *   708~1172 × 580~692 px). 게임의 `1-3`·아이템 창·상점·피해량 창·증강 카드 어디도 덮지 않는 자리.
 * - 모달 감지 시: 증강 3장 카드 모달(`augment_cards` ROI x 0.228~0.82 · y 0.42~0.648 + 하단 리롤 버튼)이나
 *   상단 하프 모루 모달(`anvil_cards` ROI x 0.3~0.98 · y 0.03~0.47)이 뜨면 알약을 왼쪽-아래
 *   (x 0.015, y 0.80)로 살짝 비켜 카드/리롤 버튼을 가리지 않게 한다.
 * - 모달이 닫히면 사용자가 저장해 둔 자리(savedSpot)로 되돌아간다.
 * - 사용자가 드래그하면(savedSpot 갱신 + [suppressed]) 모달이 열려 있어도 다시 비키지 않는다.
 */
data class PillSpot(val x: Int, val y: Int)

enum class HudModalKind { AUGMENT, ANVIL }

object PillDodgePlanner {
    /** 65291 실측 접힌 알약 왼쪽/위 비율 */
    const val DEFAULT_X_FRAC = 0.346f
    const val DEFAULT_Y_FRAC = 0.614f
    /** 모달이 뜰 때 비켜 줄 왼쪽-아래 위치 비율 */
    const val DODGE_X_FRAC = 0.015f
    const val DODGE_Y_FRAC = 0.80f

    data class Decision(
        /** 새로 적용할 위치(변경 없으면 null). */
        val spot: PillSpot?,
        val savedSpot: PillSpot,
        val dodgeActive: Boolean,
        val suppressed: Boolean,
        val changed: Boolean,
    )

    fun defaultSpot(screenW: Int, screenH: Int, pillW: Int = 0, pillH: Int = 0): PillSpot {
        val x = (screenW * DEFAULT_X_FRAC).toInt().coerceAtLeast(0)
        val rawY = (screenH * DEFAULT_Y_FRAC).toInt().coerceAtLeast(0)
        val maxY = if (pillH > 0) (screenH - pillH).coerceAtLeast(0) else screenH
        return PillSpot(x.coerceAtMost((screenW - pillW).coerceAtLeast(0)), rawY.coerceAtMost(maxY))
    }

    fun dodgeSpot(screenW: Int, screenH: Int, pillW: Int = 0, pillH: Int = 0): PillSpot {
        val x = (screenW * DODGE_X_FRAC).toInt().coerceAtLeast(0)
        val rawY = (screenH * DODGE_Y_FRAC).toInt().coerceAtLeast(0)
        val maxY = if (pillH > 0) (screenH - pillH).coerceAtLeast(0) else screenH
        return PillSpot(x.coerceAtMost((screenW - pillW).coerceAtLeast(0)), rawY.coerceAtMost(maxY))
    }

    /** 이번 프레임에 비켜야 할 모달 종류. 증강 모달이 모루보다 우선(증강 모달이면 모루 판정은 꺼져 있음). */
    fun modalKind(augmentModalVisible: Boolean, anvilVisible: Boolean): HudModalKind? = when {
        augmentModalVisible -> HudModalKind.AUGMENT
        anvilVisible -> HudModalKind.ANVIL
        else -> null
    }

    fun transition(
        current: PillSpot,
        savedSpot: PillSpot,
        dodgeActive: Boolean,
        suppressed: Boolean,
        modal: HudModalKind?,
        screenW: Int,
        screenH: Int,
        pillW: Int = 0,
        pillH: Int = 0,
    ): Decision {
        if (modal == null) {
            if (dodgeActive) {
                val changed = current != savedSpot
                return Decision(
                    spot = if (changed) savedSpot else null,
                    savedSpot = savedSpot,
                    dodgeActive = false,
                    suppressed = false,
                    changed = changed,
                )
            }
            return Decision(null, savedSpot, dodgeActive = false, suppressed = false, changed = false)
        }
        // 모달이 떠 있는 상태
        if (suppressed || dodgeActive) {
            return Decision(null, savedSpot, dodgeActive = dodgeActive, suppressed = suppressed, changed = false)
        }
        val target = dodgeSpot(screenW, screenH, pillW, pillH)
        if (target == current) return Decision(null, current, dodgeActive = true, suppressed = false, changed = false)
        return Decision(target, savedSpot = current, dodgeActive = true, suppressed = false, changed = true)
    }
}
