package com.tfthelper.item

import com.tfthelper.guide.BuildGuide
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.MetaDocument
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.PlayerState
import kotlin.math.max

/** 캐리 역할 구분. */
enum class CarryRole(val labelKo: String, val priority: Int) {
    MAIN_CARRY("메인 캐리", 0),
    TANK("탱커", 1),
    SUB_CARRY("서브 캐리", 2),
}

/** 한 기물의 목표 아이템 묶음(3신기). */
data class CarryGroup(
    val role: CarryRole,
    val roleLabelKo: String,
    val unitKey: String,
    val unitNameKo: String,
    val cost: Int,
    val star: Int?,
    val itemKeys: List<String>,
    val itemNamesKo: List<String>,
    val archetype: CarryArchetype,
    val stats: ItemStats?,
    val fromPerUnitData: Boolean,
)

/** 목표 아이템 하나의 현재 진행 상태. */
data class TargetItem(
    val itemKey: String,
    val nameKo: String,
    val role: CarryRole,
    val roleLabelKo: String,
    val unitKey: String,
    val unitNameKo: String,
    val slotIndex: Int,
    val components: List<String>,
    val componentsKo: List<String>,
    val held: Boolean,
    val craftableNow: Boolean,
    val missingComponentsKo: List<String>,
)

/** 초밥집(공동 선택) 조각 우선순위 한 줄. */
data class ComponentRank(
    val rank: Int,
    val componentKey: String,
    val nameKo: String,
    val shortNameKo: String,
    val count: Int,
    val demand: Double,
    val forItemsKo: List<String>,
) {
    val labelKo: String get() = if (count > 1) "$shortNameKo×$count" else shortNameKo
}

/** v3.1 아이템 우선순위 분석 결과. */
data class ItemPriorityReport(
    val compId: String,
    val compNameKo: String,
    val hasPerUnitData: Boolean,
    val carries: List<CarryGroup>,
    val mainCarry: CarryGroup?,
    val subCarries: List<CarryGroup>,
    val tank: CarryGroup?,
    val targets: List<TargetItem>,
    val craftableNowKo: List<String>,
    val heldTargetsKo: List<String>,
    val componentRanks: List<ComponentRank>,
    val notesKo: List<String>,
) {
    /** "초밥: 여눈 > 대검" 처럼 짧은 한 줄. 조각 정보가 없으면 null. */
    val carouselShortKo: String?
        get() = if (componentRanks.isEmpty()) null
        else "초밥: " + componentRanks.take(2).joinToString(" > ") { it.labelKo }
}

/**
 * v3.1 캐리별 3신기 · 초밥집(회전초밥) 조각 1·2·3순위 계산기.
 *
 * - 기물별 아이템은 롤체지지 guideDeck `slots[].items` 실데이터(`CompDefinition.unitItems`)만 사용한다.
 *   (기물별 배정이 없는 덱은 덱 단위 `coreItems` 로 폴백하고 그 사실을 notes/`fromPerUnitData` 에 남긴다)
 * - 조각(초밥) 우선순위: 목표 완성 아이템을 실제 제작 조각으로 분해하고,
 *   현재 보유 완성 아이템(`items`)과 조각(`components`)을 먼저 차감한 뒤
 *   남은 수요를 역할(메인 캐리 > 탱커 > 서브 캐리) × 슬롯 순서 가중치로 정렬한다.
 * - 지어낸 아이템/승률은 쓰지 않는다.
 */
class ItemPriorityAdvisor(
    private val catalog: ItemCatalog?,
    private val guide: BuildGuide? = null,
) {

    fun analyze(comp: CompDefinition, state: PlayerState, doc: MetaDocument): ItemPriorityReport {
        val heldItems = resolveHeldItems(state.items, doc)
        val heldComponents = resolveHeldComponents(state.components, doc)
        val notes = ArrayList<String>()

        val carries = buildCarries(comp, doc, notes)
        val hasPerUnit = comp.unitItems.values.any { it.isNotEmpty() }

        // 역할 우선순위(메인 캐리 → 탱커 → 서브 캐리)로 목표 아이템을 펼친다.
        val orderedTargets = ArrayList<Pair<CarryGroup, Int>>()
        carries.sortedWith(compareBy<CarryGroup> { it.role.priority }.thenBy { roleUnitOrder(comp, it.unitKey) })
            .forEach { group ->
                val maxItems = if (group.role == CarryRole.MAIN_CARRY) 3 else 3
                group.itemKeys.take(maxItems).forEachIndexed { idx, _ -> orderedTargets.add(group to idx) }
            }

        val remainingItems = HashMap(heldItems)
        val remainingComponents = HashMap(heldComponents)
        val targets = ArrayList<TargetItem>()
        val craftable = ArrayList<String>()

        for ((group, slotIndex) in orderedTargets) {
            val itemKey = group.itemKeys[slotIndex]
            val nameKo = group.itemNamesKo[slotIndex]
            val recipe = recipeFor(comp, itemKey)
            val recipeKo = recipe.map { componentKo(doc, it) }
            var held = false
            var craftableNow = false
            val missing = ArrayList<String>()

            val heldCount = remainingItems[itemKey] ?: 0
            if (heldCount > 0) {
                remainingItems[itemKey] = heldCount - 1
                held = true
            } else if (recipe.isNotEmpty()) {
                // 보유 조각으로 지금 바로 조합 가능한지 확인(우선순위가 높은 아이템부터 조각을 배정한다).
                val need = HashMap<String, Int>()
                for (c in recipe) need[c] = (need[c] ?: 0) + 1
                val canCraft = need.all { (c, n) -> (remainingComponents[c] ?: 0) >= n }
                if (canCraft) {
                    for ((c, n) in need) remainingComponents[c] = (remainingComponents[c] ?: 0) - n
                    craftableNow = true
                    craftable.add(nameKo)
                } else {
                    // 있는 조각은 먼저 채워 넣고, 부족한 조각만 남긴다.
                    for (c in recipe) {
                        val have = remainingComponents[c] ?: 0
                        if (have > 0) {
                            remainingComponents[c] = have - 1
                        } else {
                            missing.add(componentKo(doc, c))
                        }
                    }
                }
            } else if (itemKey.isNotBlank()) {
                notes.add("${nameKo}: 제작 조각 정보 없음(조각 분해 불가)")
            }

            targets.add(
                TargetItem(
                    itemKey = itemKey,
                    nameKo = nameKo,
                    role = group.role,
                    roleLabelKo = group.roleLabelKo,
                    unitKey = group.unitKey,
                    unitNameKo = group.unitNameKo,
                    slotIndex = slotIndex,
                    components = recipe,
                    componentsKo = recipeKo,
                    held = held,
                    craftableNow = craftableNow,
                    missingComponentsKo = missing,
                )
            )
        }

        // 조각 수요 집계
        val demand = LinkedHashMap<String, Double>()
        val demandCount = LinkedHashMap<String, Int>()
        val demandItems = LinkedHashMap<String, LinkedHashSet<String>>()
        for ((group, slotIndex) in orderedTargets) {
            val itemKey = group.itemKeys[slotIndex]
            val t = targets.firstOrNull { it.itemKey == itemKey && it.unitKey == group.unitKey && it.slotIndex == slotIndex }
            if (t == null || t.held || t.craftableNow) continue
            val recipeSize = max(1, t.components.size)
            val roleBase = when (group.role) {
                CarryRole.MAIN_CARRY -> 100.0
                CarryRole.TANK -> 70.0
                CarryRole.SUB_CARRY -> 45.0
            }
            val slotFactor = when (slotIndex) {
                0 -> 1.0
                1 -> 0.78
                else -> 0.58
            }
            val itemWeight = roleBase * slotFactor
            for (missingKo in t.missingComponentsKo) {
                val canonical = canonicalComponentOf(doc, missingKo)
                demand[canonical] = (demand[canonical] ?: 0.0) + itemWeight / recipeSize
                demandCount[canonical] = (demandCount[canonical] ?: 0) + 1
                demandItems.getOrPut(canonical) { LinkedHashSet() }.add(t.nameKo)
            }
        }
        val componentRanks = demand.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Double>> { it.value }
                    .thenByDescending { demandCount[it.key] ?: 0 }
                    .thenBy { componentKo(doc, it.key) }
            )
            .mapIndexed { i, e ->
                val ko = componentKo(doc, e.key)
                ComponentRank(
                    rank = i + 1,
                    componentKey = e.key,
                    nameKo = ko,
                    shortNameKo = shortKo(ko),
                    count = demandCount[e.key] ?: 1,
                    demand = Math.round(e.value * 100.0) / 100.0,
                    forItemsKo = demandItems[e.key]?.toList() ?: emptyList(),
                )
            }

        val mainCarry = carries.firstOrNull { it.role == CarryRole.MAIN_CARRY }
        val tank = carries.firstOrNull { it.role == CarryRole.TANK }
        val subs = carries.filter { it.role == CarryRole.SUB_CARRY }

        if (!hasPerUnit) {
            notes.add("이 덱은 기물별 아이템 배정 데이터가 없어 덱 단위 핵심 아이템으로 표시합니다.")
        }
        return ItemPriorityReport(
            compId = comp.id,
            compNameKo = comp.nameKo,
            hasPerUnitData = hasPerUnit,
            carries = carries.sortedWith(compareBy<CarryGroup> { it.role.priority }.thenBy { roleUnitOrder(comp, it.unitKey) }),
            mainCarry = mainCarry,
            subCarries = subs,
            tank = tank,
            targets = targets.sortedWith(compareBy<TargetItem> { it.role.priority }.thenBy { roleUnitOrder(comp, it.unitKey) }.thenBy { it.slotIndex }),
            craftableNowKo = craftable,
            heldTargetsKo = targets.filter { it.held }.map { it.nameKo },
            componentRanks = componentRanks,
            notesKo = notes,
        )
    }

    // -------------------------------------------------------------------------
    // 기물별 역할 분류
    // -------------------------------------------------------------------------

    private data class UnitBucket(
        val unitKey: String,
        val itemKeys: List<String>,
        val stats: ItemStats?,
        val archetype: CarryArchetype,
        val fromPerUnit: Boolean,
    )

    private fun buildCarries(
        comp: CompDefinition,
        doc: MetaDocument,
        notes: MutableList<String>,
    ): List<CarryGroup> {
        val unitItems = comp.unitItems.filterValues { it.isNotEmpty() }
        if (unitItems.isEmpty()) {
            // 폴백: 기물별 배정이 없으면 coreUnits[0] + coreItems
            val unitKey = comp.coreUnits.firstOrNull() ?: return emptyList()
            val items = comp.coreItems.filter { it.isNotBlank() }.take(3)
            if (items.isEmpty()) return emptyList()
            val champion = guide?.champion(unitKey)
            val stats = aggregateStats(items)
            val group = CarryGroup(
                role = CarryRole.MAIN_CARRY,
                roleLabelKo = CarryRole.MAIN_CARRY.labelKo,
                unitKey = unitKey,
                unitNameKo = unitKo(doc, unitKey),
                cost = champion?.cost ?: 0,
                star = null,
                itemKeys = items,
                itemNamesKo = items.map { itemKo(doc, it) },
                archetype = ItemProfileWeights.inferArchetype(champion, stats),
                stats = stats,
                fromPerUnitData = false,
            )
            return listOf(group)
        }

        val buckets = ArrayList<UnitBucket>()
        val orderedUnits = (comp.allUnits + unitItems.keys).distinct()
        for (unitKey in orderedUnits) {
            val items = unitItems[unitKey] ?: continue
            val champion = guide?.champion(unitKey)
            val stats = aggregateStats(items)
            val archetype = ItemProfileWeights.inferArchetype(champion, stats)
            buckets.add(UnitBucket(unitKey, items, stats, archetype, fromPerUnit = true))
        }
        if (buckets.isEmpty()) return emptyList()

        val tankBuckets = buckets.filter { it.archetype == CarryArchetype.TANK }
        val carryBuckets = buckets.filter { it.archetype != CarryArchetype.TANK }

        fun carryScore(b: UnitBucket): Double {
            val s = b.stats ?: ItemStats()
            val best = max(
                max(ItemProfileWeights.rawFit(s, CarryArchetype.AD_AS), ItemProfileWeights.rawFit(s, CarryArchetype.AP_MANA)),
                ItemProfileWeights.rawFit(s, CarryArchetype.BRUISER_FIGHTER),
            )
            return best + b.itemKeys.size * 0.15
        }

        fun tankScore(b: UnitBucket): Double =
            ItemProfileWeights.rawFit(b.stats ?: ItemStats(), CarryArchetype.TANK) + b.itemKeys.size * 0.15

        fun coreOrder(unitKey: String): Int {
            val idx = comp.coreUnits.indexOf(unitKey)
            return if (idx >= 0) idx else 99
        }

        // 롤체지지 가이드덱의 core_units 순서(캐리 아이템을 많이 든 기물 우선)를 1차 기준으로 반영하고,
        // 같은 순위권 안에서는 아이템 능력치 점수로 정렬한다.
        val sortedCarries = carryBuckets.sortedWith(
            compareBy<UnitBucket> { coreOrder(it.unitKey) }
                .thenByDescending { carryScore(it) }
                .thenByDescending { it.itemKeys.size }
                .thenBy { orderedUnits.indexOf(it.unitKey) }
        )
        val sortedTanks = tankBuckets.sortedWith(
            compareBy<UnitBucket> { coreOrder(it.unitKey) }
                .thenByDescending { tankScore(it) }
                .thenByDescending { it.itemKeys.size }
                .thenBy { orderedUnits.indexOf(it.unitKey) }
        )

        val result = ArrayList<CarryGroup>()
        sortedCarries.firstOrNull()?.let { result.add(toGroup(it, CarryRole.MAIN_CARRY, comp, doc)) }
        sortedCarries.drop(1).take(2).forEach { result.add(toGroup(it, CarryRole.SUB_CARRY, comp, doc)) }
        sortedTanks.firstOrNull()?.let { result.add(toGroup(it, CarryRole.TANK, comp, doc)) }

        if (result.none { it.role == CarryRole.MAIN_CARRY } && result.isNotEmpty()) {
            notes.add("마법/물리 딜 아이템을 든 캐리를 찾지 못해 탱커/서브 중심으로 표시합니다.")
        }
        return result
    }

    private fun toGroup(b: UnitBucket, role: CarryRole, comp: CompDefinition, doc: MetaDocument): CarryGroup {
        val champion = guide?.champion(b.unitKey)
        return CarryGroup(
            role = role,
            roleLabelKo = role.labelKo,
            unitKey = b.unitKey,
            unitNameKo = unitKo(doc, b.unitKey),
            cost = champion?.cost ?: 0,
            star = comp.unitStars[b.unitKey],
            itemKeys = b.itemKeys,
            itemNamesKo = b.itemKeys.map { itemKo(doc, it) },
            archetype = b.archetype,
            stats = b.stats,
            fromPerUnitData = b.fromPerUnit,
        )
    }

    private fun roleUnitOrder(comp: CompDefinition, unitKey: String): Int {
        val idx = comp.allUnits.indexOf(unitKey)
        if (idx >= 0) return idx
        val ci = comp.coreUnits.indexOf(unitKey)
        return if (ci >= 0) ci else 999
    }

    // -------------------------------------------------------------------------
    // 이름/조각 해석
    // -------------------------------------------------------------------------

    private fun aggregateStats(itemKeys: List<String>): ItemStats? {
        val entries = itemKeys.mapNotNull { catalog?.entry(it) }
        if (entries.isEmpty()) return null
        var acc = ItemStats()
        for (e in entries) acc += e.stats
        return acc
    }

    private fun recipeFor(comp: CompDefinition, itemKey: String): List<String> {
        val fromCatalog = catalog?.componentsFor(itemKey) ?: emptyList()
        if (fromCatalog.isNotEmpty()) return fromCatalog
        return comp.componentsHint[itemKey] ?: emptyList()
    }

    private fun resolveHeldItems(rawItems: List<String>, doc: MetaDocument): Map<String, Int> {
        val index = HashMap<String, String>()
        for ((canonical, alts) in doc.aliases.items) {
            index[MetaMatcher.normalizeName(canonical)] = canonical
            for (alt in alts) index[MetaMatcher.normalizeName(alt)] = canonical
        }
        val out = HashMap<String, Int>()
        for (raw in rawItems) {
            for (part in raw.split(',')) {
                val token = part.trim()
                if (token.isEmpty()) continue
                val key = index[MetaMatcher.normalizeName(token)]
                    ?: catalog?.entryByName(token)?.key
                    ?: continue
                out[key] = (out[key] ?: 0) + 1
            }
        }
        return out
    }

    private fun resolveHeldComponents(rawComponents: List<String>, doc: MetaDocument): Map<String, Int> {
        val index = HashMap<String, String>()
        for (canonical in doc.aliases.components.keys) {
            index[MetaMatcher.normalizeName(canonical)] = canonical
        }
        for ((canonical, alts) in doc.aliases.components) {
            for (alt in alts) index[MetaMatcher.normalizeName(alt)] = canonical
            index[MetaMatcher.normalizeName(componentKo(doc, canonical))] = canonical
        }
        // 카탈로그 조각(롤체지지 key) → 표준 표시명 매핑도 보강
        catalog?.components?.forEach { c ->
            val canonical = COMPONENT_KEY_TO_CANONICAL[c.key]
            if (canonical != null) {
                index[MetaMatcher.normalizeName(c.nameKo)] = canonical
            }
        }
        val out = HashMap<String, Int>()
        for (raw in rawComponents) {
            for (part in raw.split(',')) {
                val token = part.trim()
                if (token.isEmpty()) continue
                val key = index[MetaMatcher.normalizeName(token)] ?: continue
                out[key] = (out[key] ?: 0) + 1
            }
        }
        return out
    }

    private fun canonicalComponentOf(doc: MetaDocument, componentNameKo: String): String {
        val norm = MetaMatcher.normalizeName(componentNameKo)
        for (canonical in doc.aliases.components.keys) {
            if (MetaMatcher.normalizeName(canonical) == norm) return canonical
            if (MetaMatcher.normalizeName(componentKo(doc, canonical)) == norm) return canonical
        }
        return componentNameKo
    }

    private fun hasHangul(text: String): Boolean = text.any { it in '\uAC00'..'\uD7A3' }

    private fun unitKo(doc: MetaDocument, key: String): String =
        doc.aliases.units[key]?.firstOrNull { hasHangul(it) } ?: guide?.champion(key)?.nameKo ?: key

    private fun itemKo(doc: MetaDocument, key: String): String =
        doc.aliases.items[key]?.firstOrNull { hasHangul(it) } ?: catalog?.entry(key)?.nameKo ?: key

    fun componentKo(doc: MetaDocument, canonical: String): String =
        doc.aliases.components[canonical]?.firstOrNull { hasHangul(it) } ?: canonical

    companion object {
        /** 롤체지지 itemRefs 조각 key → 매처/캐시의 표준 조각 표시명. */
        val COMPONENT_KEY_TO_CANONICAL: Map<String, String> = mapOf(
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

        /** v3.4: 완성 아이템 이름의 짧은 표기 — "쇼진의 창" → "쇼진", "구인수의 격노검" → "구인수". */
        fun shortItemKo(nameKo: String): String {
            val n = nameKo.trim()
            if (n.isEmpty()) return n
            val idx = n.indexOf("의 ")
            if (idx >= 2) return n.substring(0, idx)
            return when (n) {
                "모렐로노미콘" -> "모렐로"
                "라바돈의 죽음모자" -> "라바돈"
                "스태틱의 단검" -> "스태틱"
                "루난의 허리케인" -> "루난"
                "콰드라타" -> "콰드"
                else -> if (n.length > 4) n.take(4) else n
            }
        }

        /** 한 줄 힌트용 초약어(예: 여신의 눈물 → 여눈). */
        fun shortKo(componentNameKo: String): String = when (componentNameKo) {
            "여신의 눈물" -> "여눈"
            "B.F. 대검" -> "대검"
            "쓸데없이 큰 지팡이" -> "지팡이"
            "쇠사슬 조끼" -> "조끼"
            "음전자 망토" -> "망토"
            "곡궁" -> "곡궁"
            "거인의 허리띠" -> "허리띠"
            "연습용 장갑" -> "장갑"
            "뒤집개" -> "뒤집개"
            "프라이팬" -> "프라이팬"
            else -> componentNameKo
        }
    }
}
