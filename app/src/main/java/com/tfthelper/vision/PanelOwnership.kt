package com.tfthelper.vision

/** 피해량 창의 좌/우 열 구분. */
enum class PanelSide { LEFT, RIGHT }

/**
 * 지금 피해량 창 패널이 **누구의 것인지** 판별한 결과.
 *
 * @param ownSide 유저(또는 내 팀) 초상화가 있는 열
 * @param opponentSide 상대 초상화가 있는 열
 * @param opponentNickname 헤더에서 읽은 상대 닉네임(없으면 null → 호출부에서 "관찰 상대" 등으로 대체)
 * @param basis 판별 근거 ("header_right_match" / "header_left_match" / "fallback_default_layout")
 */
data class PanelOwnership(
    val ownSide: PanelSide,
    val opponentSide: PanelSide,
    val opponentNickname: String?,
    val basis: String,
) {
    val fromHeaderOcr: Boolean get() = basis.startsWith("header_")
}

/**
 * v3: 피해량 창 패널 소유자 판별 (순수 함수 — JVM 단위 테스트 가능).
 *
 * 실스샷 2장(1000065220, 1000065222 — 2048×945)에서 **확인된 사실**:
 *  - 패널 위 헤더에 왼쪽 = 상대(닉네임 + 체력/피해량, 220 은 "✗ -5", 222 는 "• 41"),
 *    오른쪽 = 유저(닉네임 "난쟁이" + 초록 ✓ + 유저 전술사 초상화) 가 표시된다.
 *  - 패널 안 왼쪽 열 = 상대 팀 초상화, 오른쪽 열 = 유저 팀 초상화.
 *  → 따라서 "오른쪽 = 내 팀, 왼쪽 = 상대" 는 실스샷으로 확인된 기본 배치다.
 *
 * 다만 TFT가 상대 전환/리플레이 등에서 좌우를 바꾸는 경우까지는 스크린샷으로 확인하지 못했으므로,
 * 헤더 ROI를 ML Kit OCR 로 읽어 **설정된 닉네임이 어느 쪽 헤더에 있는지**로 판별을 시도하고,
 * OCR이 비거나 닉네임이 안 보이면 위 기본 배치로 폴백한다([PanelOwnership.basis] 로 근거를 남긴다).
 */
object PanelOwnershipResolver {

    const val DEFAULT_NICKNAME = "난쟁이"

    const val BASIS_HEADER_RIGHT = "header_right_match"
    const val BASIS_HEADER_LEFT = "header_left_match"
    const val BASIS_FALLBACK = "fallback_default_layout"

    fun resolve(
        leftHeaderText: String?,
        rightHeaderText: String?,
        nickname: String = DEFAULT_NICKNAME,
    ): PanelOwnership {
        val nick = OcrTextParser.normalize(nickname)
        val leftNorm = OcrTextParser.normalize(leftHeaderText)
        val rightNorm = OcrTextParser.normalize(rightHeaderText)
        val nickInRight = nick.isNotEmpty() && rightNorm.contains(nick)
        val nickInLeft = nick.isNotEmpty() && leftNorm.contains(nick)

        return when {
            nickInRight && !nickInLeft -> PanelOwnership(
                ownSide = PanelSide.RIGHT,
                opponentSide = PanelSide.LEFT,
                opponentNickname = extractNickname(leftHeaderText, exclude = nickname),
                basis = BASIS_HEADER_RIGHT,
            )
            nickInLeft && !nickInRight -> PanelOwnership(
                ownSide = PanelSide.LEFT,
                opponentSide = PanelSide.RIGHT,
                opponentNickname = extractNickname(rightHeaderText, exclude = nickname),
                basis = BASIS_HEADER_LEFT,
            )
            else -> PanelOwnership(
                ownSide = PanelSide.RIGHT,
                opponentSide = PanelSide.LEFT,
                opponentNickname = extractNickname(leftHeaderText, exclude = nickname),
                basis = BASIS_FALLBACK,
            )
        }
    }

    /**
     * 헤더 OCR 텍스트에서 닉네임 후보만 뽑는다.
     * 숫자·기호(✓, ✗, •, -5, 85 등)와 [exclude](내 닉네임) 토큰은 버리고 첫 토큰을 돌려준다.
     */
    fun extractNickname(headerText: String?, exclude: String? = null): String? {
        if (headerText.isNullOrBlank()) return null
        val exNorm = OcrTextParser.normalize(exclude)
        val tokens = headerText.split(Regex("\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        for (tok in tokens) {
            val norm = OcrTextParser.normalize(tok)
            if (norm.isEmpty()) continue
            // 숫자만 있는 토큰(체력/피해량/레벨)은 닉네임이 아니다
            if (norm.all { it.isDigit() }) continue
            if (exNorm.isNotEmpty() && norm == exNorm) continue
            // 닉네임에 섞인 기호(✓ ✗ •) 제거
            val cleaned = tok.replace(Regex("[^0-9A-Za-z가-힣_\\-]"), "").trim()
            if (cleaned.isEmpty()) continue
            return cleaned.take(24)
        }
        return null
    }
}
