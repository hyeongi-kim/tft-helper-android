package com.tfthelper.item

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min

/** 아이템 종류. */
enum class ItemKind(val labelKo: String) {
    NORMAL("완성 아이템"),
    ARTIFACT("유물"),
    RADIANT("빛나는 아이템"),
    COMPONENT("조각"),
    MASTERWORK("걸작 업그레이드"),
}

/**
 * lolchess.gg itemRefs `fromDesc` 에서 뽑은 아이템 능력치(원문 수치 그대로).
 *
 * 예: `%i:scaleAD% +35%` → ad=35.0, `%i:scaleHealth% +400` → health=400.0.
 */
data class ItemStats(
    val ad: Double = 0.0,
    val ap: Double = 0.0,
    val attackSpeed: Double = 0.0,
    val crit: Double = 0.0,
    val health: Double = 0.0,
    val armor: Double = 0.0,
    val mr: Double = 0.0,
    val mana: Double = 0.0,
    val omnivamp: Double = 0.0,
    val damageAmp: Double = 0.0,
    val damageReduction: Double = 0.0,
) {
    /** 정규화 차원(합산·가중치 계산용). 1.0 ≈ 일반 아이템 한 줄 수치. */
    fun normalized(): DoubleArray = doubleArrayOf(
        ad / 25.0,
        ap / 25.0,
        attackSpeed / 20.0,
        crit / 20.0,
        health / 250.0,
        armor / 30.0,
        mr / 30.0,
        mana / 2.0,
        omnivamp / 15.0,
        damageAmp / 10.0,
        damageReduction / 10.0,
    )

    operator fun plus(other: ItemStats): ItemStats = ItemStats(
        ad = ad + other.ad,
        ap = ap + other.ap,
        attackSpeed = attackSpeed + other.attackSpeed,
        crit = crit + other.crit,
        health = health + other.health,
        armor = armor + other.armor,
        mr = mr + other.mr,
        mana = mana + other.mana,
        omnivamp = omnivamp + other.omnivamp,
        damageAmp = damageAmp + other.damageAmp,
        damageReduction = damageReduction + other.damageReduction,
    )

    val isEmpty: Boolean
        get() = ad == 0.0 && ap == 0.0 && attackSpeed == 0.0 && crit == 0.0 && health == 0.0 &&
            armor == 0.0 && mr == 0.0 && mana == 0.0 && omnivamp == 0.0 && damageAmp == 0.0 && damageReduction == 0.0

    /** 화면/이유 표시용 대표 능력치 줄 (예: "공격력 +35% · 공격속도 +25%"). */
    fun summaryKo(maxParts: Int = 3): String {
        val parts = ArrayList<String>()
        fun add(v: Double, label: String, suffix: String) {
            if (v != 0.0) parts.add("$label +${fmt(v)}$suffix")
        }
        // 비중이 큰 순서대로 보여준다.
        add(ad, "공격력", "%")
        add(ap, "주문력", "%")
        add(attackSpeed, "공격속도", "%")
        add(crit, "치명타", "%")
        add(damageAmp, "피해 증폭", "%")
        add(health, "체력", "")
        add(armor, "방어력", "")
        add(mr, "마법 저항", "")
        add(mana, "마나 재생", "")
        add(omnivamp, "피해 흡혈", "%")
        add(damageReduction, "피해 감소", "%")
        return if (parts.isEmpty()) "능력치 없음" else parts.take(maxParts).joinToString(" · ")
    }

    private fun fmt(v: Double): String = if (v == Math.floor(v)) v.toInt().toString() else v.toString()

    companion object {
        private val STAT_TOKEN_RE = Regex("%i:([A-Za-z0-9_]+)%\\s*\\+?\\s*([0-9]+(?:\\.[0-9]+)?)")

        /** lolchess `fromDesc` 문자열을 [ItemStats] 로 변환한다. 모르는 토큰은 무시. */
        fun parseFromDesc(fromDesc: String?): ItemStats {
            if (fromDesc.isNullOrBlank()) return ItemStats()
            var ad = 0.0
            var ap = 0.0
            var atkSpeed = 0.0
            var crit = 0.0
            var health = 0.0
            var armor = 0.0
            var mr = 0.0
            var mana = 0.0
            var omnivamp = 0.0
            var dmgAmp = 0.0
            var dr = 0.0
            for (m in STAT_TOKEN_RE.findAll(fromDesc)) {
                val v = m.groupValues[2].toDoubleOrNull() ?: continue
                when (m.groupValues[1]) {
                    "scaleAD" -> ad += v
                    "scaleAP" -> ap += v
                    "scaleAS" -> atkSpeed += v
                    "scaleCrit" -> crit += v
                    "scaleHealth" -> health += v
                    "scaleArmor" -> armor += v
                    "scaleMR" -> mr += v
                    "scaleSV" -> omnivamp += v
                    "scaleDA" -> dmgAmp += v
                    "scaleDR" -> dr += v
                    "TFTManaRegen", "Mana" -> mana += v
                }
            }
            return ItemStats(ad, ap, atkSpeed, crit, health, armor, mr, mana, omnivamp, dmgAmp, dr)
        }
    }
}

/** 카탈로그의 아이템 한 건. */
data class CatalogItem(
    val key: String,
    val nameKo: String,
    val kind: ItemKind,
    val stats: ItemStats,
    val fromDesc: String,
    val descKo: String,
    val compositions: List<String> = emptyList(),
    val baseKey: String? = null,
    val baseNameKo: String? = null,
    val isUnique: Boolean = false,
)

/**
 * Set 19 아이템 카탈로그 (`assets/item_catalog_19_2.json`).
 *
 * 롤체지지(lolchess.gg) `/meta` itemRefs 실데이터에서 추출한
 * 일반 완성 아이템 39 · 유물 32 · 빛나는 아이템 36 · 조각 10 · 걸작 업그레이드 설명만 담는다.
 * 공식 승률/픽률은 이 데이터에 없다 — 적합도는 순수 능력치 기반 규칙 점수다.
 */
class ItemCatalog(
    val set: Int?,
    val patch: String?,
    val source: String,
    val noteKo: String,
    val components: List<CatalogItem>,
    val normal: List<CatalogItem>,
    val artifacts: List<CatalogItem>,
    val radiants: List<CatalogItem>,
    val masterwork: CatalogItem?,
) {
    private val byKey: Map<String, CatalogItem> by lazy {
        val m = LinkedHashMap<String, CatalogItem>()
        for (list in listOf(components, normal, artifacts, radiants)) {
            for (item in list) m[item.key] = item
        }
        masterwork?.let { m[it.key] = it }
        m
    }

    /** 한국어 이름 정규화(공백/기호 제거) → 아이템. 유물/빛나는 아이템의 **엄격 매칭**에 쓴다. */
    private val strictByName: Map<String, CatalogItem> by lazy {
        val m = LinkedHashMap<String, CatalogItem>()
        for (item in artifacts + radiants) {
            val n = normalize(item.nameKo)
            if (n.isNotEmpty() && !m.containsKey(n)) m[n] = item
        }
        m
    }

    private val byNormalizedName: Map<String, CatalogItem> by lazy {
        val m = LinkedHashMap<String, CatalogItem>()
        for (list in listOf(components, normal, artifacts, radiants)) {
            for (item in list) {
                val n = normalize(item.nameKo)
                if (n.isNotEmpty() && !m.containsKey(n)) m[n] = item
            }
        }
        m
    }

    private val radiantByBase: Map<String, CatalogItem> by lazy {
        val m = LinkedHashMap<String, CatalogItem>()
        for (r in radiants) {
            r.baseKey?.let { m.putIfAbsent(it, r) }
        }
        m
    }

    fun entry(key: String): CatalogItem? = byKey[key]

    fun entryByName(raw: String): CatalogItem? {
        val n = normalize(raw)
        if (n.isEmpty()) return null
        return byNormalizedName[n] ?: byKey[raw.trim()]
    }

    /**
     * 유물/빛나는 아이템 **엄격** 이름 매칭(OCR 노이즈 오매칭 방지).
     * 정규화 이름이 정확히 같거나, 앞부분이 이름과 일치하고 남는 글자가 2자 이하(OCR 꼬리표)일 때만 채택한다.
     */
    fun matchStrictSpecialItem(raw: String): CatalogItem? {
        val n = normalize(raw)
        if (n.length < 2) return null
        strictByName[n]?.let { return it }
        var best: CatalogItem? = null
        var bestLen = 0
        for ((name, item) in strictByName) {
            if (name.length < 2) continue
            if (n.startsWith(name) && n.length - name.length <= 2 && name.length > bestLen) {
                best = item
                bestLen = name.length
            }
        }
        return best
    }

    /** OCR 엄격 매칭용 (정규화 이름 → 표시 이름) 목록. */
    fun strictSpecialNameIndex(): List<Pair<String, String>> =
        strictByName.entries.map { it.key to it.value.nameKo }

    /** 유물/빛나는 아이템(선택지)만. */
    fun specialItems(): List<CatalogItem> = artifacts + radiants

    /** 일반 아이템 key → 빛나는 아이템. 없으면 null. */
    fun radiantFor(baseKey: String): CatalogItem? = radiantByBase[baseKey]

    /** 일반 아이템 key → 제작 조각 표시 이름(예: "B.F. Sword"). 카탈로그에 없으면 빈 목록. */
    fun componentsFor(itemKey: String): List<String> {
        val e = byKey[itemKey] ?: return emptyList()
        return e.compositions
    }

    fun statsOf(itemKey: String): ItemStats? = byKey[itemKey]?.stats

    fun profile(itemKey: String): ItemStats =
        aggregate(listOfNotNull(byKey[itemKey], byKey[itemKey]?.baseKey?.let { byKey[it] }))

    companion object {
        const val ASSET_NAME = "item_catalog_19_2.json"

        fun normalize(text: String?): String {
            if (text == null) return ""
            val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)
            return Regex("[^0-9a-z가-힣]").replace(nfkc, "")
        }

        fun aggregate(items: List<CatalogItem>): ItemStats {
            var acc = ItemStats()
            for (item in items) acc += item.stats
            return acc
        }

        fun parse(jsonText: String): ItemCatalog {
            val root = JSONObject(jsonText)
            val comps = parseSection(root, "components", ItemKind.COMPONENT)
            val normals = parseSection(root, "normal", ItemKind.NORMAL) { o ->
                val arr = o.optJSONArray("compositions")
                val list = ArrayList<String>()
                if (arr != null) for (i in 0 until arr.length()) list.add(arr.optString(i, ""))
                list.filter { it.isNotBlank() }
            }
            val artifacts = parseSection(root, "artifacts", ItemKind.ARTIFACT)
            val radiants = parseSection(root, "radiants", ItemKind.RADIANT)
            val mwObj = root.optJSONObject("masterwork")
            val masterwork = mwObj?.let {
                CatalogItem(
                    key = it.optString("key", "MasterworkUpgrade"),
                    nameKo = it.optString("name_ko", "걸작 업그레이드"),
                    kind = ItemKind.MASTERWORK,
                    stats = ItemStats(),
                    fromDesc = "",
                    descKo = it.optString("desc_ko", ""),
                )
            }
            return ItemCatalog(
                set = if (root.has("set")) root.optInt("set") else null,
                patch = root.optString("patch", "").takeIf { it.isNotBlank() },
                source = root.optString("source", ""),
                noteKo = root.optString("note_ko", ""),
                components = comps,
                normal = normals,
                artifacts = artifacts,
                radiants = radiants,
                masterwork = masterwork,
            )
        }

        private fun parseSection(
            root: JSONObject,
            name: String,
            kind: ItemKind,
            extra: (JSONObject) -> List<String> = { emptyList() },
        ): List<CatalogItem> {
            val arr = root.optJSONArray(name) ?: return emptyList()
            val out = ArrayList<CatalogItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val key = o.optString("key", "")
                if (key.isBlank()) continue
                val fromDesc = o.optString("from_desc", "")
                out.add(
                    CatalogItem(
                        key = key,
                        nameKo = o.optString("name_ko", key),
                        kind = kind,
                        stats = ItemStats.parseFromDesc(fromDesc),
                        fromDesc = fromDesc,
                        descKo = o.optString("desc_ko", ""),
                        compositions = extra(o),
                        baseKey = o.optString("base_key", "").takeIf { it.isNotBlank() },
                        baseNameKo = o.optString("base_name_ko", "").takeIf { it.isNotBlank() },
                        isUnique = o.optBoolean("is_unique", false),
                    )
                )
            }
            return out
        }

        fun loadFromAssets(context: Context, assetName: String = ASSET_NAME): ItemCatalog {
            val text = context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parse(text)
        }

        fun approximateScore100(raw: Double): Int {
            if (raw <= 0.0) return 0
            return min(99, Math.round(100.0 * raw / (raw + 2.0)).toInt())
        }
    }
}
