package com.noapp.container.shortcuts

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.noapp.container.MainActivity
import com.noapp.container.R
import com.noapp.container.icon.enabledLauncherComponent
import com.noapp.container.icon.iconBitmapFor
import com.noapp.container.icon.monogramBitmap
import com.noapp.container.model.AppMode
import com.noapp.container.model.ShortcutSlot
import java.util.concurrent.Executors

/** Position-based, from before every shortcut named its item; only old home-screen icons still carry it. */
const val EXTRA_SLOT_ID = "extra_slot_id"
const val EXTRA_OPEN_CONFIG = "extra_open_config"
/** A home-screen pin names its item by what it opens (ShortcutSlot.targetKey), not by position. */
const val EXTRA_PIN_TARGET = "extra_pin_target"
private const val PIN_PREFIX = "pin:"
private const val LEGACY_SLOT_PREFIX = "slot_"
private const val EXTRA_LAUNCH_TOKEN = "extra_launch_token"
private const val SHORTCUT_ICON_SIZE_PX = 108
private const val CONFIGURE_SHORTCUT_ID = "configure"

/**
 * Which item a pinned shortcut stands for, as a ShortcutSlot.targetKey, or null if none. A pin:<key>
 * id says it outright. A slot_<N> id is from versions that numbered the long-press shortcuts by
 * position, which a launcher lets you drag out to the home screen: once refreshed it carries its
 * item in [pinTarget]; until then it is the item at N, which is what it showed when last refreshed.
 */
internal fun pinnedKeyOf(id: String, pinTarget: String?, slots: List<ShortcutSlot>): String? = when {
    id.startsWith(PIN_PREFIX) -> id.removePrefix(PIN_PREFIX)
    pinTarget != null -> pinTarget
    else -> id.removePrefix(LEGACY_SLOT_PREFIX).toIntOrNull()?.let { slots.getOrNull(it)?.targetKey }
}

/** See [ShortcutSync.launchToken]. */
fun Intent.withLaunchToken(context: Context): Intent = putExtra(EXTRA_LAUNCH_TOKEN, ShortcutSync.launchToken(context))

/**
 * Publishes configured slots as dynamic App Shortcuts (long-press menu), always
 * capped at the device's actual shortcut budget regardless of how many slots
 * are configured overall.
 *
 * AppMode.DIRECT: a plain tap bypasses all UI when slot 0 is configured, so a
 * permanent "Configure" entry is reserved here as the only remaining way back
 * into Settings/Config — using up 1 of the budget. Unless [useAllSlotsInDirectMode]
 * opts out of that (Settings toggle): then the whole budget goes to real items,
 * and getting back to Settings relies on the gear shown on each dispatch
 * (see [GearOverlayService]) instead of a long-press entry.
 * AppMode.LIST: a plain tap always shows the full list (which has its own
 * "Configure" row), so no reserved entry is needed — the whole budget goes to
 * real shortcuts, taken in the user's configured order.
 * AppMode.MIX: same as LIST, except slot 0 is excluded — a plain tap already
 * launches it directly (see MainActivity.dispatchIfShortcut), so a long-press
 * shortcut for it too would just duplicate something that happens on tap anyway.
 */
object ShortcutSync {
    /**
     * A per-install secret carried by every slot intent we hand out (launcher shortcuts, the shade
     * tile). MainActivity has to stay exported for the launcher and the share sheet, so without
     * this any installed app could fire the user's slots, INTENT ones included, as Not App.
     */
    fun launchToken(context: Context): String {
        val prefs = context.getSharedPreferences("no_app_launch", Context.MODE_PRIVATE)
        return prefs.getString("token", null)
            ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("token", it).apply() }
    }

    fun isOwnLaunch(context: Context, intent: Intent): Boolean =
        intent.getStringExtra(EXTRA_LAUNCH_TOKEN) == launchToken(context)

    // One background thread, so calls still apply in order (last sync wins) while none of the
    // work — up to a dozen app-icon loads through PackageManager plus the ShortcutManager IPC —
    // lands on the main thread, where it used to be part of every cold start and every edit.
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "ShortcutSync") }

    // Shortcuts are a nice-to-have, never something allowed to take core app dispatch down
    // with it — this OS integration can fail in ways specific to a given device/launcher that
    // are impossible to fully predict, so every call is defensive, same as the rest of this
    // package (ActionDispatcher, GearOverlayService) already treats its own OS calls.
    fun sync(context: Context, mode: AppMode, slots: List<ShortcutSlot>, useAllSlotsInDirectMode: Boolean = false, mainIndex: Int = 0) {
        val appContext = context.applicationContext
        val snapshot = slots.toList()
        executor.execute {
            runCatching {
                val budget = ShortcutManagerCompat.getMaxShortcutCountPerActivity(appContext)
                    .let { if (it <= 0) 4 else it } // defensive; real launchers always report > 0
                // Without an explicit activity, several launchers silently show no shortcuts at all
                // for an app whose actual launcher icon is one of many activity-aliases rather than a
                // plain activity — see enabledLauncherComponent's doc comment.
                val component = enabledLauncherComponent(appContext)

                val shortcuts = when (mode) {
                    AppMode.DIRECT -> {
                        val mainConfigured = snapshot.getOrNull(mainIndex)?.isConfigured == true
                        val auxSlots = snapshot.filter { it.id != mainIndex && it.isConfigured }
                        buildList {
                            if (mainConfigured && !useAllSlotsInDirectMode && budget >= 1) add(configureShortcut(appContext, component))
                            addAll(auxSlots.take((budget - size).coerceAtLeast(0)).map { pinShortcutFor(appContext, it, component) })
                        }
                    }
                    AppMode.LIST -> {
                        snapshot.filter { it.isConfigured }.take(budget).map { pinShortcutFor(appContext, it, component) }
                    }
                    AppMode.MIX -> {
                        snapshot.filter { it.id != mainIndex && it.isConfigured }.take(budget).map { pinShortcutFor(appContext, it, component) }
                    }
                }
                // Full replace each time: always under budget by construction, no drift bookkeeping needed.
                // One shortcut per item: two rows opening the same thing would share an id.
                ShortcutManagerCompat.setDynamicShortcuts(appContext, shortcuts.distinctBy { it.id })
                // Home-screen icons (the list row's pin, or a long-press shortcut dragged out) aren't
                // covered by the replace above; refresh each with its own item, wherever that sits now,
                // and under its own id. An old position-numbered one is tied to its item here, once,
                // so a later reorder can no longer turn it into another item.
                val pinned = ShortcutManagerCompat.getShortcuts(appContext, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                    .mapNotNull { info ->
                        val key = pinnedKeyOf(info.id, info.intent.getStringExtra(EXTRA_PIN_TARGET), snapshot)
                        snapshot.firstOrNull { key != null && it.targetKey == key }
                            ?.let { build(appContext, it, component, info.id, Intent().putExtra(EXTRA_PIN_TARGET, key)) }
                    }
                if (pinned.isNotEmpty()) ShortcutManagerCompat.updateShortcuts(appContext, pinned)
            }
        }
    }

    private fun configureShortcut(context: Context, component: ComponentName): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(context, CONFIGURE_SHORTCUT_ID)
            .setActivity(component)
            .setShortLabel(context.getString(R.string.shortcut_configure_label))
            .setIcon(IconCompat.createWithBitmap(monogramBitmap("⚙", "#3C4043", SHORTCUT_ICON_SIZE_PX)))
            .setIntent(
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .putExtra(EXTRA_OPEN_CONFIG, true)
            )
            .build()

    /**
     * The list row's pin: its own home-screen icon for [slot]. Tied to what the item opens, not to
     * its position, so reordering the list never makes a pinned icon open a different item. Pinning
     * the same item twice is the same shortcut; the launcher decides whether to add another icon.
     * The long-press shortcuts are this same shortcut too: a launcher lets you drag one out to the
     * home screen, and while their id was the position, that icon became whatever item moved there.
     */
    fun pinShortcutFor(context: Context, slot: ShortcutSlot, component: ComponentName): ShortcutInfoCompat =
        build(context, slot, component, PIN_PREFIX + slot.targetKey, Intent().putExtra(EXTRA_PIN_TARGET, slot.targetKey))

    /** Items that have an icon of their own on the home screen right now, by targetKey. */
    fun pinnedTargets(context: Context, slots: List<ShortcutSlot>): Set<String> = runCatching {
        ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).mapNotNull { info ->
            pinnedKeyOf(info.id, info.intent.getStringExtra(EXTRA_PIN_TARGET), slots)
        }.toSet()
    }.getOrDefault(emptySet())

    private fun build(context: Context, slot: ShortcutSlot, component: ComponentName, id: String, extras: Intent): ShortcutInfoCompat {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtras(extras)
            .withLaunchToken(context)

        return ShortcutInfoCompat.Builder(context, id)
            .setActivity(component)
            .setShortLabel(slot.label.ifBlank { context.getString(R.string.common_item_n, slot.id + 1) })
            .setIcon(IconCompat.createWithBitmap(iconBitmapFor(context, slot, SHORTCUT_ICON_SIZE_PX)))
            .setIntent(intent)
            .build()
    }
}
