package com.tfthelper

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.tfthelper.matcher.MetaRepository
import com.tfthelper.meta.MetaUpdater
import com.tfthelper.service.OverlayService
import java.util.concurrent.Executors

/**
 * 시작 화면 (v2).
 *
 * 1) 오버레이 권한(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) 안내
 * 2) 알림 권한(Android 13+) 요청
 * 3) MediaProjection 동의 Intent → [OverlayService] 캡처 모드 시작
 * 4) "데모 추천 보기" → TFT 없이 [OverlayService] 데모 모드로 오버레이·매처 즉시 테스트
 * 5) 메타 최신화: 앱 시작 시 하루 1회 자동 확인 + 수동 "메타 최신화" 버튼 (lolchess.gg/meta)
 * 6) 오버레이 투명도 슬라이더 (30~100%, SharedPreferences 저장 · 실행 중 오버레이에 즉시 반영)
 * 7) "새 판 초기화": 상대 겹침 관찰 기록(ContestTracker) 지우기
 * 8) 오버레이 종료
 */
class MainActivity : Activity() {

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvNotificationStatus: TextView
    private lateinit var tvServiceStatus: TextView
    private lateinit var tvStatusMessage: TextView
    private lateinit var tvMetaSummary: TextView
    private lateinit var tvMetaUpdateStatus: TextView
    private lateinit var tvOpacityValue: TextView
    private lateinit var btnOverlayPermission: Button
    private lateinit var btnNotificationPermission: Button
    private lateinit var btnStartCapture: Button
    private lateinit var btnStartDemo: Button
    private lateinit var btnStopService: Button
    private lateinit var btnResetMatch: Button
    private lateinit var btnMetaUpdate: Button
    private lateinit var sbOpacity: SeekBar
    private lateinit var etNickname: EditText

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var receiverRegistered = false
    private var metaUpdateInProgress = false

    private val serviceStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        wireButtons()
        setupOpacitySlider()
        setupNicknameField()
        refreshMetaUpdateStatus()
        loadMetaSummary()
        autoUpdateMetaOnStart()
    }

    private fun bindViews() {
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvNotificationStatus = findViewById(R.id.tvNotificationStatus)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        tvStatusMessage = findViewById(R.id.tvStatusMessage)
        tvMetaSummary = findViewById(R.id.tvMetaSummary)
        tvMetaUpdateStatus = findViewById(R.id.tvMetaUpdateStatus)
        tvOpacityValue = findViewById(R.id.tvOpacityValue)
        btnOverlayPermission = findViewById(R.id.btnOverlayPermission)
        btnNotificationPermission = findViewById(R.id.btnNotificationPermission)
        btnStartCapture = findViewById(R.id.btnStartCapture)
        btnStartDemo = findViewById(R.id.btnStartDemo)
        btnStopService = findViewById(R.id.btnStopService)
        btnResetMatch = findViewById(R.id.btnResetMatch)
        btnMetaUpdate = findViewById(R.id.btnMetaUpdate)
        sbOpacity = findViewById(R.id.sbOpacity)
        etNickname = findViewById(R.id.etNickname)
    }

    private fun wireButtons() {
        btnOverlayPermission.setOnClickListener { requestOverlayPermission() }
        btnNotificationPermission.setOnClickListener { requestNotificationPermission() }
        btnStartCapture.setOnClickListener { requestScreenCapture() }
        btnStartDemo.setOnClickListener { startDemoOverlay() }
        btnStopService.setOnClickListener {
            if (OverlayService.isRunning) {
                startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
                tvStatusMessage.text = getString(R.string.status_stop_requested)
                window.decorView.postDelayed({ refreshStatus() }, 400)
            } else {
                tvStatusMessage.text = getString(R.string.msg_no_running_service)
            }
        }
        btnResetMatch.setOnClickListener {
            if (OverlayService.isRunning) {
                startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_RESET_MATCH))
                tvStatusMessage.text = getString(R.string.msg_reset_match_sent)
            } else {
                tvStatusMessage.text = getString(R.string.msg_reset_match_none)
            }
        }
        btnMetaUpdate.setOnClickListener { runMetaUpdate(manual = true) }
    }

    private fun setupOpacitySlider() {
        val prefs = getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE)
        val initial = prefs.getInt(OverlayService.PREF_ALPHA, OverlayService.DEFAULT_ALPHA)
            .coerceIn(OverlayService.MIN_ALPHA, OverlayService.MAX_ALPHA)
        sbOpacity.max = OverlayService.MAX_ALPHA - OverlayService.MIN_ALPHA
        sbOpacity.progress = initial - OverlayService.MIN_ALPHA
        tvOpacityValue.text = getString(R.string.opacity_value_fmt, initial)
        sbOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val percent = progress + OverlayService.MIN_ALPHA
                tvOpacityValue.text = getString(R.string.opacity_value_fmt, percent)
                if (!fromUser) return
                getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putInt(OverlayService.PREF_ALPHA, percent).apply()
                if (OverlayService.isRunning) {
                    val intent = Intent(this@MainActivity, OverlayService::class.java)
                        .setAction(OverlayService.ACTION_SET_OPACITY)
                        .putExtra(OverlayService.EXTRA_ALPHA, percent)
                    startService(intent)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    /** v3: 내 인게임 닉네임 저장 (피해량 창 헤더 OCR 과 대조해 내 팀/상대 팀 열을 판별). */
    private fun setupNicknameField() {
        val prefs = getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(
            OverlayService.PREF_NICKNAME,
            com.tfthelper.vision.PanelOwnershipResolver.DEFAULT_NICKNAME,
        ).orEmpty()
        etNickname.setText(saved)
        etNickname.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val value = s?.toString()?.trim().orEmpty()
                getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString(OverlayService.PREF_NICKNAME, value).apply()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        registerServiceReceiver()
        refreshStatus()
    }

    override fun onPause() {
        unregisterServiceReceiver()
        super.onPause()
    }

    override fun onDestroy() {
        unregisterServiceReceiver()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    // -------------------------------------------------------------------------
    // 상태 표시
    // -------------------------------------------------------------------------

    private fun refreshStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = getString(if (overlayOk) R.string.status_granted else R.string.status_not_granted)
        tvOverlayStatus.setTextColor(getColor(if (overlayOk) R.color.status_ok else R.color.status_denied))

        val notificationOk = hasNotificationPermission()
        tvNotificationStatus.text = getString(if (notificationOk) R.string.status_granted else R.string.status_not_granted)
        tvNotificationStatus.setTextColor(getColor(if (notificationOk) R.color.status_ok else R.color.status_denied))

        val running = OverlayService.isRunning
        val serviceText = when {
            !running -> getString(R.string.status_service_stopped)
            OverlayService.lastMode == OverlayService.MODE_DEMO -> getString(R.string.status_service_demo)
            OverlayService.lastMode == OverlayService.MODE_CAPTURE -> getString(R.string.status_service_capture)
            else -> getString(R.string.status_service_running)
        }
        tvServiceStatus.text = serviceText
        tvServiceStatus.setTextColor(getColor(if (running) R.color.status_ok else R.color.text_secondary))

        btnStopService.isEnabled = running
        btnStopService.alpha = if (running) 1f else 0.45f
        btnResetMatch.isEnabled = running
        btnResetMatch.alpha = if (running) 1f else 0.45f
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun loadMetaSummary() {
        tvMetaSummary.text = getString(R.string.meta_loading)
        ioExecutor.execute {
            val summary = try {
                val loaded = MetaRepository.load(this)
                val doc = loaded.document
                getString(
                    R.string.meta_summary_fmt,
                    doc.set?.toString() ?: "-",
                    doc.patch ?: "-",
                    doc.comps.size,
                    loaded.fileName,
                    loaded.sourceLabel,
                )
            } catch (t: Throwable) {
                getString(R.string.meta_load_failed_fmt, t.message ?: "")
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) tvMetaSummary.text = summary
            }
        }
    }

    private fun refreshMetaUpdateStatus() {
        val lastSuccess = MetaUpdater.lastSuccessMs(this)
        if (lastSuccess > 0L) {
            val last = MetaUpdater.lastMessage(this) ?: ""
            tvMetaUpdateStatus.text = getString(
                R.string.meta_update_status_fmt,
                "${MetaUpdater.formatLocalTime(lastSuccess)} (${last})",
            )
        } else {
            tvMetaUpdateStatus.text = getString(R.string.meta_update_idle)
        }
    }

    // -------------------------------------------------------------------------
    // 메타 최신화 (앱 시작 시 하루 1회 자동 + 수동 버튼)
    // -------------------------------------------------------------------------

    private fun autoUpdateMetaOnStart() {
        ioExecutor.execute {
            val outcome = try {
                MetaUpdater.maybeAutoUpdate(this)
            } catch (t: Throwable) {
                MetaUpdater.UpdateOutcome(attempted = true, success = false, message = t.message ?: "")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshMetaUpdateStatus()
                if (outcome.attempted) {
                    tvMetaUpdateStatus.text = if (outcome.success) {
                        outcome.message
                    } else {
                        getString(R.string.meta_update_failed_fmt, outcome.message)
                    }
                    if (outcome.success) loadMetaSummary()
                }
            }
        }
    }

    private fun runMetaUpdate(manual: Boolean) {
        if (metaUpdateInProgress) return
        metaUpdateInProgress = true
        btnMetaUpdate.isEnabled = false
        btnMetaUpdate.alpha = 0.5f
        tvMetaUpdateStatus.text = getString(R.string.meta_update_running)
        ioExecutor.execute {
            val outcome = MetaUpdater.updateNow(this)
            runOnUiThread {
                metaUpdateInProgress = false
                btnMetaUpdate.isEnabled = true
                btnMetaUpdate.alpha = 1f
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshMetaUpdateStatus()
                if (outcome.success) {
                    tvMetaUpdateStatus.text = outcome.message
                    loadMetaSummary()
                    if (OverlayService.isRunning) {
                        // 실행 중인 오버레이에도 새 메타를 바로 반영
                        startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_RELOAD_META))
                    }
                } else {
                    tvMetaUpdateStatus.text = getString(R.string.meta_update_failed_fmt, outcome.message)
                }
                if (manual) {
                    Toast.makeText(this, outcome.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 권한 / 시작 동작
    // -------------------------------------------------------------------------

    private fun requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            refreshStatus()
            return
        }
        val base = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        try {
            startActivity(base)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_CODE_NOTIFICATIONS)
        } else {
            tvStatusMessage.text = getString(R.string.msg_notification_not_needed)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_NOTIFICATIONS) {
            refreshStatus()
            tvStatusMessage.text = getString(
                if (hasNotificationPermission()) R.string.msg_notification_granted else R.string.msg_notification_denied
            )
        }
    }

    /** 오버레이 권한이 있어야만 서비스를 시작한다. 없으면 안내 후 설정 화면을 연다. */
    private fun ensureOverlayPermissionForStart(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        tvStatusMessage.text = getString(R.string.msg_need_overlay_permission)
        Toast.makeText(this, R.string.msg_need_overlay_permission, Toast.LENGTH_SHORT).show()
        requestOverlayPermission()
        return false
    }

    private fun requestScreenCapture() {
        if (!ensureOverlayPermissionForStart()) return
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQUEST_CODE_MEDIA_PROJECTION)
        } catch (t: Throwable) {
            tvStatusMessage.text = getString(R.string.msg_capture_launch_failed, t.message ?: "")
        }
    }

    @Deprecated("Activity Result API 없이 플랫폼 startActivityForResult 사용")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE_MEDIA_PROJECTION) return

        if (resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_START_CAPTURE
                putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
                putExtra(OverlayService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(serviceIntent)
            tvStatusMessage.text = getString(R.string.msg_capture_started)
            window.decorView.postDelayed({ refreshStatus() }, 600)
        } else {
            tvStatusMessage.text = getString(R.string.msg_capture_denied)
        }
    }

    private fun startDemoOverlay() {
        if (!ensureOverlayPermissionForStart()) return
        val serviceIntent = Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_START_DEMO)
        startForegroundService(serviceIntent)
        tvStatusMessage.text = getString(R.string.msg_demo_started)
        window.decorView.postDelayed({ refreshStatus() }, 600)
    }

    // -------------------------------------------------------------------------
    // 서비스 상태 브로드캐스트 수신
    // -------------------------------------------------------------------------

    private fun registerServiceReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(OverlayService.ACTION_SERVICE_STATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(serviceStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(serviceStateReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun unregisterServiceReceiver() {
        if (!receiverRegistered) return
        try {
            unregisterReceiver(serviceStateReceiver)
        } catch (_: Exception) {
        }
        receiverRegistered = false
    }

    companion object {
        private const val REQUEST_CODE_MEDIA_PROJECTION = 1001
        private const val REQUEST_CODE_NOTIFICATIONS = 1002
    }
}
