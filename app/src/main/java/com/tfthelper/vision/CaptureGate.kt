package com.tfthelper.vision

/**
 * v3.4: 캡처 분석 게이트 — **오버레이가 펼쳐져 있으면 프레임 분석을 완전히 멈춘다.**
 *
 * 왜 필요한가 (실기기 65287 사고)
 *  - MediaProjection 은 우리 오버레이 창까지 캡처한다. 펼친 패널을 띄운 채 분석을 계속하면
 *    증강 OCR 이 게임 카드가 아니라 **오버레이 자신의 탭 버튼**(`#1 추천`, `#2 증강`, `#3 우회·카운터`)을
 *    읽어 `✨ 증강: #1 추천 (리롤 아껴두기)` 같은 가짜 추천을 만들었다(자기 글자 읽기).
 *  - 그래서 `isExpanded == true` 인 동안에는 어떤 프레임도 분석하지 않고 상태를 그대로 얼린다.
 *  - 접는 순간(`isExpanded == false`) 닫힘 애니메이션이 캡처되지 않도록 [SETTLE_MS] 만큼 기다렸다가
 *    다시 분석한다.
 */
object OverlayCaptureGate {
    /** 접힘 애니메이션이 끝날 때까지 프레임 분석을 쉬는 시간(ms). */
    const val SETTLE_MS = 400L

    /** 이번 프레임을 분석해도 되는가. */
    fun canAnalyze(isExpanded: Boolean, nowMs: Long, resumeAtMs: Long): Boolean =
        !isExpanded && nowMs >= resumeAtMs

    /** 접힌 시점(nowMs)에 다시 분석을 시작해도 되는 시각(오버플로 방어). */
    fun resumeAtAfterCollapse(nowMs: Long): Long =
        if (nowMs > Long.MAX_VALUE - SETTLE_MS) Long.MAX_VALUE else nowMs + SETTLE_MS
}

/**
 * v3.4: **자기 UI 글자 차단 가드** (belt-and-suspenders).
 *
 * 펼침 일시정지를 우회하는 어떤 경로(애니메이션 잔상·훅 테스트·다른 해상도)로든
 * 우리 오버레이의 라벨이 게임 OCR 로 들어오면 증강 모달 판정에서 버린다.
 *  - 차단 키워드: 추천 · 증강 · 빌드업 · 우회 · 카운터 · 체크리스트 · TFT 메타
 *  - 정규화(공백/기호 제거·소문자) 후 부분 포함이면 자기 UI 글로 본다.
 */
object OwnUiTextGuard {
    val KEYWORDS: List<String> = listOf("추천", "증강", "빌드업", "우회", "카운터", "체크리스트", "TFT 메타")

    private fun norm(text: String): String {
        val nfkc = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
            .trim().lowercase(java.util.Locale.ROOT)
        return Regex("[^0-9a-z가-힣]").replace(nfkc, "")
    }

    private val normalizedKeywords: List<String> = KEYWORDS.map { norm(it) }.filter { it.isNotEmpty() }

    /** 우리 오버레이 UI 고유 라벨이 들어 있는 텍스트인지. */
    fun isOwnUiText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val n = norm(text)
        if (n.isEmpty()) return false
        return normalizedKeywords.any { n.contains(it) }
    }

    /**
     * 증강 **제목** 판정용 — "증강" 단어 자체는 진짜 증강 이름에도 들어갈 수 있으므로(예: "새로운 전용 증강")
     * 정확히 "증강" 한 줄(팝업 헤더)만 제외하고, 나머지 자기 UI 라벨(추천·빌드업·우회·카운터·체크리스트·TFT 메타)을 거른다.
     */
    fun isOwnUiTitle(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val n = norm(text)
        if (n.isEmpty()) return false
        if (n == "증강") return true
        return normalizedKeywords.filter { it != "증강" }.any { n.contains(it) }
    }

    /** 자기 UI 가 아닌 줄만 남긴다. */
    fun <T> filterNotOwnUi(items: List<T>, textOf: (T) -> String?): List<T> =
        items.filterNot { isOwnUiText(textOf(it)) }
}
