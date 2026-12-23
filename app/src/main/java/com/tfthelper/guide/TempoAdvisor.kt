package com.tfthelper.guide

import java.util.Locale

/** 운영 한 줄 힌트. */
data class TempoTip(
    val text: String,
    val stagePart: String,
    val goldPart: String,
    val archetype: String,
)

/**
 * 스테이지 · 레벨 · 골드 · 1위 덱 아키타입으로 "지금 뭘 해야 하는지" 한 줄 운영 힌트를 만든다.
 * 예: "🎯 3-2 · Lv.6 슬로우롤 구간 · 골드 32 (이자 3 유지)"
 * 전부 규칙 기반(참고용)이며 매치 통계가 아니다.
 */
object TempoAdvisor {

    fun tip(stage: String?, level: Int?, gold: Int?, archetype: String?): TempoTip {
        val arch = normalizeArchetype(archetype)
        val stagePart = stageLevelPart(stage, level, arch)
        val goldPart = goldPart(gold)
        val text = if (goldPart.isEmpty()) "🎯 $stagePart" else "🎯 $stagePart · $goldPart"
        return TempoTip(text = text, stagePart = stagePart, goldPart = goldPart, archetype = arch)
    }

    private fun normalizeArchetype(archetype: String?): String = when (archetype?.lowercase(Locale.ROOT)) {
        "slowroll", "hyperroll", "fast8", "standard" -> archetype.lowercase(Locale.ROOT)
        else -> "standard"
    }

    private fun parseStage(stage: String?): Pair<Int?, Int?> {
        if (stage == null) return null to null
        // v3.6: 1-9 / 1-10 같은 두 자리 라운드를 못 읽어 major=null → "Lv.4 슬로우롤 구간" 이
        //       스테이지 1 PVE 에서 나오던 문제 수정(OcrTextParser.STAGE_RE 와 같은 규칙).
        val m = Regex("([1-7])\\s*-\\s*(10|[1-9])").find(stage) ?: return null to null
        return m.groupValues[1].toIntOrNull() to m.groupValues[2].toIntOrNull()
    }

    private fun stageLevelPart(stage: String?, level: Int?, archetype: String): String {
        val (major, minor) = parseStage(stage)
        val stageLabel = if (major != null && minor != null) "$major-$minor" else (stage?.takeIf { it.isNotBlank() } ?: "스테이지 ?")
        val lvLabel = if (level != null) "Lv.$level" else "Lv.?"

        // v3.6: 스테이지 1(1-1~1-10)은 전부 PVE — 아키타입과 무관하게 3성 리롤 구간이 아니다.
        //       초반 PVE 에서는 페어와 핵심 기물을 모으고 이자(10·20·30골드)를 준비하는 구간이다.
        if (major == 1) {
            return "$stageLabel · $lvLabel 초반 PVE · 페어/핵심 기물 모으기 · 이자 준비"
        }

        when (archetype) {
            "slowroll" -> {
                if (major == null) return "$lvLabel 슬로우롤 구간 · 핵심 기물 3성 리롤"
                return when {
                    major <= 2 -> "$stageLabel · $lvLabel 슬로우롤 준비 (핵심 기물 벤치에 모으기)"
                    major == 3 -> if ((level ?: 6) <= 6) {
                        "$stageLabel · $lvLabel 슬로우롤 구간 · 50골드 이자 유지하며 3성 리롤"
                    } else {
                        "$stageLabel · 3성 완성 후 7렙 보조 기물 추가"
                    }
                    major == 4 -> if ((level ?: 7) >= 8) {
                        "$stageLabel · $lvLabel 8렙에서 5코스트 레전드리 추가"
                    } else {
                        "$stageLabel · 3성 완성 후 7렙 보조 기물 추가"
                    }
                    else -> "$stageLabel 후반 · 8렙으로 보드 완성 + 레전드리 추가"
                }
            }
            "hyperroll" -> {
                if (major == null) return "$lvLabel 하이퍼롤 · 1~2코스트 3성 리롤"
                return when {
                    major <= 2 -> "$stageLabel · $lvLabel 1코스트 리롤 시작 (이자보다 3성 속도)"
                    major == 3 -> "$stageLabel · $lvLabel 1·2코스트 3성 완성 타이밍"
                    major == 4 -> "$stageLabel · 3성 완성 후 7렙 보조 기물 추가"
                    else -> "$stageLabel 후반 · 8렙 레전드리 추가하며 템포 회복"
                }
            }
            "fast8" -> {
                if (major == null) return "$lvLabel Fast 8 · 4-2 8렙 롤다운 준비"
                return when {
                    major <= 2 -> "$stageLabel · $lvLabel 연승·체력 관리 (2-1·2-5 레벨업)"
                    major == 3 -> if ((level ?: 6) >= 7) {
                        "$stageLabel · $lvLabel 이자 모으며 8렙 준비"
                    } else {
                        "$stageLabel · $lvLabel 50골드 이자 모으기"
                    }
                    major == 4 -> if ((level ?: 7) >= 8) {
                        "$stageLabel · $lvLabel 롤다운 타이밍 (핵심 4코스트 2성)"
                    } else {
                        "$stageLabel · 8렙까지 ${(8 - (level ?: 7)).coerceAtLeast(0)}레벨 · 롤다운 준비"
                    }
                    else -> "$stageLabel 후반 · 9렙 또는 5코스트 레전드리 추가"
                }
            }
            else -> {
                if (major == null) return "$lvLabel 표준 운영 · 핵심 기물 맞추기"
                return when {
                    major <= 2 -> "$stageLabel · $lvLabel 강한 기물로 연승 또는 연패 이자"
                    major == 3 -> "$stageLabel · $lvLabel 핵심 기물·특성 맞추기"
                    major == 4 -> if ((level ?: 7) >= 8) "$stageLabel · $lvLabel 롤다운 타이밍" else "$stageLabel · 8렙 롤다운 준비"
                    else -> "$stageLabel 후반 · 보드 완성 + 레전드리 추가"
                }
            }
        }
    }

    /** 골드 구간별 이자 힌트. */
    fun goldPart(gold: Int?): String {
        if (gold == null || gold < 0) return ""
        return when {
            gold >= 50 -> "골드 $gold · 50+ 이자 최대 유지"
            gold >= 40 -> "골드 $gold · 50까지 ${50 - gold} 남음 (이자 4 유지)"
            gold >= 30 -> "골드 $gold · 이자 3 유지"
            gold >= 20 -> "골드 $gold · 이자 2 유지"
            gold >= 10 -> "골드 $gold · 이자 1 유지"
            else -> "골드 $gold · 이자 전 단계"
        }
    }
}
