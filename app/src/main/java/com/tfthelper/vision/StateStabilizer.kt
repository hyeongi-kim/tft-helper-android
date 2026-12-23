package com.tfthelper.vision

import com.tfthelper.shop.ShopPurchaseTracker

/**
 * v3.2 → v3.4: 프레임 간 상태 안정화기(스티키 상태 + 모달 TTL + 보유/장착/증강 추적).
 *
 * 왜 필요한가
 *  - v3.1 은 매 프레임 [MlKitFrameAnalyzer] 가 새로 만든 [DetectedGameState] 로 통째로 교체했다.
 *    피해량 창이 닫히거나(준비 단계·상점) 모달에 가려지거나(모루·증강) 전투가 아니면
 *    `units`/`items` 가 비어 0점 기준(메타 점수 + 스테이지 보정 = S덱 17점)으로 매 초 추천이 깜빡였다.
 *  - v3.2 는 **신호가 비어온 프레임**에서 직전에 확인된 `units`/`items`/`components`/`traits`/
 *    `stage`/`level`/`gold` 를 유지한다. 초기화는 명시적 새 판([reset]) 또는
 *    **스테이지 대분류 하락**(예: 4-x → 1-x)일 때만 일어난다.
 *  - 모달성 신호(증강 3장 · 모루 · 조각 모루 · 상점 5칸 · 기물 정보창)는 [modalHoldMs] 동안만 유지해
 *    모달이 닫힌 뒤에는 스스로 사라진다(한두 프레임 OCR 실패로 깜빡이지 않을 만큼의 여유).
 *  - 기물 정보창에서 탭해 읽은 기물([DetectedGameState.unitInfoName])은 **누적(sticky)** 되어
 *    대기석/보드 보유 목록 `units` 에 더해진다.
 *
 * v3.4 추가
 *  - **골드 오독 보정**([GoldMisreadGuard]): 7 → 97 같은 '9 접두' 불가능 점프를 직전 값으로 되돌린다.
 *  - **보유 장수/성급**([ownedCountsByUnit]): 정보창 탭은 idempotent(`max(count,1)` — 같은 정보창을
 *    10프레임 봐도 1장), 상점 빈 칸 구매(±1골드 일치)만 +1, 판매/수동 × 는 -1.
 *  - **장착 아이템 3칸**([equippedItemsByUnit]): 기물 정보창에서 읽은 기물별 장착 아이템을 (기물, 슬롯)
 *    단위로 저장하고 `items` 에 합쳐 [com.tfthelper.item.ItemPriorityAdvisor] 가 이미 끼운 템을 차감하게 한다.
 *  - **선택 증강**([ownedAugments]): 단일 `증강` 팝업 OCR + 사용자 1탭 체크로 누적, 필수 증강 판정에 쓴다.
 *  - 새 판([reset])·스테이지 하락·명시적 제거에서 모두 초기화.
 */
class StateStabilizer(
    private val modalHoldMs: Long = DEFAULT_MODAL_HOLD_MS,
    /** 한글 기물 이름 → 코스트(골드 구매 ±1 판정용). 기본 0 = 판정 불가(보수적으로 구매 미기록). */
    private val costLookup: (String) -> Int = { 0 },
) {
    private var merged: DetectedGameState? = null

    /** 탭/구매로 확보한 기물(등록 순서 유지, 중복 없음). */
    private val owned = LinkedHashSet<String>()

    /** 기물별 보유 장수(한글 이름 → 장수). */
    private val counts = LinkedHashMap<String, Int>()

    /** 기물별 장착 아이템 3칸 (기물 이름 → [slot1, slot2, slot3], 빈 칸 null). */
    private val equipped = LinkedHashMap<String, Array<String?>>()

    /** 이미 선택/보유한 증강 이름(한글 표시명). */
    private val augments = LinkedHashSet<String>()

    /** 직전 프레임의 벤치 아이템(장착 아이템과 섞이지 않게 따로 보관). */
    private var lastBenchItems: List<String> = emptyList()

    /** v3.4: 상점 빈 칸 구매 + 판매 감지 */
    private val shopTracker = ShopPurchaseTracker()

    private val modalSeenAt = HashMap<String, Long>()
    private val modalValues = HashMap<String, List<String>>()

    @Synchronized
    fun reset() {
        merged = null
        owned.clear()
        counts.clear()
        equipped.clear()
        augments.clear()
        lastBenchItems = emptyList()
        shopTracker.reset()
        modalSeenAt.clear()
        modalValues.clear()
    }

    /** v3.2: 현재까지 누적된 탭/구매 기물 목록(테스트/디버그용). */
    @Synchronized
    fun tappedUnits(): List<String> = owned.toList()

    @Synchronized
    fun ownedCounts(): Map<String, Int> = LinkedHashMap(counts)

    /** v3.4: 기물별 장착 아이템(빈 슬롯 제외). */
    @Synchronized
    fun equippedItemsByUnit(): Map<String, List<String>> =
        equipped.mapValues { (_, slots) -> slots.filterNotNull() }.filterValues { it.isNotEmpty() }

    @Synchronized
    fun ownedAugments(): List<String> = augments.toList()

    /** v3.4: 증강 탭 1탭 체크 — 없으면 추가, 있으면 제거. 반환값 = 이제 보유 중인지. */
    @Synchronized
    fun toggleOwnedAugment(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        val nowOwned: Boolean
        if (augments.any { sameName(it, n) }) {
            augments.removeAll { sameName(it, n) }
            nowOwned = false
        } else {
            augments.add(n)
            nowOwned = true
        }
        merged = merged?.copy(ownedAugments = augments.toList())
        return nowOwned
    }

    @Synchronized
    fun addOwnedAugment(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        if (augments.none { sameName(it, n) }) augments.add(n)
        merged = merged?.copy(ownedAugments = augments.toList())
    }

    /** v3.4: 수동 × — 기물 1장 제거. 반환값 = 갱신된 상태(없으면 null). */
    @Synchronized
    fun removeOneCopy(unit: String): DetectedGameState? {
        val exists = counts.keys.any { sameName(it, unit) || it == unit } || owned.any { sameName(it, unit) }
        if (!exists) return null
        removeOneCopyInternal(unit)
        val m = merged ?: return null
        val stillOwned = (counts[unit] ?: 0) > 0
        val units = if (stillOwned) m.units else m.units.filter { !sameName(it, unit) }
        val out = m.copy(units = units, ownedCountsByUnit = LinkedHashMap(counts))
        merged = out
        return out
    }

    /** v3.4: 현재 안정화 상태(수동 조작 후 UI 재계산용). */
    @Synchronized
    fun currentState(): DetectedGameState? = merged

    private fun sameName(a: String, b: String): Boolean =
        MetaNameNorm.normalize(a) == MetaNameNorm.normalize(b) && MetaNameNorm.normalize(a).isNotEmpty()

    private fun addPurchase(unit: String) {
        val n = unit.trim()
        if (n.isEmpty()) return
        val existing = counts.entries.firstOrNull { sameName(it.key, n) }?.key
        val key = existing ?: n
        counts[key] = (counts[key] ?: 0) + 1
        owned.add(key)
    }

    private fun removeOneCopyInternal(unit: String) {
        val key = counts.entries.firstOrNull { sameName(it.key, unit) || it.key == unit }?.key
            ?: owned.firstOrNull { sameName(it, unit) }
            ?: return
        val cur = counts[key] ?: 1
        if (cur <= 1) {
            counts.remove(key)
            owned.remove(key)
            equipped.remove(key)
        } else {
            counts[key] = cur - 1
        }
    }

    @Synchronized
    fun merge(incoming: DetectedGameState, nowMs: Long): DetectedGameState {
        // 1) 새 판 감지: 스테이지 대분류가 내려가면(4-x → 1-x) 스티키 상태를 초기화한다.
        val prev = merged
        val prevMajor = majorOf(prev?.stage)
        val curMajor = majorOf(incoming.stage)
        if (prev != null && prevMajor != null && curMajor != null && curMajor < prevMajor) {
            reset()
        }
        val base = merged

        // 2) 탭한 기물(정보창) 누적 — idempotent(max(count,1)): 같은 정보창을 여러 프레임 봐도 1장
        val infoName = incoming.unitInfoName?.trim()?.takeIf { it.isNotEmpty() }
        if (infoName != null) {
            val existingKey = counts.entries.firstOrNull { sameName(it.key, infoName) }?.key ?: infoName
            owned.add(existingKey)
            if ((counts[existingKey] ?: 0) < 1) counts[existingKey] = 1
            // v3.4: 장착 아이템 3칸 — (기물, 슬롯) 단위로 교체 저장(같은 프레임 반복해도 1회)
            if (incoming.equippedSlots.size == 3) {
                equipped[existingKey] = arrayOf(
                    incoming.equippedSlots[0]?.takeIf { it.isNotBlank() },
                    incoming.equippedSlots[1]?.takeIf { it.isNotBlank() },
                    incoming.equippedSlots[2]?.takeIf { it.isNotBlank() },
                )
            }
        }

        // 2b) v3.4: 증강 팝업(65284)에서 이미 고른 증강 자동 기록
        incoming.chosenAugmentName?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            if (augments.none { sameName(it, name) }) augments.add(name)
        }

        // 2c) v3.4: 골드 오독 보정 (7 → 97 같은 9 접두 점프)
        val correctedGold = GoldMisreadGuard.correct(incoming.gold, base?.gold)
        val goldCorrected = correctedGold != null && incoming.gold != null && correctedGold != incoming.gold
        val goldForTracker = correctedGold ?: base?.gold

        // 2d) v3.4: 상점 빈 칸 구매 추적 + 판매 감지
        // v3.4: 위치별 5칸(shopSlots)만 사용한다. shopOffers 만 있고 shopSlots 가 없으면(구 훅/게이트 실패)
        //       빈 칸 위치를 알 수 없으므로 구매 판정을 하지 않는다(보수적 · 오탐 방지).
        val trackerSlots: List<String?> = incoming.shopSlots
        val shopOutcome = try {
            shopTracker.observe(
                ShopPurchaseTracker.Observation(
                    shopSlots = trackerSlots,
                    gold = goldForTracker,
                    sellGoldCue = incoming.sellGoldCue,
                    tappedUnit = infoName,
                    nowMs = nowMs,
                ),
                costLookup,
            )
        } catch (_: Throwable) {
            ShopPurchaseTracker.Outcome()
        }
        shopOutcome.purchases.forEach { addPurchase(it) }
        shopOutcome.soldUnit?.let { removeOneCopyInternal(it) }

        // 3) 모달성 신호 TTL
        // v3.3: 증강 3장 모달은 **화면 위치 1/2/3 슬롯**으로 즉시 교체한다.
        val prevVisible = base?.augmentModalVisible == true
        val prevSlots = base?.augmentSlots ?: emptyList()
        val augmentSlots: List<AugmentSlotReading>
        val augmentVisible: Boolean
        val augment: List<String>
        when {
            incoming.augmentModalVisible -> {
                augmentSlots = mergeAugmentSlots(prevSlots, incoming.augmentSlots, prevVisible)
                augmentVisible = true
                augment = augmentSlots.mapNotNull { it.matchedName ?: it.title }.filter { it.isNotBlank() }
            }
            incoming.augmentGateDark && prevVisible && prevSlots.isNotEmpty() -> {
                augmentSlots = prevSlots
                augmentVisible = true
                augment = augmentSlots.mapNotNull { it.matchedName ?: it.title }.filter { it.isNotBlank() }
            }
            incoming.augmentGateDark && prevVisible && incoming.augmentOffers.isNotEmpty() -> {
                // 구 버전(슬롯 없이 augmentOffers 만 오는 훅/테스트) 호환
                augmentSlots = emptyList()
                augmentVisible = true
                augment = incoming.augmentOffers
            }
            incoming.augmentOffers.isNotEmpty() && !incoming.augmentModalVisible && incoming.augmentGateDark -> {
                augmentSlots = emptyList()
                augmentVisible = true
                augment = incoming.augmentOffers
            }
            incoming.augmentOffers.isNotEmpty() && incoming.augmentSlots.isEmpty() && !incoming.augmentGateDark -> {
                // v3.2 테스트/구 훅 호환: 슬롯 없이 augmentOffers 만 오면 기존 TTL 모달 신호로 취급
                val sig = modalSignal(MODAL_AUGMENT, incoming.augmentOffers, nowMs)
                augmentSlots = emptyList()
                augmentVisible = sig.isNotEmpty()
                augment = sig
            }
            else -> {
                // 슬롯 기반 모달이 아니면 TTL 잔여분(구 버전 호환)도 즉시 지운다.
                val sig = modalSignal(MODAL_AUGMENT, emptyList(), nowMs)
                augmentSlots = emptyList()
                augmentVisible = sig.isNotEmpty()
                augment = sig
            }
        }
        val anvil = modalSignal(MODAL_ANVIL, incoming.anvilOffers, nowMs)
        val componentAnvil = modalSignal(MODAL_COMPONENT, incoming.componentAnvilOffers, nowMs)
        val shop = modalSignal(MODAL_SHOP, incoming.shopOffers, nowMs)
        val unitInfo = if (infoName != null) {
            modalSeenAt[MODAL_UNIT_INFO] = nowMs
            modalValues[MODAL_UNIT_INFO] = listOf(infoName)
            infoName
        } else {
            modalSignal(MODAL_UNIT_INFO, emptyList(), nowMs).firstOrNull()
        }

        // 4) 일반 신호 스티키 병합(비어 있으면 직전 값 유지)
        val detectedUnits = incoming.units.ifEmpty { base?.units?.filter { u -> owned.none { sameName(it, u) } } ?: emptyList() }
        val units = (detectedUnits + owned).distinct()

        // v3.4: 벤치 아이템(원본)과 장착 아이템을 분리해 합친다 — (기물, 슬롯)당 1회만 포함
        val prevBench = lastBenchItems
        val benchItems = if (incoming.items.isNotEmpty()) incoming.items.distinct() else lastBenchItems
        lastBenchItems = benchItems
        val equippedFlat = equipped.values.flatMap { arr -> arr.filterNotNull() }
        val equippedMap = equippedItemsByUnitInternal()
        val items = benchItems + equippedFlat

        val components = incoming.components.ifEmpty { base?.components ?: emptyList() }.distinct()
        val traits = incoming.traits.ifEmpty { base?.traits ?: emptyList() }.distinct()
        val stage = incoming.stage ?: base?.stage
        val level = incoming.level ?: base?.level
        val gold = correctedGold ?: base?.gold

        val stickyUsed = base != null && (
            (incoming.units.isEmpty() && base.units.isNotEmpty()) ||
                (incoming.items.isEmpty() && prevBench.isNotEmpty()) ||
                (incoming.components.isEmpty() && base.components.isNotEmpty()) ||
                (incoming.traits.isEmpty() && base.traits.isNotEmpty())
            )

        val notes = ArrayList<String>(incoming.notes.size + 4)
        notes.addAll(incoming.notes)
        if (stickyUsed) notes.add("직전 인식 유지(스티키)")
        if (tappedAccountNote() != null) notes.add(tappedAccountNote()!!)
        if (goldCorrected) notes.add("골드 오독 보정(${incoming.gold}→$correctedGold)")
        if (shopOutcome.purchases.isNotEmpty()) notes.add("상점 구매: ${shopOutcome.purchases.joinToString(", ")}")
        if (shopOutcome.rerollDetected) notes.add("상점 리롤 감지(구매 기록 없음)")
        if (shopOutcome.soldUnit != null) notes.add("판매 감지: ${shopOutcome.soldUnit}")

        val out = incoming.copy(
            units = units,
            items = items,
            components = components,
            traits = traits,
            stage = stage,
            level = level,
            gold = gold,
            augmentOffers = augment,
            augmentSlots = augmentSlots,
            augmentModalVisible = augmentVisible,
            augmentGateDark = incoming.augmentGateDark,
            anvilOffers = anvil,
            componentAnvilOffers = componentAnvil,
            shopOffers = shop,
            unitInfoName = unitInfo,
            notes = notes,
            equippedItemsByUnit = equippedMap,
            consumables = incoming.consumables,
            ownedCountsByUnit = LinkedHashMap(counts),
            ownedAugments = augments.toList(),
            chosenAugmentName = incoming.chosenAugmentName,
            sellGoldCue = incoming.sellGoldCue,
            shopSlots = incoming.shopSlots,
        )
        merged = out
        return out
    }

    private fun tappedAccountNote(): String? =
        if (owned.isNotEmpty()) "탭/구매 기물 ${owned.size}명" else null

    private fun equippedItemsByUnitInternal(): Map<String, List<String>> =
        equipped.mapValues { (_, slots) -> slots.filterNotNull() }.filterValues { it.isNotEmpty() }

    /** 비어 있지 않으면 값+시각을 기록하고, 비어 오면 TTL 안에서만 직전 값을 돌려준다. */
    private fun mergeAugmentSlots(
        prev: List<AugmentSlotReading>,
        incoming: List<AugmentSlotReading>,
        prevVisible: Boolean,
    ): List<AugmentSlotReading> {
        return (1..3).map { slot ->
            val inc = incoming.firstOrNull { it.slot == slot }
                ?: AugmentSlotReading(slot = slot, title = null, matchedName = null)
            val old = if (prevVisible) prev.firstOrNull { it.slot == slot } else null
            if (!inc.readable && inc.occluded && old != null && old.readable) {
                // 가림으로 못 읽은 칸만 직전 값을 보존하고 occluded 표시를 남긴다
                old.copy(occluded = true)
            } else inc
        }
    }

    private fun modalSignal(key: String, values: List<String>, nowMs: Long): List<String> {
        if (values.isNotEmpty()) {
            modalSeenAt[key] = nowMs
            modalValues[key] = values
            return values
        }
        val seenAt = modalSeenAt[key] ?: return emptyList()
        if (nowMs - seenAt <= modalHoldMs) return modalValues[key] ?: emptyList()
        modalSeenAt.remove(key)
        modalValues.remove(key)
        return emptyList()
    }

    private fun majorOf(stage: String?): Int? {
        if (stage.isNullOrBlank()) return null
        val m = Regex("^\\s*(\\d+)").find(stage) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    companion object {
        /** 모달 신호 유지 시간(기본 3.2초 ≈ 1.5초 간격 2프레임 실패 허용). */
        const val DEFAULT_MODAL_HOLD_MS = 3_200L

        private const val MODAL_AUGMENT = "augment"
        private const val MODAL_ANVIL = "anvil"
        private const val MODAL_COMPONENT = "component_anvil"
        private const val MODAL_SHOP = "shop"
        private const val MODAL_UNIT_INFO = "unit_info"
    }
}

/** v3.4: 이름 비교용 정규화(공백/기호 제거·소문자). */
object MetaNameNorm {
    fun normalize(text: String?): String {
        if (text == null) return ""
        val nfkc = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
            .trim().lowercase(java.util.Locale.ROOT)
        return Regex("[^0-9a-z가-힣]").replace(nfkc, "")
    }
}
