package com.tfthelper.vision

/**
 * v3.3: 증강 3장 선택 모달의 **한 칸**에 대한 읽기 결과.
 *
 * 슬롯 번호는 **화면 위치 그대로** 1 = 왼쪽 · 2 = 가운데 · 3 = 오른쪽이다.
 * (v3.2 는 매칭된 이름만 이어 붙여 슬롯 번호를 매겨, DB 에 없는 카드가 사라지면서
 *  사용자가 보는 카드 위치와 추천 번호가 어긋났다 — 65280 실기기 스크린샷.)
 *
 * @property slot 화면 위치 (1·2·3)
 * @property title OCR 로 읽은 카드 제목 (가려짐·미인식이면 null)
 * @property matchedName `augments_19_2.json` 에서 엄격 매칭된 정식 이름 (DB 미등록이면 null)
 * @property effectText 카드 본문 OCR 텍스트 (효과 설명 — DB 미등록 증강의 [추정] 판단에 쓴다)
 * @property occluded 우리 오버레이가 이 카드를 가리고 있어 읽을 수 없는 상태인지
 */
data class AugmentSlotReading(
    val slot: Int,
    val title: String?,
    val matchedName: String?,
    val effectText: String = "",
    val occluded: Boolean = false,
) {
    val readable: Boolean get() = !title.isNullOrBlank()

    /** 오버레이/로그용 표시 이름. */
    val displayName: String get() = matchedName?.takeIf { it.isNotBlank() } ?: title?.takeIf { it.isNotBlank() } ?: "?"
}
