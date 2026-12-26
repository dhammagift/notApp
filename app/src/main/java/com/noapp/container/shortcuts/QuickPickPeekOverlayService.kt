package com.noapp.container.shortcuts

import com.noapp.container.ui.OverlayMotion
import android.view.animation.OvershootInterpolator
import android.view.HapticFeedbackConstants
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.OverScroller
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.noapp.container.QuickPickActivity
import com.noapp.container.R
import com.noapp.container.DebugLog
import com.noapp.container.data.ConfigStore
import com.noapp.container.model.AppConfig
import com.noapp.container.model.AppMode
import com.noapp.container.model.mainIndex
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val TAG = "PeekOverlay"
private const val PREFS_NAME = "no_app_prefs"
private const val KEY_PEEK_X = "peek_bubble_x"
private const val KEY_PEEK_Y = "peek_bubble_y"
// 0 = free-floating at KEY_PEEK_X; -1 / 1 = tucked into the left / right screen edge (X is
// then derived from the edge, so it survives a screen-size change).
private const val KEY_PEEK_DOCK = "peek_bubble_dock"
private const val KEY_STRIP_Y = "edge_strip_y"
// The strip takes taps on a band at least this wide, however thin the line drawn in it.
private const val STRIP_TOUCH_DP = 20
// Light grey: seen on a dark screen and a light one alike (issue #13: the dark button is lost on black).
private const val STRIP_COLOR = 0xFF9AA0A6.toInt()
// Pulled this far from its edge, the strip comes off it and the ✕ target shows; nearer, a drag only slides it along.
private const val STRIP_PULL_DP = 40
private const val BUBBLE_DP = 48
private const val MARGIN_DP = 20
private const val TAP_SLOP_DP = 8
private const val TRASH_SIZE_DP = 64
private const val TRASH_BOTTOM_MARGIN_DP = 32
// How near the target counts as "on it": the finger or the button's centre within this of the target's centre. 56 (the two
// circles just touching) took a couple of tries to hit (owner, 2026-10-11); the usual drop zones are generous.
private const val TRASH_ACTIVATE_RADIUS_DP = 88
private const val TRASH_GROW = 1.25f
// Much higher than OverScroller's own default (0.015f) — releasing the bubble should read as
// a soft, short settle, not an actual throw; combined with capping the velocity fed into it
// (see MAX_FLING_VELOCITY_DP_PER_S), even a hard flick only ever travels a small distance.
private const val FLING_FRICTION = 0.09f
private const val MAX_FLING_VELOCITY_DP_PER_S = 1500f
// Edge docking: coming to rest this close to a side edge tucks the bubble into it, leaving a
// sliver (AppConfig.peekBubbleDockPeek of its width) on screen as the handle.
private const val DOCK_ZONE_DP = 28
private const val DOCK_SCALE = 0.9f
// Docked opacity relative to the configured button opacity — out of the way means fainter too.
private const val DOCK_ALPHA_FACTOR = 0.6f
private const val DOCK_ANIM_MS = 300L
private const val UNDOCK_ANIM_MS = 160L
private const val BUBBLE_IN_MS = OverlayMotion.BUBBLE_IN_MS
private const val TRASH_IN_MS = OverlayMotion.TRASH_IN_MS
private const val TRASH_OUT_MS = OverlayMotion.TRASH_OUT_MS

/**
 * MIX/LIST mode's collapsed-list affordance: a small draggable button drawn as a
 * real system overlay (TYPE_APPLICATION_OVERLAY), not Compose content inside our
 * own Activity window — so it keeps showing over whatever app slot 0 launched (or
 * any other app the user switches to), instead of disappearing the moment
 * QuickPickActivity itself isn't the foreground window. Never auto-dismisses
 * (unlike GearOverlayService): it sits wherever it's dropped until tapped (reopens
 * the list) or dragged onto the red drop target (removes it — for good, or just
 * until the next launch, per AppConfig.peekBubbleReturns).
 *
 * Only started when Settings.canDrawOverlays() is already true — see the call site
 * in QuickPickSheet.kt, which falls back to an in-Activity peek otherwise.
 *
 * Dragging carries real momentum on release (OverScroller, the same friction-based
 * fling used for scrolling) instead of snapping to a screen edge — the user should be
 * free to leave it wherever they actually let go, just decelerating naturally rather
 * than stopping dead. The one exception is the side edges: coming to rest against
 * (or being thrown at) one tucks the bubble into it — most of it slides off screen,
 * it fades and shrinks a little, and a thin sliver stays as the handle. It then takes
 * no room and still opens the list on a tap; dragging it pulls it back out. Docked
 * state is remembered, so the handle is where it was left next time too.
 */
class QuickPickPeekOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var bubbleView: View? = null
    private var trashView: View? = null
    private val stripViews = mutableListOf<View>()
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    /** See the comment at its call site in [onStartCommand] for why this exists. */
    private fun activeDisplayContext(): Context {
        val displayManager = getSystemService(DISPLAY_SERVICE) as? DisplayManager ?: return this
        val active = runCatching { displayManager.displays.firstOrNull { it.state == Display.STATE_ON } }
            .getOrNull() ?: return this
        return runCatching { createDisplayContext(active) }.getOrDefault(this)
    }

    private fun roundIconView(context: Context, sizePx: Int, iconRes: Int, bgColor: Int): ImageView =
        ImageView(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bgColor)
            }
            val icon = ContextCompat.getDrawable(context, iconRes)
            val iconPad = (sizePx * 0.24f).toInt()
            setPadding(iconPad, iconPad, iconPad, iconPad)
            setImageBitmap(icon?.toBitmap(sizePx - iconPad * 2, sizePx - iconPad * 2))
        }

    /** The red ✕ drop target's window: bottom-center, the same spot Android's own "remove" targets use. */
    private fun trashParams(density: Float): WindowManager.LayoutParams {
        // A little larger than the circle at rest, so the circle can grow when the button is over it:
        // in a window of its own size the grown circle was cut into a square.
        val px = (TRASH_SIZE_DP * density * TRASH_GROW).toInt()
        return WindowManager.LayoutParams(
            px,
            px,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (TRASH_BOTTOM_MARGIN_DP * density).toInt()
        }
    }

    /** Shows the ✕ target (once per drag), popping in from half size. */
    private fun showTrash(context: Context, wm: WindowManager, lp: WindowManager.LayoutParams, restScale: Float) {
        if (trashView != null) return
        val newTrash = roundIconView(context, lp.width, R.drawable.ic_close_bubble, 0xE6D32F2F.toInt()).apply {
            contentDescription = context.getString(R.string.quick_pick_remove_desc)
        }
        newTrash.alpha = 0f
        newTrash.scaleX = restScale * 0.5f
        newTrash.scaleY = restScale * 0.5f
        runCatching { wm.addView(newTrash, lp) }.onSuccess {
            trashView = newTrash
            newTrash.animate().alpha(1f).scaleX(restScale).scaleY(restScale).setDuration(TRASH_IN_MS)
                .setInterpolator(OvershootInterpolator())
        }
    }

    /** Shrinks the ✕ target away first, then takes it out of the window manager. */
    private fun hideTrash(wm: WindowManager, lp: WindowManager.LayoutParams) {
        val t = trashView ?: return
        trashView = null
        // Faded as a window (LayoutParams.alpha), not only as a view: with only the view at alpha 0, removing the
        // window showed the full target again for a frame (owner, 2026-10-11, frame by frame on a phone).
        t.animate().cancel()
        val fade = WindowManager.LayoutParams().apply { copyFrom(lp) }
        val fromScale = t.scaleX
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = TRASH_OUT_MS
            addUpdateListener { a ->
                val v = a.animatedValue as Float
                fade.alpha = v
                t.scaleX = fromScale * (0.5f + 0.5f * v)
                t.scaleY = t.scaleX
                runCatching { wm.updateViewLayout(t, fade) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { runCatching { wm.removeView(t) } }
            })
            start()
        }
    }

    /** Where the ✕ target's centre is on screen, read back from the attached window; null when not showing. */
    private fun trashCenter(): Pair<Float, Float>? {
        val t = trashView ?: return null
        val loc = IntArray(2)
        t.getLocationOnScreen(loc)
        // The window's size, not the view's: right after addView the view has not been laid out yet.
        val size = t.layoutParams?.width ?: t.width
        return (loc[0] + size / 2f) to (loc[1] + size / 2f)
    }

    /**
     * Dropped on ✕: off for good, or, with AppConfig.peekBubbleReturns, only until the next launch
     * collapses the list again. The same for the button and the strip.
     */
    private fun dropOnTrash() {
        runCatching {
            val config = ConfigStore.load(this)
            if (!config.peekBubbleReturns) ConfigStore.save(this, config.copy(showPeekBubble = false))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Already showing: leave it exactly where the user dragged it rather than
        // resetting position or stacking a second bubble.
        if (bubbleView != null) return START_NOT_STICKY

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Settings > Button size scales the bubble and, with it, the docked sliver; Settings >
        // Button opacity is the free-floating alpha, and docked is a fixed fraction of that.
        // Read once per show — the bubble is re-created on every collapse anyway, and Settings
        // itself removes any showing one.
        val config = ConfigStore.load(this)
        // Every caller decides from what it read earlier (the list sheet's allowPeek is read when it
        // opened), so one that is still around after the button went to the trash or was switched off
        // brought it back with nobody using the app (owner, 2026-10-12). The stored setting decides.
        DebugLog.log(this, TAG, "onStartCommand showPeekBubble=${config.showPeekBubble} mode=${config.mode}")
        if (!config.showPeekBubble || config.mode == AppMode.DIRECT) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (config.edgeStrip.on) {
            if (!showStrips(config)) stopSelf()
            return START_NOT_STICKY
        }
        val bubbleScale = config.peekBubbleSize
        val bubbleAlpha = config.peekBubbleAlpha
        val dockAlpha = bubbleAlpha * DOCK_ALPHA_FACTOR

        // See GearOverlayService.activeDisplayContext for why this isn't just DEFAULT_DISPLAY.
        val overlayContext = activeDisplayContext()
        val density = overlayContext.resources.displayMetrics.density
        val sizePx = (BUBBLE_DP * bubbleScale * density).toInt()
        val marginPx = (MARGIN_DP * density).toInt()
        val tapSlopPx = (TAP_SLOP_DP * density)
        val trashSizePx = (TRASH_SIZE_DP * density).toInt()
        val trashParams = trashParams(density)
        val trashWindowPx = trashParams.width
        val trashRest = trashSizePx / trashWindowPx.toFloat()
        val trashActivateRadiusPx = TRASH_ACTIVATE_RADIUS_DP * density
        val dockZonePx = (DOCK_ZONE_DP * density).toInt()
        val dockPeekPx = (sizePx * config.peekBubbleDockPeek).toInt().coerceAtLeast(1)

        val wm = overlayContext.getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val screenWidthPx: Int
        val screenHeightPx: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            screenWidthPx = bounds.width()
            screenHeightPx = bounds.height()
        } else {
            screenWidthPx = overlayContext.resources.displayMetrics.widthPixels
            screenHeightPx = overlayContext.resources.displayMetrics.heightPixels
        }
        val maxX = (screenWidthPx - sizePx).coerceAtLeast(0)
        val maxY = (screenHeightPx - sizePx).coerceAtLeast(0)
        // Window X when tucked into an edge — mostly off screen (FLAG_LAYOUT_NO_LIMITS allows
        // it), with dockPeekPx of it left showing.
        fun dockedX(side: Int): Int = if (side < 0) dockPeekPx - sizePx else screenWidthPx - dockPeekPx

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var dock = prefs.getInt(KEY_PEEK_DOCK, 0).coerceIn(-1, 1)
        val defaultX = maxX - marginPx
        val defaultY = maxY - marginPx * 3 // a bit above the very bottom edge, clear of gesture nav
        val startX = if (dock != 0) dockedX(dock) else prefs.getInt(KEY_PEEK_X, defaultX).coerceIn(0, maxX)
        // Clamped to this screen on every show, so a position saved on another screen size (a fold,
        // a turn) can never leave the bubble out of reach.
        val startY = prefs.getInt(KEY_PEEK_Y, defaultY).coerceIn(0, maxY)

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }

        val view = roundIconView(overlayContext, sizePx, R.drawable.ic_list_bubble, 0xCC3C4043.toInt()).apply {
            contentDescription = context.getString(R.string.quick_pick_reopen_desc)
            alpha = bubbleAlpha
            if (dock != 0) {
                alpha = dockAlpha
                scaleX = DOCK_SCALE
                scaleY = DOCK_SCALE
            }
        }

        var downRawX = 0f
        var downRawY = 0f
        var downParamX = 0
        var downParamY = 0
        var dragging = false
        var overTrash = false
        val scroller = OverScroller(overlayContext).apply { setFriction(FLING_FRICTION) }
        val maxFlingVelocityPx = MAX_FLING_VELOCITY_DP_PER_S * density
        var velocityTracker: VelocityTracker? = null
        var animator: ValueAnimator? = null
        val easeOut = PathInterpolator(0.2f, 0f, 0f, 1f)

        fun removeTrashView() = hideTrash(wm, trashParams)

        fun persistPosition() {
            prefs.edit()
                .putInt(KEY_PEEK_X, params.x.coerceIn(0, maxX))
                .putInt(KEY_PEEK_Y, params.y)
                .putInt(KEY_PEEK_DOCK, dock)
                .apply()
        }

        // One animation for position (window params) and look (view alpha/scale) together —
        // the window can't be animated by the view system, so it's driven by hand.
        fun animateTo(targetX: Int, targetY: Int, targetAlpha: Float, targetScale: Float, durationMs: Long, onEnd: () -> Unit) {
            animator?.cancel()
            val fromX = params.x
            val fromY = params.y
            val fromAlpha = view.alpha
            val fromScale = view.scaleX
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = easeOut
                addUpdateListener { a ->
                    val t = a.animatedValue as Float
                    params.x = (fromX + (targetX - fromX) * t).roundToInt()
                    params.y = (fromY + (targetY - fromY) * t).roundToInt()
                    view.alpha = fromAlpha + (targetAlpha - fromAlpha) * t
                    val s = fromScale + (targetScale - fromScale) * t
                    view.scaleX = s
                    view.scaleY = s
                    runCatching { wm.updateViewLayout(view, params) }
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: android.animation.Animator) { if (!cancelled) onEnd() }
                })
                start()
            }
        }

        // Real momentum instead of a forced snap: whatever speed the finger was moving at
        // release keeps carrying the bubble, decelerating via the same friction curve
        // Android uses for scroll flings, until it comes to rest on its own — wherever
        // that happens to be, clamped to the screen. Unless that resting point is against a
        // side edge (a throw at the edge lands there too): then, in one continuous motion,
        // it tucks into the edge instead — see the class comment.
        fun settle(velocityX: Int, velocityY: Int) {
            scroller.forceFinished(true)
            scroller.fling(params.x, params.y, velocityX, velocityY, 0, maxX, 0, maxY)
            val restX = scroller.finalX
            val restY = scroller.finalY
            val side = when {
                restX <= dockZonePx -> -1
                restX >= maxX - dockZonePx -> 1
                else -> 0
            }
            if (side != 0) {
                scroller.forceFinished(true)
                dock = side
                animateTo(dockedX(side), restY, dockAlpha, DOCK_SCALE, DOCK_ANIM_MS) { persistPosition() }
                return
            }
            dock = 0
            fun step() {
                if (scroller.computeScrollOffset()) {
                    params.x = scroller.currX
                    params.y = scroller.currY
                    runCatching { wm.updateViewLayout(view, params) }
                    view.postOnAnimation(::step)
                } else {
                    persistPosition()
                }
            }
            step()
        }

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    animator?.cancel()
                    scroller.forceFinished(true)
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downParamX = params.x
                    downParamY = params.y
                    dragging = false
                    overTrash = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > tapSlopPx || abs(dy) > tapSlopPx)) {
                        dragging = true
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        if (dock != 0) {
                            // Pulling it out of the edge: back to full size and opacity, and
                            // re-based so it lands fully on screen and follows the finger 1:1
                            // from there (rather than only catching up once the finger has
                            // travelled the hidden width).
                            dock = 0
                            downParamX = params.x.coerceIn(0, maxX) - dx.roundToInt()
                            view.animate().alpha(bubbleAlpha).scaleX(1f).scaleY(1f).setDuration(UNDOCK_ANIM_MS).start()
                        }
                        showTrash(overlayContext, wm, trashParams, trashRest)
                    }
                    if (dragging) {
                        params.x = (downParamX + dx).roundToInt().coerceIn(0, maxX)
                        params.y = (downParamY + dy).roundToInt().coerceIn(0, maxY)
                        runCatching { wm.updateViewLayout(view, params) }

                        val bubbleCenterX = params.x + sizePx / 2f
                        val bubbleCenterY = params.y + sizePx / 2f
                        val (trashCx, trashCy) = trashCenter() ?: (Float.NaN to Float.NaN)
                        val nowOverTrash = !trashCx.isNaN() && (
                            hypot((bubbleCenterX - trashCx).toDouble(), (bubbleCenterY - trashCy).toDouble()) < trashActivateRadiusPx ||
                                hypot((event.rawX - trashCx).toDouble(), (event.rawY - trashCy).toDouble()) < trashActivateRadiusPx)
                        if (nowOverTrash != overTrash) {
                            overTrash = nowOverTrash
                            if (overTrash) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            view.animate().scaleX(if (overTrash) 0.7f else 1f).scaleY(if (overTrash) 0.7f else 1f)
                                .setDuration(120).start()
                            trashView?.animate()?.scaleX(if (overTrash) trashRest * TRASH_GROW else trashRest)?.scaleY(if (overTrash) trashRest * TRASH_GROW else trashRest)
                                ?.setDuration(120)?.start()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.addMovement(event)
                    if (dragging) {
                        val trashAt = trashCenter()
                        removeTrashView()
                        if (overTrash) {
                            // Dragging to the trash is an explicit "stop showing this". By default
                            // that's persisted (or the bubble just comes back on the next minimize
                            // and the removal reads as broken); with peekBubbleReturns on, it's
                            // only gone until the next launch collapses the list again.
                            dropOnTrash()
                            // Swallowed by the trash: into its centre, shrinking and fading, then gone.
                            if (trashAt == null) {
                                stopSelf()
                            } else {
                                val (cx, cy) = trashAt
                                animateTo(
                                    (cx - sizePx / 2f).roundToInt(),
                                    (cy - sizePx / 2f).roundToInt(),
                                    0f,
                                    0.2f,
                                    TRASH_OUT_MS
                                ) { stopSelf() }
                            }
                        } else {
                            velocityTracker?.computeCurrentVelocity(1000, maxFlingVelocityPx)
                            settle(
                                velocityTracker?.xVelocity?.roundToInt() ?: 0,
                                velocityTracker?.yVelocity?.roundToInt() ?: 0
                            )
                        }
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        startActivity(
                            Intent(this, QuickPickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                        stopSelf()
                    }
                    velocityTracker?.recycle()
                    velocityTracker = null
                    true
                }
                else -> false
            }
        }

        // Pops in from half its size rather than appearing out of nowhere.
        val restAlpha = view.alpha
        val restScale = view.scaleX
        view.alpha = 0f
        view.scaleX = restScale * 0.5f
        view.scaleY = restScale * 0.5f
        runCatching { wm.addView(view, params) }.onFailure { stopSelf(); return START_NOT_STICKY }
        view.animate().alpha(restAlpha).scaleX(restScale).scaleY(restScale).setDuration(BUBBLE_IN_MS)
            .setInterpolator(OvershootInterpolator())
        bubbleView = view
        return START_NOT_STICKY
    }

    /**
     * The edge strip (AppConfig.edgeStrip), shown instead of the round button: a thin line on one
     * edge or both. One tap opens the list, two taps open the starred item, a drag moves it along
     * the edge (both sides together). Pulled away from the edge it follows the finger and can be
     * dropped on the same ✕ target as the button (with the same "bring back" setting); let go
     * anywhere else, it slides back to its edge.
     */
    private fun showStrips(config: AppConfig): Boolean {
        val strip = config.edgeStrip
        val ctx = activeDisplayContext()
        val density = ctx.resources.displayMetrics.density
        val wm = ctx.getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val screenHeightPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.height()
        } else {
            ctx.resources.displayMetrics.heightPixels
        }
        val lengthPx = (screenHeightPx * strip.length).toInt().coerceAtLeast(1)
        val thickPx = (strip.thickness * density).toInt().coerceAtLeast(1)
        val touchPx = maxOf(thickPx, (STRIP_TOUCH_DP * density).toInt())
        val maxY = (screenHeightPx - lengthPx).coerceAtLeast(0)
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val startY = prefs.getInt(KEY_STRIP_Y, maxY / 2).coerceIn(0, maxY)
        val tapSlopPx = TAP_SLOP_DP * density
        val pullPx = STRIP_PULL_DP * density
        val trashParams = trashParams(density)
        val trashRest = TRASH_SIZE_DP * density / trashParams.width
        val trashActivateRadiusPx = TRASH_ACTIVATE_RADIUS_DP * density
        val doubleTapMs = ViewConfiguration.getDoubleTapTimeout().toLong()

        val windows = (if (strip.side == 0) listOf(-1, 1) else listOf(strip.side)).map { side ->
            val params = WindowManager.LayoutParams(
                touchPx,
                lengthPx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or (if (side < 0) Gravity.LEFT else Gravity.RIGHT)
                y = startY
            }
            val line = View(ctx).apply {
                background = GradientDrawable().apply {
                    cornerRadius = thickPx / 2f
                    setColor(STRIP_COLOR)
                }
                alpha = 0f
            }
            val frame = FrameLayout(ctx).apply {
                contentDescription = getString(R.string.quick_pick_reopen_desc)
                addView(line, FrameLayout.LayoutParams(thickPx, FrameLayout.LayoutParams.MATCH_PARENT, if (side < 0) Gravity.START else Gravity.END))
            }
            Triple(frame, line, params)
        }

        fun openList() {
            startActivity(Intent(this, QuickPickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            stopSelf()
        }
        // The strip stays: the list was not opened, so nothing else would bring it back.
        fun openStarred() {
            val c = ConfigStore.load(this)
            val slot = c.slots.getOrNull(c.slots.mainIndex(c.mainSlot))
            if (slot?.isConfigured == true) ActionDispatcher.execute(this, slot) else openList()
        }

        var pendingTap: Runnable? = null
        windows.forEachIndexed { index, (frame, line, params) ->
            val side = if (strip.side == 0) (if (index == 0) -1 else 1) else strip.side
            var downRawX = 0f
            var downRawY = 0f
            var downY = 0
            var dragging = false
            var pulled = false
            var overTrash = false
            frame.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        downY = params.y
                        dragging = false
                        pulled = false
                        overTrash = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = event.rawY - downRawY
                        // How far from its own edge: towards the middle of the screen for either side.
                        val away = (event.rawX - downRawX) * -side
                        if (!dragging && (abs(dy) > tapSlopPx || away > tapSlopPx)) {
                            dragging = true
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        if (dragging && !pulled && away > pullPx) {
                            pulled = true
                            showTrash(ctx, wm, trashParams, trashRest)
                        }
                        if (pulled) {
                            // Off the edge it moves alone, so the other side's strip stays put.
                            params.x = away.roundToInt().coerceAtLeast(0)
                            params.y = (downY + dy).roundToInt().coerceIn(0, maxY)
                            runCatching { wm.updateViewLayout(frame, params) }
                            val (cx, cy) = trashCenter() ?: (Float.NaN to Float.NaN)
                            val now = !cx.isNaN() &&
                                hypot((event.rawX - cx).toDouble(), (event.rawY - cy).toDouble()) < trashActivateRadiusPx
                            if (now != overTrash) {
                                overTrash = now
                                if (now) v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                line.animate().scaleY(if (now) 0.5f else 1f).setDuration(120).start()
                                trashView?.animate()?.scaleX(if (now) trashRest * TRASH_GROW else trashRest)
                                    ?.scaleY(if (now) trashRest * TRASH_GROW else trashRest)?.setDuration(120)?.start()
                            }
                        } else if (dragging) {
                            val y = (downY + dy).roundToInt().coerceIn(0, maxY)
                            windows.forEach { (f, _, p) ->
                                p.y = y
                                runCatching { wm.updateViewLayout(f, p) }
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (pulled) hideTrash(wm, trashParams)
                        when {
                            pulled && overTrash -> {
                                dropOnTrash()
                                stopSelf()
                            }
                            pulled -> {
                                // Back to its edge at the height it was let go, and the other side follows.
                                val y = params.y
                                ValueAnimator.ofInt(params.x, 0).apply {
                                    duration = DOCK_ANIM_MS
                                    addUpdateListener { a ->
                                        params.x = a.animatedValue as Int
                                        runCatching { wm.updateViewLayout(frame, params) }
                                    }
                                    start()
                                }
                                windows.forEach { (f, _, p) ->
                                    if (f !== frame) {
                                        p.y = y
                                        runCatching { wm.updateViewLayout(f, p) }
                                    }
                                }
                                prefs.edit().putInt(KEY_STRIP_Y, y).apply()
                            }
                            dragging -> prefs.edit().putInt(KEY_STRIP_Y, params.y).apply()
                            event.actionMasked == MotionEvent.ACTION_CANCEL -> Unit
                            else -> {
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                val waiting = pendingTap
                                if (waiting != null) {
                                    handler.removeCallbacks(waiting)
                                    pendingTap = null
                                    openStarred()
                                } else {
                                    Runnable { pendingTap = null; openList() }.also {
                                        pendingTap = it
                                        handler.postDelayed(it, doubleTapMs)
                                    }
                                }
                            }
                        }
                    }
                }
                true
            }
        }

        for ((frame, line, params) in windows) {
            if (runCatching { wm.addView(frame, params) }.isFailure) {
                stripViews.forEach { runCatching { wm.removeView(it) } }
                stripViews.clear()
                return false
            }
            stripViews += frame
            line.animate().alpha(strip.alpha).setDuration(BUBBLE_IN_MS)
        }
        bubbleView = stripViews.first()
        return true
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stripViews.forEach { v -> runCatching { windowManager?.removeView(v) } }
        stripViews.clear()
        bubbleView?.let { v -> runCatching { windowManager?.removeView(v) } }
        bubbleView = null
        trashView?.let { v -> runCatching { windowManager?.removeView(v) } }
        trashView = null
        super.onDestroy()
    }
}
