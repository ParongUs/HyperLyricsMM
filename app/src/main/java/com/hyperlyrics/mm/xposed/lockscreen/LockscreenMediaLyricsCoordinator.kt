package com.hyperlyrics.mm.xposed.lockscreen

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.hyperlyrics.mm.common.ModuleConfig
import com.hyperlyrics.mm.common.ModuleLogger
import com.hyperlyrics.mm.common.ModuleSettings
import com.hyperlyrics.mm.lyrics.model.LyricsState
import com.hyperlyrics.mm.xposed.RuntimeSettingsHolder
import com.hyperlyrics.mm.xposed.session.YouTubeMusicSessionTracker
import io.github.libxposed.api.XposedInterface.Chain
import io.github.libxposed.api.XposedInterface.Hooker
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Displays synced live lyrics directly inside Xiaomi HyperOS / AOSP's Lock Screen &
 * Notification Shade media player card (`MediaControlPanel` / `MiuiMediaControlPanel`).
 *
 * Strictly skips Super Island player containers (handled by `ExpandedIslandCoordinator`),
 * respects `lockscreenLyricsEnabled`, `hideLyricsWhenUnavailable`, and per-track manual hide.
 */
object LockscreenMediaLyricsCoordinator {
    private const val TAG = "LockscreenLyrics"
    private const val TAG_STRIP = "hyperlyrics_mm_lockscreen_strip"

    private val CANDIDATE_PANEL_CLASSES = listOf(
        "com.android.systemui.media.controls.ui.controller.MediaControlPanel",
        "com.android.systemui.media.controls.ui.MediaControlPanel",
        "com.android.systemui.statusbar.notification.mediacontrol.MiuiMediaControlPanel",
        "com.android.systemui.media.MediaControlPanel"
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hookedClassLoaders = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<ClassLoader, Boolean>())
    )
    private val trackedStrips = Collections.synchronizedMap(
        WeakHashMap<ViewGroup, LockscreenLyricsStripView>()
    )

    @Volatile
    private var listenersRegistered = false

    @Volatile
    private var tickerRunning = false

    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (!tickerRunning) return
            val hasVisible = refreshAllStrips()
            if (hasVisible && YouTubeMusicSessionTracker.isPlaying) {
                mainHandler.postDelayed(this, 220L)
            } else {
                tickerRunning = false
            }
        }
    }

    fun hook(module: XposedModule, classLoader: ClassLoader) {
        if (!hookedClassLoaders.add(classLoader)) return

        var hookedMethods = 0
        for (className in CANDIDATE_PANEL_CLASSES) {
            val clazz = runCatching { classLoader.loadClass(className) }.getOrNull() ?: continue
            val bindMethods = clazz.declaredMethods.filter { m ->
                (m.name == "bindPlayer" || m.name == "bind") &&
                    m.parameterTypes.any { it.name.endsWith("MediaData") }
            }
            for (method in bindMethods) {
                runCatching {
                    module.hook(method).intercept(object : Hooker {
                        override fun intercept(chain: Chain): Any? {
                            val result = chain.proceed()
                            val panel = chain.thisObject ?: return result
                            val mediaData = chain.args.firstOrNull {
                                it != null && it.javaClass.name.endsWith("MediaData")
                            }
                            mainHandler.post {
                                runCatching { attachOrUpdateStrip(panel, mediaData) }
                            }
                            return result
                        }
                    })
                    hookedMethods++
                }.onFailure {
                    ModuleLogger.d(TAG, "Skipped hook on ${clazz.simpleName}.${method.name}: ${it.message}")
                }
            }
        }

        if (hookedMethods > 0) {
            ensureListeners()
            ModuleLogger.i(TAG, "Lock screen media player lyrics hooks installed ($hookedMethods methods)")
        }
    }

    private fun ensureListeners() {
        if (listenersRegistered) return
        listenersRegistered = true

        RuntimeSettingsHolder.addListener {
            refreshAllStrips()
            maybeStartTicker()
        }

        YouTubeMusicSessionTracker.addListener(object : YouTubeMusicSessionTracker.Listener {
            override fun onTrackChanged(track: YouTubeMusicSessionTracker.TrackInfo?) {
                refreshAllStrips()
                maybeStartTicker()
            }

            override fun onLyricsStateChanged(state: LyricsState) {
                refreshAllStrips()
                maybeStartTicker()
            }

            override fun onPlaybackStateChanged(isPlaying: Boolean, positionMs: Long, speed: Float) {
                refreshAllStrips()
                if (isPlaying) maybeStartTicker()
            }
        })
    }

    private fun attachOrUpdateStrip(panel: Any, mediaData: Any?) {
        val pkg = extractPackageName(mediaData) ?: return
        val settings = RuntimeSettingsHolder.current
        val player = extractPlayerViewGroup(panel) ?: return

        // Never touch Super Island player containers
        if (player.javaClass.name.contains("Island", ignoreCase = true)) return

        val isTarget = settings.masterEnabled &&
            settings.lockscreenLyricsEnabled &&
            ModuleConfig.isTargetMusicPackage(pkg, settings)

        if (!isTarget) {
            player.findViewWithTag<View>(TAG_STRIP)?.visibility = View.GONE
            return
        }

        val existing = (player.findViewWithTag<View>(TAG_STRIP) as? LockscreenLyricsStripView)
        val strip = existing ?: createAndAttachStrip(player) ?: return
        trackedStrips[player] = strip
        updateStrip(strip, settings)
        maybeStartTicker()
    }

    private fun createAndAttachStrip(player: ViewGroup): LockscreenLyricsStripView? {
        val ctx = player.context ?: return null
        val strip = LockscreenLyricsStripView(ctx).apply {
            tag = TAG_STRIP
            onHideRequested = {
                YouTubeMusicSessionTracker.setLyricsManuallyHidden(true)
            }
        }

        // Attach safely at the bottom of the media player container (works for LinearLayout, FrameLayout, ConstraintLayout/TransitionLayout)
        val lp = when (player) {
            is LinearLayout -> LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(ctx, 12f), dp(ctx, 4f), dp(ctx, 12f), dp(ctx, 6f))
            }
            else -> ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(ctx, 14f), dp(ctx, 4f), dp(ctx, 14f), dp(ctx, 6f))
            }
        }

        val added = runCatching {
            player.addView(strip, lp)
            // If ConstraintLayout/TransitionLayout, pin to bottom edge via reflection
            if (player.javaClass.name.contains("Constraint") || player.javaClass.name.contains("Transition")) {
                pinToBottomOfParent(strip)
            }
            true
        }.getOrDefault(false)

        return if (added) strip else null
    }

    private fun pinToBottomOfParent(view: View) {
        runCatching {
            val lp = view.layoutParams ?: return
            val cls = lp.javaClass
            runCatching { cls.getField("bottomToBottom").setInt(lp, 0) } // PARENT_ID = 0
            runCatching { cls.getField("startToStart").setInt(lp, 0) }
            runCatching { cls.getField("endToEnd").setInt(lp, 0) }
            view.layoutParams = lp
        }
    }

    private fun refreshAllStrips(): Boolean {
        val settings = RuntimeSettingsHolder.current
        val snapshot = synchronized(trackedStrips) { trackedStrips.values.toList() }
        var anyVisible = false
        for (strip in snapshot) {
            if (!strip.isAttachedToWindow) continue
            updateStrip(strip, settings)
            if (strip.visibility == View.VISIBLE) anyVisible = true
        }
        return anyVisible
    }

    private fun updateStrip(strip: LockscreenLyricsStripView, settings: ModuleSettings) {
        if (!settings.masterEnabled || !settings.lockscreenLyricsEnabled) {
            strip.visibility = View.GONE
            return
        }
        val state = YouTubeMusicSessionTracker.currentLyricsState
        if (YouTubeMusicSessionTracker.shouldHideLyricsPane(settings, state)) {
            strip.visibility = View.GONE
            return
        }
        if (state !is LyricsState.Ready) {
            strip.visibility = View.GONE
            return
        }

        val active = YouTubeMusicSessionTracker.currentActiveLyric()
        val activeLine = active.currentText.takeIf { !active.isInterlude && it.isNotBlank() }
            ?: if (active.isInterlude) "• • •" else ""
        val nextLine = active.nextText.takeIf { it.isNotBlank() }.orEmpty()

        if (activeLine.isEmpty() && nextLine.isEmpty()) {
            strip.visibility = View.GONE
            return
        }

        strip.visibility = View.VISIBLE
        strip.render(
            activeText = activeLine,
            nextText = nextLine,
            showHideButton = settings.showHideLyricsButton
        )
    }

    private fun maybeStartTicker() {
        if (tickerRunning || !YouTubeMusicSessionTracker.isPlaying) return
        val hasAttached = synchronized(trackedStrips) { trackedStrips.values.any { it.isAttachedToWindow } }
        if (!hasAttached) return
        tickerRunning = true
        mainHandler.removeCallbacks(tickerRunnable)
        mainHandler.postDelayed(tickerRunnable, 220L)
    }

    private fun extractPackageName(mediaData: Any?): String? {
        if (mediaData == null) return null
        return runCatching {
            val f = findField(mediaData.javaClass, "packageName")
            f?.get(mediaData) as? String
        }.getOrNull()
    }

    private fun extractPlayerViewGroup(panel: Any): ViewGroup? {
        return runCatching {
            val holder = findField(panel.javaClass, "mMediaViewHolder")?.get(panel)
                ?: findField(panel.javaClass, "mediaViewHolder")?.get(panel)
                ?: runCatching { panel.javaClass.getMethod("getMediaViewHolder").invoke(panel) }.getOrNull()
                ?: return@runCatching null
            val player = findField(holder.javaClass, "player")?.get(holder)
                ?: runCatching { holder.javaClass.getMethod("getPlayer").invoke(holder) }.getOrNull()
            player as? ViewGroup
        }.getOrNull()
    }

    private fun findField(cls: Class<*>, name: String): Field? {
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            runCatching {
                val f = c.getDeclaredField(name)
                f.isAccessible = true
                return f
            }
            c = c.superclass
        }
        return null
    }

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    /**
     * Compact, glassmorphic 2-line synced lyrics strip embedded inside the Lock Screen media player.
     */
    private class LockscreenLyricsStripView(context: Context) : LinearLayout(context) {
        var onHideRequested: (() -> Unit)? = null

        private val activeTv: TextView
        private val nextTv: TextView
        private val hideBtn: TextView
        private var lastActiveText: String = ""

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 10f), dp(context, 5f), dp(context, 8f), dp(context, 5f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 12f).toFloat()
                setColor(0x52000000)
                setStroke(dp(context, 0.8f).coerceAtLeast(1), 0x22FFFFFF)
            }
            elevation = dp(context, 2f).toFloat()

            val textCol = LinearLayout(context).apply {
                orientation = VERTICAL
            }
            activeTv = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.WHITE)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            nextTv = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                setTextColor(0x88FFFFFF.toInt())
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            textCol.addView(activeTv)
            textCol.addView(nextTv)
            addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            hideBtn = TextView(context).apply {
                text = "✕"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(0x80FFFFFF.toInt())
                gravity = Gravity.CENTER
                setPadding(dp(context, 6f), dp(context, 2f), dp(context, 4f), dp(context, 2f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onHideRequested?.invoke()
                }
            }
            addView(hideBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }

        fun render(activeText: String, nextText: String, showHideButton: Boolean) {
            if (activeText != lastActiveText) {
                lastActiveText = activeText
                activeTv.alpha = 0.55f
                activeTv.text = activeText
                activeTv.animate().alpha(1f).setDuration(180L).start()
            }
            nextTv.text = nextText
            nextTv.visibility = if (nextText.isNotEmpty()) VISIBLE else GONE
            hideBtn.visibility = if (showHideButton) VISIBLE else GONE
        }
    }
}
