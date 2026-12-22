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
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tfthelper.MainActivity
import com.tfthelper.R
import com.tfthelper.augment.AugmentAdvisor
import com.tfthelper.augment.AugmentBook
import com.tfthelper.augment.AugmentRecommendation
import com.tfthelper.capture.ScreenCaptureController
import com.tfthelper.contest.CounterAdvisor
import com.tfthelper.contest.CounterReport
import com.tfthelper.contest.ContestReport
import com.tfthelper.contest.ContestTracker
import com.tfthelper.contest.ExternalCompStat
import com.tfthelper.guide.BuildGuide
import com.tfthelper.guide.TempoAdvisor
import com.tfthelper.matcher.CompDefinition
import com.tfthelper.matcher.LoadedMeta
import com.tfthelper.matcher.MatchResult
import com.tfthelper.matcher.MetaMatcher
import com.tfthelper.matcher.MetaRepository
import com.tfthelper.matcher.ScoredComp
import com.tfthelper.vision.AndroidIconHooks
import com.tfthelper.vision.AndroidIconTemplates
import com.tfthelper.vision.BoardIconExtractor
import com.tfthelper.vision.DemoFrameAnalyzer
import com.tfthelper.vision.DetectedGameState
import com.tfthelper.vision.FrameAnalyzer
import com.tfthelper.vision.IconTemplateMatcher
import com.tfthelper.vision.KoreanMlKitOcrHooks
import com.tfthelper.vision.MlKitFrameAnalyzer
import com.tfthelper.vision.MlKitOcrEngine
import com.tfthelper.vision.PanelOwnershipResolver
import com.tfthelper.vision.PortraitHooks
import com.tfthelper.vision.RoiProfile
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
    private var headerDrag: View? = null
    private var tvHeaderTitle: TextView? = null
    private var tvMetaInfo: TextView? = null
    private var btnRefresh: View? = null
    private var btnCollapse: View? = null
    private var btnClose: View? = null
    private var tvStateLine: TextView? = null
    private var chipScroll: HorizontalScrollView? = null
    private var chipContainer: LinearLayout? = null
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
    private var compContainer: LinearLayout? = null
    private var tvFooter: TextView? = null
    private var tvAugmentOffers: TextView? = null
    private var augmentContainer: LinearLayout? = null
    private var tvAugmentNote: TextView? = null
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
                val extStats = runCatching { CounterAdvisor.loadExternalStats(this) }.getOrDefault(emptyMap())
                mainHandler.post {
                    loadedMeta = meta
                    roiProfile = profile
                    augmentAdvisor = book?.let { AugmentAdvisor(it) }
                    guide = guideData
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
        val state = lastState
        val meta = loadedMeta
        if (state != null && meta != null) {
            recomputeAndBind(state, meta)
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
            Mode.CAPTURE -> captureController?.requestImmediateCapture()
            Mode.NONE -> Unit
        }
    }

    /** 캡처 스레드에서 호출된다. 분석은 작업 스레드에서 하고 UI 반영은 메인 스레드로 넘긴다. */
    private fun runAnalysis(bitmap: Bitmap) {
        if (isPaused) {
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
        lastState = state
        val meta = loadedMeta ?: return
        if (state.opponents.isNotEmpty()) {
            val tracker = contestTracker
            if (tracker != null) {
                state.opponents.forEach { tracker.observe(it) }
            }
        }
        recomputeAndBind(state, meta)
    }

    private fun recomputeAndBind(state: DetectedGameState, meta: LoadedMeta) {
        val result = try {
            MetaMatcher.recommend(state.toPlayerState(), meta.document, topN = MAX_TOP_N)
        } catch (t: Throwable) {
            showOverlayMessage(getString(R.string.overlay_analysis_error, t.message ?: ""))
            return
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
        headerDrag = root.findViewById(R.id.headerDrag)
        tvHeaderTitle = root.findViewById(R.id.tvHeaderTitle)
        tvMetaInfo = root.findViewById(R.id.tvMetaInfo)
        btnRefresh = root.findViewById(R.id.btnRefresh)
        btnCollapse = root.findViewById(R.id.btnCollapse)
        btnClose = root.findViewById(R.id.btnClose)
        tvStateLine = root.findViewById(R.id.tvStateLine)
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
        compContainer = root.findViewById(R.id.compContainer)
        tvFooter = root.findViewById(R.id.tvFooter)
        tvAugmentOffers = root.findViewById(R.id.tvAugmentOffers)
        augmentContainer = root.findViewById(R.id.augmentContainer)
        tvAugmentNote = root.findViewById(R.id.tvAugmentNote)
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
            x = dp(12)
            y = dp(72)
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
        try {
            windowManager.updateViewLayout(root, params)
        } catch (_: Exception) {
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
                        params.x = (startX + dx).toInt().coerceAtLeast(0)
                        params.y = (startY + dy).toInt().coerceAtLeast(0)
                        overlayRoot?.let {
                            try {
                                windowManager.updateViewLayout(it, params)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        dragging = false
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

    private fun bindResult(result: MatchResult, state: DetectedGameState, meta: LoadedMeta) {
        val top = result.recommendations.firstOrNull()
        val compById = meta.document.comps.associateBy { it.id }
        val topComp = top?.let { compById[it.compId] }
        val tracker = contestTracker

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
            tvBadgeScore?.text = getString(R.string.overlay_score_fmt, formatScore(top.score))
            tvBadgeLabel?.text = top.nameKo.take(12)
        } else {
            tvBadgeScore?.text = getString(R.string.overlay_badge_placeholder)
            tvBadgeLabel?.text = getString(R.string.overlay_badge_label)
        }
        if (topContest != null && topContest.opponentCount > 0) {
            tvBadgeContest?.visibility = View.VISIBLE
            if (topContest.isUncontested) {
                tvBadgeContest?.text = "✅ 빈집"
                tvBadgeContest?.setTextColor(getColor(R.color.contest_ok))
            } else {
                tvBadgeContest?.text = "⚠${topContest.contestCount}"
                tvBadgeContest?.setTextColor(getColor(R.color.contest_warn))
            }
        } else {
            tvBadgeContest?.visibility = View.GONE
        }

        // 2) 헤더/상태줄
        tvHeaderTitle?.text = getString(R.string.overlay_title)
        tvMetaInfo?.text = metaInfoText(result)
        tvStateLine?.text = buildStateLine(result, state)

        // 3) 조합 가능 칩 + 상태 칩
        bindChips(result, state, top, tracker)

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
            bindCompRow(compRows[i], rec, contest, externalStats[rec?.compId ?: ""])
        }

        // 7) 푸터
        val footerParts = ArrayList<String>()
        val pivot = top?.pivotHintKo
        if (!pivot.isNullOrBlank()) footerParts.add("▶ $pivot")
        if (result.warnings.isNotEmpty()) {
            footerParts.add(getString(R.string.overlay_warning_prefix) + result.warnings.joinToString(" / "))
        }
        tvFooter?.text = if (footerParts.isEmpty()) getString(R.string.overlay_no_recommendations) else footerParts.joinToString("\n")

        // 8) 증강 탭
        bindAugmentTab(state, top)
        // 9) 빌드업/해금 탭
        bindBuildTab(compById[top?.compId ?: ""], top, state, meta)
        // 10) 우회/카운터 탭
        bindCounterTab(counterReport)

        // 11) 증강 감지 시 자동으로 증강 탭 전환
        maybeAutoSwitchForAugments(state)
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

    private fun bindCompRow(
        row: CompRowViews,
        comp: ScoredComp?,
        contest: ContestReport?,
        external: ExternalCompStat?,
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
            val adjusted = comp.score - contest.penalty
            getString(R.string.overlay_score_fmt, formatScore(adjusted)) + " (${formatFixed(-contest.penalty)})"
        } else {
            getString(R.string.overlay_score_fmt, formatScore(comp.score))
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

        if (comp.craftableItemsKo.isNotEmpty()) {
            row.craftable.visibility = View.VISIBLE
            row.craftable.text = getString(
                R.string.overlay_craftable_fmt,
                comp.craftableItemsKo.joinToString(", "),
            )
        } else {
            row.craftable.visibility = View.GONE
        }

        if (external != null) {
            row.externalStat.visibility = View.VISIBLE
            row.externalStat.text = external.metricsLine()
        } else {
            row.externalStat.visibility = View.GONE
        }
    }

    private fun bindAugmentTab(state: DetectedGameState, top: ScoredComp?) {
        val container = augmentContainer ?: return
        container.removeAllViews()
        val offers = state.augmentOffers
        if (offers.isEmpty()) {
            tvAugmentOffers?.text = getString(R.string.augment_offers_placeholder)
            return
        }
        tvAugmentOffers?.text = getString(R.string.augment_offers_fmt, offers.size, offers.joinToString(", "))
        val advisor = augmentAdvisor ?: return
        val recs = advisor.recommend(offers, top?.archetype, state.stage, topN = 3)
        for (rec in recs) {
            addAugmentRow(container, rec)
        }
    }

    private fun addAugmentRow(container: LinearLayout, rec: AugmentRecommendation) {
        val aug = rec.augment
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_comp_card)
            setPadding(dp(7), dp(5), dp(7), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(4) }
        }
        val title = TextView(this).apply {
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            if (aug != null) {
                val tierLabel = aug.tier.ifBlank { "-" }
                text = "#${rec.rank} [$tierLabel] ${aug.displayName} · ${aug.rarityKo} · ${formatScore(rec.score)}점"
                setTextColor(colorForTier(aug.tier))
            } else {
                text = getString(R.string.augment_unknown_fmt, rec.offeredText)
                setTextColor(getColor(R.color.text_muted))
            }
        }
        val body = TextView(this).apply {
            textSize = 9f
            setTextColor(getColor(R.color.text_secondary))
            setLineSpacing(0f, 1.08f)
        }
        val bodyText = StringBuilder()
        bodyText.append(rec.reasonKo)
        if (aug != null && aug.noteKo.isNotBlank()) {
            bodyText.append("\n").append(getString(R.string.augment_note_prefix)).append(aug.noteKo)
        }
        if (aug != null && aug.tierSources.isNotEmpty()) {
            val src = aug.tierSources.entries.joinToString(", ") { "${it.key}:${it.value}" }
            bodyText.append("\n출처: $src")
        }
        body.text = bodyText.toString()
        card.addView(title)
        card.addView(body)
        container.addView(card)
    }

    private fun bindBuildTab(comp: CompDefinition?, top: ScoredComp?, state: DetectedGameState, meta: LoadedMeta) {
        val g = guide
        val levelView = tvBuildLevels
        val subView = tvBuildSubs
        val unlockView = tvBuildUnlock
        val noteView = tvBuildNote
        if (g == null || top == null || comp == null) {
            levelView?.text = getString(R.string.build_no_comp)
            subView?.text = ""
            unlockView?.text = ""
            noteView?.text = getString(R.string.build_source_note)
            return
        }
        val koUnit = koUnitMap(meta)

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
        noteView?.text = getString(R.string.build_source_note)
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

    private fun addChip(container: LinearLayout, text: String, bgRes: Int, textColor: Int) {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 9f
        tv.setTextColor(textColor)
        tv.setTypeface(null, Typeface.BOLD)
        tv.setBackgroundResource(bgRes)
        tv.setPadding(dp(6), dp(3), dp(6), dp(3))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(4) }
        tv.layoutParams = lp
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
        val base = getString(
            R.string.overlay_state_fmt,
            modeLabel,
            stage,
            level,
            gold,
            result.input.units.size,
            result.input.items.size,
        )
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
