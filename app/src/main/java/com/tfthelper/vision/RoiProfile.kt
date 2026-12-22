package com.tfthelper.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor

/** 정규화 좌표(0.0~1.0) 사각형. [RoiProfile] 의 `box` 에 해당한다. */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    /**
     * 실제 프레임 픽셀 좌표로 변환한다. 범위를 [0,1] 로 자르고 프레임 밖으로 넘치지 않게 클램프한다.
     * 결과가 비어 있으면 null.
     */
    fun toPixelRect(frameWidth: Int, frameHeight: Int): Rect? {
        if (frameWidth <= 0 || frameHeight <= 0) return null
        val l = left.coerceIn(0f, 1f)
        val t = top.coerceIn(0f, 1f)
        val r = right.coerceIn(0f, 1f)
        val b = bottom.coerceIn(0f, 1f)
        if (r <= l || b <= t) return null

        val x1 = floor(l * frameWidth).toInt().coerceIn(0, frameWidth - 1)
        val y1 = floor(t * frameHeight).toInt().coerceIn(0, frameHeight - 1)
        val x2 = ceil(r * frameWidth).toInt().coerceIn(x1 + 1, frameWidth)
        val y2 = ceil(b * frameHeight).toInt().coerceIn(y1 + 1, frameHeight)
        return Rect(x1, y1, x2, y2)
    }
}

/** ROI 하나의 메타데이터. `box == null` 이면 아직 미확정(pending) ROI 다. */
data class RoiInfo(
    val name: String,
    val box: NormalizedRect?,
    val status: String,
    val note: String,
)

/** `roi_profile_2048x945.json` 의 검증된 ROI 이름 모음. 상점 5칸(shop_5_slots)은 MVP 제외. */
object RoiNames {
    const val STAGE_ROUND = "stage_round"
    const val SYNERGY_PANEL = "synergy_panel"
    const val ITEM_BENCH = "item_bench"
    const val DAMAGE_LEFT = "damage_left"
    const val DAMAGE_RIGHT = "damage_right"
    const val LEVEL_XP = "level_xp"
    const val GOLD_STREAK = "gold_streak"
    const val LOBBY_LIST = "lobby_list"

    /** v2: 증강 선택 화면(3장 카드) 중앙 영역 — 휴리스틱 ROI(status=heuristic). */
    const val AUGMENT_CARDS = "augment_cards"

    /** v3.3: 증강 3장 모달 상단 제목("하나 선택") — 선택 팝업(단일 카드) 오탐 방지용 (실기기 65269/65280). */
    const val AUGMENT_HEADER = "augment_header"

    /** v3.1: 모루(유물/빛나는 아이템) 3~4지선다 중앙 모달 — v3.2 에서 실스샷 65263(상단 하프)으로 보정. */
    const val ANVIL_CARDS = "anvil_cards"

    /** v3.2: 상점 5칸의 챔피언 이름 스트립 (65255 실스샷에서 보정). */
    const val SHOP_CARDS = "shop_cards"

    /** v3.2: 우측 기물 정보창(대기석/보드 기물 탭) 이름 스트립 (65271/65273 실스샷에서 보정). */
    const val UNIT_INFO_PANEL = "unit_info_panel"

    /** v3.2: 좌하단 레벨 배지 숫자 원형 (65261/65271 실스샷에서 보정). */
    const val LEVEL_BADGE = "level_badge"

    /** v3.2: 우하단 골드 동전 숫자 (65255/65261/65271 실스샷에서 보정). */
    const val GOLD_VALUE = "gold_value"

    /** v3.4: 우측 기물 정보창의 장착 아이템 3칸 (65271/65273/65278 실스샷에서 실측). */
    const val UNIT_EQUIPPED_SLOT1 = "unit_equipped_slot1"
    const val UNIT_EQUIPPED_SLOT2 = "unit_equipped_slot2"
    const val UNIT_EQUIPPED_SLOT3 = "unit_equipped_slot3"

    /** v3.4: 증강 선택 후 단일 `증강` 팝업(65284) — 이미 고른 증강 자동 추적용. */
    const val AUGMENT_PICK_POPUP = "augment_pick_popup"

    /** v3.4: 하단 판매 안내 `N골드`(65278/65276 판매 모드) — 판매 감지 보조. */
    const val SELL_GOLD_CUE = "gold_cue"

    /** v3: 피해량 창 헤더(왼쪽 = 상대 닉네임 / 오른쪽 = 유저 닉네임) — 실스샷 2장에서 추정한 OCR용 ROI. */
    const val DAMAGE_HEADER_LEFT = "damage_header_left"
    const val DAMAGE_HEADER_RIGHT = "damage_header_right"

    /** 미확정(pending) ROI — MVP 에서 사용하지 않는다. */
    const val SHOP_5_SLOTS = "shop_5_slots"

    val VERIFIED: List<String> = listOf(
        STAGE_ROUND,
        SYNERGY_PANEL,
        ITEM_BENCH,
        DAMAGE_LEFT,
        DAMAGE_RIGHT,
        LEVEL_XP,
        GOLD_STREAK,
        LOBBY_LIST,
        AUGMENT_CARDS,
        AUGMENT_HEADER,
        ANVIL_CARDS,
        DAMAGE_HEADER_LEFT,
        DAMAGE_HEADER_RIGHT,
        SHOP_CARDS,
        UNIT_INFO_PANEL,
        LEVEL_BADGE,
        GOLD_VALUE,
        UNIT_EQUIPPED_SLOT1,
        UNIT_EQUIPPED_SLOT2,
        UNIT_EQUIPPED_SLOT3,
        AUGMENT_PICK_POPUP,
        SELL_GOLD_CUE,
    )
}

/**
 * 검증된 8개 ROI 프로파일(정규화 0~1 좌표).
 *
 * 기준 해상도 2048x945(가로 2.17 비율)에 맞춰 검증되었으며, 실제 캡처 프레임 해상도에
 * 비례해 안전하게 잘라 쓴다. `shop_5_slots` 는 pending 이며 MVP 에서 제외한다.
 */
class RoiProfile(
    val profileId: String,
    val referenceWidth: Int,
    val referenceHeight: Int,
    val verifiedRois: Map<String, RoiInfo>,
    val pendingRois: Map<String, RoiInfo> = emptyMap(),
) {
    /** 검증된 ROI 이름 목록(프로파일 파일에 있는 순서). */
    val verifiedNames: List<String> get() = verifiedRois.keys.toList()

    fun roi(name: String): RoiInfo? = verifiedRois[name] ?: pendingRois[name]

    /** ROI 의 픽셀 사각형. 검증되지 않았거나 box 가 null 이면 null. */
    fun cropRect(frameWidth: Int, frameHeight: Int, roiName: String): Rect? {
        val info = verifiedRois[roiName] ?: pendingRois[roiName] ?: return null
        val box = info.box ?: return null
        return box.toPixelRect(frameWidth, frameHeight)
    }

    /** 프레임에서 ROI 를 안전하게 잘라낸다. 실패 시 null. */
    fun crop(frame: Bitmap, roiName: String): Bitmap? {
        val rect = cropRect(frame.width, frame.height, roiName) ?: return null
        return try {
            Bitmap.createBitmap(frame, rect.left, rect.top, rect.width(), rect.height())
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /** 검증된 8개 ROI 를 모두 잘라 이름→비트맵 맵으로 돌려준다(주로 디버그/분석기용). */
    fun cropAllVerified(frame: Bitmap): Map<String, Bitmap> {
        val out = LinkedHashMap<String, Bitmap>()
        for (name in verifiedRois.keys) {
            crop(frame, name)?.let { out[name] = it }
        }
        return out
    }

    companion object {
        const val DEFAULT_ASSET = "roi_profile_2048x945.json"

        fun loadFromAssets(context: Context, assetName: String = DEFAULT_ASSET): RoiProfile {
            val text = context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parse(text)
        }

        fun parse(jsonText: String): RoiProfile {
            val root = JSONObject(jsonText)
            val ref = root.optJSONObject("reference_size")
            val verified = parseRoiMap(root.optJSONObject("verified_rois"))
            val pending = parseRoiMap(root.optJSONObject("pending_rois"))
            return RoiProfile(
                profileId = root.optString("profile_id", "unknown"),
                referenceWidth = ref?.optInt("width", 2048) ?: 2048,
                referenceHeight = ref?.optInt("height", 945) ?: 945,
                verifiedRois = verified,
                pendingRois = pending,
            )
        }

        private fun parseRoiMap(obj: JSONObject?): Map<String, RoiInfo> {
            if (obj == null) return emptyMap()
            val out = LinkedHashMap<String, RoiInfo>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val item = obj.optJSONObject(name) ?: continue
                val boxArr = item.optJSONArray("box")
                val box = if (boxArr != null && boxArr.length() == 4) {
                    NormalizedRect(
                        left = boxArr.optDouble(0).toFloat(),
                        top = boxArr.optDouble(1).toFloat(),
                        right = boxArr.optDouble(2).toFloat(),
                        bottom = boxArr.optDouble(3).toFloat(),
                    )
                } else {
                    null
                }
                out[name] = RoiInfo(
                    name = name,
                    box = box,
                    status = item.optString("status", ""),
                    note = item.optString("note", ""),
                )
            }
            return out
        }
    }
}
