package com.hyperlyrics.mm.xposed.universal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.hyperlyrics.mm.common.ModuleLogger
import com.hyperlyrics.mm.common.ModuleSettings
import com.hyperlyrics.mm.lyrics.model.LyricsState
import com.hyperlyrics.mm.xposed.RuntimeSettingsHolder
import com.hyperlyrics.mm.xposed.expanded.ExpandedIslandCoordinator
import com.hyperlyrics.mm.xposed.expanded.IslandStyleHelper
import com.hyperlyrics.mm.xposed.expanded.PinnedFloatingIslandOverlay
import com.hyperlyrics.mm.xposed.expanded.YtmCardPalette
import com.hyperlyrics.mm.xposed.expanded.YtmPaletteExtractor
import com.hyperlyrics.mm.xposed.screenoff.ScreenOffLyricsController
import com.hyperlyrics.mm.xposed.session.YouTubeMusicSessionTracker
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Universal Dynamic Island & Floating Lyrics Pill for **non-Xiaomi Android 13–16 devices**
 * (Samsung One UI, Google Pixel / AOSP, OnePlus OxygenOS, Nothing OS, Motorola, LineageOS, etc.).
 *
 * Activates automatically inside `com.android.systemui` whenever Xiaomi HyperOS's native
 * `MiuiIslandMediaViewBinderImpl` is absent.
 *
 * UX:
 *  - Shows a compact, top-centered pure-dark capsule with album art + live single-line synced lyric
 *    (clamped cleanly so status bar clock & icons are never covered).
 *  - Tap the capsule -> expands into the full movable/resizable [PinnedFloatingIslandOverlay]
 *    with flowing lyrics, seekbar, transport controls, and custom border/shape.
 *  - Tap the Pin/Close badge on the expanded card -> collapses back into the compact capsule.
 */
object UniversalIslandCoordinator {
    private const val TAG = "UniversalIsland"
    private const val TYPE_NAVIGATION_BAR_PANEL = 2024
    private const val TYPE_STATUS_BAR_ADDITIONAL = 2041

    private val started = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var isCapsuleShowing: Boolean = false

    @Volatile
    private var isExpandedMode: Boolean = false

    @Volatile
    private var tickerRunning: Boolean = false

    private var windowManager: WindowManager? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var capsuleRoot: LinearLayout? = null
    private var artView: ImageView? = null
    private var lyricTextView: TextView? = null
    private var lastDisplayedLine: String = ""
    private var currentPalette: YtmCardPalette = YtmCardPalette.DEFAULT_DYNAMIC

    private val lyricTickRunnable = object : Runnable {
        override fun run() {
            if (!tickerRunning || !isCapsuleShowing) return
            updateCapsuleContent()
            if (YouTubeMusicSessionTracker.isPlaying && !ScreenOffLyricsController.isShowing) {
                mainHandler.postDelayed(this, 200L)
            } else {
                tickerRunning = false
            }
        }
    }

    private val pauseHideRunnable = Runnable {
        if (!YouTubeMusicSessionTracker.isPlaying && !isExpandedMode) {
            hideCapsule()
        }
    }

    fun startIfNonHyperOs(context: Context) {
        if (ExpandedIslandCoordinator.isHyperOsNativeIslandAvailable) return
        if (!started.compareAndSet(false, true)) return

        appContext = context.applicationContext ?: context
        registerListeners()
        ModuleLogger.i(TAG, "Universal Dynamic Island initialized for non-HyperOS Android device")
        mainHandler.post { reconcileState() }
    }

    private fun registerListeners() {
        RuntimeSettingsHolder.addListener {
            reconcileState()
        }

        YouTubeMusicSessionTracker.addListener(object : YouTubeMusicSessionTracker.Listener {
            override fun onTrackChanged(track: YouTubeMusicSessionTracker.TrackInfo?) {
                refreshPaletteFromArtwork()
                reconcileState()
            }

            override fun onLyricsStateChanged(state: LyricsState) {
                reconcileState()
            }

            override fun onPlaybackStateChanged(isPlaying: Boolean, positionMs: Long, speed: Float) {
                reconcileState()
            }
        })
    }

    private fun reconcileState() {
        if (ExpandedIslandCoordinator.isHyperOsNativeIslandAvailable) {
            hideCapsule()
            return
        }
        val settings = RuntimeSettingsHolder.current
        val track = YouTubeMusicSessionTracker.currentTrack
        val isPlaying = YouTubeMusicSessionTracker.isPlaying

        if (!settings.masterEnabled || track == null || ScreenOffLyricsController.isShowing) {
            mainHandler.removeCallbacks(pauseHideRunnable)
            if (isExpandedMode) {
                isExpandedMode = false
                PinnedFloatingIslandOverlay.dismiss()
            }
            hideCapsule()
            return
        }

        if (isExpandedMode || (settings.pinExpandedIslandEnabled && settings.expandedLyricsEnabled && isPlaying)) {
            if (!isExpandedMode) {
                expandToFloatingCard(settings)
            }
            return
        }

        if (!isPlaying) {
            mainHandler.removeCallbacks(pauseHideRunnable)
            mainHandler.postDelayed(pauseHideRunnable, 4_000L)
            return
        }

        mainHandler.removeCallbacks(pauseHideRunnable)
        if (settings.minimalLyricsEnabled || settings.expandedLyricsEnabled) {
            showOrUpdateCapsule(settings)
        } else {
            hideCapsule()
        }
    }

    private fun expandToFloatingCard(settings: ModuleSettings) {
        val ctx = appContext ?: return
        isExpandedMode = true
        hideCapsule()
        refreshPaletteFromArtwork()
        val bmp = YouTubeMusicSessionTracker.currentArtworkBitmap()
        PinnedFloatingIslandOverlay.show(
            context = ctx,
            anchorRect = null,
            palette = currentPalette,
            artworkDrawable = null,
            artworkBitmap = bmp,
            settings = settings,
            onUnpin = {
                isExpandedMode = false
                PinnedFloatingIslandOverlay.dismiss()
                if (YouTubeMusicSessionTracker.isPlaying) {
                    showOrUpdateCapsule(RuntimeSettingsHolder.current)
                }
            }
        )
    }

    private fun showOrUpdateCapsule(settings: ModuleSettings) {
        val ctx = appContext ?: return
        if (isCapsuleShowing && capsuleRoot != null) {
            applyCapsuleStyle(ctx, settings)
            updateCapsuleContent()
            startTicker()
            return
        }

        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val capsule = buildCapsuleView(ctx, settings)
        val topMargin = resolveCapsuleTopY(ctx)

        val candidateTypes = intArrayOf(
            TYPE_NAVIGATION_BAR_PANEL,
            TYPE_STATUS_BAR_ADDITIONAL,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        )

        var addedLp: WindowManager.LayoutParams? = null
        for (winType in candidateTypes) {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                dp(ctx, 32f),
                winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = topMargin
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                title = "HyperLyricsMM-UniversalCapsule"
            }
            if (runCatching { wm.addView(capsule, lp) }.isSuccess) {
                addedLp = lp
                ModuleLogger.i(TAG, "Universal dynamic capsule attached (type=$winType)")
                break
            }
        }

        if (addedLp == null) {
            ModuleLogger.w(TAG, "Failed attaching Universal Dynamic Island capsule")
            return
        }

        windowManager = wm
        windowParams = addedLp
        capsuleRoot = capsule
        isCapsuleShowing = true
        applyCapsuleStyle(ctx, settings)
        updateCapsuleContent()
        startTicker()
    }

    private fun hideCapsule() {
        tickerRunning = false
        mainHandler.removeCallbacks(lyricTickRunnable)
        val view = capsuleRoot
        val wm = windowManager
        capsuleRoot = null
        windowParams = null
        artView = null
        lyricTextView = null
        isCapsuleShowing = false
        lastDisplayedLine = ""

        if (view != null && wm != null) {
            runCatching { wm.removeViewImmediate(view) }
                .onFailure { runCatching { wm.removeView(view) } }
        }
    }

    private fun buildCapsuleView(context: Context, settings: ModuleSettings): LinearLayout {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 7f), dp(context, 4f), dp(context, 11f), dp(context, 4f))
            elevation = dp(context, 8f).toFloat()
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                expandToFloatingCard(RuntimeSettingsHolder.current)
            }
        }

        val artSize = dp(context, 22f)
        val art = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFFF0033.toInt(), 0xFF3E0F20.toInt())
            ).apply {
                cornerRadius = artSize * 0.5f
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
        }
        root.addView(art, LinearLayout.LayoutParams(artSize, artSize))

        val tv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, settings.minimalFontSizeSp.coerceIn(9.5f, 13.5f))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(context, 10f))
            isSelected = true
        }
        root.addView(
            tv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(context, 7f)
            }
        )

        artView = art
        lyricTextView = tv
        return root
    }

    private fun applyCapsuleStyle(ctx: Context, settings: ModuleSettings) {
        val dm = ctx.resources.displayMetrics
        val maxTextPx = minOf(
            dp(ctx, settings.minimalMaxWidthDp.toFloat()),
            (dm.widthPixels * 0.44f).roundToInt()
        ).coerceAtLeast(dp(ctx, 88f))

        lyricTextView?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, settings.minimalFontSizeSp.coerceIn(9.5f, 13.5f))
            maxWidth = maxTextPx
        }

        capsuleRoot?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, 18f).toFloat()
            val bgAlpha = (IslandStyleHelper.resolveBgAlpha(settings) * 242f).roundToInt().coerceIn(180, 250)
            setColor(Color.argb(bgAlpha, 10, 10, 14))
            if (settings.islandBorderWidthDp > 0.05f) {
                setStroke(
                    dp(ctx, settings.islandBorderWidthDp.coerceAtMost(2.0f)).coerceAtLeast(1),
                    IslandStyleHelper.resolveBorderColor(settings, currentPalette.accent)
                )
            } else {
                setStroke(dp(ctx, 0.8f).coerceAtLeast(1), 0x26FFFFFF)
            }
        }
    }

    private fun updateCapsuleContent() {
        val bmp: Bitmap? = YouTubeMusicSessionTracker.currentArtworkBitmap()
        if (bmp != null && !bmp.isRecycled) {
            artView?.setImageBitmap(bmp)
        }

        val settings = RuntimeSettingsHolder.current
        val track = YouTubeMusicSessionTracker.currentTrack
        val hideLyrics = YouTubeMusicSessionTracker.shouldHideLyricsPane(settings)
        val active = if (!hideLyrics && settings.minimalLyricsEnabled) {
            YouTubeMusicSessionTracker.currentActiveLyric()
        } else {
            null
        }
        val line = active?.currentText?.takeIf { it.isNotBlank() }
            ?: if (active?.isInterlude == true) "• • •" else track?.title.orEmpty()

        if (line != lastDisplayedLine) {
            lastDisplayedLine = line
            lyricTextView?.text = line
        }
    }

    private fun refreshPaletteFromArtwork() {
        val ctx = appContext ?: return
        val bmp = YouTubeMusicSessionTracker.currentArtworkBitmap() ?: return
        val s = RuntimeSettingsHolder.current
        currentPalette = YtmPaletteExtractor.extract(
            drawable = BitmapDrawable(ctx.resources, bmp),
            themeStyle = s.expandedThemeStyle,
            accentMode = s.accentColorMode
        )
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        mainHandler.removeCallbacks(lyricTickRunnable)
        mainHandler.postDelayed(lyricTickRunnable, 200L)
    }

    private fun resolveCapsuleTopY(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val sbHeight = if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(context, 32f)
        return (sbHeight - dp(context, 32f)).coerceAtLeast(dp(context, 4f))
    }

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}
