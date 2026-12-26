package com.noapp.container.ui

import android.view.HapticFeedbackConstants
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import kotlinx.coroutines.delay
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.noapp.container.DebugLog
import com.noapp.container.BuildConfig
import com.noapp.container.R
import com.noapp.container.data.ConfigStore
import com.noapp.container.icon.DownsampledImage
import com.noapp.container.icon.ICON_VARIANTS
import com.noapp.container.icon.IconVariant
import com.noapp.container.data.ReviewStore
import com.noapp.container.model.AppConfig
import com.noapp.container.model.AppTheme
import com.noapp.container.model.EdgeStrip
import com.noapp.container.recents.RecentApps

/** An import that is not a Not App config at all, told apart from a file that could not be read. */
private class NotAConfigFile : Exception()

private const val GITHUB_URL = "https://github.com/dhammagift/notApp"
private const val GITHUB_RELEASES_URL = "$GITHUB_URL/releases/latest"

// TODO: replace with a real hosted privacy policy page before publishing to the Play Store
private const val PRIVACY_POLICY_URL = "https://github.com/dhammagift/notApp/blob/main/PRIVACY.md"

// A phone without a browser (or a ROM without the per-app language screen) has nothing to
// handle these intents; startActivity would throw and take Settings down with it.
private fun openLink(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.toast_no_app_for_link), Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun IconVariant.displayName(): String = when (id) {
    "default" -> stringResource(R.string.icon_variant_default)
    "material" -> stringResource(R.string.icon_variant_material)
    "bolt" -> stringResource(R.string.icon_variant_bolt)
    "boost" -> stringResource(R.string.icon_variant_boost)
    "electric" -> stringResource(R.string.icon_variant_electric)
    "flash" -> stringResource(R.string.icon_variant_flash)
    "sankha_flat" -> stringResource(R.string.icon_variant_sankha_flat)
    "sankha_3d" -> stringResource(R.string.icon_variant_sankha_3d)
    else -> id
}

/**
 * The wash a spotlighted row wears while it is being pointed at, then fades out. It has to come from
 * the row's own container colour: a background applied underneath a ListItem is painted over by the
 * item, which is why the first version of this highlighted nothing at all.
 */
@Composable
private fun spotlightFlash(alpha: Float): Color =
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = alpha)

private const val SPOTLIGHT_IN_MS = 380
private const val SPOTLIGHT_OUT_MS = 520
private const val SPOTLIGHT_TOP_MARGIN_PX = 220

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    config: AppConfig,
    // A row to scroll to and flash, when something else sent the user here (the mode picker's demo).
    spotlight: SettingsSpot?,
    onSpotlightShown: () -> Unit,
    hint: UiHint?,
    onHintShown: (UiHint) -> Unit,
    onImportConfig: (AppConfig) -> Unit,
    onUseAllSlotsInDirectModeChanged: (Boolean) -> Unit,
    onIconVariantChanged: (String) -> Unit,
    onShowPeekBubbleChanged: (Boolean) -> Unit,
    onPeekBubbleReturnsChanged: (Boolean) -> Unit,
    onPeekBubbleSizeChanged: (Float) -> Unit,
    onPeekBubbleAlphaChanged: (Float) -> Unit,
    onPeekBubbleDockPeekChanged: (Float) -> Unit,
    onShowRecentAppsChanged: (Boolean) -> Unit,
    onThemeChanged: (AppTheme) -> Unit,
    onBack: () -> Unit,
    onEdgeStripChanged: (EdgeStrip) -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollState = rememberScrollState()
    // Where the two rows worth pointing at sit, so the screen can scroll to one of them.
    var recentAppsY by remember { mutableIntStateOf(0) }
    var floatingButtonY by remember { mutableIntStateOf(0) }
    var useAllSlotsY by remember { mutableIntStateOf(0) }
    val flash = remember { Animatable(0f) }

    // Wait a frame: the offsets above are only known after the first layout pass, and the screen is
    // built from scratch on the way in.
    LaunchedEffect(spotlight) {
        val spot = spotlight ?: return@LaunchedEffect
        delay(120)
        val rowY = when (spot) {
            SettingsSpot.RECENT_APPS -> recentAppsY
            SettingsSpot.FLOATING_BUTTON -> floatingButtonY
            SettingsSpot.USE_ALL_SLOTS -> useAllSlotsY
        }
        scrollState.animateScrollTo((rowY - SPOTLIGHT_TOP_MARGIN_PX).coerceAtLeast(0))
        // Two soft breaths rather than one steady wash: a row that stays tinted reads as a permanently
        // selected item, which is not what this is. Eased both ways, so it glows rather than blinks.
        repeat(2) {
            flash.animateTo(1f, tween(SPOTLIGHT_IN_MS, easing = FastOutSlowInEasing))
            flash.animateTo(0f, tween(SPOTLIGHT_OUT_MS, easing = FastOutSlowInEasing))
        }
        onSpotlightShown()
    }

    // See ConfigScreen's own copy of this, and UiHint: consumed only after it's been shown.
    LaunchedEffect(hint?.id) {
        val pending = hint ?: return@LaunchedEffect
        try {
            snackbarHostState.showSnackbar(pending.text)
        } finally {
            onHintShown(pending)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(ConfigStore.toJson(config).toByteArray()) }
        }.onSuccess {
            Toast.makeText(context, context.getString(R.string.toast_exported), Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, context.getString(R.string.toast_export_failed, it.message), Toast.LENGTH_SHORT).show()
        }
    }

    var showOverlayExplainer by remember { mutableStateOf(false) }
    var showPeekOverlayExplainer by remember { mutableStateOf(false) }
    var showUsageAccessExplainer by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Empty file")
        }.mapCatching { json ->
            // Not a Not App config (no "slots", broken JSON): refused, and the current list stays.
            runCatching { ConfigStore.parse(json) }
                .getOrElse { throw NotAConfigFile() }
        }.onSuccess { imported ->
            onImportConfig(imported)
            Toast.makeText(context, context.getString(R.string.toast_imported), Toast.LENGTH_SHORT).show()
            // A backed-up config asking for one of these needs the same permission check the
            // normal toggle-on path does — the config itself already stays off without it (see
            // MainActivity's onConfigImported), so this is just about actually asking, not
            // leaving the user to wonder why the switch didn't move.
            if (imported.useAllSlotsInDirectMode && !AndroidSettings.canDrawOverlays(context)) showOverlayExplainer = true
            if (imported.showPeekBubble && !AndroidSettings.canDrawOverlays(context)) showPeekOverlayExplainer = true
            if (imported.showRecentApps && !RecentApps.hasUsageAccess(context)) showUsageAccessExplainer = true
        }.onFailure {
            val text = if (it is NotAConfigFile) context.getString(R.string.toast_import_not_config)
            else context.getString(R.string.toast_import_failed, it.message)
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    val overlaySettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (AndroidSettings.canDrawOverlays(context)) {
            onUseAllSlotsInDirectModeChanged(true)
        }
        // Declined: leave the option off, config was never actually flipped.
    }

    val peekOverlaySettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (AndroidSettings.canDrawOverlays(context)) {
            onShowPeekBubbleChanged(true)
        }
        // Declined: leave the option off, config was never actually flipped.
    }

    val usageAccessSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (RecentApps.hasUsageAccess(context)) {
            onShowRecentAppsChanged(true)
        }
        // Declined (or the user just didn't find/enable it): leave the option off.
    }

    Scaffold(
        // See ConfigScreen's own copy of this override for why: Material3's default Snackbar
        // colors invert the theme (light-on-dark even here), which looks out of place against
        // this app's all-dark surfaces.
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    actionColor = MaterialTheme.colorScheme.primary
                )
            }
        },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                    }
                },
                actions = {
                    IconButton(onClick = {
                        context.startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, context.getString(R.string.settings_share_text, GITHUB_URL)),
                                null
                            )
                        )
                    }) {
                        MorphIcon(Icons.Default.Share, stringResource(R.string.settings_share), from = Icons.Default.Settings)
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(scrollState)) {
            ListItem(headlineContent = { Text(stringResource(R.string.settings_app_icon)) })
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)
            ) {
                items(ICON_VARIANTS, key = { it.id }) { variant ->
                    val selected = variant.id == config.iconVariant
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable { onIconVariantChanged(variant.id) }
                    ) {
                        DownsampledImage(
                            resId = variant.previewRes,
                            size = 56.dp,
                            contentDescription = variant.displayName(),
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(
                                    width = animateDpAsState(if (selected) 2.dp else 0.dp, tween(200), label = "iconBorder").value,
                                    color = animateColorAsState(
                                        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        tween(200),
                                        label = "iconBorderColor"
                                    ).value,
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                        Text(variant.displayName(), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Text(
                stringResource(R.string.settings_app_icon_hint),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            HorizontalDivider()
            ListItem(headlineContent = { Text(stringResource(R.string.settings_theme)) })
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                AppTheme.entries.forEachIndexed { index, candidate ->
                    SegmentedButton(
                        selected = config.theme == candidate,
                        onClick = { onThemeChanged(candidate) },
                        shape = SegmentedButtonDefaults.itemShape(index, AppTheme.entries.size)
                    ) {
                        Text(
                            stringResource(
                                when (candidate) {
                                    AppTheme.SYSTEM -> R.string.settings_theme_system
                                    AppTheme.LIGHT -> R.string.settings_theme_light
                                    AppTheme.DARK -> R.string.settings_theme_dark
                                }
                            )
                        )
                    }
                }
            }
            HorizontalDivider()
            // Android's per-app language override only exists as of API 33 (Tiramisu) — no
            // custom in-app locale switcher below that, the app just follows the system language.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_language)) },
                    modifier = Modifier.clickable {
                        openLink(
                            context,
                            Intent(AndroidSettings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${context.packageName}"))
                        )
                    }
                )
                HorizontalDivider()
            }
            // All three rows below stay visible in every mode (not just the mode they affect) so
            // Settings doesn't change shape as you switch modes — each one's own copy says which
            // mode(s) it works in instead.
            ListItem(
                modifier = Modifier
                    .onGloballyPositioned { useAllSlotsY = it.positionInParent().y.toInt() },
                colors = ListItemDefaults.colors(
                    containerColor = spotlightFlash(if (spotlight == SettingsSpot.USE_ALL_SLOTS) flash.value else 0f)
                ),
                headlineContent = { Text(stringResource(R.string.settings_use_all_slots)) },
                supportingContent = {
                    Crossfade(config.useAllSlotsInDirectMode, animationSpec = tween(220), label = "useAllSlotsText") { on ->
                        Text(
                            stringResource(
                                if (on) R.string.settings_use_all_slots_on
                                else R.string.settings_use_all_slots_off
                            )
                        )
                    }
                },
                trailingContent = {
                    Switch(
                        checked = config.useAllSlotsInDirectMode,
                        onCheckedChange = { turningOn ->
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            when {
                                !turningOn -> onUseAllSlotsInDirectModeChanged(false)
                                AndroidSettings.canDrawOverlays(context) -> onUseAllSlotsInDirectModeChanged(true)
                                else -> showOverlayExplainer = true
                            }
                        }
                    )
                }
            )
            HorizontalDivider()
            ListItem(
                modifier = Modifier
                    .onGloballyPositioned { recentAppsY = it.positionInParent().y.toInt() },
                colors = ListItemDefaults.colors(
                    containerColor = spotlightFlash(if (spotlight == SettingsSpot.RECENT_APPS) flash.value else 0f)
                ),
                headlineContent = { Text(stringResource(R.string.settings_show_recent_apps)) },
                supportingContent = { Text(stringResource(R.string.settings_show_recent_apps_hint)) },
                trailingContent = {
                    Switch(
                        checked = config.showRecentApps,
                        onCheckedChange = { turningOn ->
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            when {
                                !turningOn -> onShowRecentAppsChanged(false)
                                RecentApps.hasUsageAccess(context) -> onShowRecentAppsChanged(true)
                                else -> showUsageAccessExplainer = true
                            }
                        }
                    )
                }
            )
            HorizontalDivider()
            ListItem(
                modifier = Modifier
                    .onGloballyPositioned { floatingButtonY = it.positionInParent().y.toInt() },
                colors = ListItemDefaults.colors(
                    containerColor = spotlightFlash(if (spotlight == SettingsSpot.FLOATING_BUTTON) flash.value else 0f)
                ),
                headlineContent = { Text(stringResource(R.string.settings_show_peek_bubble)) },
                supportingContent = { Text(stringResource(R.string.settings_show_peek_bubble_hint)) },
                trailingContent = {
                    Switch(
                        checked = config.showPeekBubble,
                        onCheckedChange = { turningOn ->
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            when {
                                !turningOn -> onShowPeekBubbleChanged(false)
                                AndroidSettings.canDrawOverlays(context) -> onShowPeekBubbleChanged(true)
                                else -> showPeekOverlayExplainer = true
                            }
                        }
                    )
                }
            )
            HorizontalDivider()
            // Issue #13: the collapsed list as the round button or as a strip along a screen edge.
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                listOf(false, true).forEachIndexed { index, strip ->
                    SegmentedButton(
                        selected = config.edgeStrip.on == strip,
                        onClick = { onEdgeStripChanged(config.edgeStrip.copy(on = strip)) },
                        shape = SegmentedButtonDefaults.itemShape(index, 2)
                    ) {
                        Text(stringResource(if (strip) R.string.settings_peek_style_strip else R.string.settings_peek_style_button))
                    }
                }
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_peek_bubble_returns)) },
                supportingContent = { Text(stringResource(R.string.settings_peek_bubble_returns_hint)) },
                trailingContent = {
                    Switch(
                        checked = config.peekBubbleReturns,
                        onCheckedChange = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onPeekBubbleReturnsChanged(it)
                        }
                    )
                }
            )
            HorizontalDivider()
            if (config.edgeStrip.on) {
                EdgeStripSettings(config.edgeStrip, onEdgeStripChanged)
            } else {
            // Drafts are committed on release, not per tick: each commit persists the config and
            // re-syncs the OS shortcuts, which is far too much for every pixel of a drag. The
            // preview alongside follows the drafts, so what you see is what you'll get.
            var sizeDraft by remember(config.peekBubbleSize) { mutableFloatStateOf(config.peekBubbleSize) }
            var alphaDraft by remember(config.peekBubbleAlpha) { mutableFloatStateOf(config.peekBubbleAlpha) }
            var dockPeekDraft by remember(config.peekBubbleDockPeek) { mutableFloatStateOf(config.peekBubbleDockPeek) }
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_peek_size), style = MaterialTheme.typography.bodyLarge)
                    Slider(
                        value = sizeDraft,
                        onValueChange = { sizeDraft = it },
                        onValueChangeFinished = { onPeekBubbleSizeChanged(sizeDraft) },
                        valueRange = ConfigStore.PEEK_SIZE_MIN..ConfigStore.PEEK_SIZE_MAX
                    )
                    Text(stringResource(R.string.settings_peek_alpha), style = MaterialTheme.typography.bodyLarge)
                    Slider(
                        value = alphaDraft,
                        onValueChange = { alphaDraft = it },
                        onValueChangeFinished = { onPeekBubbleAlphaChanged(alphaDraft) },
                        valueRange = ConfigStore.PEEK_ALPHA_MIN..ConfigStore.PEEK_ALPHA_MAX
                    )
                    Text(stringResource(R.string.settings_peek_dock_peek), style = MaterialTheme.typography.bodyLarge)
                    Slider(
                        value = dockPeekDraft,
                        onValueChange = { dockPeekDraft = it },
                        onValueChangeFinished = { onPeekBubbleDockPeekChanged(dockPeekDraft) },
                        valueRange = ConfigStore.PEEK_DOCK_MIN..ConfigStore.PEEK_DOCK_MAX
                    )
                }
                PeekBubblePreview(size = sizeDraft, alpha = alphaDraft, dockPeek = dockPeekDraft, modifier = Modifier.padding(start = 12.dp))
            }
            }
            HorizontalDivider()
            // Open stores have no ratings: Not App Droid has no "Rate app".
            if (!BuildConfig.DROID) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_rate_app)) },
                    supportingContent = { Text(stringResource(R.string.settings_rate_app_hint)) },
                    leadingContent = { Icon(Icons.Default.Star, contentDescription = null) },
                    modifier = Modifier.clickable {
                        // Same statement as answering the card: the user is on their way to the store, so
                        // the automatic invitation has nothing left to ask for. The row itself stays —
                        // only the unprompted card is settled by it.
                        ReviewStore.stopAsking(context)
                        openStorePage(context)
                    }
                )
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_privacy_policy)) },
                leadingContent = { Icon(Icons.Default.Lock, contentDescription = null) },
                modifier = Modifier.clickable {
                    openLink(context, Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)))
                }
            )
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(onClick = { exportLauncher.launch("noapp-config.json") }, modifier = Modifier.weight(1f)) {
                    Icon(painterResource(R.drawable.ic_backup), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_backup))
                }
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json")) }, modifier = Modifier.weight(1f)) {
                    Icon(painterResource(R.drawable.ic_restore), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_restore))
                }
            }
            HorizontalDivider()
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_source_code)) },
                modifier = Modifier.clickable {
                    openLink(context, Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)))
                }
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_latest_release)) },
                leadingContent = { Icon(painterResource(R.drawable.ic_github), contentDescription = null) },
                modifier = Modifier.clickable {
                    openLink(context, Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_RELEASES_URL)))
                }
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_debug_log)) },
                modifier = Modifier.clickable {
                    runCatching { context.startActivity(DebugLog.shareIntent(context)) }
                }
            )
            val pkgInfo = remember {
                runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_version)) },
                supportingContent = { Text(pkgInfo?.versionName ?: stringResource(R.string.settings_version_unknown)) }
            )
        }
    }

    if (showOverlayExplainer) {
        AlertDialog(
            onDismissRequest = { showOverlayExplainer = false },
            title = { Text(stringResource(R.string.settings_overlay_dialog_title)) },
            text = { Text(stringResource(R.string.settings_overlay_dialog_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showOverlayExplainer = false
                    overlaySettingsLauncher.launch(
                        appSettingsIntent(context, AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION)
                    )
                }) { Text(stringResource(R.string.settings_continue)) }
            },
            dismissButton = {
                TextButton(onClick = { showOverlayExplainer = false }) { Text(stringResource(R.string.settings_cancel)) }
            }
        )
    }

    if (showPeekOverlayExplainer) {
        PeekOverlayPermissionDialog(
            onContinue = {
                showPeekOverlayExplainer = false
                peekOverlaySettingsLauncher.launch(
                    appSettingsIntent(context, AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION)
                )
            },
            onDismiss = { showPeekOverlayExplainer = false }
        )
    }

    if (showUsageAccessExplainer) {
        AlertDialog(
            onDismissRequest = { showUsageAccessExplainer = false },
            title = { Text(stringResource(R.string.settings_usage_access_dialog_title)) },
            text = { Text(stringResource(R.string.settings_usage_access_dialog_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showUsageAccessExplainer = false
                    // With the package the Settings app opens Not App's own "Usage access" page, one switch and no
                    // list to search (AOSP: Settings$AppUsageAccessSettingsActivity). A settings app that has no
                    // such page refuses the intent, and the list of all apps opens, as before.
                    runCatching {
                        usageAccessSettingsLauncher.launch(appSettingsIntent(context, AndroidSettings.ACTION_USAGE_ACCESS_SETTINGS))
                    }.onFailure {
                        usageAccessSettingsLauncher.launch(appSettingsIntent(context, AndroidSettings.ACTION_USAGE_ACCESS_SETTINGS, withPackageUri = false))
                    }
                }) { Text(stringResource(R.string.settings_continue)) }
            },
            dismissButton = {
                TextButton(onClick = { showUsageAccessExplainer = false }) { Text(stringResource(R.string.settings_cancel)) }
            }
        )
    }
}

/**
 * Live preview of the floating button at the drafted size/opacity — free-floating up top, and
 * tucked into the preview's own right edge below, the way it docks on the real screen (same
 * sliver width, same 90% scale and 60% opacity ratio as QuickPickPeekOverlayService).
 */
@Composable
private fun PeekBubblePreview(size: Float, alpha: Float, dockPeek: Float, modifier: Modifier = Modifier) {
    val bubble = (PEEK_BUBBLE_BASE_DP * size).dp
    val peek = bubble * dockPeek
    Box(
        modifier
            .width(116.dp)
            .height(220.dp)
            .clip(RoundedCornerShape(16.dp))
            // The demo's own backdrop: the bubble is judged against a screen, and this is the one
            // the mode picker's example already draws.
            .brandWallpaperBackground()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
    ) {
        PreviewBubble(bubble, alpha, Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
        PreviewBubble(
            bubble,
            alpha * PEEK_DOCK_ALPHA_FACTOR,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 12.dp)
                .offset(x = bubble - peek)
                .graphicsLayer { scaleX = PEEK_DOCK_SCALE; scaleY = PEEK_DOCK_SCALE }
        )
    }
}

@Composable
private fun PreviewBubble(size: Dp, alpha: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .graphicsLayer { this.alpha = alpha }
            .background(Color(0xCC3C4043), CircleShape)
            .padding(size * 0.24f),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(R.drawable.ic_list_bubble), contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize())
    }
}

// Mirrors QuickPickPeekOverlayService's geometry so the preview is honest.
private const val PEEK_BUBBLE_BASE_DP = 48
private const val PEEK_DOCK_SCALE = 0.9f
private const val PEEK_DOCK_ALPHA_FACTOR = 0.6f

/** Settings for the edge strip (AppConfig.edgeStrip): which edge, length, width, opacity, beside a preview. */
@Composable
private fun EdgeStripSettings(strip: EdgeStrip, onChanged: (EdgeStrip) -> Unit) {
    // Committed on release, like the button's sliders: each commit persists the config.
    var lengthDraft by remember(strip.length) { mutableFloatStateOf(strip.length) }
    var thicknessDraft by remember(strip.thickness) { mutableFloatStateOf(strip.thickness) }
    var alphaDraft by remember(strip.alpha) { mutableFloatStateOf(strip.alpha) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
        Text(stringResource(R.string.settings_strip_hint), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        val sides = listOf(-1 to R.string.settings_strip_left, 0 to R.string.settings_strip_both, 1 to R.string.settings_strip_right)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            sides.forEachIndexed { index, (side, label) ->
                SegmentedButton(
                    selected = strip.side == side,
                    onClick = { onChanged(strip.copy(side = side)) },
                    shape = SegmentedButtonDefaults.itemShape(index, sides.size)
                ) { Text(stringResource(label)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_strip_length), style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = lengthDraft,
                    onValueChange = { lengthDraft = it },
                    onValueChangeFinished = { onChanged(strip.copy(length = lengthDraft)) },
                    valueRange = ConfigStore.STRIP_LENGTH_MIN..ConfigStore.STRIP_LENGTH_MAX
                )
                Text(stringResource(R.string.settings_strip_thickness), style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = thicknessDraft,
                    onValueChange = { thicknessDraft = it },
                    onValueChangeFinished = { onChanged(strip.copy(thickness = thicknessDraft)) },
                    valueRange = ConfigStore.STRIP_THICKNESS_MIN..ConfigStore.STRIP_THICKNESS_MAX
                )
                Text(stringResource(R.string.settings_strip_alpha), style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = alphaDraft,
                    onValueChange = { alphaDraft = it },
                    onValueChangeFinished = { onChanged(strip.copy(alpha = alphaDraft)) },
                    valueRange = 0f..1f
                )
            }
            EdgeStripPreview(
                strip.copy(length = lengthDraft, thickness = thicknessDraft, alpha = alphaDraft),
                Modifier.padding(start = 12.dp)
            )
        }
    }
}

/**
 * The strip on the same backdrop as the button's preview, on the chosen edge(s), at the drafted
 * length (share of the preview's height), width and opacity, with what a tap and a double tap do.
 */
@Composable
private fun EdgeStripPreview(strip: EdgeStrip, modifier: Modifier = Modifier) {
    val height = 220.dp
    Box(
        modifier
            .width(116.dp)
            .height(height)
            .clip(RoundedCornerShape(16.dp))
            .brandWallpaperBackground()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
    ) {
        val sides = if (strip.side == 0) listOf(-1, 1) else listOf(strip.side)
        sides.forEach { side ->
            Box(
                Modifier
                    .align(if (side < 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .width(strip.thickness.dp)
                    .height(height * strip.length)
                    .graphicsLayer { alpha = strip.alpha }
                    .background(Color(PREVIEW_STRIP_COLOR), RoundedCornerShape(strip.thickness.dp / 2))
            )
        }
        Text(
            stringResource(R.string.settings_strip_preview_taps),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp)
        )
    }
}

// Mirrors QuickPickPeekOverlayService's STRIP_COLOR.
private const val PREVIEW_STRIP_COLOR = 0xFF9AA0A6
