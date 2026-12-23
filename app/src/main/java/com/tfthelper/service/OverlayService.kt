package com.tfthelper.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tfthelper.MainActivity
import com.tfthelper.R
import com.tfthelper.augment.AugmentAction
import com.tfthelper.augment.AugmentAdvisor
import com.tfthelper.augment.AugmentFallbackContext
import com.tfthelper.augment.AugmentBook
import com.tfthelper.augment.AugmentRecommendation
import com.tfthelper.augment.AugmentRerollPlan
import com.tfthelper.augment.AugmentSlotAdvice
import com.tfthelper.capture.ScreenCaptureController
import com.tfthelper.contest.CounterAdvisor
import com.tfthelper.contest.CounterReport
import com.tfthelper.contest.ContestReport
import com.tfthelper.contest.ContestTracker
import com.tfthelper.contest.ExternalCompStat
import com.tfthelper.guide.BuildGuide
import com.tfthelper.guide.CraftableEquipAdvisor
import com.tfthelper.guide.CraftableEquipPlan
import com.tfthelper.guide.HudModalKind
import com.tfthelper.guide.MiniHudFormatter
import com.tfthelper.guide.NextActionHint
import com.tfthelper.guide.PickChecklist
import com.tfthelper.guide.PillActionFormatter
import com.tfthelper.guide.PillDodgePlanner
import com.tfthelper.guide.OverlapReport
import com.tfthelper.guide.OverlapSeverity
import com.tfthelper.guide.OverlayOverlapGuard
import com.tfthelper.guide.PivotRouteAdvisor
import com.tfthelper.guide.PillSpot
import com.tfthelper.guide.PositioningGrid
import com.tfthelper.guide.UnitChecklistAdvisor
import com.tfthelper.guide.ShopPickAdvisor
import com.tfthelper.guide.ShopPickPlan
import com.tfthelper.guide.TempoAdvisor
import com.tfthelper.guide.TransitionAdvisor
import com.tfthelper.guide.TransitionReport
import com.tfthelper.guide.UnlockBridgeAdvisor
import com.tfthelper.guide.UnlockBridgeReport
import com.tfthelper.item.AnvilChoiceEvaluator
import com.tfthelper.item.AnvilEvaluation
import com.tfthelper.item.CarryGroup
import com.tfthelper.item.ComponentAnvilAdvisor
import com.tfthelper.item.ComponentAnvilPlan
import com.tfthelper.item.ItemCatalog
import com.tfthelper.item.ItemPriorityAdvisor
import com.tfthelper.item.ItemPriorityReport
import com.tfthelper.item.MasterworkPick
import com.tfthelper.item.SpecialItemAdvisor
import com.tfthelper.item.SpecialItemPick
import com.tfthelper.item.SpecialItemReport
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.CompHysteresis
import com.tfthelper.matcher.LoadedMeta
import com.tfthelper.matcher.MatchResult
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.MetaRepository
import com.tfthelper.matcher.PlayerState
import com.tfthelper.matcher.ScoredComp
import com.tfthelper.shop.UnitCopyStars
import com.tfthelper.vision.AndroidIconHooks
import com.tfthelper.vision.AndroidIconTemplates
import com.tfthelper.vision.BoardIconExtractor
import com.tfthelper.vision.DemoFrameAnalyzer
import com.tfthelper.vision.DetectedGameState
import com.tfthelper.vision.FrameAnalyzer
import com.tfthelper.vision.IconTemplateMatcher
import com.tfthelper.vision.KoreanMlKitOcrHooks
import com.tfthelper.vision.MlKitFrameAnalyzer
import com.tfthelper.vision.NormalizedRect
import com.tfthelper.vision.MlKitOcrEngine
import com.tfthelper.vision.OverlayCaptureGate
import com.tfthelper.vision.PanelOwnershipResolver
import com.tfthelper.vision.PortraitHooks
import com.tfthelper.vision.RoiProfile
import com.tfthelper.vision.StateStabilizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * 떠 있는 TFT 메타 추천 오버레이 서비스 (v3).
 *
 * - 포그라운드 서비스(Android 14+ 알림 채널 + `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` / 데모는 `SPECIAL_USE`).
 * - 알림 액션: 일시정지/재개 · 새 판 · 종료.
 * - 드래그 가능한 오버레이(접힌 배지 ↔ 펼친 카드): 탭 4개(추천 / 증강 / 빌드업·해금 / 우회·카운터),
 *   조합 가능 아이템 강조 칩, 운영 한 줄 힌트, 겹침 배지(탭 → 새 판 초기화), 투명도 설정(30~100%).
 * - 캡처 모드: [MlKitFrameAnalyzer] + [KoreanMlKitOcrHooks] (ML Kit Korean OCR) 로
 *   스테이지·레벨·골드·특성·증강 3장·패널 헤더를 읽고, [AndroidIconHooks] 로 2D 초상화(내 보드/상대 보드)와
 *   아이템 창 아이콘(완성 아이템/조각)을 템플릿 매칭한다 → MatchEngine · ContestTracker · CounterAdvisor 로 직결.
 * - 데모 모드: [DemoFrameAnalyzer] 6개 시나리오로 겹침·우회·카운터·증강 탭까지 즉시 테스트.
 */
class OverlayService : Service() {

    private enum class Mode { NONE, DEMO, CAPTURE }

    private enum class Tab { COMPS, AUGMENTS, BUILD, COUNTER }

    private data class CompRowViews(
        val root: View,
        val rank: TextView,
        val tier: TextView,
        val score: TextView,
        val name: TextView,
        val contestTag: TextView,
        val missing: TextView,
        val craftable: TextView,
        val externalStat: TextView,
        val nextAction: TextView,
        val augmentReq: TextView,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val workExecutor = Executors.newSingleThreadExecutor()
    private val analysisInFlight = AtomicBoolean(false)

    private lateinit var windowManager: WindowManager

    // 오버레이 뷰
    private var overlayRoot: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var collapsedView: View? = null
    private var expandedView: View? = null
    private var tvBadgeTier: TextView? = null
    private var tvBadgeScore: TextView? = null
    private var tvBadgeLabel: TextView? = null
    private var tvBadgeContest: TextView? = null
    /** v3.2: 접힌 배지 두 번째 줄 — 지금 뭘 집을지 1줄 액션 */
    private var tvBadgeAction: TextView? = null
    /** v3.4: 접힌 배지 세 번째 줄 — 초밥·홀더 이행·조합 장착·해금 초압축 요약 */
    private var tvBadgeSummary: TextView? = null
    /** v3.5: 접힌 알약이 인식 ROI 를 가리면 같은 줄에 뜨는 경고 태그 (`⚠ 아이템 창 가림`) */
    private var tvBadgeOverlapWarn: TextView? = null
    /** v3.5: 접힌 알약 1탭 복귀(⌂) — 기본 바닥-중앙 스위트 스팟으로 즉시 되돌린다 */
    private var btnBadgeHome: TextView? = null
    /** v3.5: 마지막 가림 경고 키(같은 경고로 매 프레임 배경·태그를 다시 칠하지 않는다) */
    private var lastOverlapWarningKey: String = ""
    /** v3.2: 추천 탭 상단 — 상점/모루/증강 "뭘 집을지" 배너 */
    private var tvPickBanner: TextView? = null
    private var headerDrag: View? = null
    private var tvHeaderTitle: TextView? = null
    private var tvMetaInfo: TextView? = null
    private var btnRefresh: View? = null
    private var btnCollapse: View? = null
    private var btnClose: View? = null
    private var tvStateLine: TextView? = null
    /** v3.3: 실기기 진단 한 줄 (프레임 크기·게이트·OCR·예외) */
    private var tvDiagLine: TextView? = null
    /** v3.3: 지금 집어야 할 기물 체크리스트 + 1.집기/2.해금/3.배치 */
    private var tvChecklist: TextView? = null
    /** v3.4: 임시 착용 / 넘길 타이밍 카드 (추천 탭) */
    private var tvTransitionCard: TextView? = null
    private var ownedChipScroll: View? = null
    private var ownedChipContainer: FlowChipLayout? = null
    private var ownedAugmentScroll: View? = null
    private var ownedAugmentContainer: FlowChipLayout? = null
    /** v3.4: 빌드업·해금 탭 필수/핵심 증강 줄 */
    private var tvBuildAugments: TextView? = null
    /** v3.4: 1루트 vs 2루트 전환/판매 IF 조건 (추천 탭) */
    private var tvPivotRoute: TextView? = null
    private var lastPivotAdvice: PivotRouteAdvisor.Advice? = null
    private var tvBuildPosition: TextView? = null
    private var positionGridContainer: LinearLayout? = null
    private var chipScroll: View? = null
    private var chipContainer: FlowChipLayout? = null
    private var tvTempoTip: TextView? = null
    private var tvContestBadge: TextView? = null
    private var tvContestReset: TextView? = null
    private var btnTabComps: TextView? = null
    private var btnTabAugments: TextView? = null
    private var btnTabBuild: TextView? = null
    private var btnTabCounter: TextView? = null
    private var contentComps: View? = null
    private var contentAugments: View? = null
    private var contentBuild: View? = null
    private var contentCounter: View? = null
    private var contentScroll: ScrollView? = null
    private var tvAnvilBanner: TextView? = null
    private var compContainer: LinearLayout? = null
    private var tvFooter: TextView? = null
    private var tvAugmentOffers: TextView? = null
    private var augmentContainer: LinearLayout? = null
    private var tvAugmentNote: TextView? = null
    private var tvBuildItems: TextView? = null
    private var tvBuildSpecial: TextView? = null
    private var tvBuildTransition: TextView? = null
    private var tvBuildUnlockBridge: TextView? = null
    private var tvBuildLevels: TextView? = null
    private var tvBuildSubs: TextView? = null
    private var tvBuildUnlock: TextView? = null
    private var tvBuildNote: TextView? = null
    private var tvPenaltyToggle: TextView? = null
    private var pivotContainer: LinearLayout? = null
    private var counterHintContainer: LinearLayout? = null
    private var tvCounterDisclaimer: TextView? = null
    private var compRows: List<CompRowViews> = emptyList()

    // 데이터/엔진
    private var loadedMeta: LoadedMeta? = null
    private var roiProfile: RoiProfile? = null
    private var analyzer: FrameAnalyzer = DemoFrameAnalyzer(cycle = true)
    private var captureController: ScreenCaptureController? = null
    private var mediaProjection: MediaProjection? = null
    private var augmentAdvisor: AugmentAdvisor? = null
    private var guide: BuildGuide? = null
    private var itemCatalog: ItemCatalog? = null
    private var unitChecklistAdvisor: UnitChecklistAdvisor? = null
    private var externalStats: Map<String, ExternalCompStat> = emptyMap()
    private var contestTracker: ContestTracker? = null
    private val ocrEngine: MlKitOcrEngine by lazy { MlKitOcrEngine() }

    // v3: 2D 초상화·아이템 아이콘 템플릿 매처 (assets/icon_templates_19_2.{json,bin})
    private var iconMatcher: IconTemplateMatcher? = null

    // 상태
    private var serviceMode: Mode = Mode.NONE
    private var isCollapsed: Boolean = false
    private var isPaused: Boolean = false
    private var selectedTab: Tab = Tab.COMPS
    private var penaltyEnabled: Boolean = true
    private var lastResult: MatchResult? = null
    private var lastState: DetectedGameState? = null
    private var lastAugmentKey: String = ""
    private var currentIntervalMs: Long = ScreenCaptureController.DEFAULT_INTERVAL_MS

    /** v3.2: 프레임 간 상태 유지(스티키) + 모달 TTL + 탭 기물 누적 (v3.4: 골드 보정·구매/판매·장착/증강 추적) */
    private val stateStabilizer = StateStabilizer(costLookup = { name ->
        val g = guide
        if (g == null) 0 else g.data.champions.values.firstOrNull { BuildGuide.normalize(it.nameKo) == BuildGuide.normalize(name) }?.cost ?: 0
    })

    /** v3.2: 1위 덱 전환 히스테리시스(한 프레임 소음에 갈아타지 않음) */
    private val compHysteresis = CompHysteresis()

    /** v3.4: 접힌 알약의 사용자 저장 위치 + 스마트 자동 비킴 상태 */
    private var savedSpot: PillSpot? = null
    private var dodgeActive: Boolean = false
    private var dodgeSuppressed: Boolean = false
    private var currentModalKind: HudModalKind? = null
    /** v3.4: 오버레이를 접은 뒤 닫힘 애니메이션을 피하기 위해 다시 분석을 시작할 시각(ms) */
    private var expandResumeAtMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        isRunning = true

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        penaltyEnabled = prefs.getBoolean(PREF_PENALTY_ENABLED, true)

        // 메타/증강/가이드 데이터와 ROI 프로파일 파싱은 작업 스레드에서 준비한다.
        workExecutor.execute {
            try {
                val meta = MetaRepository.load(this)
                val profile = RoiProfile.loadFromAssets(this)
                val book = runCatching { AugmentBook.loadFromAssets(this) }.getOrNull()
                val guideData = runCatching { BuildGuide.loadFromAssets(this) }.getOrNull()
                val catalog = runCatching { ItemCatalog.loadFromAssets(this) }.getOrNull()
                val extStats = runCatching { CounterAdvisor.loadExternalStats(this) }.getOrDefault(emptyMap())
                mainHandler.post {
                    loadedMeta = meta
                    roiProfile = profile
                    augmentAdvisor = book?.let { AugmentAdvisor(it) }
                    guide = guideData
                    itemCatalog = catalog
                    unitChecklistAdvisor = guideData?.let { UnitChecklistAdvisor(it) }
                    externalStats = extStats
                    contestTracker = ContestTracker(meta.document.aliases.units)
                    updateMetaInfo()
                    val pending = lastState
                    if (pending != null) {
                        recomputeAndBind(pending, meta)
                    } else {
                        triggerAnalysis("데이터 로드 완료")
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    showOverlayMessage(getString(R.string.overlay_meta_load_error, t.message ?: ""))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_DEMO -> startDemoMode()
            ACTION_START_CAPTURE -> startCaptureMode(intent)
            ACTION_REFRESH -> {
                if (isPaused) {
                    setPaused(false)
                } else {
                    triggerAnalysis("수동 새로고침")
                }
            }
            ACTION_TOGGLE_PAUSE -> setPaused(!isPaused)
            ACTION_RESET_MATCH -> resetMatch()
            ACTION_SET_OPACITY -> applyAlpha(intent.getIntExtra(EXTRA_ALPHA, loadPrefAlpha()))
            ACTION_RELOAD_META -> reloadMetaFromDisk()
            ACTION_STOP -> {
                stopSelfSafely()
                return START_NOT_STICKY
            }
            else -> {
                if (overlayRoot == null) stopSelfSafely()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * v3.4 크래시 안전: 화면이 회전/해상도 변경되면(예: 헬퍼 세로 → TFT 가로) 저장 위치·현재 창이
     * 새 화면 밖으로 나갈 수 있다. 새 화면 크기 안으로 다시 클램프하고 모달 상태에 맞게 위치를 재적용한다.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.post {
            val (sw, sh) = screenSizePx()
            if (sw <= 0 || sh <= 0) return@post
            // 저장 위치가 새 화면 밖이면 기본 스위트 스팟으로 되돌린다
            val saved = savedSpot
            if (saved != null && (saved.x < 0 || saved.y < 0 || saved.x > sw || saved.y > sh)) {
                savedSpot = PillDodgePlanner.defaultSpot(sw, sh)
            }
            clampOverlayToScreen()
            if (isCollapsed) applyPillDodge(currentModalKind)
            refreshOverlayOcclusion()
            refreshPillOverlapWarning()
        }
    }

    override fun onDestroy() {
        isRunning = false
        lastMode = null
        broadcastState(STATE_STOPPED)
        releaseCapture()
        try {
            analyzer.release()
        } catch (_: Exception) {
        }
        try {
            ocrEngine.close()
        } catch (_: Exception) {
        }
        removeOverlay()
        workExecutor.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // -------------------------------------------------------------------------
    // 모드 시작 / 종료 / 일시정지 / 새 판
    // -------------------------------------------------------------------------

    private fun startDemoMode() {
        serviceMode = Mode.DEMO
        lastMode = MODE_DEMO
        isPaused = false
        contestTracker?.reset()
        lastAugmentKey = ""
        startForegroundCompat(
            buildNotification(
                getString(R.string.notification_demo_title),
                getString(R.string.notification_demo_text),
            ),
            Mode.DEMO,
        )
        releaseCapture()
        analyzer.release()
        analyzer = DemoFrameAnalyzer(cycle = true)
        isCollapsed = false
        selectedTab = Tab.COMPS
        if (!ensureOverlay()) return
        setCollapsed(false)
        selectTab(Tab.COMPS)
        broadcastState(STATE_RUNNING)
        triggerAnalysis("데모 시작")
    }

    private fun startCaptureMode(intent: Intent) {
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        serviceMode = Mode.CAPTURE
        lastMode = MODE_CAPTURE
        isPaused = false
        contestTracker?.reset()
        lastAugmentKey = ""

        // Android 14+: mediaProjection 타입 포그라운드 서비스를 먼저 시작한 뒤 MediaProjection 을 받아야 한다.
        startForegroundCompat(
            buildNotification(
                getString(R.string.notification_capture_title),
                getString(R.string.notification_capture_text),
            ),
            Mode.CAPTURE,
        )

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            showOverlayMessage(getString(R.string.overlay_capture_consent_missing))
            stopSelfSafely()
            return
        }
        if (!ensureOverlay()) return

        releaseCapture()
        currentIntervalMs = intent.getLongExtra(EXTRA_INTERVAL_MS, ScreenCaptureController.DEFAULT_INTERVAL_MS)

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection: MediaProjection = try {
            mpm.getMediaProjection(resultCode, resultData)
        } catch (t: Throwable) {
            showOverlayMessage(getString(R.string.overlay_capture_start_error, t.message ?: ""))
            stopSelfSafely()
            return
        }
        mediaProjection = projection

        analyzer.release()
        // v3: ML Kit 한국어 OCR(스테이지·레벨·골드·특성·증강·헤더) + 2D 초상화/아이템 템플릿 매칭
        // (damage_right/damage_left 초상화 → 내 보드/상대 관찰, item_bench 슬롯 → 보유 아이템/조각).
        val hooks = KoreanMlKitOcrHooks(
            engine = ocrEngine,
            guideProvider = { guide },
            augmentMatcher = { raw ->
                val advisor = augmentAdvisor
                val matched = advisor?.matchOne(raw, strict = true)
                matched?.let { if (it.nameKo.isNotBlank()) it.nameKo else it.nameEn }
            },
            anvilNameIndexProvider = { itemCatalog?.strictSpecialNameIndex() ?: emptyList() },
        )
        val iconHooks: PortraitHooks = try {
            val matcher = iconMatcher ?: IconTemplateMatcher(AndroidIconTemplates.loadFromAssets(this)).also { iconMatcher = it }
            AndroidIconHooks(BoardIconExtractor(matcher))
        } catch (t: Throwable) {
            // 템플릿 asset 이 없거나 파싱 실패 → v2 처럼 OCR만으로 동작 (앱이 멈추지 않는다)
            android.util.Log.w("OverlayService", "2D 아이콘 템플릿 로드 실패: ${t.message}")
            PortraitHooks.Empty
        }
        analyzer = MlKitFrameAnalyzer(
            ocrHooks = hooks,
            portraitHooks = iconHooks,
            nicknameProvider = { loadPrefNickname() },
        )

        val controller = ScreenCaptureController(
            context = this,
            mediaProjection = projection,
            listener = object : ScreenCaptureController.Listener {
                override fun onFrame(bitmap: Bitmap, timestampMs: Long) {
                    runAnalysis(bitmap)
                }

                override fun onCaptureError(message: String) {
                    mainHandler.post { showOverlayMessage(getString(R.string.overlay_capture_error, message)) }
                }
            },
            captureIntervalMs = currentIntervalMs,
        )
        captureController = controller
        try {
            controller.start()
        } catch (t: Throwable) {
            showOverlayMessage(getString(R.string.overlay_capture_start_error, t.message ?: ""))
            stopSelfSafely()
            return
        }

        isCollapsed = true
        setCollapsed(true)
        broadcastState(STATE_RUNNING)
        updateMetaInfo()
        triggerAnalysis("캡처 시작")
    }

    /** 알림의 일시정지/재개. 캡처 루프를 끄지 않고 프레임 처리만 멈춘다. */
    private fun setPaused(paused: Boolean) {
        isPaused = paused
        captureController?.setPaused(paused)
        updateNotification()
        if (!paused) {
            triggerAnalysis("재개")
        } else {
            mainHandler.post {
                tvTempoTip?.text = getString(R.string.overlay_state_paused)
            }
        }
    }

    /** 상대 관찰 기록(ContestTracker)을 지우고 현재 화면을 다시 계산한다. */
    private fun resetMatch() {
        contestTracker?.reset()
        lastAugmentKey = ""
        // v3.2/v3.6: 스티키 상태·탭 기물·보유 장수·장착 아이템·선택 증강·상점 스냅샷까지 전부 새 판으로 초기화한다.
        stateStabilizer.reset()
        compHysteresis.reset()
        val meta = loadedMeta
        // v3.6: 화면이 펼쳐져 있는 채로 `새 판`을 누르면 분석이 정지(펼침 캡처 차단)돼 있어
        //       stateStabilizer.reset() 만으로는 표시가 갱신되지 않았다. 누적 표시를 즉시 비운다.
        val prev = lastState
        val cleared = prev?.copy(
            units = emptyList(),
            items = emptyList(),
            components = emptyList(),
            consumables = emptyList(),
            traits = emptyList(),
            augmentOffers = emptyList(),
            augmentSlots = emptyList(),
            augmentModalVisible = false,
            anvilOffers = emptyList(),
            componentAnvilOffers = emptyList(),
            shopOffers = emptyList(),
            shopSlots = emptyList(),
            unitInfoName = null,
            equippedSlots = emptyList(),
            equippedItemsByUnit = emptyMap(),
            ownedCountsByUnit = emptyMap(),
            ownedAugments = emptyList(),
            chosenAugmentName = null,
            sellGoldCue = null,
            opponents = emptyList(),
            notes = emptyList(),
        )
        if (cleared != null) {
            lastState = cleared
            if (meta != null && (serviceMode != Mode.CAPTURE || !isCollapsed)) {
                recomputeAndBind(cleared, meta)
            }
        }
        if (serviceMode == Mode.CAPTURE && isCollapsed) {
            triggerAnalysis("새 판")
        }
        Toast.makeText(this, R.string.msg_reset_match_sent, Toast.LENGTH_SHORT).show()
    }

    private fun reloadMetaFromDisk() {
        workExecutor.execute {
            val meta = runCatching { MetaRepository.load(this) }.getOrNull() ?: return@execute
            mainHandler.post {
                loadedMeta = meta
                if (contestTracker == null) {
                    contestTracker = ContestTracker(meta.document.aliases.units)
                }
                updateMetaInfo()
                lastState?.let { recomputeAndBind(it, meta) }
            }
        }
    }

    private fun stopSelfSafely() {
        releaseCapture()
        try {
            analyzer.release()
        } catch (_: Exception) {
        }
        removeOverlay()
        isRunning = false
        lastMode = null
        broadcastState(STATE_STOPPED)
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    private fun releaseCapture() {
        try {
            captureController?.release()
        } catch (_: Exception) {
        }
        captureController = null
        mediaProjection = null
    }

    // -------------------------------------------------------------------------
    // 분석 파이프라인
    // -------------------------------------------------------------------------

    /** 데모 모드는 즉시 분석, 캡처 모드는 다음 프레임을 즉시 요청한다. */
    private fun triggerAnalysis(@Suppress("UNUSED_PARAMETER") reason: String) {
        if (isPaused) return
        when (serviceMode) {
            Mode.DEMO -> {
                val profile = roiProfile ?: runCatching { RoiProfile.loadFromAssets(this) }.getOrNull().also { roiProfile = it }
                val state = try {
                    analyzer.analyze(null, profile)
                } catch (t: Throwable) {
                    showOverlayMessage(getString(R.string.overlay_analysis_error, t.message ?: ""))
                    return
                }
                applyDetectedState(state)
            }
            // v3.4: 펼친 상태에서는 캡처 요청도 하지 않는다 (오버레이 자기 글자 캡처 방지)
            Mode.CAPTURE -> if (isCollapsed) captureController?.requestImmediateCapture()
            Mode.NONE -> Unit
        }
    }

    /** 캡처 스레드에서 호출된다. 분석은 작업 스레드에서 하고 UI 반영은 메인 스레드로 넘긴다. */
    private fun runAnalysis(bitmap: Bitmap) {
        // v3.4: 오버레이가 펼쳐져 있으면(isExpanded) 분석을 완전히 멈춘다 — 우리 패널 글자를 게임 OCR 로
        //       다시 읽는 자기 참조(65287 `#1 추천/#2 증강/#3 우회·카운터`)를 원천 차단.
        //       접은 직후에는 닫힘 애니메이션을 피하도록 OverlayCaptureGate.SETTLE_MS(400ms) 기다린다.
        if (isPaused || !OverlayCaptureGate.canAnalyze(!isCollapsed, SystemClock.elapsedRealtime(), expandResumeAtMs)) {
            bitmap.recycle()
            return
        }
        if (!analysisInFlight.compareAndSet(false, true)) {
            bitmap.recycle()
            return
        }
        val profile = roiProfile
        workExecutor.execute {
            try {
                val state = analyzer.analyze(bitmap, profile)
                bitmap.recycle()
                mainHandler.post { applyDetectedState(state) }
            } catch (t: Throwable) {
                bitmap.recycle()
                mainHandler.post { showOverlayMessage(getString(R.string.overlay_analysis_error, t.message ?: "")) }
            } finally {
                analysisInFlight.set(false)
            }
        }
    }

    private fun applyDetectedState(state: DetectedGameState) {
        // v3.2: 캡처 모드에서는 프레임 간 상태 유지(스티키)를 거친다.
        // (신호가 빈 프레임: 피해량 창 닫힘/모달 가림 → 직전 units/items 유지해야 17점으로 안 떨어짐)
        val stable = if (serviceMode == Mode.CAPTURE) {
            stateStabilizer.merge(state, SystemClock.elapsedRealtime())
        } else {
            state
        }
        lastState = stable
        val meta = loadedMeta ?: return
        if (stable.opponents.isNotEmpty()) {
            val tracker = contestTracker
            if (tracker != null) {
                stable.opponents.forEach { tracker.observe(it) }
            }
        }
        recomputeAndBind(stable, meta)
    }

    private fun recomputeAndBind(state: DetectedGameState, meta: LoadedMeta) {
        val raw = try {
            MetaMatcher.recommend(state.toPlayerState(), meta.document, topN = MAX_TOP_N)
        } catch (t: Throwable) {
            showOverlayMessage(getString(R.string.overlay_analysis_error, t.message ?: ""))
            return
        }
        // v3.2: 한 프레임 소음에 1위 덱이 바뀌지 않도록 히스테리시스 적용(+4점 이상 우위 또는 2연속 프레임)
        val result = if (serviceMode == Mode.CAPTURE) {
            raw.copy(recommendations = compHysteresis.choose(raw.recommendations))
        } else {
            raw
        }
        lastResult = result
        if (overlayRoot != null) bindResult(result, state, meta)
    }

    // -------------------------------------------------------------------------
    // 오버레이 UI
    // -------------------------------------------------------------------------

    private fun ensureOverlay(): Boolean {
        if (overlayRoot != null) return true
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.msg_need_overlay_permission, Toast.LENGTH_LONG).show()
            stopSelfSafely()
            return false
        }

        val inflater = LayoutInflater.from(this)
        val root = inflater.inflate(R.layout.overlay_panel, null)
        overlayRoot = root

        collapsedView = root.findViewById(R.id.layoutCollapsed)
        expandedView = root.findViewById(R.id.layoutExpanded)
        tvBadgeTier = root.findViewById(R.id.tvBadgeTier)
        tvBadgeScore = root.findViewById(R.id.tvBadgeScore)
        tvBadgeLabel = root.findViewById(R.id.tvBadgeLabel)
        tvBadgeContest = root.findViewById(R.id.tvBadgeContest)
        tvBadgeAction = root.findViewById(R.id.tvBadgeAction)
        tvBadgeSummary = root.findViewById(R.id.tvBadgeSummary)
        tvBadgeOverlapWarn = root.findViewById(R.id.tvBadgeOverlapWarn)
        btnBadgeHome = root.findViewById<TextView>(R.id.btnBadgeHome)
        tvPickBanner = root.findViewById(R.id.tvPickBanner)
        headerDrag = root.findViewById(R.id.headerDrag)
        tvHeaderTitle = root.findViewById(R.id.tvHeaderTitle)
        tvMetaInfo = root.findViewById(R.id.tvMetaInfo)
        btnRefresh = root.findViewById(R.id.btnRefresh)
        btnCollapse = root.findViewById(R.id.btnCollapse)
        btnClose = root.findViewById(R.id.btnClose)
        tvStateLine = root.findViewById(R.id.tvStateLine)
        tvDiagLine = root.findViewById(R.id.tvDiagLine)
        tvChecklist = root.findViewById(R.id.tvChecklist)
        tvTransitionCard = root.findViewById(R.id.tvTransitionCard)
        ownedChipScroll = root.findViewById(R.id.ownedChipScroll)
        ownedChipContainer = root.findViewById(R.id.ownedChipContainer)
        ownedAugmentScroll = root.findViewById(R.id.ownedAugmentScroll)
        ownedAugmentContainer = root.findViewById(R.id.ownedAugmentContainer)
        tvBuildAugments = root.findViewById(R.id.tvBuildAugments)
        tvPivotRoute = root.findViewById(R.id.tvPivotRoute)
        tvBuildPosition = root.findViewById(R.id.tvBuildPosition)
        positionGridContainer = root.findViewById(R.id.positionGridContainer)
        chipScroll = root.findViewById(R.id.chipScroll)
        chipContainer = root.findViewById(R.id.chipContainer)
        tvTempoTip = root.findViewById(R.id.tvTempoTip)
        tvContestBadge = root.findViewById(R.id.tvContestBadge)
        tvContestReset = root.findViewById(R.id.tvContestReset)
        btnTabComps = root.findViewById(R.id.btnTabComps)
        btnTabAugments = root.findViewById(R.id.btnTabAugments)
        btnTabBuild = root.findViewById(R.id.btnTabBuild)
        btnTabCounter = root.findViewById(R.id.btnTabCounter)
        contentComps = root.findViewById(R.id.contentComps)
        contentAugments = root.findViewById(R.id.contentAugments)
        contentBuild = root.findViewById(R.id.contentBuild)
        contentCounter = root.findViewById(R.id.contentCounter)
        contentScroll = root.findViewById(R.id.contentScroll)
        tvAnvilBanner = root.findViewById(R.id.tvAnvilBanner)
        compContainer = root.findViewById(R.id.compContainer)
        tvFooter = root.findViewById(R.id.tvFooter)
        tvAugmentOffers = root.findViewById(R.id.tvAugmentOffers)
        augmentContainer = root.findViewById(R.id.augmentContainer)
        tvAugmentNote = root.findViewById(R.id.tvAugmentNote)
        tvBuildItems = root.findViewById(R.id.tvBuildItems)
        tvBuildSpecial = root.findViewById(R.id.tvBuildSpecial)
        tvBuildTransition = root.findViewById(R.id.tvBuildTransition)
        tvBuildUnlockBridge = root.findViewById(R.id.tvBuildUnlockBridge)
        tvBuildLevels = root.findViewById(R.id.tvBuildLevels)
        tvBuildSubs = root.findViewById(R.id.tvBuildSubs)
        tvBuildUnlock = root.findViewById(R.id.tvBuildUnlock)
        tvBuildNote = root.findViewById(R.id.tvBuildNote)
        tvPenaltyToggle = root.findViewById(R.id.tvPenaltyToggle)
        pivotContainer = root.findViewById(R.id.pivotContainer)
        counterHintContainer = root.findViewById(R.id.counterHintContainer)
        tvCounterDisclaimer = root.findViewById(R.id.tvCounterDisclaimer)

        val container = compContainer!!
        compRows = List(MAX_TOP_N) {
            val row = inflater.inflate(R.layout.item_comp_card, container, false)
            val views = CompRowViews(
                root = row,
                rank = row.findViewById(R.id.tvRank),
                tier = row.findViewById(R.id.tvTier),
                score = row.findViewById(R.id.tvScore),
                name = row.findViewById(R.id.tvName),
                contestTag = row.findViewById(R.id.tvContestTag),
                missing = row.findViewById(R.id.tvMissing),
                craftable = row.findViewById(R.id.tvCraftable),
                externalStat = row.findViewById(R.id.tvExternalStat),
                nextAction = row.findViewById(R.id.tvNextAction),
                augmentReq = row.findViewById(R.id.tvAugmentReq),
            )
            container.addView(row)
            views
        }

        btnRefresh?.setOnClickListener {
            if (isPaused) setPaused(false) else triggerAnalysis("수동 새로고침")
        }
        btnCollapse?.setOnClickListener { setCollapsed(true) }
        btnClose?.setOnClickListener { stopSelfSafely() }
        btnTabComps?.setOnClickListener { selectTab(Tab.COMPS) }
        btnTabAugments?.setOnClickListener { selectTab(Tab.AUGMENTS) }
        btnTabBuild?.setOnClickListener { selectTab(Tab.BUILD) }
        btnTabCounter?.setOnClickListener { selectTab(Tab.COUNTER) }
        tvContestBadge?.setOnClickListener { resetMatch() }
        tvContestReset?.setOnClickListener { resetMatch() }
        // v3.5: 1탭 복귀(⌂) — 접힌 알약이 ROI 를 가릴 때 한 번에 기본 바닥-중앙 안전 자리로 되돌린다
        btnBadgeHome?.setOnClickListener { returnPillToSafeSpot() }
        tvPenaltyToggle?.setOnClickListener {
            penaltyEnabled = !penaltyEnabled
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_PENALTY_ENABLED, penaltyEnabled).apply()
            val state = lastState
            val meta = loadedMeta
            if (state != null && meta != null) recomputeAndBind(state, meta)
        }

        attachDragHandle(collapsedView!!) { setCollapsed(false) }
        attachDragHandle(headerDrag!!) { /* 헤더는 드래그 전용 */ }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // v3.4: 기본 위치 = 65291 에서 측정한 바닥-중앙 스위트 스팟(왼쪽 0.346 · 위 0.614)
            val (sw, sh) = screenSizePx()
            val start = PillDodgePlanner.defaultSpot(sw, sh)
            x = start.x
            y = start.y
            savedSpot = start
        }
        overlayParams = params

        try {
            windowManager.addView(root, params)
        } catch (t: Throwable) {
            overlayRoot = null
            overlayParams = null
            Toast.makeText(this, getString(R.string.overlay_add_failed, t.message ?: ""), Toast.LENGTH_LONG).show()
            stopSelfSafely()
            return false
        }

        applyAlpha(loadPrefAlpha())
        setCollapsed(isCollapsed)
        selectTab(selectedTab)
        updateMetaInfo()
        val result = lastResult
        val state = lastState
        val meta = loadedMeta
        if (result != null && state != null && meta != null) bindResult(result, state, meta)
        return true
    }

    private fun removeOverlay() {
        val root = overlayRoot ?: return
        try {
            windowManager.removeView(root)
        } catch (_: Exception) {
        }
        overlayRoot = null
        overlayParams = null
        collapsedView = null
        expandedView = null
        compRows = emptyList()
    }

    private fun setCollapsed(collapsed: Boolean) {
        isCollapsed = collapsed
        collapsedView?.visibility = if (collapsed) View.VISIBLE else View.GONE
        expandedView?.visibility = if (collapsed) View.GONE else View.VISIBLE
        val root = overlayRoot ?: return
        val params = overlayParams ?: return
        root.requestLayout()
        safeUpdateOverlayLayout(root, params)
        // v3.4: 접힘/펼침 전환 시 캡처 분석 게이트
        if (!collapsed) {
            // 펼침 = 분석 완전 정지(상태는 동결). 컨트롤러도 일시정지해 프레임 자체를 만들지 않는다.
            if (serviceMode == Mode.CAPTURE) captureController?.setPaused(true)
        } else {
            // 접힘 = 닫힘 애니메이션이 끝날 때까지 400ms 쉬었다가 한 프레임 분석 재개
            expandResumeAtMs = OverlayCaptureGate.resumeAtAfterCollapse(SystemClock.elapsedRealtime())
            if (serviceMode == Mode.CAPTURE && !isPaused) {
                mainHandler.postDelayed({
                    if (isCollapsed && !isPaused && serviceMode == Mode.CAPTURE && overlayRoot != null) {
                        captureController?.requestImmediateCapture()
                    }
                }, OverlayCaptureGate.SETTLE_MS)
            }
            // 모달이 떠 있는 동안 펼쳤다가 접으면 다시 비켜줘야 할 수 있다
            if (currentModalKind != null && !dodgeSuppressed) {
                dodgeActive = false
            }
            root.post { applyPillDodge(currentModalKind); refreshPillOverlapWarning() }
        }
        root.post { refreshOverlayOcclusion() }
        refreshOverlayOcclusion()
    }

    /** v3.4 크래시 안전: 창이 화면 안에 있도록 좌표를 클램프하고, 붙어 있을 때만 updateViewLayout. */
    private fun clampOverlayToScreen() {
        val root = overlayRoot ?: return
        val params = overlayParams ?: return
        val (sw, sh) = screenSizePx()
        if (sw <= 0 || sh <= 0) return
        val w = if (root.width > 0) root.width else root.measuredWidth
        val h = if (root.height > 0) root.height else root.measuredHeight
        val maxX = (sw - w).coerceAtLeast(0)
        val maxY = (sh - h).coerceAtLeast(0)
        val nx = params.x.coerceIn(0, maxX)
        val ny = params.y.coerceIn(0, maxY)
        if (nx != params.x || ny != params.y) {
            params.x = nx
            params.y = ny
            if (root.isAttachedToWindow) {
                try {
                    windowManager.updateViewLayout(root, params)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun safeUpdateOverlayLayout(root: View, params: WindowManager.LayoutParams) {
        if (!root.isAttachedToWindow) return
        try {
            windowManager.updateViewLayout(root, params)
        } catch (_: Exception) {
        }
    }

    /** v3.4: 모달(증강 3장 카드 / 상단 하프 모루)이 떴을 때 접힌 알약을 자동으로 비켜 주고 닫히면 복귀. */
    private fun applyPillDodge(kind: HudModalKind?) {
        currentModalKind = kind
        if (!isCollapsed) return
        val params = overlayParams ?: return
        val root = overlayRoot ?: return
        val (sw, sh) = screenSizePx()
        if (sw <= 0 || sh <= 0) return
        val cur = PillSpot(params.x, params.y)
        val saved = savedSpot ?: cur
        val pillW = collapsedView?.width ?: 0
        val pillH = collapsedView?.height ?: 0
        val decision = PillDodgePlanner.transition(
            current = cur,
            savedSpot = saved,
            dodgeActive = dodgeActive,
            suppressed = dodgeSuppressed,
            modal = kind,
            screenW = sw,
            screenH = sh,
            pillW = pillW,
            pillH = pillH,
        )
        savedSpot = decision.savedSpot
        dodgeActive = decision.dodgeActive
        dodgeSuppressed = decision.suppressed
        val spot = decision.spot
        if (decision.changed && spot != null) {
            val pw = if (root.width > 0) root.width else root.measuredWidth
            val ph = if (root.height > 0) root.height else root.measuredHeight
            params.x = spot.x.coerceIn(0, (sw - pw).coerceAtLeast(0))
            params.y = spot.y.coerceIn(0, (sh - ph).coerceAtLeast(0))
            safeUpdateOverlayLayout(root, params)
            refreshOverlayOcclusion()
            refreshPillOverlapWarning()
        }
    }

    // -------------------------------------------------------------------------
    // v3.5: 접힌 알약 ROI 가림 경고 · 1탭 안전 자리 복귀
    // -------------------------------------------------------------------------

    /**
     * v3.5: 접힌 알약의 현재 사각형이 게임 인식 ROI 를 가리는지 판정해 경고 테두리·태그·⌂ 색을 갱신한다.
     * (알약을 잘못된 자리로 옮겨 아이템 창·스테이지 등을 덮으면 OCR/아이콘 매칭이 끊기므로 바로 알린다)
     */
    private fun refreshPillOverlapWarning() {
        if (!isCollapsed || overlayRoot == null) {
            applyOverlapWarningUi(OverlapReport.CLEAR)
            return
        }
        val root = overlayRoot ?: return
        val params = overlayParams ?: return
        val profile = roiProfile ?: return
        val (sw, sh) = screenSizePx()
        if (sw <= 0 || sh <= 0) return
        val w = if (root.width > 0) root.width else root.measuredWidth
        val h = if (root.height > 0) root.height else root.measuredHeight
        if (w <= 0 || h <= 0) return
        val pill = OverlayOverlapGuard.normalizedPill(params.x, params.y, w, h, sw, sh) ?: return
        // 모달(증강 카드 · 모루 선택창)이 떠 있을 때만 모달 ROI 도 확인한다
        val report = OverlayOverlapGuard.check(pill, profile, includeModalRois = currentModalKind != null)
        applyOverlapWarningUi(report)
    }

    /** v3.5: 경고 상태를 접힌 알약 배경(호박/빨강 테두리) + 태그 + ⌂ 버튼 색에 반영한다. */
    private fun applyOverlapWarningUi(report: OverlapReport) {
        val collapsed = collapsedView ?: return
        val key = "${report.severity}:${report.warningTextKo.orEmpty()}"
        if (key == lastOverlapWarningKey) return
        lastOverlapWarningKey = key
        val warn = tvBadgeOverlapWarn
        val home = btnBadgeHome
        if (report.isClear) {
            collapsed.setBackgroundResource(R.drawable.bg_overlay_badge)
            warn?.visibility = View.GONE
            warn?.text = ""
            home?.setTextColor(getColor(R.color.text_secondary))
            home?.backgroundTintList = null
        } else {
            val danger = report.severity == OverlapSeverity.DANGER
            collapsed.setBackgroundResource(
                if (danger) R.drawable.bg_overlay_badge_danger else R.drawable.bg_overlay_badge_warn
            )
            val warnColor = getColor(if (danger) R.color.status_denied else R.color.status_warn)
            warn?.visibility = View.VISIBLE
            warn?.text = report.warningTextKo.orEmpty()
            warn?.setTextColor(warnColor)
            home?.setTextColor(getColor(R.color.tier_badge_text))
            home?.backgroundTintList = ColorStateList.valueOf(warnColor)
        }
        collapsed.requestLayout()
    }

    /** v3.5: 1탭 복귀(⌂) — 알약을 기본 바닥-중앙 스위트 스팟으로 되돌리고 가림 경고를 지운다. */
    private fun returnPillToSafeSpot() {
        val root = overlayRoot ?: return
        val params = overlayParams ?: return
        val (sw, sh) = screenSizePx()
        if (sw <= 0 || sh <= 0) return
        val pw = if (root.width > 0) root.width else root.measuredWidth
        val ph = if (root.height > 0) root.height else root.measuredHeight
        val safe = PillDodgePlanner.defaultSpot(sw, sh, pw, ph)
        params.x = safe.x
        params.y = safe.y
        savedSpot = safe
        dodgeActive = false
        dodgeSuppressed = false
        safeUpdateOverlayLayout(root, params)
        // 모달이 떠 있으면 v3.4 자동 비킴 자리로 바로 비켜 가 경고가 남지 않게 한다
        applyPillDodge(currentModalKind)
        refreshOverlayOcclusion()
        refreshPillOverlapWarning()
        // 경고 태그가 사라지며 폭이 줄면 레이아웃 뒤 기준으로 한 번 더 확인한다
        root.post { refreshPillOverlapWarning() }
    }

    private fun modalKindOf(state: DetectedGameState): HudModalKind? =
        PillDodgePlanner.modalKind(
            augmentModalVisible = state.augmentModalVisible && state.augmentOffers.isNotEmpty(),
            anvilVisible = state.anvilOffers.isNotEmpty() || state.componentAnvilOffers.isNotEmpty(),
        )

    /**
     * v3.3: 펼친 오버레이가 화면의 어디를 가리고 있는지 분석기에 알려준다.
     * (실기기 65282 처럼 펼친 패널이 스테이지·증강 카드를 덮으면 그 영역 OCR 은 게임이 아니라 오버레이 글씨이므로
     *  '가려짐'으로 처리해야 상태가 망가지지 않는다)
     */
    private fun refreshOverlayOcclusion() {
        val a = analyzer as? MlKitFrameAnalyzer ?: return
        val root = overlayRoot
        if (root == null || isCollapsed) {
            a.overlayOcclusion = null
            return
        }
        val params = overlayParams
        if (params == null) {
            a.overlayOcclusion = null
            return
        }
        val (sw, sh) = screenSizePx()
        val w = root.width
        val h = root.height
        if (sw <= 0 || sh <= 0 || w <= 0 || h <= 0) {
            a.overlayOcclusion = null
            return
        }
        val l = (params.x.toFloat() / sw).coerceIn(0f, 1f)
        val t = (params.y.toFloat() / sh).coerceIn(0f, 1f)
        val r = ((params.x + w).toFloat() / sw).coerceIn(0f, 1f)
        val b = ((params.y + h).toFloat() / sh).coerceIn(0f, 1f)
        a.overlayOcclusion = if (r > l && b > t) NormalizedRect(l, t, r, b) else null
    }

    private fun screenSizePx(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    /** 핸들(배지/헤더)을 드래그해 오버레이 위치를 옮긴다. 클릭(드래그 아님)이면 [onClick] 실행. */
    private fun attachDragHandle(handle: View, onClick: () -> Unit) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        handle.setOnTouchListener { _, event ->
            val params = overlayParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        val (sw, sh) = screenSizePx()
                        val rootView = overlayRoot
                        val w = if (rootView != null && rootView.width > 0) rootView.width else rootView?.measuredWidth ?: 0
                        val h = if (rootView != null && rootView.height > 0) rootView.height else rootView?.measuredHeight ?: 0
                        val maxX = (sw - w).coerceAtLeast(0)
                        val maxY = (sh - h).coerceAtLeast(0)
                        params.x = (startX + dx).toInt().coerceIn(0, maxX)
                        params.y = (startY + dy).toInt().coerceIn(0, maxY)
                        if (rootView != null) safeUpdateOverlayLayout(rootView, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        dragging = false
                        // v3.4: 사용자가 직접 옮긴 자리를 저장 위치로 기록. 모달이 떠 있어도 다시 강제로 비키지 않는다.
                        savedSpot = PillSpot(params.x, params.y)
                        if (dodgeActive) dodgeActive = false
                        if (currentModalKind != null) dodgeSuppressed = true
                        refreshOverlayOcclusion()
                        // v3.5: 떨어뜨린 자리가 인식 ROI 를 가리면 바로 경고한다
                        refreshPillOverlapWarning()
                    } else {
                        onClick()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }
                else -> false
            }
        }
    }

    // -------------------------------------------------------------------------
    // 결과 바인딩 (탭 전체를 한 번에 갱신)
    // -------------------------------------------------------------------------

    private data class V31Reports(
        val item: ItemPriorityReport?,
        val special: SpecialItemReport?,
        val transition: TransitionReport?,
        val unlock: UnlockBridgeReport?,
        val anvil: AnvilEvaluation?,
        val componentAnvil: ComponentAnvilPlan? = null,
        val shop: ShopPickPlan? = null,
        val augment: AugmentRerollPlan? = null,
        val nextAction: String,
        /** v3.2: 접힌 배지 두 번째 줄 "지금 뭘 집을지" 1줄 */
        val pillLine: String? = null,
        /** v3.2: 추천 탭 상단 "뭘 집을지" 배너 */
        val pickBanner: String? = null,
        /** v3.3: 지금 집어야 할 기물 체크리스트 + 1.집기/2.해금/3.배치 */
        val pickChecklist: PickChecklist? = null,
        /** v3.3: 미니 배치도 */
        val positioning: PositioningGrid? = null,
        /** v3.4: 지금 조합 가능 아이템 → 바로 끼울 대상(최종/홀더) */
        val craftableEquip: List<CraftableEquipPlan> = emptyList(),
        /** v3.4: 접힌 알약 Line 3 초압축 요약 */
        val miniLine3: String? = null,
        /** v3.4: 추천 탭 임시 착용/넘길 타이밍 카드 */
        val transitionCardKo: String? = null,
    )

    private fun computeV31Reports(
        topComp: CompDefinition?,
        state: DetectedGameState,
        result: MatchResult,
        meta: LoadedMeta,
    ): V31Reports {
        val g = guide
        val catalog = itemCatalog
        val canonical = PlayerState(
            units = result.input.units,
            items = result.input.items,
            components = result.input.components,
            stage = result.input.stage,
            level = result.input.level,
        )
        val itemReport = if (topComp != null) runCatching {
            ItemPriorityAdvisor(catalog, g).analyze(topComp, canonical, meta.document)
        }.getOrNull() else null
        val special = if (itemReport != null) runCatching { SpecialItemAdvisor(catalog).analyze(itemReport) }.getOrNull() else null
        val transition = if (topComp != null && itemReport != null && g != null) runCatching {
            TransitionAdvisor(g).build(topComp, itemReport, canonical, state.traits)
        }.getOrNull() else null
        val unlock = if (topComp != null && g != null) runCatching {
            UnlockBridgeAdvisor(g).build(topComp, canonical, state.traits, externalStats[topComp.id])
        }.getOrNull() else null
        val anvil = if (state.anvilOffers.size >= 2 && itemReport != null) runCatching {
            AnvilChoiceEvaluator(catalog).evaluate(state.anvilOffers, itemReport, rerollAvailable = true)
        }.getOrNull() else null

        // v3.2: 조각 모루 4지선다(65263) — 현재 덱 부족 조각 수요로 4개 점수화
        val componentAnvil = if (state.componentAnvilOffers.size >= 2) runCatching {
            ComponentAnvilAdvisor(catalog).evaluate(state.componentAnvilOffers, itemReport)
        }.getOrNull() else null

        // v3.2: 상점 5칸(65255) — 목표 덱 · 템홀더 · 해금 징검다리 기준 구매 가이드
        val shop = if (state.shopOffers.isNotEmpty()) runCatching {
            ShopPickAdvisor(g).evaluate(state.shopOffers, topComp, transition, unlock, result.input.units)
        }.getOrNull() else null

        // v3.3: 지금 집어야 할 기물 체크리스트 + 1.집기/2.해금/3.배치 + 미니 배치도
        val checklist = if (topComp != null && g != null) runCatching {
            (unitChecklistAdvisor ?: UnitChecklistAdvisor(g).also { unitChecklistAdvisor = it })
                .build(topComp, canonical, transition, unlock, itemReport, state.ownedCountsByUnit)
        }.getOrNull() else null

        // v3.4: 지금 조합 가능 아이템 → 바로 끼울 대상(최종 보유 시 최종, 아니면 홀더)
        val craftableEquip = runCatching {
            CraftableEquipAdvisor.build(itemReport, transition, result.input.units.toSet(), state.units.toSet())
        }.getOrDefault(emptyList())

        // v3.3: 증강 3장 — 화면 위치 1/2/3 고정 · DB 미등록 [추정] 차선 추천 · 리롤 즉시 반영
        val arch = topComp?.let { if (it.archetype.isNotBlank()) it.archetype else MetaMatcher.compArchetype(it) }
        val augment = if (state.augmentSlots.isNotEmpty()) runCatching {
            augmentAdvisor?.planSlotsDetailed(
                slots = state.augmentSlots,
                compArchetype = arch,
                stage = state.stage,
                rerollAvailable = true,
                fallbackContext = augmentFallbackContext(topComp, meta),
            )
        }.getOrNull() else if (state.augmentOffers.isNotEmpty()) runCatching {
            augmentAdvisor?.planSlots(state.augmentOffers, arch, state.stage, rerollAvailable = true)
        }.getOrNull() else null

        val next = NextActionHint.compose(itemReport, transition, unlock)
        val pillLine = PillActionFormatter.compose(
            state, augment, anvil, componentAnvil, shop, next, pickLine = checklist?.pillLineKo,
        )
        val pickBanner = composePickBanner(state, augment, anvil, componentAnvil, shop)
        // v3.4: Line 3 초압축 요약 + 임시 착용/넘길 타이밍 카드
        val miniLine3 = runCatching {
            MiniHudFormatter.composeLine3(
                item = itemReport,
                transition = transition,
                unlock = unlock,
                positioning = checklist?.positioning,
                craftable = craftableEquip,
            )
        }.getOrNull()
        val transitionCard = runCatching { composeTransitionCard(transition) }.getOrNull()
        return V31Reports(
            itemReport, special, transition, unlock, anvil, componentAnvil, shop, augment, next, pillLine, pickBanner,
            pickChecklist = checklist, positioning = checklist?.positioning,
            craftableEquip = craftableEquip, miniLine3 = miniLine3, transitionCardKo = transitionCard,
        )
    }

    /** v3.2: 펼친 `추천` 탭 상단에 띄우는 "지금 뭘 집을지" 배너(모달/상점이 쓰였을 때만). */
    private fun composePickBanner(
        state: DetectedGameState,
        augment: AugmentRerollPlan?,
        anvil: AnvilEvaluation?,
        componentAnvil: ComponentAnvilPlan?,
        shop: ShopPickPlan?,
    ): String? {
        if (state.augmentOffers.isNotEmpty() && augment != null && augment.slots.isNotEmpty()) {
            val best = augment.slots.firstOrNull { it.slot == augment.keepSlot } ?: augment.slots.maxByOrNull { it.rec.score } ?: augment.slots.first()
            val name = best.rec.augment?.displayName?.takeIf { it.isNotBlank() } ?: best.rec.offeredText
            return "✨ 증강 선택: #${best.slot} $name — ${augment.routeKo}"
        }
        if (anvil != null && anvil.choices.isNotEmpty()) {
            return anvil.bannerTextKo() + "\n" + anvil.rerollAdviceKo
        }
        if (componentAnvil != null && componentAnvil.choices.isNotEmpty()) {
            val picks = componentAnvil.choices.joinToString(" | ") { c -> "#${c.rank} ${c.nameKo}(${c.reasonKo})" }
            return "🧰 조각 모루 — $picks"
        }
        if (shop != null && state.shopOffers.isNotEmpty()) {
            return shop.detailKo
        }
        return null
    }

    /** v3.4: 추천 탭 카드 — 누가 어떤 템을 임시로 끼고 언제 누구에게 넘기는지. */
    private fun composeTransitionCard(transition: TransitionReport?): String? {
        val p = transition?.mainPlan ?: return null
        val sb = StringBuilder()
        val items = p.holderItemsKo
        if (p.holder != null && items.isNotEmpty()) {
            sb.append("🔄 임시 착용: ${p.holder.nameKo} ← [").append(items.joinToString(" · ")).append("]")
        } else if (p.targetOwned && items.isNotEmpty()) {
            sb.append("🔄 바로 착용: ${p.targetNameKo} ← [").append(items.joinToString(" · ")).append("]")
        }
        if (sb.isNotEmpty()) sb.append("\n")
        if (p.timingDetailKo.isNotBlank()) {
            sb.append("⏱ 넘길 타이밍: ").append(p.timingDetailKo)
        }
        return sb.toString().trimEnd().ifEmpty { null }
    }

    private fun bindResult(result: MatchResult, state: DetectedGameState, meta: LoadedMeta) {
        val top = result.recommendations.firstOrNull()
        val compById = meta.document.comps.associateBy { it.id }
        val topComp = top?.let { compById[it.compId] }
        val tracker = contestTracker
        val v31 = computeV31Reports(topComp, state, result, meta)

        // 우회/카운터 계산
        val counterReport: CounterReport? = if (tracker != null) {
            try {
                CounterAdvisor(externalStats, guide, penaltyEnabled).build(state.toPlayerState(), meta.document, tracker, topN = MAX_TOP_N)
            } catch (_: Throwable) {
                null
            }
        } else null
        val topContest: ContestReport? = counterReport?.topComp?.report
            ?: if (topComp != null && tracker != null) tracker.analyze(topComp, koUnitMap(meta)) else null

        // 1) 접힌 배지
        if (top != null) {
            tvBadgeTier?.text = top.tier?.uppercase(Locale.ROOT) ?: "-"
            tvBadgeTier?.backgroundTintList = ColorStateList.valueOf(colorForTier(top.tier))
            // v3.4: 필수 증강 페널티/보너스를 반영한 실효 점수(effectiveScore)로 표시
            tvBadgeScore?.text = getString(R.string.overlay_score_fmt, formatScore(top.effectiveScore))
            tvBadgeLabel?.text = top.nameKo.take(12)
        } else {
            tvBadgeScore?.text = getString(R.string.overlay_badge_placeholder)
            tvBadgeLabel?.text = getString(R.string.overlay_badge_label)
        }
        // v3.4: Line 1 상태 칩 — 필수 증강 미보유(⚠ 필수증강)가 최우선, 없으면 겹침 배지
        val contestChip: String? = when {
            topContest == null || topContest.opponentCount <= 0 -> null
            topContest.isUncontested -> "✅ 빈집"
            else -> "⚠${topContest.contestCount}"
        }
        val statusChip = MiniHudFormatter.statusChip(top?.missingRequiredAugment == true, contestChip)
        if (statusChip != null) {
            tvBadgeContest?.visibility = View.VISIBLE
            tvBadgeContest?.text = statusChip
            tvBadgeContest?.setTextColor(
                getColor(
                    when {
                        top?.missingRequiredAugment == true -> getColor(R.color.status_warn)
                        topContest?.isUncontested == true -> getColor(R.color.contest_ok)
                        else -> getColor(R.color.contest_warn)
                    }
                )
            )
        } else {
            tvBadgeContest?.visibility = View.GONE
        }

        // v3.2: 접힌 배지 두 번째 줄 — 지금 뭘 집을지 1줄 액션(증강 / 모루 / 조각 모루 / 상점 / 기본 초밥·템홀더·해금)
        tvBadgeAction?.text = v31.pillLine ?: ""
        tvBadgeAction?.visibility = if (v31.pillLine.isNullOrBlank()) View.GONE else View.VISIBLE
        // v3.4: 세 번째 줄 — 초밥 · 홀더 이행 · 지금 조합 가능 장착 · 해금 초압축 요약 (없으면 숨김)
        tvBadgeSummary?.text = v31.miniLine3 ?: ""
        tvBadgeSummary?.visibility = if (v31.miniLine3.isNullOrBlank()) View.GONE else View.VISIBLE

        // 2) 헤더/상태줄 + v3.3 진단줄
        tvHeaderTitle?.text = getString(R.string.overlay_title)
        tvMetaInfo?.text = metaInfoText(result)
        tvStateLine?.text = buildStateLine(result, state)
        val diag = state.diagnostic
        tvDiagLine?.text = if (diag.isNullOrBlank()) "" else "🔎 $diag"
        tvDiagLine?.visibility = if (diag.isNullOrBlank()) View.GONE else View.VISIBLE

        // v3.1: 모루(유물/빛나는 아이템) 선택지 감지 배너
        val anvilEval = v31.anvil
        if (anvilEval != null) {
            tvAnvilBanner?.visibility = View.VISIBLE
            tvAnvilBanner?.text = anvilEval.bannerTextKo() + "\n" + anvilEval.rerollAdviceKo
        } else {
            tvAnvilBanner?.visibility = View.GONE
        }

        // 3) 조합 가능 칩 + 상태 칩
        bindChips(result, state, top, tracker)

        // v3.2: 추천 탭 상단 "뭘 집을지" 배너 (증강 / 모루 / 조각 모루 / 상점이 감지된 프레임에서만)
        tvPickBanner?.text = v31.pickBanner ?: ""
        tvPickBanner?.visibility = if (v31.pickBanner.isNullOrBlank()) View.GONE else View.VISIBLE

        // v3.3: 지금 집어야 할 기물 체크리스트 + 1.집기 / 2.해금 / 3.배치 요약 카드
        val checklist = v31.pickChecklist
        tvChecklist?.text = checklist?.checklistLinesKo?.joinToString("\n") ?: ""
        tvChecklist?.visibility = if (checklist == null || checklist.checklistLinesKo.isEmpty()) View.GONE else View.VISIBLE

        // v3.4: 임시 착용(누가 어떤 템) / 넘길 타이밍(언제 누구에게) 카드 + 보유 기물 1탭 × 칩
        tvTransitionCard?.text = v31.transitionCardKo ?: ""
        tvTransitionCard?.visibility = if (v31.transitionCardKo.isNullOrBlank()) View.GONE else View.VISIBLE
        bindOwnedUnitChips(state)
        bindOwnedAugmentChips(state, top)

        // 4) 운영 한 줄 힌트
        val tempo = TempoAdvisor.tip(state.stage, state.level, state.gold, top?.archetype)
        tvTempoTip?.text = if (isPaused) getString(R.string.overlay_state_paused) else tempo.text

        // 5) 겹침 배지
        if (topContest != null) {
            val observed = topContest.opponentCount
            val badgeTitle = if (observed == 0) getString(R.string.overlay_contest_waiting) else getString(R.string.overlay_contest_fmt, topContest.badge(), observed)
            tvContestBadge?.text = badgeTitle
            if (topContest.isUncontested) {
                tvContestBadge?.setBackgroundResource(R.drawable.bg_chip_muted)
                tvContestBadge?.setTextColor(getColor(if (observed > 0) R.color.contest_ok else R.color.text_secondary))
            } else {
                tvContestBadge?.setBackgroundResource(R.drawable.bg_chip_warn)
                tvContestBadge?.setTextColor(getColor(R.color.contest_warn))
            }
        } else {
            tvContestBadge?.text = getString(R.string.overlay_contest_waiting)
        }

        // 6) Top 3 카드
        for (i in compRows.indices) {
            val rec = result.recommendations.getOrNull(i)
            val contest = rec?.let { r -> topContest.takeIf { i == 0 } ?: tracker?.let { tr ->
                compById[r.compId]?.let { c -> tr.analyze(c, koUnitMap(meta)) }
            } }
            bindCompRow(
                compRows[i], rec, contest, externalStats[rec?.compId ?: ""],
                nextAction = if (i == 0) v31.nextAction else null,
                craftableEquipLine = if (i == 0) CraftableEquipAdvisor.composeLine(v31.craftableEquip) else null,
            )
        }

        // 7) 푸터
        val footerParts = ArrayList<String>()
        val pivot = top?.pivotHintKo
        if (!pivot.isNullOrBlank()) footerParts.add("▶ $pivot")
        if (result.warnings.isNotEmpty()) {
            footerParts.add(getString(R.string.overlay_warning_prefix) + result.warnings.joinToString(" / "))
        }
        tvFooter?.text = if (footerParts.isEmpty()) getString(R.string.overlay_no_recommendations) else footerParts.joinToString("\n")

        // 7b) v3.4: 1루트 vs 2루트 전환/판매 IF 조건 (킵 공통 · 틀 때 판매 후보 · IF 전환)
        val second = result.recommendations.getOrNull(1)
        val secondComp = second?.let { compById[it.compId] }
        val pivotAdvice = runCatching {
            PivotRouteAdvisor.build(
                guide = guide,
                ownedUnits = state.units,
                ownedCounts = state.ownedCountsByUnit,
                route1 = topComp,
                route1Score = top?.effectiveScore ?: 0.0,
                route1MissingRequiredAugment = top?.missingRequiredAugment == true,
                route1Contested = topContest != null && topContest.opponentCount > 0 && !topContest.isUncontested,
                route2 = secondComp,
                route2Score = second?.effectiveScore ?: 0.0,
            )
        }.getOrNull()
        lastPivotAdvice = pivotAdvice
        tvPivotRoute?.text = pivotAdvice?.linesKo?.joinToString("\n") ?: ""
        tvPivotRoute?.visibility = if (pivotAdvice == null || pivotAdvice.linesKo.isEmpty()) View.GONE else View.VISIBLE

        // 8) 증강 탭
        bindAugmentTab(state, top, v31.augment)
        // 9) 빌드업/해금 탭
        bindBuildTab(compById[top?.compId ?: ""], top, state, meta, v31)
        // 10) 우회/카운터 탭
        bindCounterTab(counterReport)

        // 11) 증강 감지 시 자동으로 증강 탭 전환
        maybeAutoSwitchForAugments(state)
        updateContentScrollHeight()
        // 12) v3.4: 증강 3장 모달 / 상단 하프 모루 모달이 뜨면 접힌 알약을 자동으로 비켜 준다
        applyPillDodge(modalKindOf(state))
        // 13) v3.5: 접힌 알약이 인식 ROI 를 가리고 있는지 다시 판정 (폭 변경은 레이아웃 뒤에 반영)
        overlayRoot?.post { refreshPillOverlapWarning() }
    }

    private fun bindChips(result: MatchResult, state: DetectedGameState, top: ScoredComp?, tracker: ContestTracker?) {
        val container = chipContainer ?: return
        container.removeAllViews()
        if (top != null && top.craftableItemsKo.isNotEmpty()) {
            addChip(
                container,
                "🧪 ${getString(R.string.chip_craftable_prefix)}: ${top.craftableItemsKo.joinToString(", ")}",
                R.drawable.bg_chip_craftable,
                getColor(R.color.status_ok),
            )
        } else if (top != null) {
            addChip(container, "🧪 ${getString(R.string.chip_craftable_prefix)}: -", R.drawable.bg_chip_muted, getColor(R.color.text_muted))
        }
        if (state.augmentOffers.isNotEmpty()) {
            addChip(
                container,
                getString(R.string.chip_augment_fmt, state.augmentOffers.size),
                R.drawable.bg_chip_warn,
                getColor(R.color.status_warn),
            )
        }
        if (state.traits.isNotEmpty()) {
            addChip(container, getString(R.string.chip_traits_fmt, state.traits.size), R.drawable.bg_chip_muted, getColor(R.color.text_secondary))
        }
        val observed = tracker?.opponentCount() ?: 0
        addChip(
            container,
            getString(R.string.chip_opponents_fmt, observed),
            if (observed > 0) R.drawable.bg_chip_info else R.drawable.bg_chip_muted,
            if (observed > 0) getColor(R.color.accent) else getColor(R.color.text_muted),
        )
        if (result.warnings.isNotEmpty()) {
            addChip(container, "⚠ unknown ${result.warnings.size}", R.drawable.bg_chip_warn, getColor(R.color.status_warn))
        }
        chipScroll?.visibility = if (container.childCount == 0) View.GONE else View.VISIBLE
    }

    /** v3.4: 추천 탭 보유/탭 기물 1탭 × 제거 칩 (장착템·복사 장수 추적). */
    private fun bindOwnedUnitChips(state: DetectedGameState) {
        val container = ownedChipContainer ?: return
        container.removeAllViews()
        val counts = state.ownedCountsByUnit
        if (counts.isEmpty()) {
            ownedChipScroll?.visibility = View.GONE
            return
        }
        for ((unit, count) in counts) {
            val chip = TextView(this).apply {
                text = "${UnitCopyStars.badgeKo(unit, count)} ×"
                textSize = 8.5f
                setTextColor(getColor(R.color.text_secondary))
                setBackgroundResource(R.drawable.bg_icon_button)
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setOnClickListener { onManualRemove(unit) }
            }
            container.addView(chip)
        }
        ownedChipScroll?.visibility = View.VISIBLE
    }

    /** v3.4: 수동 × — 기물 1장 제거 후 즉시 재계산. */
    private fun onManualRemove(unit: String) {
        val updated = stateStabilizer.removeOneCopy(unit)
        val meta = loadedMeta
        if (updated != null && meta != null) {
            lastState = updated
            recomputeAndBind(updated, meta)
        }
    }

    /** v3.4: 증강 탭 1탭 체크 칩 — 필수/핵심 증강을 눌러 ownedAugments 에 반영. */
    private fun bindOwnedAugmentChips(state: DetectedGameState, top: ScoredComp?) {
        val container = ownedAugmentContainer ?: return
        container.removeAllViews()
        val names = LinkedHashSet<String>()
        top?.requiredAugmentNameKo?.takeIf { it.isNotBlank() }?.let { names.add(it) }
        top?.recommendedAugmentsKo?.forEach { if (it.isNotBlank()) names.add(it) }
        state.ownedAugments.forEach { names.add(it) }
        if (names.isEmpty()) {
            ownedAugmentScroll?.visibility = View.GONE
            return
        }
        for (name in names) {
            val owned = state.ownedAugments.any { BuildGuide.normalize(it) == BuildGuide.normalize(name) || it == name }
            val isRequired = top?.requiredAugmentNameKo == name
            val chip = TextView(this).apply {
                text = (if (owned) "☑ " else "☐ ") + name + if (isRequired) " (필수)" else ""
                textSize = 8.5f
                setTextColor(getColor(if (owned) R.color.status_ok else R.color.text_secondary))
                setBackgroundResource(R.drawable.bg_icon_button)
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setOnClickListener { onToggleOwnedAugment(name) }
            }
            container.addView(chip)
        }
        ownedAugmentScroll?.visibility = View.VISIBLE
    }

    private fun onToggleOwnedAugment(name: String) {
        stateStabilizer.toggleOwnedAugment(name)
        val meta = loadedMeta ?: return
        val base = stateStabilizer.currentState() ?: lastState ?: return
        val updated = base.copy(ownedAugments = stateStabilizer.ownedAugments())
        lastState = updated
        recomputeAndBind(updated, meta)
    }

    private fun bindCompRow(
        row: CompRowViews,
        comp: ScoredComp?,
        contest: ContestReport?,
        external: ExternalCompStat?,
        nextAction: String? = null,
        craftableEquipLine: String? = null,
    ) {
        if (comp == null) {
            row.root.visibility = View.GONE
            return
        }
        row.root.visibility = View.VISIBLE

        row.rank.text = getString(R.string.overlay_rank_fmt, comp.rank)
        row.tier.text = comp.tier?.uppercase(Locale.ROOT) ?: "-"
        row.tier.backgroundTintList = ColorStateList.valueOf(colorForTier(comp.tier))
        val scoreText = if (contest != null && contest.penalty > 0.0) {
            // v3.4: 실효 점수(필수 증강 페널티 반영) - 겹침 페널티
            val adjusted = comp.effectiveScore - contest.penalty
            val penNote = if (comp.augmentPenalty > 0.0) " 필수증강-${formatFixed(comp.augmentPenalty)}" else ""
            getString(R.string.overlay_score_fmt, formatScore(adjusted)) + " (${formatFixed(-contest.penalty)}$penNote)"
        } else {
            val penNote = if (comp.augmentPenalty > 0.0) " (필수증강 -${formatFixed(comp.augmentPenalty)})" else ""
            getString(R.string.overlay_score_fmt, formatScore(comp.effectiveScore)) + penNote
        }
        row.score.text = scoreText
        row.name.text = comp.nameKo

        if (contest != null && contest.opponentCount > 0) {
            row.contestTag.visibility = View.VISIBLE
            if (contest.isUncontested) {
                row.contestTag.text = "✅ 빈집"
                row.contestTag.setTextColor(getColor(R.color.contest_ok))
            } else {
                row.contestTag.text = "⚠ ${contest.contestCount}명"
                row.contestTag.setTextColor(getColor(R.color.contest_warn))
            }
        } else {
            row.contestTag.visibility = View.GONE
        }

        val missingParts = ArrayList<String>()
        if (comp.missingCoreUnitsKo.isNotEmpty()) {
            missingParts.add(
                getString(R.string.overlay_missing_core_prefix) + comp.missingCoreUnitsKo.joinToString(", ")
            )
        }
        if (comp.neededItemsKo.isNotEmpty()) {
            missingParts.add(
                getString(R.string.overlay_missing_item_prefix) + comp.neededItemsKo.joinToString(", ")
            )
        }
        row.missing.text = if (missingParts.isEmpty()) {
            getString(R.string.overlay_missing_none)
        } else {
            getString(R.string.overlay_missing_prefix) +
                missingParts.joinToString(getString(R.string.overlay_missing_separator))
        }

        // v3.4: 지금 조합 가능 → 누구에게 바로 끼우는지(최종 보유/홀더)까지 연결
        if (!craftableEquipLine.isNullOrBlank()) {
            row.craftable.visibility = View.VISIBLE
            row.craftable.text = craftableEquipLine
        } else if (comp.craftableItemsKo.isNotEmpty()) {
            row.craftable.visibility = View.VISIBLE
            row.craftable.text = getString(
                R.string.overlay_craftable_fmt,
                comp.craftableItemsKo.joinToString(", "),
            )
        } else {
            row.craftable.visibility = View.GONE
        }

        // v3.4: 필수 증강 경고 / 핵심(추천) 증강 줄
        val reqName = comp.requiredAugmentNameKo
        when {
            comp.missingRequiredAugment && !reqName.isNullOrBlank() -> {
                row.augmentReq.visibility = View.VISIBLE
                row.augmentReq.text = "⚠ 필수 증강 필요: $reqName (미보유 — 이 덱의 핵심 전제)"
                row.augmentReq.setTextColor(getColor(R.color.status_warn))
            }
            !reqName.isNullOrBlank() && comp.requiredAugmentOwned -> {
                row.augmentReq.visibility = View.VISIBLE
                row.augmentReq.text = "✅ 필수 증강 보유: $reqName"
                row.augmentReq.setTextColor(getColor(R.color.status_ok))
            }
            comp.recommendedAugmentsKo.isNotEmpty() -> {
                row.augmentReq.visibility = View.VISIBLE
                row.augmentReq.text = "핵심 증강: " + comp.recommendedAugmentsKo.take(3).joinToString(" · ")
                row.augmentReq.setTextColor(getColor(R.color.text_muted))
            }
            else -> row.augmentReq.visibility = View.GONE
        }

        if (external != null) {
            row.externalStat.visibility = View.VISIBLE
            row.externalStat.text = external.metricsLine()
        } else {
            row.externalStat.visibility = View.GONE
        }

        if (!nextAction.isNullOrBlank()) {
            row.nextAction.visibility = View.VISIBLE
            row.nextAction.text = "▶ $nextAction"
        } else {
            row.nextAction.visibility = View.GONE
        }
    }

    private fun bindAugmentTab(state: DetectedGameState, top: ScoredComp?, planFromResult: AugmentRerollPlan? = null) {
        val container = augmentContainer ?: return
        container.removeAllViews()
        val slots = state.augmentSlots
        if (slots.isEmpty()) {
            // v3.2 호환(슬롯 없이 이름만 오는 상태) — 또는 증강 모달이 안 보이는 프레임
            val offers = state.augmentOffers
            if (offers.isEmpty()) {
                tvAugmentOffers?.text = getString(R.string.augment_offers_placeholder)
                tvAugmentNote?.text = getString(R.string.augment_reroll_note) + "\n" + getString(R.string.augment_source_note)
                return
            }
            val advisor = augmentAdvisor ?: return
            val plan = planFromResult ?: advisor.planSlots(offers, top?.archetype, state.stage, rerollAvailable = true)
            tvAugmentOffers?.text = getString(R.string.augment_route_fmt, plan.routeKo)
            for (slot in plan.slots) addAugmentRow(container, slot)
            tvAugmentNote?.text = getString(R.string.augment_reroll_note) + "\n" + getString(R.string.augment_source_note)
            return
        }
        val plan = planFromResult ?: augmentAdvisor?.let {
            it.planSlotsDetailed(slots, top?.archetype, state.stage, rerollAvailable = true)
        } ?: return
        // v3.3: 슬롯 번호 = 화면 위치(왼쪽 1 · 가운데 2 · 오른쪽 3). 3칸 모두 표시한다.
        tvAugmentOffers?.text = getString(R.string.augment_route_fmt, plan.routeKo) +
            "\n📍 화면 위치: #1 왼쪽 · #2 가운데 · #3 오른쪽"
        for (slot in plan.slots) addAugmentRow(container, slot)
        tvAugmentNote?.text = getString(R.string.augment_reroll_note) + "\n" + getString(R.string.augment_source_note) +
            "\n※ DB 미등록 [추정] 카드는 카드 효과문만으로 판단한 차선 참고입니다."
    }

    /**
     * v3.3: 증강 카드 한 줄 — 1초에 읽히게 3줄만.
     *  1) `#1 경호대 훈련 (A)  🟡 킵(무난)` / `#2 안전 요원 근무 중 (DB 미등록 · 추정)  🟡 킵(무난) [추정]`
     *  2) 쉬운 한 줄 결론 — "무난해서 킵, 안 좋은 칸만 리롤"
     *  3) 효과 요약 한 줄 (effect_ko / OCR 본문)
     * 출처·면책은 탭 맨 아래 tvAugmentNote 한 곳에만 표시한다(카드마다 반복하지 않음).
     */
    private fun addAugmentRow(container: LinearLayout, advice: AugmentSlotAdvice) {
        val rec = advice.rec
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_comp_card)
            setPadding(dp(7), dp(5), dp(7), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(4) }
        }
        val actionColor = when (advice.action) {
            AugmentAction.PICK -> getColor(R.color.status_ok)
            AugmentAction.HOLD -> getColor(R.color.status_warn)
            AugmentAction.REROLL -> getColor(R.color.text_muted)
        }
        val titleText = advice.titleKo.ifBlank { rec.offeredText }
        val tierTag = when {
            advice.tierLabelKo.isBlank() -> ""
            advice.estimated -> " (${advice.tierLabelKo})"
            else -> " (${advice.tierLabelKo})"
        }
        val estTag = if (advice.estimated) " [추정]" else ""
        val title = TextView(this).apply {
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            text = "#${advice.slot} $titleText$tierTag  ${advice.action.chipLabelKo}$estTag"
            setTextColor(actionColor)
        }
        val conclusion = TextView(this).apply {
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            text = advice.conclusionKo.ifBlank { advice.actionReasonKo }
            setLineSpacing(0f, 1.05f)
        }
        card.addView(title)
        card.addView(conclusion)
        if (advice.effectLineKo.isNotBlank()) {
            val effect = TextView(this).apply {
                textSize = 8.5f
                setTextColor(getColor(R.color.text_secondary))
                text = "효과: ${advice.effectLineKo}"
                setLineSpacing(0f, 1.05f)
            }
            card.addView(effect)
        }
        container.addView(card)
    }

    /** v3.3: DB 미등록 증강 [추정] 판단에 쓸 목표 덱 문맥(기물 한글 이름 · 특성 한글 이름). */
    private fun augmentFallbackContext(comp: CompDefinition?, @Suppress("UNUSED_PARAMETER") meta: LoadedMeta): AugmentFallbackContext {
        val g = guide ?: return AugmentFallbackContext()
        val units = (comp?.coreUnits.orEmpty() + comp?.allUnits.orEmpty()).distinct().mapNotNull { g.champion(it) }
        val names = units.map { it.nameKo }.toSet()
        val traits = units.flatMap { it.traits }.distinct().map { g.traitNameKo(it) }.toSet()
        return AugmentFallbackContext(
            compUnitNamesKo = names,
            compTraitNamesKo = traits,
            championTraitsByNameKo = { champName ->
                g.data.champions.values.firstOrNull { it.nameKo == champName }
                    ?.traits?.map { g.traitNameKo(it) }
                    ?: emptyList()
            },
            knownChampionNamesKo = g.data.champions.values.map { it.nameKo }.toSet(),
        )
    }

    /** v3.3: 4줄 × 7칸 미니 배치도 (앞줄 → 뒷줄). */
    private fun bindPositionGrid(container: LinearLayout?, grid: PositioningGrid) {
        if (container == null) return
        container.removeAllViews()
        val rowLabels = listOf("앞줄", "2열", "3열", "뒷줄")
        for (r in 0 until PositioningGrid.ROWS) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(2) }
            }
            val label = TextView(this).apply {
                text = rowLabels.getOrElse(r) { "" }
                textSize = 7.5f
                setTextColor(getColor(R.color.text_muted))
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(dp(24), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            row.addView(label)
            for (c in 0 until PositioningGrid.COLS) {
                val name = grid.rows.getOrNull(r)?.getOrNull(c).orEmpty()
                val cell = TextView(this).apply {
                    text = if (name.isBlank()) "·" else name
                    textSize = if (name.length >= 4) 6.5f else 7.5f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextColor(if (name.isBlank()) getColor(R.color.text_muted) else getColor(R.color.text_primary))
                    setBackgroundResource(if (name.isBlank()) R.drawable.bg_chip_muted else R.drawable.bg_chip_info)
                    setPadding(dp(1), dp(2), dp(1), dp(2))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(1)
                    }
                }
                row.addView(cell)
            }
            container.addView(row)
        }
    }

    private fun bindBuildTab(comp: CompDefinition?, top: ScoredComp?, state: DetectedGameState, meta: LoadedMeta, v31: V31Reports) {
        val g = guide
        val levelView = tvBuildLevels
        val subView = tvBuildSubs
        val unlockView = tvBuildUnlock
        val noteView = tvBuildNote
        val itemsView = tvBuildItems
        val specialView = tvBuildSpecial
        val transitionView = tvBuildTransition
        val unlockBridgeView = tvBuildUnlockBridge
        if (g == null || top == null || comp == null) {
            levelView?.text = getString(R.string.build_no_comp)
            subView?.text = ""
            unlockView?.text = ""
            itemsView?.text = ""
            specialView?.text = ""
            transitionView?.text = ""
            unlockBridgeView?.text = ""
            tvBuildAugments?.text = ""
            tvBuildPosition?.text = ""
            positionGridContainer?.removeAllViews()
            noteView?.text = getString(R.string.build_source_note)
            return
        }
        val koUnit = koUnitMap(meta)

        // v3.3: 📍 미니 배치도 (4줄 × 7칸) — 역할군 기반 추천
        val grid = v31.positioning
        if (grid != null) {
            tvBuildPosition?.text = "📍 미니 배치도 (4줄×7칸)\n${grid.summaryLineKo}\n${grid.labelKo}"
            bindPositionGrid(positionGridContainer, grid)
        } else {
            tvBuildPosition?.text = ""
            positionGridContainer?.removeAllViews()
        }

        // v3.4: 필수/핵심 증강 줄 (lolchess guideDeck data.augments 실데이터)
        val reqName = top.requiredAugmentNameKo
        tvBuildAugments?.text = when {
            !reqName.isNullOrBlank() -> {
                val ownedTxt = if (top.requiredAugmentOwned) "보유 ✅" else "미보유 ⚠ — 이 덱의 전제 조건"
                tvBuildAugments?.setTextColor(getColor(if (top.requiredAugmentOwned) R.color.status_ok else R.color.status_warn))
                "⚠ 필수 증강: $reqName ($ownedTxt)" +
                    if (top.recommendedAugmentsKo.isNotEmpty()) "\n핵심 증강: " + top.recommendedAugmentsKo.take(3).joinToString(" · ") else ""
            }
            top.recommendedAugmentsKo.isNotEmpty() -> {
                tvBuildAugments?.setTextColor(getColor(R.color.text_secondary))
                "✨ 핵심 증강(필수 아님): " + top.recommendedAugmentsKo.take(3).joinToString(" · ")
            }
            else -> ""
        }

        // v3.1: ① 캐리별 핵심 템 & 초밥 조각 1·2·3순위
        itemsView?.text = buildItemSection(v31.item)

        // v3.1: ② 특수 아이템(걸작 업그레이드 · 유물 · 빛나는 아이템) + 모루 선택지 평가
        specialView?.text = buildSpecialSection(v31.special, v31.anvil)

        // v3.1: ③ 하위 캐리 → 최종 캐리 이행 플랜
        transitionView?.text = buildTransitionSection(v31.transition)

        // v3.1: ④ 상위 해금 징검다리 & 진행도
        unlockBridgeView?.text = buildUnlockBridgeSection(v31.unlock)

        // 레벨별 빌드업
        val steps = g.levelPlanLines(top.archetype, state.level, state.stage)
        val sb = StringBuilder()
        sb.append(getString(R.string.build_levels_title)).append("\n")
        for (line in steps) {
            val marker = if (line.isCurrent) "▶" else " "
            sb.append(marker).append(" Lv.").append(line.step.level)
                .append(" (").append(line.step.stage).append(") ").append(line.step.tip).append("\n")
        }
        val pos = g.positioning(top.archetype)
        if (pos.isNotBlank()) sb.append(getString(R.string.build_position_fmt, pos)).append("\n")
        sb.append(
            getString(
                R.string.build_slot_order_fmt,
                comp.allUnits.joinToString(" → ") { koUnit[it] ?: it },
            )
        )
        levelView?.text = sb.toString().trimEnd()

        // 대체 기물: 부족한 핵심 기물 → 없으면 핵심 기물 전체
        val targets = (top.missingCoreUnits.ifEmpty { comp.coreUnits.take(2) })
        val subSb = StringBuilder()
        subSb.append(getString(R.string.build_subs_title)).append("\n")
        var anySub = false
        for (unitKey in targets) {
            val subs = g.substitutes(unitKey, exclude = comp.allUnits.toSet(), max = 3)
            val fromName = g.champion(unitKey)?.nameKo ?: koUnit[unitKey] ?: unitKey
            val toNames = subs.joinToString(", ") { it.nameKo }
            subSb.append(
                getString(R.string.build_sub_line_fmt, fromName, if (toNames.isEmpty()) "대체 후보 없음" else toNames)
            ).append("\n")
            if (toNames.isNotEmpty()) anySub = true
        }
        if (targets.isEmpty()) subSb.append("대체가 필요한 핵심 기물이 없어요.\n")
        subView?.text = if (anySub || targets.isNotEmpty()) subSb.toString().trimEnd() else ""

        // 🔒 해금 기물
        val unlocks = g.unlockBadges(comp.allUnits + comp.coreUnits)
        val unlockSb = StringBuilder()
        unlockSb.append(getString(R.string.build_unlock_title)).append("\n")
        if (unlocks.isEmpty()) {
            unlockSb.append(getString(R.string.build_unlock_none))
        } else {
            for (u in unlocks) {
                val line = if (u.levelReq > 0) {
                    getString(R.string.build_unlock_level_fmt, u.nameKo, u.levelReq, u.requirementKo)
                } else {
                    getString(R.string.build_unlock_line_fmt, u.nameKo, u.requirementKo)
                }
                unlockSb.append(line).append("\n")
            }
        }
        unlockView?.text = unlockSb.toString().trimEnd()
        noteView?.text = getString(R.string.build_source_note) + "\n" + getString(R.string.v31_source_note)
    }

    // -------------------------------------------------------------------------
    // v3.1 빌드업·해금 탭 섹션 텍스트
    // -------------------------------------------------------------------------

    private fun buildItemSection(report: ItemPriorityReport?): String {
        val sb = StringBuilder()
        sb.append(getString(R.string.v31_items_title)).append("\n")
        if (report == null || report.carries.isEmpty()) {
            sb.append("캐리/아이템 정보를 찾지 못했어요.")
            return sb.toString()
        }
        for (c in report.carries) {
            val star = c.star?.let { " ${it}★" } ?: ""
            val itemsTxt = if (c.itemNamesKo.isEmpty()) "아이템 없음" else c.itemNamesKo.joinToString(" / ")
            sb.append("· ${c.roleLabelKo}: ${c.unitNameKo}${star}(${c.cost}코 · ${c.archetype.labelKo}) — $itemsTxt\n")
            val targets = report.targets.filter { it.unitKey == c.unitKey }
            if (targets.isNotEmpty()) {
                val states = targets.joinToString(" · ") { t ->
                    val tag = when {
                        t.held -> "✅보유"
                        t.craftableNow -> "🧪조합가능"
                        t.componentsKo.isEmpty() -> "조각정보없음"
                        t.missingComponentsKo.isNotEmpty() -> "부족:" + t.missingComponentsKo.joinToString("+")
                        else -> "-"
                    }
                    "${t.nameKo}[$tag]"
                }
                sb.append("   $states\n")
            }
        }
        if (report.craftableNowKo.isNotEmpty()) {
            sb.append("🧪 지금 조합 가능: ${report.craftableNowKo.joinToString(", ")}\n")
        }
        if (report.heldTargetsKo.isNotEmpty()) {
            sb.append("✅ 이미 보유한 목표 아이템: ${report.heldTargetsKo.joinToString(", ")}\n")
        }
        if (report.componentRanks.isNotEmpty()) {
            sb.append("🍣 초밥 조각 우선순위:\n")
            for (r in report.componentRanks.take(3)) {
                val cnt = if (r.count > 1) " ×${r.count}" else ""
                sb.append("  ${r.rank}순위 ${r.nameKo}$cnt — ${r.forItemsKo.joinToString(", ")} (수요 ${formatFixed(r.demand)})\n")
            }
        } else {
            sb.append("🍣 초밥 조각: 부족한 조각 없음(또는 조각 정보 없음)\n")
        }
        for (n in report.notesKo) sb.append("ℹ️ $n\n")
        return sb.toString().trimEnd()
    }

    private fun buildSpecialSection(special: SpecialItemReport?, anvil: AnvilEvaluation?): String {
        val sb = StringBuilder()
        sb.append(getString(R.string.v31_special_title)).append("\n")
        if (special != null) {
            if (special.masterworkPicks.isNotEmpty()) {
                sb.append("🗡️ 걸작 업그레이드 우선순위 (→ 빛나는 아이템 승급):\n")
                for (p in special.masterworkPicks) {
                    sb.append("  ${p.rank}순위 ${p.unitNameKo} ${p.targetItemNameKo} → ${p.radiantItemNameKo} · ${p.reasonKo}\n")
                }
            } else {
                sb.append("🗡️ 걸작 업그레이드: 빛나는 대응이 있는 목표 아이템이 없어요.\n")
            }
            fun appendPicks(label: String, picks: List<SpecialItemPick>, take: Int = 3) {
                if (picks.isEmpty()) return
                sb.append("$label: ")
                sb.append(picks.take(take).joinToString(" · ") { "#${it.rank} ${it.nameKo}(${it.fitScore})" })
                sb.append("\n    #1 근거: ${picks.first().reasonKo}\n")
            }
            appendPicks("🟣 유물 · 메인 캐리", special.artifactPicksMainCarry)
            appendPicks("🟣 유물 · 탱커", special.artifactPicksTank, take = 2)
            appendPicks("🌟 빛나는 아이템 · 메인 캐리", special.radiantPicksMainCarry, take = 2)
            appendPicks("🌟 빛나는 아이템 · 탱커", special.radiantPicksTank, take = 2)
            if (special.disclaimerKo.isNotBlank()) sb.append("ℹ️ ${special.disclaimerKo}\n")
        } else {
            sb.append("특수 아이템 카탈로그를 불러오지 못했어요.\n")
        }
        if (anvil != null) {
            sb.append(getString(R.string.v31_anvil_title)).append(" (${anvil.modalTitleKo}) — ${anvil.verdictKo}\n")
            for (c in anvil.choices) {
                sb.append("  #${c.rank} ${c.nameKo}(${c.kindLabelKo}, 적합 ${c.fitScore}) ${c.roleKo} — ${c.reasonKo}\n")
            }
            sb.append("  판단: ${anvil.rerollAdviceKo}\n")
            sb.append("  ℹ️ ${anvil.sourceNoteKo}\n")
        }
        return sb.toString().trimEnd()
    }

    private fun buildTransitionSection(transition: TransitionReport?): String {
        val sb = StringBuilder()
        sb.append(getString(R.string.v31_transition_title)).append("\n")
        if (transition == null || transition.plans.isEmpty()) {
            sb.append("이행 플랜을 계산할 캐리가 없어요.")
            return sb.toString()
        }
        for (p in transition.plans) {
            val line = when {
                p.targetOwned -> "${p.roleLabelKo}: ${p.targetNameKo} 이미 보유 — 바로 템 몰아주기"
                p.holder != null -> "${p.roleLabelKo}: ${p.holder.nameKo}(${p.holder.cost}코 · ${p.holderKindKo}) → ${p.targetNameKo}(${p.targetCost}코)"
                else -> "${p.roleLabelKo}: 홀더 후보 없음 → ${p.targetNameKo}"
            }
            sb.append("· $line\n")
            sb.append("  ${p.profileReasonKo}\n")
            if (p.holder != null) sb.append("  홀더 근거: ${p.holder.reasonKo}\n")
            if (p.alternatives.isNotEmpty()) {
                sb.append("  대안 홀더: ")
                sb.append(p.alternatives.joinToString(", ") { "${it.nameKo}(${it.cost}코${if (it.owned) ", 보유" else ""})" })
                sb.append("\n")
            }
            // v3.4: 누가 어떤 템을 임시로 끼고 언제 누구에게 넘기는지
            if (p.holderItemsKo.isNotEmpty()) {
                val wearer = p.holder?.nameKo ?: p.targetNameKo
                sb.append("  임시 착용: $wearer ← [${p.holderItemsKo.joinToString(" · ")}]\n")
            }
            if (p.timingDetailKo.isNotBlank()) {
                sb.append("  넘길 타이밍: ${p.timingDetailKo}\n")
            }
            sb.append("  타이밍: ${p.timingKo}\n")
            sb.append("  교체: ${p.swapKo}\n")
        }
        sb.append("ℹ️ ${transition.disclaimerKo}")
        return sb.toString().trimEnd()
    }

    private fun buildUnlockBridgeSection(report: UnlockBridgeReport?): String {
        val sb = StringBuilder()
        sb.append(getString(R.string.v31_unlock_bridge_title)).append("\n")
        if (report == null) {
            sb.append("해금 정보를 계산할 수 없어요.")
            return sb.toString()
        }
        if (report.entries.isEmpty()) {
            sb.append("이 덱에는 해금 기물이 없어요. (Set 19 해금 기물 32종 중 해당 없음)\n")
        }
        for (e in report.entries) {
            val coreTag = if (e.inCore) " · 코어" else ""
            sb.append("· ${e.unitNameKo}(${e.unlock.cost}코$coreTag) — ${e.statusKo}\n")
            for (line in e.conditionLinesKo) sb.append("   ▸ $line\n")
            sb.append("   원문: ${e.progressTextKo}\n")
            if (e.bridgeUnits.isNotEmpty()) {
                sb.append("   징검다리: ")
                sb.append(e.bridgeUnits.joinToString(" · ") { "${it.nameKo}(${it.cost}코) — ${it.gainKo}" })
                sb.append("\n")
            }
        }
        if (!report.externalStatLineKo.isNullOrBlank()) {
            sb.append(report.externalStatLineKo).append("\n")
        }
        sb.append("ℹ️ ${report.disclaimerKo}")
        return sb.toString().trimEnd()
    }

    /** v3.1: 현재 탭 내용이 길면 스크롤 영역 높이를 화면의 약 55%로 제한한다. */
    private fun updateContentScrollHeight() {
        val scroll = contentScroll ?: return
        val visible = listOf(contentComps, contentAugments, contentBuild, contentCounter)
            .firstOrNull { it?.visibility == View.VISIBLE } ?: return
        scroll.post {
            val desired = visible.height
            if (desired <= 0) return@post
            val maxPx = (resources.displayMetrics.heightPixels * 0.55f).toInt()
            val lp = scroll.layoutParams ?: return@post
            val target = if (desired > maxPx) maxPx else ViewGroup.LayoutParams.WRAP_CONTENT
            if (lp.height != target) {
                lp.height = target
                scroll.layoutParams = lp
            }
        }
    }

    private fun bindCounterTab(report: CounterReport?) {
        tvPenaltyToggle?.text = getString(if (penaltyEnabled) R.string.penalty_toggle_on else R.string.penalty_toggle_off)
        tvPenaltyToggle?.setTextColor(getColor(if (penaltyEnabled) R.color.accent else R.color.text_muted))
        val pivotBox = pivotContainer
        val hintBox = counterHintContainer
        tvCounterDisclaimer?.text = report?.disclaimerKo ?: getString(R.string.counter_disclaimer)
        pivotBox?.removeAllViews()
        hintBox?.removeAllViews()
        if (report == null) {
            addSimpleText(pivotBox, getString(R.string.counter_no_pivots), getColor(R.color.text_muted), 9f)
            addSimpleText(hintBox, getString(R.string.counter_no_hints), getColor(R.color.text_muted), 9f)
            return
        }
        lastPivotAdvice?.linesKo?.forEach { line ->
            addSimpleText(pivotBox, line, getColor(R.color.accent), 9f)
        }
        if (report.pivots.isEmpty()) {
            addSimpleText(pivotBox, getString(R.string.counter_no_pivots), getColor(R.color.text_muted), 9f)
        }
        for (p in report.pivots) {
            addPivotCard(pivotBox, p.headlineKo, p.detailKo, p.info.isUncontested)
        }
        for (h in report.counterHints) {
            addHintCard(hintBox, "${h.icon} ${h.titleKo}", h.textKo)
        }
    }

    private fun addPivotCard(container: LinearLayout?, headline: String, detail: String, uncontested: Boolean) {
        if (container == null) return
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_pivot_card)
            setPadding(dp(7), dp(5), dp(7), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(4) }
        }
        val t = TextView(this).apply {
            text = headline
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(getColor(if (uncontested) R.color.contest_ok else R.color.text_primary))
        }
        val b = TextView(this).apply {
            text = detail
            textSize = 9f
            setTextColor(getColor(R.color.text_secondary))
            setLineSpacing(0f, 1.08f)
        }
        card.addView(t)
        card.addView(b)
        container.addView(card)
    }

    private fun addHintCard(container: LinearLayout?, title: String, body: String) {
        if (container == null) return
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_comp_card)
            setPadding(dp(7), dp(5), dp(7), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(4) }
        }
        val t = TextView(this).apply {
            text = title
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(getColor(R.color.status_warn))
        }
        val b = TextView(this).apply {
            text = body
            textSize = 9f
            setTextColor(getColor(R.color.text_secondary))
            setLineSpacing(0f, 1.08f)
        }
        card.addView(t)
        card.addView(b)
        container.addView(card)
    }

    private fun addSimpleText(container: LinearLayout?, text: String, color: Int, sizeSp: Float) {
        if (container == null) return
        container.addView(TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
        })
    }

    private fun addChip(container: ViewGroup, text: String, bgRes: Int, textColor: Int) {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 9f
        tv.setTextColor(textColor)
        tv.setTypeface(null, Typeface.BOLD)
        tv.setBackgroundResource(bgRes)
        tv.setPadding(dp(6), dp(3), dp(6), dp(3))
        tv.layoutParams = ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        container.addView(tv)
    }

    // -------------------------------------------------------------------------
    // 탭 전환
    // -------------------------------------------------------------------------

    private fun selectTab(tab: Tab) {
        selectedTab = tab
        contentComps?.visibility = if (tab == Tab.COMPS) View.VISIBLE else View.GONE
        contentAugments?.visibility = if (tab == Tab.AUGMENTS) View.VISIBLE else View.GONE
        contentBuild?.visibility = if (tab == Tab.BUILD) View.VISIBLE else View.GONE
        contentCounter?.visibility = if (tab == Tab.COUNTER) View.VISIBLE else View.GONE
        styleTab(btnTabComps, tab == Tab.COMPS)
        styleTab(btnTabAugments, tab == Tab.AUGMENTS)
        styleTab(btnTabBuild, tab == Tab.BUILD)
        styleTab(btnTabCounter, tab == Tab.COUNTER)
        // 탭 전환 시 스크롤 영역 높이를 새로 계산(탭마다 내용 길이가 다름)
        val lp = contentScroll?.layoutParams
        if (lp != null && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            contentScroll?.layoutParams = lp
        }
        updateContentScrollHeight()
    }

    private fun styleTab(view: TextView?, selected: Boolean) {
        if (view == null) return
        view.setBackgroundResource(if (selected) R.drawable.bg_tab_selected else R.drawable.bg_tab_unselected)
        view.setTextColor(getColor(if (selected) R.color.white else R.color.text_secondary))
    }

    private fun maybeAutoSwitchForAugments(state: DetectedGameState) {
        val key = state.augmentOffers.joinToString("|")
        if (key.isNotEmpty() && key != lastAugmentKey) {
            lastAugmentKey = key
            selectTab(Tab.AUGMENTS)
        } else if (key.isEmpty() && lastAugmentKey.isNotEmpty()) {
            lastAugmentKey = ""
            if (selectedTab == Tab.AUGMENTS) selectTab(Tab.COMPS)
        }
    }

    // -------------------------------------------------------------------------
    // 상태/텍스트 유틸
    // -------------------------------------------------------------------------

    private fun buildStateLine(result: MatchResult, state: DetectedGameState): String {
        val modeLabel = getString(
            if (serviceMode == Mode.CAPTURE) R.string.overlay_state_capture else R.string.overlay_state_demo
        )
        val stage = state.stage ?: "-"
        val level = state.level?.toString() ?: "-"
        val gold = state.gold?.toString() ?: "-"
        val base0 = getString(
            R.string.overlay_state_fmt,
            modeLabel,
            stage,
            level,
            gold,
            result.input.units.size,
            result.input.items.size,
            result.input.components.size,
        )
        // v3.6: 아이템 창의 소모품(제거기·복제기·재조합기)은 완성 아이템/조각과 따로 표시한다.
        val base = if (state.consumables.isNotEmpty()) {
            base0 + getString(R.string.overlay_state_consumable_suffix, state.consumables.size)
        } else base0
        val note = state.notes.firstOrNull()
        return if (note.isNullOrBlank()) base else "$base · $note"
    }

    private fun metaInfoText(result: MatchResult): String = getString(
        R.string.overlay_meta_info_fmt,
        result.set?.toString() ?: "-",
        result.patch ?: "-",
        result.dataFile ?: "-",
    )

    private fun updateMetaInfo() {
        val meta = loadedMeta ?: return
        val doc = meta.document
        tvMetaInfo?.text = getString(
            R.string.overlay_meta_info_fmt,
            doc.set?.toString() ?: "-",
            doc.patch ?: "-",
            meta.fileName,
        )
    }

    private fun showOverlayMessage(message: String) {
        mainHandler.post {
            if (overlayRoot != null) {
                tvFooter?.text = message
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatScore(score: Double): String =
        String.format(Locale.US, "%.2f", score).trimEnd('0').trimEnd('.')

    private fun formatFixed(value: Double): String = String.format(Locale.US, "%.1f", value)

    private fun colorForTier(tier: String?): Int = when (tier?.trim()?.uppercase(Locale.ROOT)) {
        "S" -> getColor(R.color.tier_s)
        "A" -> getColor(R.color.tier_a)
        "B" -> getColor(R.color.tier_b)
        "C" -> getColor(R.color.tier_c)
        else -> getColor(R.color.tier_unknown)
    }

    private fun koUnitMap(meta: LoadedMeta): Map<String, String> {
        val out = HashMap<String, String>()
        for ((canonical, alts) in meta.document.aliases.units) {
            out[canonical] = alts.firstOrNull { alt -> alt.any { it in '\uAC00'..'\uD7A3' } } ?: canonical
        }
        return out
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // -------------------------------------------------------------------------
    // 투명도 / 환경설정
    // -------------------------------------------------------------------------

    private fun loadPrefAlpha(): Int =
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(PREF_ALPHA, DEFAULT_ALPHA)

    /** v3: 피해량 창 헤더 OCR 과 대조할 내 인게임 닉네임 (기본 "난쟁이"). */
    private fun loadPrefNickname(): String =
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_NICKNAME, PanelOwnershipResolver.DEFAULT_NICKNAME)
            ?.trim().orEmpty()
            .ifEmpty { PanelOwnershipResolver.DEFAULT_NICKNAME }

    private fun applyAlpha(percent: Int) {
        val clamped = percent.coerceIn(MIN_ALPHA, MAX_ALPHA)
        overlayRoot?.alpha = clamped / 100f
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putInt(PREF_ALPHA, clamped).apply()
    }

    // -------------------------------------------------------------------------
    // 포그라운드 서비스 / 알림
    // -------------------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.notification_channel_desc)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = Intent(this, OverlayService::class.java).setAction(ACTION_TOGGLE_PAUSE)
        val pausePending = PendingIntent.getService(
            this,
            REQUEST_CODE_PAUSE,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseLabel = getString(if (isPaused) R.string.notification_action_resume else R.string.notification_action_pause)
        val pauseAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stat_tft),
            pauseLabel,
            pausePending,
        ).build()

        val resetIntent = Intent(this, OverlayService::class.java).setAction(ACTION_RESET_MATCH)
        val resetPending = PendingIntent.getService(
            this,
            REQUEST_CODE_RESET,
            resetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val resetAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stat_tft),
            getString(R.string.notification_action_reset),
            resetPending,
        ).build()

        val stopIntent = Intent(this, OverlayService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stat_tft),
            getString(R.string.notification_action_stop),
            stopPending,
        ).build()

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_tft)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(pauseAction)
            .addAction(resetAction)
            .addAction(stopAction)
            .build()
    }

    private fun updateNotification() {
        if (serviceMode == Mode.NONE) return
        val title = when (serviceMode) {
            Mode.DEMO -> getString(R.string.notification_demo_title)
            Mode.CAPTURE -> getString(R.string.notification_capture_title)
            else -> getString(R.string.app_name)
        }
        val text = if (isPaused) {
            getString(R.string.notification_paused_text)
        } else {
            when (serviceMode) {
                Mode.DEMO -> getString(R.string.notification_demo_text)
                Mode.CAPTURE -> getString(R.string.notification_capture_text)
                else -> ""
            }
        }
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(title, text))
        } catch (_: Exception) {
        }
    }

    private fun startForegroundCompat(notification: Notification, mode: Mode) {
        val type: Int = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                if (mode == Mode.CAPTURE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                } else {
                    // 데모 모드는 화면 캡처 동의가 없으므로 specialUse 타입으로 포그라운드 실행
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                }
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                if (mode == Mode.CAPTURE) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            }
            else -> 0
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun broadcastState(state: String) {
        val intent = Intent(ACTION_SERVICE_STATE)
            .setPackage(packageName)
            .putExtra(EXTRA_SERVICE_STATE, state)
            .putExtra(EXTRA_SERVICE_MODE, lastMode)
        sendBroadcast(intent)
    }

    companion object {
        const val ACTION_START_DEMO = "com.tfthelper.action.START_DEMO"
        const val ACTION_START_CAPTURE = "com.tfthelper.action.START_CAPTURE"
        const val ACTION_STOP = "com.tfthelper.action.STOP"
        const val ACTION_REFRESH = "com.tfthelper.action.REFRESH"
        const val ACTION_TOGGLE_PAUSE = "com.tfthelper.action.TOGGLE_PAUSE"
        const val ACTION_RESET_MATCH = "com.tfthelper.action.RESET_MATCH"
        const val ACTION_SET_OPACITY = "com.tfthelper.action.SET_OPACITY"
        const val ACTION_RELOAD_META = "com.tfthelper.action.RELOAD_META"

        /** MainActivity 로 서비스 상태 변경을 알리는 브로드캐스트. */
        const val ACTION_SERVICE_STATE = "com.tfthelper.action.SERVICE_STATE"
        const val EXTRA_SERVICE_STATE = "extra_service_state"
        const val EXTRA_SERVICE_MODE = "extra_service_mode"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_INTERVAL_MS = "extra_interval_ms"
        const val EXTRA_ALPHA = "extra_alpha"

        const val STATE_RUNNING = "running"
        const val STATE_STOPPED = "stopped"
        const val MODE_DEMO = "demo"
        const val MODE_CAPTURE = "capture"

        const val PREFS_NAME = "overlay_prefs"
        const val PREF_ALPHA = "overlay_alpha"
        const val PREF_PENALTY_ENABLED = "contest_penalty_enabled"
        /** v3: 내 인게임 닉네임 (피해량 창 헤더 OCR 판별용). */
        const val PREF_NICKNAME = "my_nickname"
        const val MIN_ALPHA = 30
        const val MAX_ALPHA = 100
        const val DEFAULT_ALPHA = 100

        private const val CHANNEL_ID = "tft_helper_overlay"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_CODE_STOP = 1002
        private const val REQUEST_CODE_PAUSE = 1003
        private const val REQUEST_CODE_RESET = 1004
        private const val MAX_TOP_N = 3

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var lastMode: String? = null
            private set
    }
}
