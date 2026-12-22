package com.tfthelper.matcher

import android.content.Context
import java.io.File

/** 메타 문서와 출처 정보. */
data class LoadedMeta(
    val document: MetaDocument,
    val fileName: String,
    val sourceLabel: String,
)

/**
 * 메타 데이터 우선순위 로더 (v2).
 *
 *   1) 지정한 파일(preferredAsset) 이 있으면 그것
 *   2) `filesDir/meta_comps_cache.json` — 앱 내 일일 자동 갱신(`MetaUpdater`) 캐시 (검증 통과 시) — "앱 내 최신 캐시"
 *   3) `assets/meta_comps_cache.json` — 앱 빌드 시 번들된 캐시 (검증 통과 시) — "실시간 수집 캐시"
 *   4) `assets/meta_comps_19_2.json` — 수기 기본 데이터 — "내장 기본 데이터" (위가 깨졌거나 비었을 때 폴백)
 */
object MetaRepository {

    const val ASSET_META_CACHE = "meta_comps_cache.json"
    const val ASSET_META_FALLBACK = "meta_comps_19_2.json"
    const val FILE_META_CACHE = "meta_comps_cache.json"

    const val SOURCE_APP_CACHE = "앱 내 최신 캐시"
    const val SOURCE_CACHE = "실시간 수집 캐시"
    const val SOURCE_FALLBACK = "내장 기본 데이터"
    const val SOURCE_EXPLICIT = "지정한 데이터 파일"

    /** v2 기본 로더: 앱 내 갱신 캐시(filesDir) → 번들 캐시(assets) → 내장 기본 데이터. */
    fun load(context: Context, preferredAsset: String? = null): LoadedMeta {
        if (preferredAsset != null) {
            return loadFromAssets(context, preferredAsset)
        }
        // 1) 앱 내 최신 캐시 (filesDir) — MetaUpdater 가 원자적으로 저장한 파일
        try {
            val file = File(context.applicationContext.filesDir, FILE_META_CACHE)
            if (file.isFile && file.length() > 0) {
                val text = file.readText(Charsets.UTF_8)
                val doc = MetaMatcher.parseMetaDocument(text, SOURCE_APP_CACHE, FILE_META_CACHE, file.absolutePath)
                return LoadedMeta(doc, FILE_META_CACHE, SOURCE_APP_CACHE)
            }
        } catch (_: Exception) {
            // 손상된 파일이면 조용히 무시하고 번들 캐시로 폴백
        }
        // 2) 번들 캐시 → 3) 내장 기본 데이터
        return loadFromAssets(context, null)
    }

    /** assets 만 사용하는 로더(1: 번들 캐시 검증 → 2: 수기 폴백). 테스트/명시적 로드용. */
    fun loadFromAssets(context: Context, preferredAsset: String? = null): LoadedMeta {
        if (preferredAsset != null) {
            val path = "assets/$preferredAsset"
            val text = readAsset(context, preferredAsset)
            val doc = MetaMatcher.parseMetaDocument(text, SOURCE_EXPLICIT, preferredAsset, path)
            return LoadedMeta(doc, preferredAsset, SOURCE_EXPLICIT)
        }

        try {
            val cachePath = "assets/$ASSET_META_CACHE"
            val cacheText = readAsset(context, ASSET_META_CACHE)
            val doc = MetaMatcher.parseMetaDocument(cacheText, SOURCE_CACHE, ASSET_META_CACHE, cachePath)
            return LoadedMeta(doc, ASSET_META_CACHE, SOURCE_CACHE)
        } catch (_: Exception) {
            // fall through to bundled fallback
        }

        val fallbackPath = "assets/$ASSET_META_FALLBACK"
        val fallbackText = readAsset(context, ASSET_META_FALLBACK)
        val doc = MetaMatcher.parseMetaDocument(fallbackText, SOURCE_FALLBACK, ASSET_META_FALLBACK, fallbackPath)
        return LoadedMeta(doc, ASSET_META_FALLBACK, SOURCE_FALLBACK)
    }

    /** 테스트·디버그용: 임의의 JSON 문자열로 [LoadedMeta] 만들기. */
    fun fromJson(
        jsonText: String,
        dataSource: String = "직접 전달한 문서",
        dataFile: String? = "inline.json",
        dataPath: String? = null,
    ): LoadedMeta {
        val doc = MetaMatcher.parseMetaDocument(jsonText, dataSource, dataFile, dataPath)
        return LoadedMeta(doc, dataFile ?: "inline.json", dataSource)
    }

    private fun readAsset(context: Context, name: String): String =
        context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }
}
