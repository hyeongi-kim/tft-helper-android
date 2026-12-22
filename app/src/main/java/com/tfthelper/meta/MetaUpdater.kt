package com.tfthelper.meta

import android.content.Context
import com.tfthelper.matcher.MetaMatcher
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.regex.Pattern

/**
 * 앱 내 일일 메타 자동 갱신기 (v2).
 *
 * Python `tft-matcher/fetch_meta.py` 의 변환 로직을 Kotlin 으로 옮긴 것이다.
 *  - `https://lolchess.gg/meta` HTML 의 `<script id="__NEXT_DATA__">` →
 *    `props.pageProps.dehydratedState.queries` 의 `championRefs` / `itemRefs` / `getGuideDecks` /
 *    `getMetaDeckExalted` 를 읽어 `meta_comps_cache.json` 과 **같은 스키마**의 JSON 을 만든다.
 *  - 결과는 `MetaMatcher.validateMetaJson` 으로 검증한 뒤에만
 *    `context.filesDir/meta_comps_cache.json` 으로 원자적 저장(임시 파일 → rename)한다.
 *    차단·타임아웃·구조 변경·빈 결과면 기존 파일을 절대 덮어쓰지 않는다.
 *  - 최대 24시간에 1회만 자동 확인(`maybeAutoUpdate`)하고, 수동 "메타 최신화"(`updateNow`)는 언제든 가능하다.
 *  - 실패해도 앱은 번들 assets(meta_comps_cache.json → meta_comps_19_2.json)로 계속 동작한다.
 *
 * 네트워크 예절: 요청은 호출당 GET 1회뿐(재시도/병렬 없음), 타임아웃 15초, 브라우저와 같은 User-Agent.
 */
object MetaUpdater {

    const val SOURCE_URL = "https://lolchess.gg/meta"
    const val CACHE_FILE = "meta_comps_cache.json"

    private const val PREFS_NAME = "meta_updater_prefs"
    private const val PREF_LAST_CHECK_MS = "last_check_ms"
    private const val PREF_LAST_SUCCESS_MS = "last_success_ms"
    private const val PREF_LAST_MESSAGE = "last_message"
    private const val PREF_LAST_PATCH = "last_patch"
    private const val PREF_LAST_COUNT = "last_count"

    const val CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    const val DEFAULT_TIMEOUT_MS = 15_000

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    private val NEXT_DATA_RE = Pattern.compile(
        "<script[^>]*\\bid=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL,
    )

    private val TIER_ORDER = listOf("S", "A", "B", "C", "D")
    private const val TIER_FALLBACK = "B"

    /** 롤체지지 itemRefs 의 조각 키 → handcrafted JSON/매처와 같은 영문 표기. */
    private val COMPONENT_DISPLAY = linkedMapOf(
        "BFSword" to "B.F. Sword",
        "TearOfTheGoddess" to "Tear of the Goddess",
        "NeedlesslyLargeRod" to "Needlessly Large Rod",
        "ChainVest" to "Chain Vest",
        "NegatronCloak" to "Negatron Cloak",
        "RecurveBow" to "Recurve Bow",
        "GiantsBelt" to "Giant's Belt",
        "SparringGloves" to "Sparring Gloves",
        "Spatula" to "Spatula",
        "FryingPan" to "Frying Pan",
    )

    /** 롤체지지 내부 키가 커뮤니티/영문 표기와 다른 아이템 → 추가 영문 별칭. */
    private val ITEM_EXTRA_ALIASES = mapOf(
        "BlueSentinel" to listOf("Blue Buff"),
        "Guardbreaker" to listOf("Striker's Flail"),
        "RunaansHurricane" to listOf("Kraken's Fury"),
        "ArcaneGauntlet" to listOf("Jeweled Gauntlet"),
        "IronWill" to listOf("Gargoyle Stoneplate"),
        "GuardianAngel" to listOf("Edge of Night"),
        "Redemption" to listOf("Spirit Visage"),
        "LordsEdge" to listOf("Deathblade"),
        "LudensEcho" to listOf("Archangel's Staff"),
        "RedBuffItem" to listOf("Red Buff"),
    )

    private val OFFENSIVE_TOKENS = listOf("scaleAD", "scaleAP", "scaleAS", "scaleCrit", "scaleDA", "TFTManaRegen")
    private val DEFENSIVE_TOKENS = listOf("scaleHealth", "scaleArmor", "scaleMR", "scaleSV", "scaleDR")

    private val PATCH_RE = Pattern.compile("(\\d+\\.\\d+[a-z]?)")
    private val DIGITS_RE = Pattern.compile("(\\d+)")
    private val NON_ALNUM_RE = Pattern.compile("[^a-z0-9]")
    private val TRAILING_LETTERS_RE = Pattern.compile("[a-z]+$")
    private val CAMEL_1_RE = Pattern.compile("([a-z0-9])([A-Z])")
    private val CAMEL_2_RE = Pattern.compile("([A-Z]+)([A-Z][a-z])")

    /** 갱신 결과 요약. UI/알림에 그대로 쓸 수 있는 문장을 담는다. */
    data class UpdateOutcome(
        val attempted: Boolean,
        val success: Boolean,
        val message: String,
        val compCount: Int = 0,
        val patch: String? = null,
        val fetchedAt: String? = null,
        val savedPath: String? = null,
        val errorKind: String? = null,
    )

    class MetaUpdateException(message: String, val kind: String) : Exception(message)

    // -------------------------------------------------------------------------
    // 공개 API
    // -------------------------------------------------------------------------

    /**
     * 앱 시작 시 호출: 마지막 확인이 24시간을 넘었거나 한 번도 없으면 `updateNow` 를 실행한다.
     * 24시간 이내면 아무 요청도 보내지 않는다(`attempted = false`).
     */
    fun maybeAutoUpdate(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        intervalMs: Long = CHECK_INTERVAL_MS,
    ): UpdateOutcome {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastCheck = prefs.getLong(PREF_LAST_CHECK_MS, 0L)
        val lastSuccess = prefs.getLong(PREF_LAST_SUCCESS_MS, 0L)
        if (lastCheck > 0L && nowMs - lastCheck in 0 until intervalMs) {
            val message = lastSummary(prefs) ?: "최근 24시간 내 확인 완료"
            return UpdateOutcome(
                attempted = false,
                success = lastSuccess > 0L,
                message = "최근 24시간 내 확인됨 · $message",
                compCount = prefs.getInt(PREF_LAST_COUNT, 0),
                patch = prefs.getString(PREF_LAST_PATCH, null),
            )
        }
        return updateNow(context, nowMs)
    }

    /** 즉시 1회 갱신 시도(수동 버튼 / 자동 갱신 공용). 실패해도 기존 캐시는 유지된다. */
    fun updateNow(context: Context, nowMs: Long = System.currentTimeMillis()): UpdateOutcome {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val fetchedAtIso = isoUtc(nowMs)
        return try {
            val html = fetchHtml(SOURCE_URL, DEFAULT_TIMEOUT_MS)
            val augNames = runCatching {
                val txt = app.assets.open("augment_names_19_2.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseAugmentNames(txt)
            }.getOrDefault(emptyMap())
            val jsonText = buildMetaJsonFromHtml(html, fetchedAtIso, augmentNames = augNames)
            val doc = JSONObject(jsonText)
            val validation = MetaMatcher.validateMetaJson(doc)
            if (!validation.ok) {
                throw MetaUpdateException("생성한 문서가 검증을 통과하지 못했습니다: ${validation.message}", "parse")
            }
            val file = saveCacheAtomic(app, jsonText)
            val count = doc.optJSONArray("comps")?.length() ?: 0
            val patch = if (doc.has("patch") && !doc.isNull("patch")) doc.optString("patch") else null
            val summary = "${formatLocalTime(nowMs)} · ${count}덱 · 패치 ${patch ?: "-"}"
            prefs.edit()
                .putLong(PREF_LAST_CHECK_MS, nowMs)
                .putLong(PREF_LAST_SUCCESS_MS, nowMs)
                .putString(PREF_LAST_MESSAGE, summary)
                .putString(PREF_LAST_PATCH, patch)
                .putInt(PREF_LAST_COUNT, count)
                .apply()
            UpdateOutcome(
                attempted = true,
                success = true,
                message = "메타 최신화 완료 · $summary",
                compCount = count,
                patch = patch,
                fetchedAt = fetchedAtIso,
                savedPath = file.absolutePath,
            )
        } catch (e: MetaUpdateException) {
            val kind = e.kind
            val label = when (kind) {
                "network" -> "네트워크 오류"
                "parse" -> "페이지 구조/파싱 오류"
                else -> "오류"
            }
            val message = "$label: ${e.message ?: ""} · 기존 캐시 유지"
            recordFailure(prefs, nowMs, message)
            UpdateOutcome(attempted = true, success = false, message = message, errorKind = kind)
        } catch (t: Throwable) {
            val message = "갱신 실패: ${t.message ?: t.javaClass.simpleName} · 기존 캐시 유지"
            recordFailure(prefs, nowMs, message)
            UpdateOutcome(attempted = true, success = false, message = message, errorKind = "unknown")
        }
    }

    /** 마지막 성공 시각(ms). 0 이면 앱 내 갱신 이력 없음. */
    fun lastSuccessMs(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(PREF_LAST_SUCCESS_MS, 0L)

    fun lastCheckMs(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(PREF_LAST_CHECK_MS, 0L)

    fun lastMessage(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_LAST_MESSAGE, null)

    private fun lastSummary(prefs: android.content.SharedPreferences): String? =
        prefs.getString(PREF_LAST_MESSAGE, null)

    private fun recordFailure(prefs: android.content.SharedPreferences, nowMs: Long, message: String) {
        prefs.edit()
            .putLong(PREF_LAST_CHECK_MS, nowMs)
            .putString(PREF_LAST_MESSAGE, message)
            .apply()
    }

    /** 파일 이름(예: filesDir/meta_comps_cache.json). */
    fun cacheFile(context: Context): File = File(context.applicationContext.filesDir, CACHE_FILE)

    // -------------------------------------------------------------------------
    // 1) 가져오기 (GET 1회)
    // -------------------------------------------------------------------------

    fun fetchHtml(url: String = SOURCE_URL, timeoutMs: Int = DEFAULT_TIMEOUT_MS): String {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9,en;q=0.6")
                useCaches = false
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                val hint = if (code == 401 || code == 403 || code == 429) "요청이 차단되었거나 거부되었습니다" else "서버가 오류를 반환했습니다"
                throw MetaUpdateException("HTTP $code — $hint", "network")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: MetaUpdateException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw MetaUpdateException("요청 시간 초과(${timeoutMs / 1000}초)", "network")
        } catch (e: Exception) {
            throw MetaUpdateException("네트워크 요청 실패: ${e.message ?: e.javaClass.simpleName}", "network")
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    // -------------------------------------------------------------------------
    // 2) __NEXT_DATA__ 파싱
    // -------------------------------------------------------------------------

    fun extractNextData(html: String): JSONObject {
        val m = NEXT_DATA_RE.matcher(html)
        if (!m.find()) {
            throw MetaUpdateException(
                "페이지에서 __NEXT_DATA__ 스크립트를 찾지 못했습니다. 사이트 개편·차단 페이지일 수 있습니다.",
                "parse",
            )
        }
        val json = m.group(1) ?: ""
        return try {
            JSONObject(json)
        } catch (e: Exception) {
            throw MetaUpdateException("__NEXT_DATA__ JSON 파싱 실패: ${e.message}", "parse")
        }
    }

    fun extractQueries(nextData: JSONObject): Map<String, Any> {
        val queries = nextData.optJSONObject("props")
            ?.optJSONObject("pageProps")
            ?.optJSONObject("dehydratedState")
            ?.optJSONArray("queries")
            ?: throw MetaUpdateException(
                "__NEXT_DATA__ 안에 props.pageProps.dehydratedState.queries 가 없습니다 (사이트 구조 변경 가능성).",
                "parse",
            )
        if (queries.length() == 0) {
            throw MetaUpdateException("dehydratedState.queries 가 비어 있습니다.", "parse")
        }
        val out = LinkedHashMap<String, Any>()
        for (i in 0 until queries.length()) {
            val q = queries.optJSONObject(i) ?: continue
            val keyArr = q.optJSONArray("queryKey") ?: continue
            if (keyArr.length() == 0) continue
            val name = keyArr.opt(0) as? String ?: continue
            val state = q.optJSONObject("state") ?: continue
            val data = state.opt("data") ?: continue
            if (data == JSONObject.NULL) continue
            out[name] = data
        }
        return out
    }

    // -------------------------------------------------------------------------
    // 3) 변환 도우미
    // -------------------------------------------------------------------------

    private fun camelToWords(key: String): String {
        var text = CAMEL_1_RE.matcher(key).replaceAll("$1 $2")
        text = CAMEL_2_RE.matcher(text).replaceAll("$1 $2")
        return text.replace("_", " ").trim()
    }

    private fun champCost(info: JSONObject?): Int {
        val cost = info?.optJSONArray("cost") ?: return 0
        if (cost.length() == 0) return 0
        val first = cost.opt(0)
        return if (first is Number) first.toInt() else 0
    }

    private fun isCarryItem(info: JSONObject?): Boolean {
        if (info == null) return false
        val fromDesc = info.strOrNull("fromDesc") ?: ""
        var offense = 0
        for (tok in OFFENSIVE_TOKENS) offense += countOccurrences(fromDesc, tok)
        var defense = 0
        for (tok in DEFENSIVE_TOKENS) defense += countOccurrences(fromDesc, tok)
        if (offense == 0 && defense == 0) {
            val desc = info.strOrNull("desc") ?: ""
            var hits = 0
            for (k in listOf("공격력", "주문력", "공격 속도", "치명타")) hits += countOccurrences(desc, k)
            return hits >= 1
        }
        return offense > defense
    }

    private fun countOccurrences(text: String, token: String): Int {
        if (token.isEmpty()) return 0
        var count = 0
        var from = 0
        while (true) {
            val idx = text.indexOf(token, from)
            if (idx < 0) break
            count++
            from = idx + token.length
        }
        return count
    }

    private data class PatchSet(
        val patch: String,
        val patchNumber: Int?,
        val revision: Int?,
        val setNumber: Int,
        val seasonRaw: String?,
    )

    private fun extractPatchAndSet(queries: Map<String, Any>): PatchSet {
        val exalted = queries["getMetaDeckExalted"] as? JSONObject ?: JSONObject()
        val guideData = queries["getGuideDecks"] as? JSONObject ?: JSONObject()
        val championsData = queries["championRefs"] as? JSONObject ?: JSONObject()

        var patch: String? = null
        var patchNumber: Int? = null
        var revision: Int? = null
        val revisions = exalted.optJSONArray("patchRevisions")
        if (revisions != null && revisions.length() > 0) {
            val first = revisions.optJSONObject(0)
            if (first != null) {
                val pv = first.strOrNull("patchVersion")?.trim()
                if (!pv.isNullOrEmpty()) patch = pv
                (first.opt("patch") as? Number)?.let { patchNumber = it.toInt() }
                (first.opt("revision") as? Number)?.let { revision = it.toInt() }
            }
        }
        if (patch.isNullOrEmpty()) {
            val guides = guideData.optJSONArray("guides")
            val firstGuide = if (guides != null && guides.length() > 0) guides.optJSONObject(0) else null
            val name = firstGuide?.strOrNull("name") ?: ""
            val m = PATCH_RE.matcher(name)
            if (m.find()) patch = m.group(1)
        }

        var seasonRaw: String? = null
        for (candidate in listOf(exalted.strOrNull("season"), championsData.strOrNull("season"))) {
            val s = candidate?.trim()
            if (!s.isNullOrEmpty()) {
                seasonRaw = s
                break
            }
        }
        if (seasonRaw == null) {
            val decks = guideData.optJSONArray("guideDecks")
            if (decks != null) {
                for (i in 0 until decks.length()) {
                    val deck = decks.optJSONObject(i) ?: continue
                    val s = deck.strOrNull("season")?.trim()
                    if (!s.isNullOrEmpty()) {
                        seasonRaw = s
                        break
                    }
                }
            }
        }

        var setNumber: Int? = null
        if (seasonRaw != null) {
            val m = DIGITS_RE.matcher(seasonRaw)
            if (m.find()) setNumber = m.group(1)?.toIntOrNull()
        }
        if (patch.isNullOrEmpty()) {
            throw MetaUpdateException("패치 버전(patchRevisions.patchVersion)을 확인하지 못했습니다 (사이트 구조 변경 가능성).", "parse")
        }
        if (setNumber == null) {
            throw MetaUpdateException("시즌(세트) 정보를 확인하지 못했습니다 (사이트 구조 변경 가능성).", "parse")
        }
        return PatchSet(patch, patchNumber, revision, setNumber, seasonRaw)
    }

    private class SlotCandidate(
        val champ: String,
        val items: List<String>,
        val carryItems: Int,
        val star: Int,
        val cost: Int,
        val order: Int,
    )

    /** v3.4: `augment_names_19_2.json` (key → 실제 한국어 이름) 파싱. */
    fun parseAugmentNames(jsonText: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val names = JSONObject(jsonText).optJSONObject("names") ?: return out
        val keys = names.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = names.optString(k)
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        return out
    }

    /** v3.4: 가이드 덱 이름 [증강명] · 전용(HeroAugment) · [상징] 근거로 필수 증강을 판별. */
    private fun requiredAugment(deckName: String, augKeys: List<String>, augNames: Map<String, String>): JSONObject? {
        val name = deckName.trim()
        val m = Pattern.compile("^\\[([^\\]]+)\\]\\s*(.*)$").matcher(name)
        if (m.find()) {
            val bracket = m.group(1)?.trim() ?: ""
            if (bracket == "상징") {
                val key = augKeys.firstOrNull { it.contains("Circlet") || it.contains("Crown") || it.contains("Emblem") }
                    ?: augKeys.firstOrNull()
                if (key != null) {
                    return JSONObject().apply {
                        put("key", key)
                        put("name_ko", augNames[key] ?: key)
                        put("kind", "emblem")
                        put("basis", "lolchess guideDeck 이름 \"[상징] …\" + data.augments의 상징(머리띠/왕관) 증강")
                    }
                }
            } else if (augKeys.isNotEmpty()) {
                val key = augKeys[0]
                return JSONObject().apply {
                    put("key", key)
                    put("name_ko", augNames[key] ?: bracket)
                    put("kind", "hero")
                    put("basis", "lolchess guideDeck 이름 \"[$bracket] …\" + data.augments[0] (전용 증강)")
                }
            }
        }
        if (augKeys.isNotEmpty() && augKeys[0].contains("HeroAugment")) {
            val key = augKeys[0]
            return JSONObject().apply {
                put("key", key)
                put("name_ko", augNames[key] ?: key)
                put("kind", "hero")
                put("basis", "lolchess data.augments[0] = 전용(Hero) 증강")
            }
        }
        return null
    }

    private fun deckToComp(
        deck: JSONObject,
        index: Int,
        champByKey: Map<String, JSONObject>,
        itemByKey: Map<String, JSONObject>,
        seenIds: MutableSet<String>,
        augmentNames: Map<String, String> = emptyMap(),
    ): JSONObject? {
        val data = deck.optJSONObject("data") ?: JSONObject()
        val slots = data.optJSONArray("slots") ?: JSONArray()

        val orderedUnits = ArrayList<String>()
        val slotByChamp = LinkedHashMap<String, Pair<JSONObject, ArrayList<String>>>()

        for (i in 0 until slots.length()) {
            val slot = slots.optJSONObject(i) ?: continue
            val rawChamp = slot.strOrNull("champion")?.trim() ?: continue
            if (rawChamp.isEmpty()) continue
            val champ = rawChamp
            val info = champByKey[champ]
            if (info != null && champCost(info) <= 0) continue
            val items = ArrayList<String>()
            val arr = slot.optJSONArray("items")
            if (arr != null) {
                for (k in 0 until arr.length()) {
                    val s = arr.opt(k) as? String ?: continue
                    items.add(s)
                }
            }
            val prev = slotByChamp[champ]
            if (prev == null) {
                slotByChamp[champ] = Pair(slot, items)
                orderedUnits.add(champ)
            } else {
                prev.second.addAll(items)
                slotByChamp[champ] = Pair(prev.first, prev.second)
            }
        }
        if (orderedUnits.isEmpty()) return null

        val candidates = ArrayList<SlotCandidate>()
        orderedUnits.forEachIndexed { order, champ ->
            val (slot, mergedItems) = slotByChamp.getValue(champ)
            val itemKeys = mergedItems.filter { itemByKey.containsKey(it) }
            val info = champByKey[champ]
            val starValue = slot.opt("star")
            val star = if (starValue is Number) starValue.toInt() else 0
            val carry = itemKeys.count { isCarryItem(itemByKey[it]) }
            candidates.add(SlotCandidate(champ, itemKeys, carry, star, champCost(info), order))
        }

        // 핵심 기물 = 캐리 아이템을 많이 든 기물 우선, 다음 아이템 수·성급·코스트·슬롯 순
        val ranked = candidates.sortedWith(
            compareBy<SlotCandidate> { -it.carryItems }
                .thenBy { -it.items.size }
                .thenBy { -it.star }
                .thenBy { -it.cost }
                .thenBy { it.order }
        )
        val core = ArrayList<SlotCandidate>()
        for (c in ranked) {
            if (c.items.isNotEmpty() && core.size < 3) core.add(c)
        }
        if (core.size < 3) {
            for (c in ranked) {
                if (core.contains(c)) continue
                if (c.star >= 3) core.add(c)
                if (core.size >= 3) break
            }
        }
        if (core.size < 3) {
            for (c in ranked) {
                if (!core.contains(c)) core.add(c)
                if (core.size >= 3) break
            }
        }
        val coreUnits = core.map { it.champ }
        val coreItems = ArrayList<String>()
        outer@ for (c in core) {
            for (itemKey in c.items) {
                if (!coreItems.contains(itemKey)) coreItems.add(itemKey)
                if (coreItems.size >= 3) break@outer
            }
        }

        val componentsHint = JSONObject()
        for (itemKey in coreItems) {
            val recipe = itemByKey[itemKey]?.optJSONArray("compositions")
            if (recipe != null && recipe.length() > 0) {
                val arr = JSONArray()
                for (k in 0 until recipe.length()) {
                    val c = recipe.optString(k)
                    arr.put(COMPONENT_DISPLAY[c] ?: camelToWords(c))
                }
                componentsHint.put(itemKey, arr)
            } else {
                componentsHint.put(itemKey, JSONObject.NULL)
            }
        }

        val name = deck.strOrNull("name")?.trim().takeUnless { it.isNullOrEmpty() } ?: "롤체지지 덱 ${index + 1}"
        val tierRaw = (deck.strOrNull("tier") ?: "").trim().uppercase(Locale.ROOT)
        val tier = if (tierRaw in TIER_ORDER) tierRaw else TIER_FALLBACK

        val has3Star = candidates.any { it.star >= 3 }
        val archetype = if (name.contains("리롤") || has3Star) "slowroll" else "fast8"
        val playstyle = if (archetype == "slowroll") "Slow Roll" else "Fast 8"

        val rawId = (deck.strOrNull("teamBuilderKey") ?: "").trim().lowercase(Locale.ROOT)
        val cleanedId = NON_ALNUM_RE.matcher(rawId).replaceAll("")
        val baseId = "lc_" + (if (cleanedId.isNotEmpty()) cleanedId.take(10) else String.format(Locale.US, "deck%02d", index + 1))
        var compId = baseId
        var suffix = 1
        while (compId in seenIds) {
            suffix++
            compId = "${baseId}_$suffix"
        }
        seenIds.add(compId)

        val noteBits = ArrayList<String>()
        noteBits.add("롤체지지(lolchess.gg) 가이드 덱 자동 수집")
        if ((deck.strOrNull("tag") ?: "").lowercase(Locale.ROOT) == "hot") noteBits.add("HOT 덱")
        (deck.opt("cost") as? Number)?.let { noteBits.add("보드 총 코스트 ${it.toInt()}") }
        noteBits.add("주력 캐리: ${coreUnits.joinToString(", ")}")
        if ((deck.strOrNull("tier") ?: "").isBlank()) noteBits.add("원본 티어 표기 없음 → ${TIER_FALLBACK}로 처리")
        noteBits.add("운영 성향은 3성 기물 여부로 추정")

        return JSONObject().apply {
            put("id", compId)
            put("name_ko", name)
            put("name_en", coreUnits.joinToString(" / "))
            put("tier", tier)
            put("playstyle", playstyle)
            put("archetype", archetype)
            put("avg_place", JSONObject.NULL)
            put("top4_rate", JSONObject.NULL)
            put("core_units", JSONArray(coreUnits))
            put("all_units", JSONArray(orderedUnits))
            put("core_items", JSONArray(coreItems))
            put("components_hint", componentsHint)
            // v3.1: 기물별 실제 슬롯 아이템/성급 보존 (캐리별 3신기 · 초밥 조각 · 하위캐리 이행용)
            val unitItemsJson = JSONObject()
            val unitStarsJson = JSONObject()
            for (c in candidates) {
                if (c.items.isNotEmpty()) unitItemsJson.put(c.champ, JSONArray(c.items))
                if (c.star > 0) unitStarsJson.put(c.champ, c.star)
            }
            put("unit_items", unitItemsJson)
            put("unit_stars", unitStarsJson)
            // v3.4: lolchess guideDeck data.augments (추천 증강 key + 한국어 이름 + 필수 증강 근거)
            val augKeys = ArrayList<String>()
            val augArr = data.optJSONArray("augments")
            if (augArr != null) {
                for (k in 0 until augArr.length()) {
                    val a = augArr.opt(k) as? String ?: continue
                    if (a.isNotBlank()) augKeys.add(a.trim())
                }
            }
            put("augments", JSONArray(augKeys))
            put("augments_ko", JSONArray(augKeys.map { augmentNames[it] ?: it }))
            requiredAugment(name, augKeys, augmentNames)?.let { put("required_augment", it) }
            put("notes_ko", noteBits.joinToString(" · "))
            put("source_id", deck.strOrNull("teamBuilderKey")?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
        }
    }

    private fun buildAliases(champions: List<JSONObject>, items: List<JSONObject>, comps: List<JSONObject>): JSONObject {
        val unitAliases = JSONObject()
        for (champ in champions) {
            val key = champ.strOrNull("key") ?: continue
            if (key.isEmpty()) continue
            val alts = JSONArray()
            val ko = champ.strOrNull("name")
            if (!ko.isNullOrEmpty() && ko != key) alts.put(ko)
            unitAliases.put(key, alts)
        }

        val usedItems = HashSet<String>()
        for (comp in comps) {
            val arr = comp.optJSONArray("core_items") ?: continue
            for (i in 0 until arr.length()) arr.optString(i).let { if (it.isNotEmpty()) usedItems.add(it) }
        }
        val itemAliases = JSONObject()
        for (item in items) {
            val key = item.strOrNull("key") ?: continue
            if (key.isEmpty()) continue
            val isNormal = item.optBoolean("isNormal", false)
            if (!isNormal && key !in usedItems) continue
            val alts = JSONArray()
            val ko = item.strOrNull("name")
            if (!ko.isNullOrEmpty() && ko != key) alts.put(ko)
            for (extra in ITEM_EXTRA_ALIASES[key].orEmpty()) {
                var exists = false
                for (i in 0 until alts.length()) if (alts.optString(i) == extra) exists = true
                if (!exists) alts.put(extra)
            }
            itemAliases.put(key, alts)
        }

        val koByKey = HashMap<String, String>()
        for (item in items) {
            val key = item.strOrNull("key") ?: continue
            val ko = item.strOrNull("name") ?: continue
            koByKey[key] = ko
        }
        val componentAliases = JSONObject()
        for ((compKey, display) in COMPONENT_DISPLAY) {
            val alts = JSONArray()
            val ko = koByKey[compKey]
            if (!ko.isNullOrEmpty() && ko != display) alts.put(ko)
            componentAliases.put(display, alts)
        }
        return JSONObject().apply {
            put("units", unitAliases)
            put("items", itemAliases)
            put("components", componentAliases)
        }
    }

    // -------------------------------------------------------------------------
    // 4) 문서 생성
    // -------------------------------------------------------------------------

    /** HTML → meta_comps_cache.json 과 같은 스키마의 JSON 문자열. 실패 시 [MetaUpdateException]. */
    fun buildMetaJsonFromHtml(
        html: String,
        fetchedAtIso: String,
        sourceUrl: String = SOURCE_URL,
        augmentNames: Map<String, String> = emptyMap(),
    ): String {
        val nextData = extractNextData(html)
        return buildMetaJsonFromNextData(nextData, fetchedAtIso, sourceUrl, augmentNames)
    }

    fun buildMetaJsonFromNextData(
        nextData: JSONObject,
        fetchedAtIso: String,
        sourceUrl: String = SOURCE_URL,
        augmentNames: Map<String, String> = emptyMap(),
    ): String {
        val queries = extractQueries(nextData)

        val championData = queries["championRefs"] as? JSONObject
        val championsArr = championData?.optJSONArray("champions")
        if (championsArr == null || championsArr.length() == 0) {
            throw MetaUpdateException("championRefs.champions 목록이 없거나 비어 있습니다 (사이트 구조 변경 가능성).", "parse")
        }
        val itemData = queries["itemRefs"] as? JSONObject
        val itemsArr = itemData?.optJSONArray("items")
        if (itemsArr == null || itemsArr.length() == 0) {
            throw MetaUpdateException("itemRefs.items 목록이 없거나 비어 있습니다 (사이트 구조 변경 가능성).", "parse")
        }
        val guideData = queries["getGuideDecks"] as? JSONObject
        val guideDecks = guideData?.optJSONArray("guideDecks")
        if (guideDecks == null || guideDecks.length() == 0) {
            throw MetaUpdateException("getGuideDecks.guideDecks 목록이 없거나 비어 있습니다 (사이트 구조 변경 가능성).", "parse")
        }

        val ps = extractPatchAndSet(queries)
        val patchBase = TRAILING_LETTERS_RE.matcher(ps.patch).replaceAll("")

        val champions = (0 until championsArr.length()).mapNotNull { championsArr.optJSONObject(it) }
        val items = (0 until itemsArr.length()).mapNotNull { itemsArr.optJSONObject(it) }

        val champByKey = HashMap<String, JSONObject>()
        for (c in champions) {
            val key = c.strOrNull("key") ?: continue
            champByKey[key] = c
        }
        val itemByKey = HashMap<String, JSONObject>()
        for (it in items) {
            val key = it.strOrNull("key") ?: continue
            itemByKey[key] = it
        }

        val comps = ArrayList<JSONObject>()
        val seenIds = HashSet<String>()
        for (index in 0 until guideDecks.length()) {
            val deck = guideDecks.optJSONObject(index) ?: continue
            val comp = deckToComp(deck, index, champByKey, itemByKey, seenIds, augmentNames)
            if (comp != null) comps.add(comp)
        }
        if (comps.isEmpty()) {
            throw MetaUpdateException("guideDecks 에서 변환할 수 있는 덱이 0개입니다 (구조 변경 가능성).", "parse")
        }

        val aliases = buildAliases(champions, items, comps)

        val exalted = queries["getMetaDeckExalted"] as? JSONObject ?: JSONObject()
        val exaltedBody = exalted.optJSONObject("metaDeckExalted") ?: JSONObject()
        val sourceMeta = JSONObject().apply {
            put("patch_number", ps.patchNumber ?: JSONObject.NULL)
            put("revision", ps.revision ?: JSONObject.NULL)
            put("season_raw", ps.seasonRaw ?: JSONObject.NULL)
            put("stats_updated_at", msToIso(exaltedBody.opt("updatedAt")) ?: JSONObject.NULL)
            put("stats_matches", exaltedBody.opt("matches") ?: JSONObject.NULL)
            put("stats_source_days", exaltedBody.opt("sourceDays") ?: JSONObject.NULL)
            put("stats_shard", exaltedBody.strOrNull("shard") ?: JSONObject.NULL)
            put("guide_decks_in_source", guideDecks.length())
        }

        val doc = JSONObject().apply {
            put("schema_version", MetaMatcher.SCHEMA_VERSION)
            put("patch", ps.patch)
            put("patch_base", patchBase)
            put("set", ps.setNumber)
            put("set_name_ko", "세트 ${ps.setNumber}")
            put("region", "KR")
            put("fetched_at", fetchedAtIso)
            put("source_url", sourceUrl)
            put("source", "lolchess.gg /meta (__NEXT_DATA__ · dehydratedState.queries · getGuideDecks)")
            put("source_meta", sourceMeta)
            put(
                "data_note_ko",
                "롤체지지 /meta 페이지의 서버사이드 JSON 에서 자동 생성한 캐시입니다. " +
                    "가이드 덱(getGuideDecks)을 매처 스키마로 변환했고, 통계 기반 덱(getMetaDeckExalted)은 " +
                    "코어 기물 구성이 달라 직접 연결하지 않아 avg_place/top4_rate 는 null 입니다" +
                    "(null 이면 매처가 티어 중심으로 채점).",
            )
            put("aliases", aliases)
            put("comps", JSONArray(comps))
        }
        return doc.toString(2)
    }

    // -------------------------------------------------------------------------
    // 5) 저장 (원자적 교체)
    // -------------------------------------------------------------------------

    /** 임시 파일에 쓰고 rename(같은 파일시스템) → 실패 시 기존 파일 보존. */
    fun saveCacheAtomic(context: Context, jsonText: String): File {
        val dir = context.applicationContext.filesDir
        if (!dir.exists()) dir.mkdirs()
        val target = File(dir, CACHE_FILE)
        val tmp = File(dir, "$CACHE_FILE.tmp")
        try {
            tmp.writeText(jsonText, Charsets.UTF_8)
            if (target.exists() && !target.delete()) {
                // rename 이 덮어쓰지 못하는 파일시스템 대비
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            } else if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        return target
    }

    // -------------------------------------------------------------------------
    // 유틸
    // -------------------------------------------------------------------------

    fun isoUtc(ms: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(ms))
    }

    private fun msToIso(value: Any?): String? {
        val ms = (value as? Number)?.toLong() ?: return null
        if (ms <= 0) return null
        return try {
            isoUtc(ms)
        } catch (_: Exception) {
            null
        }
    }

    fun formatLocalTime(ms: Long): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.US)
        fmt.timeZone = TimeZone.getDefault()
        return fmt.format(Date(ms))
    }

    private fun JSONObject.strOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val v = opt(key) ?: return null
        return if (v is String) v else v.toString()
    }
}
