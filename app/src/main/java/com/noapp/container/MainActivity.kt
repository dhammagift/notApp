package com.noapp.container

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.noapp.container.data.ConfigStore
import com.noapp.container.icon.applyLauncherComponent
import com.noapp.container.model.AppConfig
import com.noapp.container.model.AppMode
import com.noapp.container.model.AppTheme
import com.noapp.container.model.ShortcutSlot
import com.noapp.container.model.SlotType
import com.noapp.container.model.mainIndex
import com.noapp.container.model.EdgeStrip
import com.noapp.container.recents.RecentApps
import com.noapp.container.shortcuts.ActionDispatcher
import com.noapp.container.shortcuts.EXTRA_OPEN_CONFIG
import com.noapp.container.shortcuts.EXTRA_PIN_TARGET
import com.noapp.container.shortcuts.EXTRA_SLOT_ID
import com.noapp.container.shortcuts.GearOverlayService
import com.noapp.container.shortcuts.QuickPickPeekOverlayService
import com.noapp.container.shortcuts.ShortcutSync
import com.noapp.container.ui.ConfigScreen
import com.noapp.container.ui.SettingsSpot
import com.noapp.container.ui.CrashReportScreen
import com.noapp.container.ui.SettingsScreen
import com.noapp.container.ui.SlotEditScreen
import com.noapp.container.ui.UiHint
import com.noapp.container.ui.theme.NoAppTheme

/**
 * No back stack, no navigation-compose: switched by a single sealed state. The
 * plain-tap LIST/share picker lives in QuickPickActivity instead, not here.
 */
private sealed class Screen {
    data object Config : Screen()
    data class EditSlot(val index: Int) : Screen()
    data class NewSlot(val type: SlotType) : Screen()
    data object Settings : Screen()
}

/**
 * Set by NotAppTileService: run this slot target, and in Mix also show the list over it. The tile
 * cannot do either itself on API 34+ (a tile starts exactly one activity, through a PendingIntent),
 * and this is already the app's own "launch something, then maybe open the list" path — see
 * dispatchIfShortcut.
 */
const val EXTRA_TILE_TARGET = "extra_tile_target"

/** Where Settings grows from when the list sheet's gear opens it (window coordinates). */
const val EXTRA_REVEAL_X = "extra_reveal_x"
const val EXTRA_REVEAL_Y = "extra_reveal_y"
const val REVEAL_MS = 420

class MainActivity : ComponentActivity() {
    // Hoisted out of setContent (rather than a plain `remember`) so onNewIntent can navigate
    // back to Config below without needing a reference into the running composition.
    private var screen: Screen by mutableStateOf(Screen.Config)
    private var hintSeq = 0
    // Bumped when the list sheet's gear brings us up: that arrival has no system window animation
    // (QuickPickActivity.openConfigure), so the content fades and settles in on its own instead.
    private var entranceSeq by mutableStateOf(0)
    private var revealFrom by mutableStateOf<Offset?>(null)
    // Hoisted like [screen] so onStart can re-read it: dragging the floating button to the trash
    // turns this off in storage while this instance sits in the background, and the next persist()
    // from here used to write the stale "on" back.
    private var showPeekBubble by mutableStateOf(false)

    private fun readReveal(intent: Intent) {
        revealFrom = if (intent.hasExtra(EXTRA_REVEAL_X)) {
            Offset(intent.getFloatExtra(EXTRA_REVEAL_X, 0f), intent.getFloatExtra(EXTRA_REVEAL_Y, 0f))
        } else null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DebugLog.log(this, TAG, "onCreate hash=${System.identityHashCode(this)} action=${intent.action} extras=${intent.extras?.keySet()}")

        val initialConfig = ConfigStore.load(this)
        if (CrashLogger.consumePendingCrash(this)) {
            // Show the log instead of the normal screen on the very next launch after a real
            // crash, so it can be copied/shared straight off the phone — see CrashLogger.
            // recreate() runs the rest of onCreate fresh once dismissed, same as any cold start.
            setContent {
                NoAppTheme(initialConfig.theme) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        CrashReportScreen(DebugLog.read(this), onDismiss = { recreate() })
                    }
                }
            }
            return
        }

        // savedInstanceState != null: the same Activity is being recreated — a turn of the screen,
        // a foldable opened or closed (Razr), a theme or language change. getIntent() is still the
        // original launcher tap, and running it again would dispatch it a second time: the list was
        // swapped for the quick sheet (List/Mix) or the main app (Direct) mid-use, or an icon change
        // tore the task down. Only a real launch dispatches.
        if (savedInstanceState == null) {
            if (reconcileLauncherIconOrRestart(intent, initialConfig)) return
            if (dispatchIfShortcut(intent, initialConfig)) {
                DebugLog.log(this, TAG, "dispatchIfShortcut handled it, finishing")
                return
            }
        }

        // Self-heals installs whose shortcuts were published before ShortcutSync started
        // pinning them to the enabled alias explicitly (see its own doc comment) — those
        // never show up in the long-press menu at all until re-synced, and nothing else in
        // this app calls sync() except an actual edit. Runs on ShortcutSync's own thread, so
        // it costs the launch nothing.
        ShortcutSync.sync(this, initialConfig.mode, initialConfig.slots, initialConfig.useAllSlotsInDirectMode, initialConfig.slots.mainIndex(initialConfig.mainSlot))
        DebugLog.log(this, TAG, "showing Config screen")
        showPeekBubble = initialConfig.showPeekBubble
        // Recreated (a turn, a fold, a theme change): back on the screen that was up, not the list.
        savedInstanceState?.getString(KEY_SCREEN)?.let { screen = decodeScreen(it, initialConfig.slots.size) }
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_OPEN_CONFIG, false)) {
            readReveal(intent)
            entranceSeq = 1
        }

        setContent {
            var mode by remember { mutableStateOf(initialConfig.mode) }
            val slots = remember { mutableStateListOf(*initialConfig.slots.toTypedArray()) }
            var useAllSlotsInDirectMode by remember { mutableStateOf(initialConfig.useAllSlotsInDirectMode) }
            var iconVariant by remember { mutableStateOf(initialConfig.iconVariant) }
            var peekBubbleReturns by remember { mutableStateOf(initialConfig.peekBubbleReturns) }
            var peekBubbleSize by remember { mutableStateOf(initialConfig.peekBubbleSize) }
            var peekBubbleAlpha by remember { mutableStateOf(initialConfig.peekBubbleAlpha) }
            var peekBubbleDockPeek by remember { mutableStateOf(initialConfig.peekBubbleDockPeek) }
            var showRecentApps by remember { mutableStateOf(initialConfig.showRecentApps) }
            var theme by remember { mutableStateOf(initialConfig.theme) }
            // Which slot the Quick Settings tile runs (AppConfig.tileSlot, set from a row's rocket
            // marker in the list), or TILE_NONE for "the same thing the launcher icon does". Read
            // straight from config by the tile service, which is a separate component with no access
            // to this state.
            var tileSlot by remember { mutableStateOf(initialConfig.tileSlot) }
            // Which row the star marks (AppConfig.mainSlot): what a plain tap opens in Direct and Mix.
            var mainSlot by remember { mutableStateOf(initialConfig.mainSlot) }
            var edgeStrip by remember { mutableStateOf(initialConfig.edgeStrip) }
            // The one pending Snackbar message, if any — shown by whichever screen is up on its
            // own Scaffold's SnackbarHost (already positioned above its FAB and the system bars),
            // and cleared through onHintShown the moment that screen picks it up. See UiHint.
            var hint by remember { mutableStateOf<UiHint?>(null) }

            fun showHint(text: String) {
                hint = UiHint(++hintSeq, text)
            }

            // Everything here takes effect immediately and completely: the mode, the toggles and
            // the slots are all just config that the next launcher tap reads back. The one thing
            // deliberately NOT done here is touching the launcher alias for an icon change — see
            // reconcileLauncherIconOrRestart for why that can only ever happen on a fresh launch.
            fun persist() {
                val config = AppConfig(mode, slots.toList(), useAllSlotsInDirectMode, iconVariant, showPeekBubble, peekBubbleReturns, peekBubbleSize, peekBubbleAlpha, peekBubbleDockPeek, showRecentApps, theme, tileSlot, mainSlot, edgeStrip)
                ConfigStore.save(this, config)
                ShortcutSync.sync(this, mode, slots.toList(), useAllSlotsInDirectMode, slots.mainIndex(mainSlot))
                DebugLog.log(this, TAG, "persist: done mode=$mode variant=$iconVariant")
            }

            NoAppTheme(theme) {
                // The window itself is translucent (see Theme.NoApp.Main in themes.xml) — this is
                // what makes these screens opaque.
                val entrance = remember { Animatable(if (entranceSeq > 0) 0f else 1f) }
                LaunchedEffect(entranceSeq) {
                    if (entranceSeq > 0) {
                        entrance.snapTo(0f)
                        entrance.animateTo(1f, tween(if (revealFrom != null) REVEAL_MS else ENTRANCE_MS, easing = FastOutSlowInEasing))
                    }
                }
                // From the sheet's gear: a circle grows out of the gear until it covers the screen,
                // the sheet still visible around it. Otherwise a plain fade and settle.
                val origin = revealFrom
                Surface(
                    Modifier.fillMaxSize().graphicsLayer {
                        if (origin != null && entrance.value < 1f) {
                            // Built here, per frame: a shape that read the progress itself would
                            // not be re-asked for its outline as the progress changes.
                            val far = maxOf(origin.getDistance(), (origin - Offset(size.width, 0f)).getDistance(),
                                (origin - Offset(0f, size.height)).getDistance(), (origin - Offset(size.width, size.height)).getDistance())
                            val radius = far * entrance.value
                            clip = true
                            shape = GenericShape { _, _ -> addOval(Rect(origin, radius)) }
                        } else {
                            alpha = entrance.value
                            val scale = 0.96f + 0.04f * entrance.value
                            scaleX = scale
                            scaleY = scale
                        }
                    },
                    color = MaterialTheme.colorScheme.background
                ) {
                    NoAppRoot(
                        mode = mode,
                        slots = slots,
                        useAllSlotsInDirectMode = useAllSlotsInDirectMode,
                        iconVariant = iconVariant,
                        showPeekBubble = showPeekBubble,
                        peekBubbleReturns = peekBubbleReturns,
                        peekBubbleSize = peekBubbleSize,
                        peekBubbleAlpha = peekBubbleAlpha,
                        peekBubbleDockPeek = peekBubbleDockPeek,
                        showRecentApps = showRecentApps,
                        theme = theme,
                        tileSlot = tileSlot,
                        mainSlot = mainSlot,
                        edgeStrip = edgeStrip,
                        screen = screen,
                        hint = hint,
                        onHintShown = { shown -> if (hint?.id == shown.id) hint = null },
                        onScreenChange = { screen = it },
                        onSlotsChanged = { updated ->
                            slots.clear()
                            slots.addAll(updated)
                            // The starred item is gone (deleted or retargeted): the star falls to the first
                            // row for good, instead of jumping back if that app is added again later.
                            if (mainSlot.isNotEmpty() && updated.none { it.targetKey == mainSlot }) mainSlot = ""
                            persist()
                        },
                        onModeChanged = { newMode ->
                            mode = newMode
                            persist()
                            showHint(modeHintText(newMode))
                        },
                        onUseAllSlotsInDirectModeChanged = { value ->
                            useAllSlotsInDirectMode = value
                            persist()
                        },
                        onIconVariantChanged = { value ->
                            iconVariant = value
                            persist()
                            showHint(getString(R.string.icon_hint_message))
                        },
                        onShowPeekBubbleChanged = { value ->
                            showPeekBubble = value
                            persist()
                        },
                        onPeekBubbleReturnsChanged = { value ->
                            peekBubbleReturns = value
                            persist()
                        },
                        onPeekBubbleSizeChanged = { value ->
                            peekBubbleSize = value
                            persist()
                        },
                        onPeekBubbleAlphaChanged = { value ->
                            peekBubbleAlpha = value
                            persist()
                        },
                        onPeekBubbleDockPeekChanged = { value ->
                            peekBubbleDockPeek = value
                            persist()
                        },
                        onShowRecentAppsChanged = { value ->
                            showRecentApps = value
                            persist()
                        },
                        onThemeChanged = { value ->
                            theme = value
                            persist()
                        },
                        onTileSlotChanged = { value ->
                            tileSlot = value
                            persist()
                        },
                        onMainSlotChanged = { value ->
                            mainSlot = value
                            persist()
                        },
                        onEdgeStripChanged = { value ->
                            edgeStrip = value
                            persist()
                        },
                        onConfigImported = { imported ->
                            val iconChanged = imported.iconVariant != iconVariant
                            mode = imported.mode
                            slots.clear()
                            slots.addAll(imported.slots)
                            // A backed-up config claiming one of these permission-gated features was
                            // on doesn't mean the permission is actually granted on THIS device/install
                            // — the normal toggle flow always checks before flipping to on, and
                            // importing shouldn't be a way around that (a switch showing "on" with no
                            // real permission behind it is exactly the confusing state that flow
                            // prevents).
                            useAllSlotsInDirectMode = imported.useAllSlotsInDirectMode && Settings.canDrawOverlays(this)
                            iconVariant = imported.iconVariant
                            showPeekBubble = imported.showPeekBubble && Settings.canDrawOverlays(this)
                            peekBubbleReturns = imported.peekBubbleReturns
                            peekBubbleSize = imported.peekBubbleSize
                            peekBubbleAlpha = imported.peekBubbleAlpha
                            peekBubbleDockPeek = imported.peekBubbleDockPeek
                            showRecentApps = imported.showRecentApps && RecentApps.hasUsageAccess(this)
                            theme = imported.theme
                            // Not permission-gated, so it comes straight from the backup: the tile
                            // assignment travels with the config that describes the slots it points
                            // at.
                            tileSlot = imported.tileSlot
                            mainSlot = imported.mainSlot
                            edgeStrip = imported.edgeStrip
                            persist()
                            if (iconChanged) showHint(getString(R.string.icon_hint_message))
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DebugLog.log(this, TAG, "onNewIntent hash=${System.identityHashCode(this)} action=${intent.action} extras=${intent.extras?.keySet()}")
        val config = ConfigStore.load(this)
        // Same as on a fresh launch: an icon changed in this very instance (Settings is still
        // open, user went Home, tapped the launcher icon again) gets applied now rather than
        // one launch later — with the same clean-task restart, since this task's root intent
        // still names the alias about to be switched off.
        if (reconcileLauncherIconOrRestart(intent, config)) return
        if (intent.getBooleanExtra(EXTRA_OPEN_CONFIG, false)) {
            // QuickPickActivity redirects here with this extra when there's nothing configured
            // yet to show — e.g. this instance was already running in the background on some
            // other screen. Navigate to Config so the user actually lands somewhere they can
            // add a shortcut, instead of just resurfacing whatever screen was left open.
            screen = Screen.Config
            readReveal(intent)
            entranceSeq++
        } else {
            dispatchIfShortcut(intent, config)
            // A repeat share/tap while the UI is already open is rare enough to just leave the
            // current screen as-is rather than re-plumb intent state into the composition.
        }
    }

    /**
     * Makes the launcher icon match [config]'s icon variant. This is the ONLY place the launcher
     * aliases are ever touched, and it's done before anything is shown — because Android tears
     * down any task whose root intent names an alias whose enabled state just changed, about a
     * second after the change and regardless of DONT_KILL_APP (see applyLauncherComponent's doc
     * comment; confirmed on-device). A launcher tap always arrives through the currently enabled
     * alias, so if this changed anything, that alias IS this task's root: immediately relaunch
     * into a task rooted at MainActivity's own class instead, and finish this one. FLAG_ACTIVITY_
     * CLEAR_TASK re-roots the task, so by the time the batched broadcast lands, nothing left
     * references the old alias. Keeps the original intent's action/extras so a shortcut/share
     * tap still gets dispatched correctly on the next pass — but forces the component to
     * MainActivity's own class rather than copying intent's as-is: when launched through an
     * activity-alias, Intent.getComponent() names that ALIAS, and an explicit Intent to a just-
     * disabled component throws ActivityNotFoundException. Nearly always a no-op: it only ever
     * changes anything on the first launch after Settings > App icon was changed.
     *
     * Returns true if it restarted (caller must return without doing anything else).
     */
    private fun reconcileLauncherIconOrRestart(intent: Intent, config: AppConfig): Boolean {
        val changed = applyLauncherComponent(this, config.iconVariant)
        DebugLog.log(this, TAG, "reconcile launcher icon variant=${config.iconVariant} changed=$changed")
        if (!changed) return false
        // The long-press shortcuts are pinned to the enabled alias (see ShortcutSync) — re-pin
        // them to the new one now, even if the relaunch below goes straight to a dispatch and
        // never reaches the Config screen's own sync.
        ShortcutSync.sync(this, config.mode, config.slots, config.useAllSlotsInDirectMode, config.slots.mainIndex(config.mainSlot))
        DebugLog.log(this, TAG, "launcher alias changed, restarting into a clean task")
        startActivity(
            Intent(intent)
                .setClass(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
        return true
    }

    private fun modeHintText(mode: AppMode): String = getString(
        when (mode) {
            AppMode.LIST -> R.string.restart_hint_message_list
            AppMode.DIRECT -> R.string.restart_hint_message_direct
            AppMode.MIX -> R.string.restart_hint_message_mix
        }
    )

    /**
     * Returns true (and finishes the activity) if [intent] should be handled without ever
     * showing MainActivity's own UI: an explicit shortcut tap or a plain DIRECT/MIX-mode tap
     * dispatch straight to slot 0 (always instant — a tappable Configure gear also flashes on
     * top via [GearOverlayService], DIRECT only); MIX additionally opens the same
     * [QuickPickActivity] sheet LIST uses, on top of whatever slot 0 just launched; a plain
     * LIST-mode tap, a MIX tap with slot 0 unconfigured, or an incoming share also opens that
     * translucent sheet so it overlays whatever was on screen. This Activity is translucent
     * and has no starting window (see themes.xml), so none of these ever flash anything of
     * their own.
     */
    private fun dispatchIfShortcut(intent: Intent, config: AppConfig): Boolean {
        if (intent.getBooleanExtra(EXTRA_OPEN_CONFIG, false)) return false // Configure entry: show UI instead

        // Slot and tile extras are honoured only from intents we handed out ourselves. Anything else
        // carrying them is another app, or a shortcut from before the token: re-publish ours (which
        // repairs the latter) and treat it as a plain tap.
        val ownLaunch = ShortcutSync.isOwnLaunch(this, intent)
        if (!ownLaunch && (intent.hasExtra(EXTRA_TILE_TARGET) || intent.hasExtra(EXTRA_SLOT_ID) || intent.hasExtra(EXTRA_PIN_TARGET))) {
            ShortcutSync.sync(this, config.mode, config.slots, config.useAllSlotsInDirectMode, config.slots.mainIndex(config.mainSlot))
        }

        // The shade tile asked for one specific slot. Mix means what it means everywhere else in the
        // app: the slot runs AND the list comes up over it, with that item left out (the sheet is told
        // what was launched). In List and Direct the slot simply runs — there the list is either
        // already the app's own screen or not part of a plain launch at all.
        // A stale assignment (the slot was edited away) falls through to the ordinary tap handling
        // below, i.e. the tile behaves like the launcher icon again.
        val tileTarget = if (ownLaunch) intent.getStringExtra(EXTRA_TILE_TARGET) else null
        if (tileTarget != null) {
            val slot = config.slots.firstOrNull { it.targetKey == tileTarget }
            if (slot != null) {
                ActionDispatcher.execute(this, slot)
                if (config.mode == AppMode.MIX) {
                    startActivity(
                        Intent(this, QuickPickActivity::class.java)
                            .putExtra(EXTRA_LAUNCHED_TARGET, tileTarget)
                    )
                }
                finishWithoutTransition()
                return true
            }
        }

        // A home-screen pin: the item it was made for, wherever it sits in the list now. One that was
        // removed since falls through to an ordinary tap.
        val pinTarget = if (ownLaunch) intent.getStringExtra(EXTRA_PIN_TARGET) else null
        config.slots.firstOrNull { pinTarget != null && it.targetKey == pinTarget }?.let {
            ActionDispatcher.execute(this, it)
            finishWithoutTransition()
            return true
        }

        // A home-screen icon from before shortcuts were named by their item, not refreshed since:
        // still by position, which is what it shows until then. The sync ties it to that item.
        val explicitId = if (ownLaunch) intent.getIntExtra(EXTRA_SLOT_ID, -1) else -1
        if (explicitId >= 0) {
            ShortcutSync.sync(this, config.mode, config.slots, config.useAllSlotsInDirectMode, config.slots.mainIndex(config.mainSlot))
            config.slots.getOrNull(explicitId)?.let { ActionDispatcher.execute(this, it) }
            finishWithoutTransition()
            return true
        }

        val isPlainTap = isPlainLauncherTap(intent)
        val isPlainMainTap = (config.mode == AppMode.DIRECT || config.mode == AppMode.MIX) &&
            isPlainTap &&
            config.slots.getOrNull(config.slots.mainIndex(config.mainSlot))?.isConfigured == true
        if (isPlainMainTap) {
            val primary = config.slots.getOrNull(config.slots.mainIndex(config.mainSlot))
            primary?.let { ActionDispatcher.execute(this, it) }
            when (config.mode) {
                // Always shown for Direct, not just when useAllSlotsInDirectMode frees up the
                // long-press Configure entry — having it appear in some cases but not others was
                // confusing. Whether Configure also has its own long-press entry is still purely
                // the toggle's call (see ShortcutSync); this is just an always-available second path.
                // The floating button or strip, when it is on, stays up as a way back to the starred item.
                AppMode.DIRECT -> if (Settings.canDrawOverlays(this)) {
                    startService(Intent(this, GearOverlayService::class.java))
                    if (config.showPeekBubble) startService(Intent(this, QuickPickPeekOverlayService::class.java))
                }
                // The sheet is told which item was just launched, so it can leave exactly that one
                // out of the list instead of guessing which app is on screen (EXTRA_LAUNCHED_TARGET).
                AppMode.MIX -> startActivity(
                    Intent(this, QuickPickActivity::class.java)
                        .putExtra(EXTRA_LAUNCHED_TARGET, primary?.targetKey)
                )
                AppMode.LIST -> Unit
            }
            finishWithoutTransition()
            return true
        }

        val sharedText = if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)
        } else null
        if (config.slots.any { it.isConfigured } && (isPlainTap || sharedText != null)) {
            startActivity(Intent(this, QuickPickActivity::class.java).putExtra(EXTRA_SHARED_TEXT, sharedText))
            finishWithoutTransition()
            return true
        }
        return false
    }

    /**
     * MainActivity only has two real entry points — a launcher tap and an ACTION_SEND share —
     * plus internal shortcut/configure Intents already handled above. "Not a share" is a more
     * robust plain-tap signal than requiring an exact ACTION_MAIN/CATEGORY_LAUNCHER match, since
     * some OEM launchers don't deliver that combo exactly.
     */
    private fun isPlainLauncherTap(intent: Intent): Boolean =
        intent.action != Intent.ACTION_SEND

    /** Every dispatchIfShortcut finish() follows this: nothing of ours was ever meant to be seen. */
    @Suppress("DEPRECATION")
    private fun finishWithoutTransition() {
        finish()
        overridePendingTransition(0, 0)
    }

    // These three, logged with the activity's identity hash, are what actually shows whether the
    // system is tearing this instance down on its own (no matching user-initiated onNewIntent/
    // back-press before them) — the smoking gun for "closes itself, no crash" if that's really an
    // OS-level task teardown rather than a JVM exception.
    override fun onPause() {
        super.onPause()
        DebugLog.log(this, TAG, "onPause hash=${System.identityHashCode(this)}")
    }

    override fun onStart() {
        super.onStart()
        // Back in front (Recents, the launcher icon while Config was still open): the bubble is
        // the "Not App is in the background" handle, so it goes away while we're on screen.
        stopService(Intent(this, QuickPickPeekOverlayService::class.java))
        showPeekBubble = ConfigStore.load(this).showPeekBubble
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SCREEN, encodeScreen(screen))
    }

    override fun onStop() {
        super.onStop()
        DebugLog.log(this, TAG, "onStop hash=${System.identityHashCode(this)} isFinishing=$isFinishing")
        // Leaving the app from Config/Settings by any route that doesn't close it (Home, Recents,
        // another app, a system Settings page we opened) leaves the floating button behind in
        // any mode, same as leaving the list sheet does — the list should be one tap away no
        // matter how the app lost the foreground. Not when finishing: a MIX dispatch finishes
        // this Activity right after starting the sheet, which manages the bubble itself.
        if (isFinishing || isChangingConfigurations) return
        val config = ConfigStore.load(this)
        if (config.showPeekBubble && Settings.canDrawOverlays(this)) {
            startService(Intent(this, QuickPickPeekOverlayService::class.java))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        DebugLog.log(this, TAG, "onDestroy hash=${System.identityHashCode(this)} isFinishing=$isFinishing")
    }

    private companion object {
        const val TAG = "MainActivity"
        const val ENTRANCE_MS = 260
        const val KEY_SCREEN = "screen"
    }
}

private fun encodeScreen(screen: Screen): String = when (screen) {
    Screen.Config -> "config"
    Screen.Settings -> "settings"
    is Screen.EditSlot -> "edit:${screen.index}"
    is Screen.NewSlot -> "new:${screen.type.name}"
}

/** Anything unknown or no longer valid (an index past the list) is the list itself. */
private fun decodeScreen(value: String, slotCount: Int): Screen = when {
    value == "settings" -> Screen.Settings
    value.startsWith("edit:") -> value.removePrefix("edit:").toIntOrNull()?.takeIf { it in 0 until slotCount }
        ?.let { Screen.EditSlot(it) } ?: Screen.Config
    value.startsWith("new:") -> runCatching { Screen.NewSlot(SlotType.valueOf(value.removePrefix("new:"))) }.getOrDefault(Screen.Config)
    else -> Screen.Config
}

@androidx.compose.runtime.Composable
private fun NoAppRoot(
    mode: AppMode,
    slots: androidx.compose.runtime.snapshots.SnapshotStateList<ShortcutSlot>,
    useAllSlotsInDirectMode: Boolean,
    iconVariant: String,
    showPeekBubble: Boolean,
    peekBubbleReturns: Boolean,
    peekBubbleSize: Float,
    peekBubbleAlpha: Float,
    peekBubbleDockPeek: Float,
    showRecentApps: Boolean,
    theme: AppTheme,
    tileSlot: String,
    mainSlot: String,
    edgeStrip: EdgeStrip,
    screen: Screen,
    hint: UiHint?,
    onHintShown: (UiHint) -> Unit,
    onScreenChange: (Screen) -> Unit,
    onSlotsChanged: (List<ShortcutSlot>) -> Unit,
    onModeChanged: (AppMode) -> Unit,
    onUseAllSlotsInDirectModeChanged: (Boolean) -> Unit,
    onIconVariantChanged: (String) -> Unit,
    onShowPeekBubbleChanged: (Boolean) -> Unit,
    onPeekBubbleReturnsChanged: (Boolean) -> Unit,
    onPeekBubbleSizeChanged: (Float) -> Unit,
    onPeekBubbleAlphaChanged: (Float) -> Unit,
    onPeekBubbleDockPeekChanged: (Float) -> Unit,
    onShowRecentAppsChanged: (Boolean) -> Unit,
    onThemeChanged: (AppTheme) -> Unit,
    onTileSlotChanged: (String) -> Unit,
    onMainSlotChanged: (String) -> Unit,
    onEdgeStripChanged: (EdgeStrip) -> Unit,
    onConfigImported: (AppConfig) -> Unit
) {
    if (screen !is Screen.Config) {
        BackHandler { onScreenChange(Screen.Config) }
    }

    // Which Settings row to scroll to and flash, set when something else sends the user here.
    var settingsSpotlight by remember { mutableStateOf<SettingsSpot?>(null) }
    // True when the user arrived in Settings from the picker's demo: Back then has to land back in
    // that demo rather than on the item list, because that is where they were.
    var pickerAfterSettings by remember { mutableStateOf(false) }

    // The screen shown before this one, for ConfigScreen's gear. A plain holder, not state: it only
    // follows [screen], so it never needs to trigger a recomposition of its own.
    val history = remember { object { var shown: Screen = screen; var from: Screen? = null } }
    if (history.shown != screen) {
        history.from = history.shown
        history.shown = screen
    }

    AnimatedContent(
        targetState = screen,
        // Per kind of screen: editing another slot is not a new screen to animate into.
        contentKey = { it::class },
        transitionSpec = {
            // Config <-> Settings only cross-fade, so the gear/share button stays put while it turns
            // into the other one. The editor slides, from the right in and back out to it.
            val settings = initialState is Screen.Settings || targetState is Screen.Settings
            val dir = if (targetState is Screen.Config) -1 else 1
            if (settings) {
                // Going in, Settings grows out of the screen it replaces; coming back, Config does. The
                // top-right button stays where it is, so the gear can turn into share as it goes.
                val enter = fadeIn(tween(SCREEN_FADE_IN_MS, delayMillis = SCREEN_FADE_OUT_MS / 2)) +
                    scaleIn(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), initialScale = if (dir > 0) 0.9f else 1.06f)
                val exit = fadeOut(tween(SCREEN_FADE_OUT_MS)) +
                    scaleOut(tween(SCREEN_FADE_OUT_MS), targetScale = if (dir > 0) 1.06f else 0.9f)
                enter togetherWith exit
            } else {
                (fadeIn(tween(SCREEN_FADE_IN_MS)) + slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { dir * it / 4 }) togetherWith
                    (fadeOut(tween(SCREEN_FADE_OUT_MS)) + slideOutHorizontally(tween(SCREEN_SLIDE_MS)) { -dir * it / 6 })
            }
        },
        label = "screen"
    ) { screen ->
    when (screen) {
        is Screen.Config -> ConfigScreen(
            mode = mode,
            slots = slots,
            showPeekBubble = showPeekBubble,
            showRecentApps = showRecentApps,
            useAllSlotsInDirectMode = useAllSlotsInDirectMode,
            peekBubbleSize = peekBubbleSize,
            peekBubbleAlpha = peekBubbleAlpha,
            peekBubbleDockPeek = peekBubbleDockPeek,
            peekBubbleReturns = peekBubbleReturns,
            edgeStrip = edgeStrip,
            openPickerOnStart = pickerAfterSettings,
            backFromSettings = history.from is Screen.Settings,
            onPickerOpened = { pickerAfterSettings = false },
            hint = hint,
            onHintShown = onHintShown,
            onEditSlot = { index -> onScreenChange(Screen.EditSlot(index)) },
            onAddSlot = { type -> onScreenChange(Screen.NewSlot(type)) },
            onOpenSettings = { spot ->
                settingsSpotlight = spot
                pickerAfterSettings = false
                onScreenChange(Screen.Settings)
            },
            // Anything the picker's demo leads to comes back to the picker, whatever the way in was:
            // a greyed-out hint, a gear, or the Configure entry in the long-press menu.
            onOpenSettingsFromDemo = { spot ->
                settingsSpotlight = spot
                pickerAfterSettings = true
                onScreenChange(Screen.Settings)
            },
            onModeChanged = onModeChanged,
            onSlotsChanged = onSlotsChanged,
            tileSlot = tileSlot,
            onTileSlotChanged = onTileSlotChanged,
            mainSlot = mainSlot,
            onMainSlotChanged = onMainSlotChanged
        )

        is Screen.EditSlot -> SlotEditScreen(
            mode = mode,
            slot = slots[screen.index],
            onSave = { updated ->
                val next = slots.toMutableList().also { it[screen.index] = updated }
                onSlotsChanged(next)
                onScreenChange(Screen.Config)
            },
            onCancel = { onScreenChange(Screen.Config) },
            mainIndex = slots.mainIndex(mainSlot)
        )

        is Screen.NewSlot -> {
            // Fills the first vacant gap (e.g. left by Fill or a swipe-delete) before
            // appending a new row, same as Fill's own fill-in-place-first behavior.
            val targetIndex = slots.indexOfFirst { it.isVacant }.let { if (it < 0) slots.size else it }
            SlotEditScreen(
                mode = mode,
                slot = ShortcutSlot(id = targetIndex, type = screen.type),
                onSave = { created ->
                    val next = if (targetIndex < slots.size) {
                        slots.toMutableList().also { it[targetIndex] = created }
                    } else {
                        slots + created
                    }
                    onSlotsChanged(next)
                    onScreenChange(Screen.Config)
                },
                onCancel = { onScreenChange(Screen.Config) },
                isNew = true
            )
        }

        is Screen.Settings -> SettingsScreen(
            // Named: positional, tileSlot was silently left out, and the backup lost the tile's item.
            config = AppConfig(
                mode = mode, slots = slots.toList(), useAllSlotsInDirectMode = useAllSlotsInDirectMode, iconVariant = iconVariant,
                showPeekBubble = showPeekBubble, peekBubbleReturns = peekBubbleReturns, peekBubbleSize = peekBubbleSize,
                peekBubbleAlpha = peekBubbleAlpha, peekBubbleDockPeek = peekBubbleDockPeek, showRecentApps = showRecentApps,
                theme = theme, tileSlot = tileSlot, mainSlot = mainSlot, edgeStrip = edgeStrip
            ),
            spotlight = settingsSpotlight,
            onSpotlightShown = { settingsSpotlight = null },
            hint = hint,
            onHintShown = onHintShown,
            onImportConfig = onConfigImported,
            onUseAllSlotsInDirectModeChanged = onUseAllSlotsInDirectModeChanged,
            onIconVariantChanged = onIconVariantChanged,
            onShowPeekBubbleChanged = onShowPeekBubbleChanged,
            onPeekBubbleReturnsChanged = onPeekBubbleReturnsChanged,
            onPeekBubbleSizeChanged = onPeekBubbleSizeChanged,
            onPeekBubbleAlphaChanged = onPeekBubbleAlphaChanged,
            onPeekBubbleDockPeekChanged = onPeekBubbleDockPeekChanged,
            onShowRecentAppsChanged = onShowRecentAppsChanged,
            onThemeChanged = onThemeChanged,
            onBack = { onScreenChange(Screen.Config) },
            onEdgeStripChanged = onEdgeStripChanged
        )
    }
    }
}

private const val SCREEN_FADE_IN_MS = 240
private const val SCREEN_FADE_OUT_MS = 160
private const val SCREEN_SLIDE_MS = 300
