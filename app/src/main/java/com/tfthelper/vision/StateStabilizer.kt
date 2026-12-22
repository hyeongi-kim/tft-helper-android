package com.tfthelper.vision

/**
 * v3.2: 프레임 간 상태 안정화기(스티키 상태 + 모달 TTL).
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
 */
class StateStabilizer(
    private val modalHoldMs: Long = DEFAULT_MODAL_HOLD_MS,
) {
    private var merged: DetectedGameState? = null

    /** 탭해서 읽은 기물(등록 순서 유지, 중복 없음). */
    private val tapped = LinkedHashSet<String>()

    private val modalSeenAt = HashMap<String, Long>()
    private val modalValues = HashMap<String, List<String>>()

    @Synchronized
    fun reset() {
        merged = null
        tapped.clear()
        modalSeenAt.clear()
        modalValues.clear()
    }

    /** v3.2: 현재까지 누적된 탭 기물 목록(테스트/디버그용). */
    @Synchronized
    fun tappedUnits(): List<String> = tapped.toList()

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

        // 2) 탭한 기물(정보창) 누적
        val infoName = incoming.unitInfoName?.trim()?.takeIf { it.isNotEmpty() }
        if (infoName != null) {
            tapped.add(infoName)
        }

        // 3) 모달성 신호 TTL
        val augment = modalSignal(MODAL_AUGMENT, incoming.augmentOffers, nowMs)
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
        val detectedUnits = incoming.units.ifEmpty { base?.units ?: emptyList() }
        val units = (detectedUnits + tapped).distinct()
        val items = incoming.items.ifEmpty { base?.items ?: emptyList() }.distinct()
        val components = incoming.components.ifEmpty { base?.components ?: emptyList() }.distinct()
        val traits = incoming.traits.ifEmpty { base?.traits ?: emptyList() }.distinct()
        val stage = incoming.stage ?: base?.stage
        val level = incoming.level ?: base?.level
        val gold = incoming.gold ?: base?.gold

        val stickyUsed = base != null && (
            (incoming.units.isEmpty() && base.units.isNotEmpty()) ||
                (incoming.items.isEmpty() && base.items.isNotEmpty()) ||
                (incoming.components.isEmpty() && base.components.isNotEmpty()) ||
                (incoming.traits.isEmpty() && base.traits.isNotEmpty())
            )

        val notes = ArrayList<String>(incoming.notes.size + 2)
        notes.addAll(incoming.notes)
        if (stickyUsed) notes.add("직전 인식 유지(스티키)")
        if (tapped.isNotEmpty()) notes.add("탭 등록 기물 ${tapped.size}명")

        val out = incoming.copy(
            units = units,
            items = items,
            components = components,
            traits = traits,
            stage = stage,
            level = level,
            gold = gold,
            augmentOffers = augment,
            anvilOffers = anvil,
            componentAnvilOffers = componentAnvil,
            shopOffers = shop,
            unitInfoName = unitInfo,
            notes = notes,
        )
        merged = out
        return out
    }

    /** 비어 있지 않으면 값+시각을 기록하고, 비어 오면 TTL 안에서만 직전 값을 돌려준다. */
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
