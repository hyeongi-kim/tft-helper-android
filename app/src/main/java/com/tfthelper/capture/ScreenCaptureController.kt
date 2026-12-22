package com.tfthelper.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicLong

/**
 * `MediaProjection` + `VirtualDisplay` + `ImageReader` 래퍼.
 *
 * - 기본 1500ms 간격으로 프레임을 스로틀링해 [Listener.onFrame] 으로 넘긴다.
 * - `Image` → `Bitmap` 변환 시 rowStride 패딩을 안전하게 잘라낸다(row-stride-safe).
 * - [release] 로 VirtualDisplay / ImageReader / MediaProjection / 스레드를 깨끗하게 정리한다.
 *
 * 주의(Android 14+):
 *  - 이 컨트롤러를 만들기 전에 `mediaProjection` 타입의 포그라운드 서비스가 시작되어 있어야 한다.
 *  - `createVirtualDisplay()` 전에 `MediaProjection.Callback` 을 먼저 등록해야 한다(이 클래스가 처리).
 *  - `MediaProjection` 은 1회용이므로 중지 후 다시 캡처하려면 새 동의 Intent 가 필요하다.
 */
class ScreenCaptureController(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val listener: Listener,
    captureIntervalMs: Long = DEFAULT_INTERVAL_MS,
) {
    interface Listener {
        /** 캡처 스레드에서 호출된다. 비트맵은 콜백 반환 후 재사용/회수될 수 있으므로 복사 없이 오래 보관하지 말 것. */
        fun onFrame(bitmap: Bitmap, timestampMs: Long)

        /** 캡처/변환 중 오류. */
        fun onCaptureError(message: String)
    }

    @Volatile
    var captureIntervalMs: Long = captureIntervalMs.coerceAtLeast(MIN_INTERVAL_MS)

    @Volatile
    private var paused: Boolean = false

    private val lastCapturedAt = AtomicLong(0L)

    private val captureThread = HandlerThread("TftHelperCapture").apply { start() }
    private val captureHandler = Handler(captureThread.looper)

    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var currentSpec: DisplaySpec? = null

    /** v3.3: 화면 회전/분할으로 해상도가 바뀌면 VirtualDisplay·ImageReader 를 새 크기로 다시 맞춘다. */
    private val displayManager: DisplayManager by lazy {
        context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                captureHandler.post { handleDisplayChange() }
            }
        }
    }

    @Volatile
    private var released: Boolean = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // 사용자가 시스템 UI에서 화면 캡처를 중지한 경우 등
            release()
        }
    }

    /** 가상 디스플레이와 이미지 리더를 시작한다. 반드시 포그라운드 서비스 시작 후에 호출할 것. */
    fun start() {
        if (released) return
        val spec = resolveDisplaySpec()
        currentSpec = spec
        val reader = ImageReader.newInstance(spec.width, spec.height, PixelFormat.RGBA_8888, MAX_IMAGES)
        imageReader = reader
        // Android 14+: createVirtualDisplay 전에 콜백 등록 필수
        mediaProjection.registerCallback(projectionCallback, captureHandler)
        reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, captureHandler)
        virtualDisplay = mediaProjection.createVirtualDisplay(
            VIRTUAL_DISPLAY_NAME,
            spec.width,
            spec.height,
            spec.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler,
        )
        try {
            displayManager.registerDisplayListener(displayListener, captureHandler)
        } catch (_: Exception) {
        }
    }

    /**
     * v3.3: 화면이 회전(세로↔가로)하거나 해상도가 바뀌면 — 캡처 시작 시 세로였다가 TFT(가로)로 넘어가면
     * VirtualDisplay 가 세로 크기 그대로 남아 프레임이 회전·레터박스되어 모든 ROI 가 어긋난다.
     * 새 크기의 ImageReader 를 만들고 VirtualDisplay.resize + setSurface 로 즉시 교체한다.
     */
    private fun handleDisplayChange() {
        if (released) return
        val spec = try {
            resolveDisplaySpec()
        } catch (_: Throwable) {
            return
        }
        val cur = currentSpec
        if (cur != null && cur.width == spec.width && cur.height == spec.height && cur.densityDpi == spec.densityDpi) return
        val vd = virtualDisplay ?: return
        try {
            val reader = ImageReader.newInstance(spec.width, spec.height, PixelFormat.RGBA_8888, MAX_IMAGES)
            reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, captureHandler)
            vd.resize(spec.width, spec.height, spec.densityDpi)
            vd.setSurface(reader.surface)
            val old = imageReader
            imageReader = reader
            currentSpec = spec
            try {
                old?.setOnImageAvailableListener(null, null)
                old?.close()
            } catch (_: Exception) {
            }
        } catch (t: Throwable) {
            listener.onCaptureError("화면 크기 변경 실패: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** 다음 프레임을 간격 제한 없이 즉시 처리하도록 요청한다(수동 새로고침용). */
    fun requestImmediateCapture() {
        lastCapturedAt.set(0L)
        paused = false
    }

    fun setPaused(value: Boolean) {
        paused = value
    }

    fun setIntervalMs(intervalMs: Long) {
        captureIntervalMs = intervalMs.coerceAtLeast(MIN_INTERVAL_MS)
    }

    /** 모든 리소스 정리. 여러 번 불러도 안전하다. */
    fun release() {
        if (released) return
        released = true
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        try {
            imageReader?.setOnImageAvailableListener(null, null)
        } catch (_: Exception) {
        }
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
        try {
            displayManager.unregisterDisplayListener(displayListener)
        } catch (_: Exception) {
        }
        try {
            mediaProjection.unregisterCallback(projectionCallback)
        } catch (_: Exception) {
        }
        try {
            mediaProjection.stop()
        } catch (_: Exception) {
        }
        captureThread.quitSafely()
    }

    private fun onImageAvailable(reader: ImageReader) {
        if (released) return
        val image: Image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return

        try {
            val now = System.currentTimeMillis()
            if (paused) return
            val elapsed = now - lastCapturedAt.get()
            if (elapsed in 0 until captureIntervalMs) return
            lastCapturedAt.set(now)

            val bitmap = imageToBitmap(image) ?: return
            listener.onFrame(bitmap, now)
        } catch (t: Throwable) {
            listener.onCaptureError(t.message ?: "프레임 변환 실패")
        } finally {
            try {
                image.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * `Image` → `Bitmap` (row-stride-safe).
     *
     * ImageReader 의 rowStride 는 픽셀 폭보다 클 수 있어(패딩 포함) 패딩 포함 폭으로 복사한 뒤
     * 실제 프레임 폭만큼 잘라낸다.
     */
    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0 || rowStride <= 0) return null

        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null

        val rowPadding = rowStride - pixelStride * width
        val paddedWidth = width + rowPadding / pixelStride

        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)

        if (paddedWidth == width) return padded

        val cropped = Bitmap.createBitmap(padded, 0, 0, width, height)
        padded.recycle()
        return cropped
    }

    private data class DisplaySpec(val width: Int, val height: Int, val densityDpi: Int)

    private fun resolveDisplaySpec(): DisplaySpec {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            val dpi = context.resources.displayMetrics.densityDpi
            return DisplaySpec(bounds.width(), bounds.height(), dpi)
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return DisplaySpec(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 1500L
        const val MIN_INTERVAL_MS = 400L
        private const val MAX_IMAGES = 2
        private const val VIRTUAL_DISPLAY_NAME = "TftHelperCapture"
    }
}
