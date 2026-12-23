package com.tfthelper.vision

import android.content.Context
import android.graphics.Bitmap
import android.util.Log

/** 안드로이드 [Bitmap] (ARGB_8888) → 순수 Kotlin [RgbImage]. */
fun Bitmap.toRgbImage(): RgbImage {
    val w = width
    val h = height
    val px = IntArray(w * h)
    getPixels(px, 0, w, 0, 0, w, h)
    return RgbImage(w, h, px)
}

/** assets 의 아이콘 템플릿(JSON 인덱스 + BIN) 로더. */
object AndroidIconTemplates {
    fun loadFromAssets(
        context: Context,
        indexAsset: String = IconTemplateLibrary.INDEX_ASSET,
        binAsset: String = IconTemplateLibrary.BIN_ASSET,
    ): IconTemplateLibrary {
        val index = context.assets.open(indexAsset).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val bin = context.assets.open(binAsset).use { it.readBytes() }
        return IconTemplateLibrary.parse(index, bin)
    }
}

/**
 * v3: [PortraitHooks] 의 실제 구현 — [BoardIconExtractor] + [IconTemplateMatcher] 로
 * `damage_right`/`damage_left` 초상화와 `item_bench` 아이템 아이콘을 매칭한다.
 *
 * 실패해도 예외를 던지지 않고 빈 목록을 돌려주며, 마지막 스캔 요약을 [scanSummary] 로 남긴다
 * (오버레이 상태줄/로그용).
 */
class AndroidIconHooks(
    private val extractor: BoardIconExtractor,
) : PortraitHooks {

    @Volatile
    private var summary: String? = null

    override fun matchOwnBoard(crop: Bitmap): List<String> = scanPanel(crop, "내 보드")

    override fun matchOpponentBoard(crop: Bitmap): List<String> = scanPanel(crop, "상대 보드")

    override fun matchItems(crop: Bitmap): List<String> = scanBench(crop).items

    override fun matchComponents(crop: Bitmap): List<String> = scanBench(crop).components

    /** v3.6: 소모품(아이템 제거기·복제기·재조합기 등) — 아이템/조각과 별도 분류. */
    override fun matchConsumables(crop: Bitmap): List<String> = scanBench(crop).consumables

    /** v3.4: 장착 슬롯 1칸 — 빈 어두운 슬롯은 null, 아이콘이면 0.80 이상 매칭만 이름 반환. */
    override fun matchEquippedSlot(crop: Bitmap): String? {
        return try {
            val res = extractor.scanEquippedSlot(crop.toRgbImage())
            if (res == null) {
                summary = "장착 슬롯: 빈 슬롯/미달"
            } else {
                summary = "장착 슬롯 매칭: ${res.describe()}"
            }
            res?.nameKo
        } catch (t: Throwable) {
            summary = "장착 슬롯 매칭 오류: ${t.message ?: t.javaClass.simpleName}"
            null
        }
    }

    override fun scanSummary(): String? = summary

    private fun scanPanel(crop: Bitmap, label: String): List<String> {
        return try {
            val img = crop.toRgbImage()
            val res = extractor.scanDamagePanel(img)
            if (!res.panelPresent) {
                // v3.2: 헤더 게이트 — 피해량 창이 닫혔거나 모달/상점에 가려진 프레임
                summary = "$label: 피해량 창 없음(닫힘/가려짐)"
                return emptyList()
            }
            val acceptedText = if (res.accepted.isEmpty()) "없음" else res.accepted.joinToString(", ") { it.nameKo }
            summary = "$label: 초상화 ${res.boxes.size}개 · 채택 ${res.accepted.size} (${acceptedText})"
            if (res.matches.isNotEmpty()) {
                Log.d(TAG, "$label 매칭: " + res.matches.joinToString(" | ") { it.describe() })
            }
            res.acceptedNames
        } catch (t: Throwable) {
            summary = "$label 매칭 오류: ${t.message ?: t.javaClass.simpleName}"
            Log.w(TAG, "$label 매칭 오류", t)
            emptyList()
        }
    }

    private data class BenchScan(val items: List<String>, val components: List<String>, val consumables: List<String>)

    @Volatile
    private var lastBenchCrop: Bitmap? = null

    @Volatile
    private var lastBenchScan: BenchScan? = null

    private fun scanBench(crop: Bitmap): BenchScan {
        // FrameAnalyzer 가 같은 프레임의 같은 크롭으로 matchItems → matchComponents → matchConsumables 를
        // 연달아 부르므로 같은 비트맵이면 한 번만 스캔한다.
        val cached = lastBenchScan
        if (cached != null && crop === lastBenchCrop) return cached
        return try {
            val img = crop.toRgbImage()
            val res = extractor.scanItemBench(img)
            summary = "아이템 창: 슬롯 ${res.slots.size}개 · 완성 ${res.acceptedItems.size} / 조각 ${res.acceptedComponents.size}" +
                " / 소모품 ${res.acceptedConsumables.size} / 거부 ${res.rejectedCount}"
            if (res.matches.isNotEmpty()) {
                Log.d(TAG, "아이템 매칭: " + res.matches.joinToString(" | ") { it.describe() })
            }
            BenchScan(res.itemNames, res.componentNames, res.consumableNames).also {
                lastBenchCrop = crop
                lastBenchScan = it
            }
        } catch (t: Throwable) {
            summary = "아이템 매칭 오류: ${t.message ?: t.javaClass.simpleName}"
            Log.w(TAG, "아이템 매칭 오류", t)
            BenchScan(emptyList(), emptyList(), emptyList())
        }
    }

    companion object {
        private const val TAG = "TftIconHooks"
    }
}
