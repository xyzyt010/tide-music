package com.example.tidemusic.ui.settings

import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.tidemusic.data.UiStyle
import com.example.tidemusic.di.ServiceLocator
import com.example.tidemusic.theme.TideColors
import com.example.tidemusic.theme.basePaletteFor
import com.example.tidemusic.ui.common.ThinTopBar
import com.example.tidemusic.ui.common.verticalScrollbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var activeColorPickerTarget by remember { mutableStateOf<ColorTarget?>(null) }

    val activeStyle by ServiceLocator.settingsManager.uiStyle.collectAsState()
    val isDarkMode by ServiceLocator.settingsManager.isDarkMode.collectAsState()
    val customThemeInt by ServiceLocator.settingsManager.customThemeColor.collectAsState()
    val customHighlightInt by ServiceLocator.settingsManager.customHighlightColor.collectAsState()
    val customTextInt by ServiceLocator.settingsManager.customTextColor.collectAsState()

    val styleDefaults = remember(activeStyle) { basePaletteFor(activeStyle) }
    val currentThemeColor = customThemeInt?.let { Color(it) } ?: styleDefaults.background
    val currentHighlightColor = customHighlightInt?.let { Color(it) } ?: styleDefaults.accent
    val currentTextColor = customTextInt?.let { Color(it) } ?: styleDefaults.textPrimary

    fun formatHex(c: Color): String {
        val r = (c.red * 255).toInt().coerceIn(0, 255)
        val g = (c.green * 255).toInt().coerceIn(0, 255)
        val b = (c.blue * 255).toInt().coerceIn(0, 255)
        return String.format("#%02X%02X%02X", r, g, b)
    }

    var isBatteryUnrestricted by remember {
        mutableStateOf(com.example.tidemusic.util.BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }
    var hasNotifPerm by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else true
        )
    }

    DisposableEffect(lifecycleOwner, context) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryUnrestricted = com.example.tidemusic.util.BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
                hasNotifPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(
                        context,
                        android.Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                } else true
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val scrollState = rememberScrollState()

    Column(Modifier.fillMaxSize().background(TideColors.background)) {
        ThinTopBar(title = "Settings", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .verticalScrollbar(scrollState)
                .padding(16.dp),
        ) {
            // ── UI Style Selector ───────────────────────────────────
            Text(
                "UI Style",
                style = MaterialTheme.typography.titleSmall,
                color = TideColors.textSecondary,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val orderedStyles = listOf(
                    UiStyle.AIRY_LIGHT,
                    UiStyle.AMOLED_DARK,
                    UiStyle.MIDNIGHT_AURORA,
                    UiStyle.WARM_VINYL,
                )
                orderedStyles.forEach { style ->
                    UiStyleCard(
                        style = style,
                        selected = activeStyle == style,
                        onClick = { ServiceLocator.settingsManager.setUiStyle(style, clearCustomColors = true) },
                    )
                }
            }

            // ── Theme & Appearance ──────────────────────────────────
            Text(
                "Appearance & Colors",
                style = MaterialTheme.typography.titleSmall,
                color = TideColors.textSecondary,
                modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
            )
            SettingsRow(
                icon = Icons.Rounded.MusicNote,
                title = "Dark theme",
                subtitle = "Switch quickly between dark and light styles",
                trailing = {
                    Switch(
                        checked = isDarkMode,
                        onCheckedChange = { ServiceLocator.settingsManager.setDarkMode(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = TideColors.accent),
                    )
                },
            )

            val glassEnabled by ServiceLocator.settingsManager.isGlassEffectsEnabled.collectAsState()
            SettingsRow(
                icon = Icons.Rounded.MusicNote,
                title = "Player backdrop",
                subtitle = "Use dynamic song artwork haze & style gradients instead of solid flat background",
                trailing = {
                    Switch(
                        checked = glassEnabled,
                        onCheckedChange = { ServiceLocator.settingsManager.setGlassEffectsEnabled(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = TideColors.accent),
                    )
                },
            )

            // Custom Highlight / Accent RGB Selector
            SettingsRow(
                icon = Icons.Rounded.Palette,
                title = "Highlight color",
                subtitle = "RGB & Hex selector for controls, tabs, and accents",
                onClick = { activeColorPickerTarget = ColorTarget.HIGHLIGHT },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(currentHighlightColor)
                                .border(1.5.dp, TideColors.outline, CircleShape)
                        )
                        Spacer(Modifier.padding(start = 6.dp))
                        Text(
                            text = formatHex(currentHighlightColor),
                            style = MaterialTheme.typography.labelSmall,
                            color = TideColors.textSecondary,
                        )
                    }
                },
            )

            // Custom Theme / Background RGB Selector
            SettingsRow(
                icon = Icons.Rounded.Palette,
                title = "Theme color",
                subtitle = "Custom RGB & Hex background theme color",
                onClick = { activeColorPickerTarget = ColorTarget.THEME },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(currentThemeColor)
                                .border(1.5.dp, TideColors.outline, CircleShape)
                        )
                        Spacer(Modifier.padding(start = 6.dp))
                        Text(
                            text = formatHex(currentThemeColor),
                            style = MaterialTheme.typography.labelSmall,
                            color = TideColors.textSecondary,
                        )
                    }
                },
            )

            // Custom Text Color RGB Selector
            SettingsRow(
                icon = Icons.Rounded.Palette,
                title = "Text color",
                subtitle = "Custom RGB & Hex color for titles and primary text",
                onClick = { activeColorPickerTarget = ColorTarget.TEXT },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(currentTextColor)
                                .border(1.5.dp, TideColors.outline, CircleShape)
                        )
                        Spacer(Modifier.padding(start = 6.dp))
                        Text(
                            text = formatHex(currentTextColor),
                            style = MaterialTheme.typography.labelSmall,
                            color = TideColors.textSecondary,
                        )
                    }
                },
            )

            // ── Interface & Playback ──────────────────────────────────
            Text(
                "Interface",
                style = MaterialTheme.typography.titleSmall,
                color = TideColors.textSecondary,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
            )
            val miniPlayerEnabled by ServiceLocator.settingsManager.isMiniPlayerEnabled.collectAsState()
            SettingsRow(
                icon = Icons.Rounded.MusicNote,
                title = "Mini player bar",
                subtitle = "Show floating playback bar above the navigation menu",
                trailing = {
                    Switch(
                        checked = miniPlayerEnabled,
                        onCheckedChange = { ServiceLocator.settingsManager.setMiniPlayerEnabled(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = TideColors.accent),
                    )
                },
            )

            // ── Audio & Loudness ──────────────────────────────────
            Text(
                "Audio & Loudness",
                style = MaterialTheme.typography.titleSmall,
                color = TideColors.textSecondary,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
            )
            val smartLoudnessEnabled by ServiceLocator.settingsManager.isSmartLoudnessEnabled.collectAsState()
            SettingsRow(
                icon = Icons.Rounded.MusicNote,
                title = "Smart Volume Extra",
                subtitle = "Hardware-accelerated loudness extension (+3.0 dB clean DSP boost matching YouTube)",
                trailing = {
                    Switch(
                        checked = smartLoudnessEnabled,
                        onCheckedChange = { ServiceLocator.settingsManager.setSmartLoudnessEnabled(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = TideColors.accent),
                    )
                },
            )

            // ── Background Execution ─────────────────────
            Text(
                "Background Playback",
                style = MaterialTheme.typography.titleSmall,
                color = TideColors.textSecondary,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
            )
            SettingsRow(
                icon = Icons.Rounded.CheckCircle,
                title = "Run Unrestricted in Background",
                subtitle = if (isBatteryUnrestricted) {
                    "Allowed — music keeps playing when app is removed from Recents"
                } else {
                    "Restricted by Android — tap to allow uninterrupted background playback"
                },
                onClick = {
                    com.example.tidemusic.util.BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context)
                },
                trailing = {
                    Text(
                        if (isBatteryUnrestricted) "Allowed" else "Fix",
                        color = if (isBatteryUnrestricted) TideColors.accent else TideColors.textSecondary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
            )

            SettingsRow(
                icon = Icons.Rounded.MusicNote,
                title = "System Media Controls (Engine 1)",
                subtitle = if (hasNotifPerm) {
                    "Active — standard system controls, lock screen, and ColorOS Live Alerts"
                } else {
                    "Permission needed — tap to allow notifications"
                },
                onClick = {
                    try {
                        val intent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {}
                },
                trailing = {
                    Text(
                        if (hasNotifPerm) "Active" else "Enable",
                        color = if (hasNotifPerm) TideColors.accent else TideColors.textSecondary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
            )

            // ── Native Aqua Dynamics / Fluid Cloud ─────
            SettingsRow(
                icon = Icons.Rounded.MusicNote,
                title = "Aqua Dynamics & Fluid Cloud",
                subtitle = "Native ColorOS / Realme UI status bar capsule & punch-hole pill — zero overlay permissions required",
                onClick = {},
                trailing = {
                    Text(
                        "Active",
                        color = TideColors.accent,
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
            )

            // ── Library ──────────────────────────────────
            Text(
                "Library",
                style = MaterialTheme.typography.titleSmall,
                color = TideColors.textSecondary,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
            )
            SettingsRow(
                icon = Icons.Rounded.Folder,
                title = "Scan Library",
                subtitle = "Incremental rescan of MediaStore",
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            try { ServiceLocator.repository.rescanIncremental() } catch (_: Exception) {}
                        }
                    }
                },
            )

            // ── About ──────────────────────────────────
            Text(
                "About",
                style = MaterialTheme.typography.titleSmall,
                color = TideColors.textSecondary,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
            )
            SettingsRow(
                icon = Icons.Rounded.Info,
                title = "Tide Music",
                subtitle = "Version ${com.example.tidemusic.BuildConfig.VERSION_NAME} · Private, offline-first music player",
            )
            SettingsRow(
                icon = Icons.Rounded.CheckCircle,
                title = "IPv4 Mode",
                subtitle = "yt-dlp downloads are forced to IPv4",
            )
        }
    }

    activeColorPickerTarget?.let { target ->
        val (initialColor, defaultColor) = when (target) {
            ColorTarget.THEME -> currentThemeColor to styleDefaults.background
            ColorTarget.HIGHLIGHT -> currentHighlightColor to styleDefaults.accent
            ColorTarget.TEXT -> currentTextColor to styleDefaults.textPrimary
        }
        RgbColorPickerDialog(
            target = target,
            initialColor = initialColor,
            defaultColor = defaultColor,
            onColorSelected = { selectedColor ->
                when (target) {
                    ColorTarget.THEME -> ServiceLocator.settingsManager.setCustomThemeColor(selectedColor.toArgb())
                    ColorTarget.HIGHLIGHT -> ServiceLocator.settingsManager.setCustomHighlightColor(selectedColor.toArgb())
                    ColorTarget.TEXT -> ServiceLocator.settingsManager.setCustomTextColor(selectedColor.toArgb())
                }
            },
            onResetToDefault = {
                when (target) {
                    ColorTarget.THEME -> ServiceLocator.settingsManager.setCustomThemeColor(null)
                    ColorTarget.HIGHLIGHT -> ServiceLocator.settingsManager.setCustomHighlightColor(null)
                    ColorTarget.TEXT -> ServiceLocator.settingsManager.setCustomTextColor(null)
                }
            },
            onDismiss = { activeColorPickerTarget = null }
        )
    }
}

@Composable
private fun UiStyleCard(
    style: UiStyle,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val preview = remember(style) { basePaletteFor(style) }
    val borderColor = if (selected) TideColors.accent else TideColors.outline

    Column(
        modifier = Modifier
            .width(134.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(TideColors.surfaceElevated)
            .border(if (selected) 2.dp else 1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        // Mini visual preview window
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(
                    if (preview.gradientStart != Color.Transparent) {
                        Brush.linearGradient(
                            colors = listOfNotNull(
                                preview.background,
                                preview.gradientStart.copy(alpha = 0.35f),
                                if (preview.gradientEnd != Color.Transparent) preview.gradientEnd.copy(alpha = 0.25f) else preview.background,
                            )
                        )
                    } else {
                        androidx.compose.ui.graphics.SolidColor(preview.background)
                    }
                )
                .border(0.8.dp, preview.outline, RoundedCornerShape(9.dp))
                .padding(8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(44.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(preview.textPrimary.copy(alpha = 0.85f))
                    )
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(preview.accent)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(preview.surfaceElevated),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(horizontal = 6.dp)
                            .width(34.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(preview.textSecondary.copy(alpha = 0.65f))
                    )
                }
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Selected",
                    tint = TideColors.accent,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = style.label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
            color = if (selected) TideColors.accent else TideColors.textPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = style.description,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp),
            color = TideColors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TideColors.accent,
            modifier = Modifier.padding(end = 16.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = TideColors.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TideColors.textSecondary)
        }
        trailing?.invoke()
    }
}
