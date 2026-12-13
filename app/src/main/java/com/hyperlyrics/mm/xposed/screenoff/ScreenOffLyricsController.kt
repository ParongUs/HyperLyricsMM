package com.hyperlyrics.mm.xposed.screenoff

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.hyperlyrics.mm.common.AppStringsProvider
import com.hyperlyrics.mm.common.ModuleConfig
import com.hyperlyrics.mm.common.ModuleLogger
import com.hyperlyrics.mm.common.ModuleSettings
import com.hyperlyrics.mm.lyrics.model.LyricsState
import com.hyperlyrics.mm.xposed.RuntimeSettingsHolder
import com.hyperlyrics.mm.xposed.expanded.FlowingLyricsView
import com.hyperlyrics.mm.xposed.expanded.PinnedFloatingIslandOverlay
import com.hyperlyrics.mm.xposed.session.YouTubeMusicSessionTracker
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Displays pure-black (`#000000`) OLED flowing lyrics inside `com.android.systemui` when the
 * user turns off the screen while music is actively playing — WITHOUT ever enabling or
 * triggering Xiaomi HyperOS's Always-On Display (AOD / MiuiAod).
 *
 * Interaction & Safety:
 *  - Only activates when `screenOffLyricsEnabled` is ON, music is playing, and lyrics are ready.
 *  - Uses `TYPE_STATUS_BAR_ADDITIONAL` / `TYPE_NAVIGATION_BAR_PANEL` / `TYPE_KEYGUARD_DIALOG`
 *    above Keyguard with window-scoped ultra-low `screenBrightness` (never alters system settings).
 *  - Double-tap wakes straight to the Lock Screen; Power button turns the screen completely OFF.
 *  - Auto-sleeps on pocket proximity detection, 6-second pause grace, track stop, or user timeout.
 *  - Shifts content gently every 45s to prevent OLED burn-in.
 */
object ScreenOffLyricsController {
    private const val TAG = "ScreenOffLyrics"
    private const val TYPE_STATUS_BAR_ADDITIONAL = 2041
    private const val TYPE_NAVIGATION_BAR_PANEL = 2024
    private const val TYPE_KEYGUARD_DIALOG = 2009
    private const val TYPE_VOLUME_OVERLAY = 2020
    private const val BURN_IN_SHIFT_INTERVAL_MS = 45_000L

    private val started = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var isShowing: Boolean = false
        private set

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var activatedAtElapsedMs: Long = 0L

    @Volatile
    private var suppressUntilElapsedMs: Long = 0L

    @Volatile
    private var isPocketCovered: Boolean = false

    private var windowManager: WindowManager? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var rootOverlay: FrameLayout? = null
    private var contentContainer: LinearLayout? = null
    private var titleView: TextView? = null
    private var artistView: TextView? = null
    private var lyricsView: FlowingLyricsView? = null
    private var hintView: TextView? = null

    private var sensorManager: SensorManager? = null
    private var proximitySensor: Sensor? = null
    private var proximityRegistered = false
    private var burnInStep = 0

    private val proximityListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val sensor = proximitySensor ?: return
            val dist = event?.values?.firstOrNull() ?: return
            val threshold = minOf(sensor.maximumRange, 3f)
            val near = dist < threshold
            isPocketCovered = near
            if (near && isShowing) {
                ModuleLogger.i(TAG, "Pocket/proximity covered -> dismissing screen-off lyrics and sleeping")
                dismissAndSleep()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val pauseGraceRunnable = Runnable {
        if (isShowing && !YouTubeMusicSessionTracker.isPlaying) {
            ModuleLogger.i(TAG, "Playback paused past grace period -> dismissing screen-off lyrics")
            dismissAndSleep()
        }
    }

    private val autoOffTimeoutRunnable = Runnable {
        if (isShowing) {
            ModuleLogger.i(TAG, "Auto-off timeout elapsed -> dismissing screen-off lyrics and sleeping")
            dismissAndSleep()
        }
    }

    private val burnInShiftRunnable = object : Runnable {
        override fun run() {
            if (!isShowing) return
            val container = contentContainer ?: return
            burnInStep++
            val (dxDp, dyDp) = ScreenOffLyricsPolicy.computeBurnInShiftDp(burnInStep)
            val density = container.resources.displayMetrics.density
            container.animate()
                .translationX(dxDp * density)
                .translationY(dyDp * density)
                .setDuration(1_800L)
                .start()
            mainHandler.postDelayed(this, BURN_IN_SHIFT_INTERVAL_MS)
        }
    }

    private val wakeRunnable = Runnable {
        val ctx = appContext ?: return@Runnable
        if (!isShowing) return@Runnable
        wakeDisplayQuietly(ctx)
    }

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val ctx = context.applicationContext ?: context
        appContext = ctx

        sensorManager = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        proximitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)

        registerScreenReceivers(ctx)
        registerRuntimeAndSessionListeners()
        ModuleLogger.i(TAG, "Screen-off OLED lyrics controller initialized (no-AOD mode)")
    }

    private fun registerScreenReceivers(ctx: Context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ctx.registerReceiver(
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        when (intent?.action) {
                            Intent.ACTION_SCREEN_OFF -> handleScreenOffBroadcast()
                            Intent.ACTION_USER_PRESENT -> {
                                if (isShowing) dismissToWake()
                            }
                        }
                    }
                },
                filter,
                Context.RECEIVER_NOT_EXPORTED
            )
        }.onFailure {
            ModuleLogger.w(TAG, "Failed registering screen-off broadcast receiver", it)
        }
    }

    private fun registerRuntimeAndSessionListeners() {
        RuntimeSettingsHolder.addListener { updated ->
            if (!updated.masterEnabled || !updated.screenOffLyricsEnabled) {
                if (isShowing) dismissToWake()
            } else if (isShowing) {
                applyStyleAndContent(updated)
                rescheduleAutoOffTimeout(updated)
            }
        }

        YouTubeMusicSessionTracker.addListener(object : YouTubeMusicSessionTracker.Listener {
            override fun onTrackChanged(track: YouTubeMusicSessionTracker.TrackInfo?) {
                if (!isShowing) return
                if (track == null) {
                    dismissAndSleep()
                } else {
                    applyStyleAndContent(RuntimeSettingsHolder.current)
                }
            }

            override fun onLyricsStateChanged(state: LyricsState) {
                if (!isShowing) return
                when (state) {
                    is LyricsState.Ready -> lyricsView?.updateLyricsState(state)
                    is LyricsState.Loading -> lyricsView?.updateLyricsState(state)
                    else -> dismissAndSleep()
                }
            }

            override fun onPlaybackStateChanged(isPlaying: Boolean, positionMs: Long, speed: Float) {
                if (!isShowing) return
                lyricsView?.updatePlaybackState(isPlaying)
                mainHandler.removeCallbacks(pauseGraceRunnable)
                if (!isPlaying) {
                    mainHandler.postDelayed(pauseGraceRunnable, ScreenOffLyricsPolicy.PAUSE_GRACE_MS)
                }
            }
        })
    }

    private fun handleScreenOffBroadcast() {
        val settings = RuntimeSettingsHolder.current
        val now = SystemClock.elapsedRealtime()
        val hasReadyLyrics = YouTubeMusicSessionTracker.currentLyricsState is LyricsState.Ready

        val action = ScreenOffLyricsPolicy.onScreenOffEvent(
            isOverlayShowing = isShowing,
            masterEnabled = settings.masterEnabled,
            screenOffEnabled = settings.screenOffLyricsEnabled,
            isPlaying = YouTubeMusicSessionTracker.isPlaying,
            hasReadyLyrics = hasReadyLyrics,
            isPocketCovered = isPocketCovered,
            nowElapsedMs = now,
            activatedAtElapsedMs = activatedAtElapsedMs,
            suppressUntilElapsedMs = suppressUntilElapsedMs
        )

        when (action) {
            ScreenOffAction.IGNORE -> Unit
            ScreenOffAction.DISMISS_AND_SLEEP -> {
                // User pressed Power while screen-off lyrics were active -> turn completely OFF
                suppressUntilElapsedMs = now + ScreenOffLyricsPolicy.POST_DISMISS_COOLDOWN_MS
                dismissOverlayOnly()
            }
            ScreenOffAction.ACTIVATE -> {
                activateOverlay(settings, now)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun activateOverlay(settings: ModuleSettings, nowElapsedMs: Long) {
        val ctx = appContext ?: return
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return

        // Avoid overlapping with pinned floating island
        if (PinnedFloatingIslandOverlay.isShowing) {
            PinnedFloatingIslandOverlay.dismiss()
        }

        val overlay = buildFullBlackOverlay(ctx, settings)
        val candidateTypes = intArrayOf(
            TYPE_STATUS_BAR_ADDITIONAL,
            TYPE_NAVIGATION_BAR_PANEL,
            TYPE_KEYGUARD_DIALOG,
            TYPE_VOLUME_OVERLAY
        )

        val brightness = ScreenOffLyricsPolicy.computeWindowBrightness(settings.screenOffBrightnessPercent)
        var addedParams: WindowManager.LayoutParams? = null
        for (winType in candidateTypes) {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                winType,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.OPAQUE
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                screenBrightness = brightness
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                title = "HyperLyricsMM-ScreenOffLyrics"
            }

            val ok = runCatching { wm.addView(overlay, lp) }.isSuccess
            if (ok) {
                addedParams = lp
                ModuleLogger.i(TAG, "Pure-black screen-off lyrics overlay attached (type=$winType, brightness=$brightness)")
                break
            }
        }

        if (addedParams == null) {
            ModuleLogger.w(TAG, "Unable to attach screen-off lyrics overlay window")
            return
        }

        windowManager = wm
        windowParams = addedParams
        rootOverlay = overlay
        isShowing = true
        activatedAtElapsedMs = nowElapsedMs
        burnInStep = 0

        hideSystemBars(overlay)
        applyStyleAndContent(settings)
        registerProximityMonitor()
        rescheduleAutoOffTimeout(settings)
        mainHandler.removeCallbacks(burnInShiftRunnable)
        mainHandler.postDelayed(burnInShiftRunnable, BURN_IN_SHIFT_INTERVAL_MS)

        // Wake OLED panel cleanly onto our already-composited pure-black surface (never triggers AOD)
        mainHandler.removeCallbacks(wakeRunnable)
        mainHandler.postDelayed(wakeRunnable, 110L)

        // Gently fade out wake hint after 3.2s
        hintView?.let { hint ->
            hint.alpha = 0.42f
            hint.animate().alpha(0f).setStartDelay(3_200L).setDuration(900L).start()
        }
    }

    private fun dismissToWake() {
        suppressUntilElapsedMs = SystemClock.elapsedRealtime() + ScreenOffLyricsPolicy.POST_DISMISS_COOLDOWN_MS
        dismissOverlayOnly()
    }

    private fun dismissAndSleep() {
        suppressUntilElapsedMs = SystemClock.elapsedRealtime() + ScreenOffLyricsPolicy.POST_DISMISS_COOLDOWN_MS
        dismissOverlayOnly()
        appContext?.let(::putDeviceToSleep)
    }

    private fun dismissOverlayOnly() {
        mainHandler.removeCallbacks(wakeRunnable)
        mainHandler.removeCallbacks(pauseGraceRunnable)
        mainHandler.removeCallbacks(autoOffTimeoutRunnable)
        mainHandler.removeCallbacks(burnInShiftRunnable)
        unregisterProximityMonitor()

        val overlay = rootOverlay
        val wm = windowManager
        rootOverlay = null
        windowParams = null
        contentContainer = null
        titleView = null
        artistView = null
        lyricsView = null
        hintView = null
        isShowing = false

        if (overlay != null && wm != null) {
            runCatching { wm.removeViewImmediate(overlay) }
                .onFailure { runCatching { wm.removeView(overlay) } }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildFullBlackOverlay(context: Context, settings: ModuleSettings): FrameLayout {
        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            isFocusable = true
        }

        val gestureDetector = GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    ModuleLogger.i(TAG, "Double-tap detected -> dismissing screen-off lyrics to lock screen")
                    dismissToWake()
                    return true
                }
            }
        )
        root.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            true
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(context, 28f), dp(context, 72f), dp(context, 28f), dp(context, 56f))
        }
        root.addView(
            container,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        val title = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(0x66FFFFFF)
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        val artist = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setTextColor(0x47FFFFFF)
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        container.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        container.addView(
            artist,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(context, 2f)
                bottomMargin = dp(context, 20f)
            }
        )

        val lyrics = FlowingLyricsView(context).apply {
            centeredOledMode = true
            handleTouches = false
            positionProvider = { YouTubeMusicSessionTracker.currentPositionMs() }
        }
        container.addView(lyrics, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val strings = AppStringsProvider.resolve(settings.appLanguage)
        val hint = TextView(context).apply {
            text = strings.screenOffWakeHint
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(0x6BFFFFFF)
            gravity = Gravity.CENTER
        }
        container.addView(
            hint,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(context, 16f)
            }
        )

        contentContainer = container
        titleView = title
        artistView = artist
        lyricsView = lyrics
        hintView = hint
        return root
    }

    private fun applyStyleAndContent(settings: ModuleSettings) {
        val track = YouTubeMusicSessionTracker.currentTrack
        val showInfo = settings.screenOffShowTrackInfo && track != null
        titleView?.apply {
            text = track?.title.orEmpty()
            visibility = if (showInfo) View.VISIBLE else View.GONE
        }
        artistView?.apply {
            text = track?.artist.orEmpty()
            visibility = if (showInfo && !track?.artist.isNullOrBlank()) View.VISIBLE else View.GONE
        }

        lyricsView?.apply {
            updateStyle(
                fontSizeSp = settings.screenOffFontSizeSp,
                accentColor = ModuleConfig.YTM_CRIMSON,
                syncOffsetMs = settings.syncOffsetMs,
                tapToSeek = false,
                showInterludeDots = settings.showInterludeDots
            )
            updateLyricsState(YouTubeMusicSessionTracker.currentLyricsState)
            updatePlaybackState(YouTubeMusicSessionTracker.isPlaying)
        }

        val lp = windowParams
        val root = rootOverlay
        val wm = windowManager
        if (lp != null && root != null && wm != null && root.isAttachedToWindow) {
            val targetBrightness = ScreenOffLyricsPolicy.computeWindowBrightness(settings.screenOffBrightnessPercent)
            if (lp.screenBrightness != targetBrightness) {
                lp.screenBrightness = targetBrightness
                runCatching { wm.updateViewLayout(root, lp) }
            }
        }
    }

    private fun rescheduleAutoOffTimeout(settings: ModuleSettings) {
        mainHandler.removeCallbacks(autoOffTimeoutRunnable)
        val timeoutMs = ScreenOffLyricsPolicy.computeTimeoutMs(settings.screenOffTimeoutMinutes)
        if (timeoutMs > 0L) {
            mainHandler.postDelayed(autoOffTimeoutRunnable, timeoutMs)
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars(view: View) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                view.post {
                    view.windowInsetsController?.let { ctrl ->
                        ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                        ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
            } else {
                view.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
            }
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("WakelockTimeout")
    private fun wakeDisplayQuietly(ctx: Context) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        // Prefer standard SCREEN_DIM_WAKE_LOCK | ACQUIRE_CAUSES_WAKEUP for brief 350ms wake;
        // our overlay's FLAG_KEEP_SCREEN_ON maintains the dim OLED screen cleanly afterward.
        val wokenByLock = runCatching {
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "HyperLyricsMM:ScreenOffLyrics"
            )
            wl.acquire(450L)
            pm.isInteractive
        }.getOrDefault(false)

        if (!wokenByLock || !pm.isInteractive) {
            runCatching {
                val wakeUp = PowerManager::class.java.getDeclaredMethod(
                    "wakeUp",
                    Long::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    String::class.java
                )
                wakeUp.invoke(pm, SystemClock.uptimeMillis(), 2, "HyperLyricsMM:ScreenOffLyrics")
            }
        }
    }

    private fun putDeviceToSleep(ctx: Context) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            val goToSleep = PowerManager::class.java.getDeclaredMethod(
                "goToSleep",
                Long::class.javaPrimitiveType!!
            )
            goToSleep.invoke(pm, SystemClock.uptimeMillis())
        }.onFailure {
            runCatching {
                val goToSleep3 = PowerManager::class.java.getDeclaredMethod(
                    "goToSleep",
                    Long::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!
                )
                goToSleep3.invoke(pm, SystemClock.uptimeMillis(), 0, 0)
            }
        }
    }

    private fun registerProximityMonitor() {
        if (proximityRegistered) return
        val sm = sensorManager ?: return
        val sensor = proximitySensor ?: return
        isPocketCovered = false
        proximityRegistered = runCatching {
            sm.registerListener(proximityListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }.getOrDefault(false)
    }

    private fun unregisterProximityMonitor() {
        if (!proximityRegistered) return
        proximityRegistered = false
        runCatching { sensorManager?.unregisterListener(proximityListener) }
    }

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}
