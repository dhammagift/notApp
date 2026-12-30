package com.noapp.container.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.noapp.container.R
import com.noapp.container.icon.displayName
import com.noapp.container.model.AppMode
import com.noapp.container.model.ShortcutSlot
import com.noapp.container.model.SlotType

// {{word}} is substituted with shared text by ActionDispatcher.substitute() at launch time.
private val URL_PRESETS = listOf(
    "WhatsApp" to "https://wa.me/{{word}}",
    "Telegram" to "https://t.me/{{word}}",
    "YouTube" to "https://youtube.com/results?search_query={{word}}",
    "Translate" to "https://translate.google.com/?text={{word}}"
)

private val ICON_EMOJI_CHOICES = listOf(
    "🚀", "⭐", "🔥", "💡", "🎯", "📌", "🎵", "📷", "🎮", "📚",
    "💬", "🗺️", "⚡", "🎨", "🛠️", "🔒", "🌙", "☀️", "🍀", "❤️"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlotEditScreen(mode: AppMode, slot: ShortcutSlot, onSave: (ShortcutSlot) -> Unit, onCancel: () -> Unit, mainIndex: Int = 0, isNew: Boolean = false) {
    // A slot with no type yet (tapped straight from an empty row, not the "+" menu) defaults
    // to App — by far the most common choice — so it gets the same immediate-picker treatment
    // below instead of landing on the type-selector chips first.
    // rememberSaveable throughout: a turn, a fold or a theme change recreates the Activity, and the
    // half-typed address or label used to be lost with it.
    var type by rememberSaveable { mutableStateOf(slot.type ?: SlotType.APP) }
    var label by rememberSaveable { mutableStateOf(slot.label) }
    // Tracks the last value we auto-filled label with, so re-picking a different app/activity/
    // preset updates it too — but only while the user hasn't typed their own label over it.
    var lastAutoLabel by rememberSaveable { mutableStateOf<String?>(null) }
    fun applyAutoLabel(value: String) {
        if (label.isBlank() || label == lastAutoLabel) label = value
        lastAutoLabel = value
    }
    var color by rememberSaveable { mutableStateOf(slot.color) }
    var param by rememberSaveable { mutableStateOf(slot.param) }
    var customIcon by rememberSaveable { mutableStateOf(slot.customIcon) }
    // Landing here fresh on an unconfigured App slot — skip the extra "Choose app" tap and
    // open the picker immediately.
    var showAppPicker by rememberSaveable { mutableStateOf(type == SlotType.APP && param.isBlank()) }
    // Two-step "build an Intent by picking an Activity" flow: pick the target app first,
    // then one of its exported activities — avoids hand-typing an intent:// URI.
    var showActivityAppPicker by rememberSaveable { mutableStateOf(false) }
    var activityPickerPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var activityPickerAppLabel by rememberSaveable { mutableStateOf("") }

    val title = if (isNew) {
        stringResource(R.string.slot_edit_title_new)
    } else if (mode != AppMode.LIST && slot.id == mainIndex) {
        stringResource(R.string.slot_edit_title_main)
    } else {
        stringResource(R.string.slot_edit_title_item, slot.id + 1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.slot_edit_cancel_desc))
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.slot_edit_type_label), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SlotType.entries.forEach { t ->
                    FilterChip(
                        selected = type == t,
                        onClick = { type = t; param = "" },
                        label = { Text(t.displayName()) }
                    )
                }
            }

            val sharedTextHint = stringResource(R.string.slot_edit_shared_text_hint)
            // Switching type swaps the whole block below; a cross-fade with the height following along
            // keeps the fields under it from jumping.
            AnimatedContent(
                type,
                transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(120)) },
                label = "slotType"
            ) { shownType ->
            when (shownType) {
                SlotType.APP -> OutlinedButton(onClick = { showAppPicker = true }) {
                    Text(param.ifBlank { stringResource(R.string.slot_edit_choose_app) })
                }
                SlotType.URL -> Column {
                    OutlinedTextField(
                        value = param,
                        onValueChange = { param = it },
                        label = { Text(stringResource(R.string.slot_edit_url_label)) },
                        placeholder = { Text(stringResource(R.string.slot_edit_url_placeholder)) },
                        supportingText = { Text(sharedTextHint) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        URL_PRESETS.forEach { (name, template) ->
                            AssistChip(
                                onClick = {
                                    param = template
                                    applyAutoLabel(name)
                                },
                                label = { Text(name) }
                            )
                        }
                    }
                }
                SlotType.INTENT -> Column {
                    OutlinedTextField(
                        value = param,
                        onValueChange = { param = it },
                        label = { Text(stringResource(R.string.slot_edit_intent_label)) },
                        placeholder = { Text(stringResource(R.string.slot_edit_intent_placeholder)) },
                        supportingText = { Text(sharedTextHint) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { showActivityAppPicker = true },
                        modifier = Modifier.padding(top = 8.dp)
                    ) { Text(stringResource(R.string.slot_edit_choose_activity)) }
                }
                null -> {}
            }
            }

            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text(stringResource(R.string.slot_edit_label_field)) },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = customIcon,
                    onValueChange = { customIcon = it },
                    label = { Text(stringResource(R.string.slot_edit_icon_field)) },
                    placeholder = { Text("🚀") },
                    supportingText = {
                        Text(
                            stringResource(
                                if (type == SlotType.APP) R.string.slot_edit_icon_hint_app
                                else R.string.slot_edit_icon_hint_other
                            )
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { customIcon = ICON_EMOJI_CHOICES.random() }) {
                    Text(stringResource(R.string.slot_edit_icon_random))
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.slot_edit_color_label), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShortcutSlot.PALETTE.forEach { hex ->
                    val selected = color == hex
                    val dot by animateDpAsState(
                        if (selected) 36.dp else 32.dp,
                        spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
                        label = "colorDot"
                    )
                    Box(
                        Modifier
                            .size(dot)
                            .clip(CircleShape)
                            .background(Color(android.graphics.Color.parseColor(hex)))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clickable { color = hex }
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = type != null && param.isNotBlank(),
                    onClick = {
                        onSave(slot.copy(type = type, label = label, color = color, param = param, customIcon = customIcon))
                    }
                ) { Text(stringResource(R.string.common_save)) }
            }
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            multiSelect = false,
            onDismiss = { showAppPicker = false },
            onConfirm = { picks ->
                val (pkg, appLabel) = picks.first()
                param = pkg
                applyAutoLabel(appLabel)
                showAppPicker = false
            }
        )
    }

    if (showActivityAppPicker) {
        AppPickerDialog(
            multiSelect = false,
            onDismiss = { showActivityAppPicker = false },
            onConfirm = { picks ->
                val (pkg, appLabel) = picks.first()
                activityPickerPackage = pkg
                activityPickerAppLabel = appLabel
                showActivityAppPicker = false
            }
        )
    }

    activityPickerPackage?.let { pkg ->
        ActivityPickerDialog(
            packageName = pkg,
            onDismiss = { activityPickerPackage = null },
            onPick = { className ->
                param = Intent().setClassName(pkg, className).toUri(Intent.URI_INTENT_SCHEME)
                applyAutoLabel(activityPickerAppLabel)
                activityPickerPackage = null
            }
        )
    }
}
