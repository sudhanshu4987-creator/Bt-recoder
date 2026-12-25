package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwipeUp
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.data.TapMarker
import com.example.data.UserPreferencesRepository
import com.example.ui.MainUiState
import com.example.ui.components.IosAlertDialog
import com.example.ui.components.IosGroupedToggleRow
import com.example.ui.components.IosHairlineDivider
import com.example.ui.components.IosInsetGroupedCard
import com.example.ui.components.IosSectionHeader
import com.example.ui.components.IosSettingsIconBadge
import com.example.ui.components.iosBounceClick
import com.example.ui.i18n.UiStrings
import com.example.ui.theme.LocalIosColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@Composable
fun UnlockMacroScreen(
    uiState: MainUiState,
    strings: UiStrings,
    onBack: () -> Unit,
    onPickScreenshot: () -> Unit,
    onAddMarker: (xFraction: Float, yFraction: Float) -> Unit,
    onUpdateMarkerPosition: (id: String, xFraction: Float, yFraction: Float) -> Unit,
    onDeleteMarker: (id: String) -> Unit,
    onMoveMarker: (fromIndex: Int, toIndex: Int) -> Unit,
    onClearMarkers: () -> Unit,
    onSetTapDelayMs: (Int) -> Unit,
    onSetWakeAndSwipeFirst: (Boolean) -> Unit,
    onSetAllowUnlockByVoice: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onTestMacro: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    val scrollState = rememberScrollState()
    val prefs = uiState.preferences

    var showSecurityDialog by remember { mutableStateOf(false) }
    var screenshotBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(prefs.unlockScreenshotPath) {
        val path = prefs.unlockScreenshotPath
        screenshotBitmap = if (path.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(path)
                    if (!file.exists()) return@runCatching null
                    val opts = BitmapFactory.Options().apply {
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ios.groupedBackground),
    ) {
        // iOS Navigation Top Bar with Back button
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ios.cardSurface.copy(alpha = 0.94f))
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(RoundedCornerShape(12.dp))
                        .testTag("macro_back_button")
                        .clickable { onBack() }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBackIos,
                        contentDescription = strings.macroBack,
                        tint = ios.blue,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = strings.macroBack,
                        style = MaterialTheme.typography.titleMedium,
                        color = ios.blue,
                    )
                }

                Text(
                    text = strings.titleUnlockMacro,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = ios.labelPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = ios.separator.copy(alpha = 0.6f))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 18.dp, vertical = 18.dp)
                .padding(bottom = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Accessibility Service Onboarding Card
                AccessibilityOnboardingCard(
                    isEnabled = uiState.isAccessibilityEnabled,
                    strings = strings,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                )

                // Screenshot Picker & Interactive Tap Marker Canvas
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IosSectionHeader(title = strings.macroSectionScreenshot)
                        Text(
                            text = String.format(strings.macroMarkersCountFormat, prefs.unlockMarkers.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = ios.blue,
                            modifier = Modifier.padding(end = 16.dp, bottom = 6.dp),
                        )
                    }

                    IosInsetGroupedCard(cornerRadius = 24.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val loadedBitmap = screenshotBitmap
                            if (loadedBitmap == null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(ios.secondaryFill)
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    IosSettingsIconBadge(icon = Icons.Rounded.PhotoLibrary, tint = ios.blue)
                                    Text(
                                        text = strings.macroScreenshotEmptyTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = ios.labelPrimary,
                                        textAlign = TextAlign.Center,
                                    )
                                    Text(
                                        text = strings.macroScreenshotEmptyBody,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ios.labelSecondary,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            } else {
                                Text(
                                    text = strings.macroTapHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ios.labelSecondary,
                                )

                                InteractiveScreenshotCanvas(
                                    bitmap = loadedBitmap,
                                    markers = prefs.unlockMarkers,
                                    onTapPlaceMarker = { xf, yf ->
                                        if (prefs.unlockMarkers.size < UserPreferencesRepository.MAX_UNLOCK_MARKERS) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onAddMarker(xf, yf)
                                        }
                                    },
                                    onMarkerDragged = onUpdateMarkerPosition,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = ios.blue.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("macro_pick_screenshot_button")
                                        .iosBounceClick(onClick = onPickScreenshot),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PhotoLibrary,
                                            contentDescription = null,
                                            tint = ios.blue,
                                            modifier = Modifier.size(19.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (loadedBitmap == null) {
                                                strings.macroPickScreenshot
                                            } else {
                                                strings.macroChangeScreenshot
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = ios.blue,
                                        )
                                    }
                                }

                                if (prefs.unlockMarkers.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = ios.red.copy(alpha = 0.12f),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("macro_clear_markers_button")
                                            .iosBounceClick(onClick = onClearMarkers),
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = strings.macroClearAll,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = ios.red,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Placed Markers List (Reorder & Delete)
                Column {
                    IosSectionHeader(title = strings.macroSectionMarkers)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
                        if (prefs.unlockMarkers.isEmpty()) {
                            Text(
                                text = strings.macroNoMarkersHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = ios.labelSecondary,
                                modifier = Modifier.padding(16.dp),
                            )
                        } else {
                            prefs.unlockMarkers.forEachIndexed { index, marker ->
                                MarkerListRow(
                                    orderNumber = index + 1,
                                    marker = marker,
                                    canMoveUp = index > 0,
                                    canMoveDown = index < prefs.unlockMarkers.lastIndex,
                                    strings = strings,
                                    onMoveUp = { onMoveMarker(index, index - 1) },
                                    onMoveDown = { onMoveMarker(index, index + 1) },
                                    onDelete = { onDeleteMarker(marker.id) },
                                )
                                if (index < prefs.unlockMarkers.lastIndex) {
                                    IosHairlineDivider()
                                }
                            }
                        }
                    }
                }

                // Playback Timing & Security Settings
                Column {
                    IosSectionHeader(title = strings.macroSectionTiming)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                IosSettingsIconBadge(icon = Icons.Rounded.Timer, tint = ios.indigo)
                                Text(
                                    text = strings.macroTapDelayTitle,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = ios.labelPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = ios.blue.copy(alpha = 0.14f),
                                ) {
                                    Text(
                                        text = "${prefs.unlockTapDelayMs} ms",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ios.blue,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Slider(
                                value = prefs.unlockTapDelayMs.toFloat(),
                                onValueChange = { raw ->
                                    val snapped = ((raw / 50f).roundToInt() * 50).coerceIn(150, 1000)
                                    onSetTapDelayMs(snapped)
                                },
                                valueRange = 150f..1000f,
                                colors = SliderDefaults.colors(
                                    thumbColor = ios.blue,
                                    activeTrackColor = ios.blue,
                                    inactiveTrackColor = ios.secondaryFill,
                                ),
                                modifier = Modifier.testTag("macro_tap_delay_slider"),
                            )
                        }

                        IosHairlineDivider()

                        IosGroupedToggleRow(
                            icon = Icons.Rounded.SwipeUp,
                            iconTint = ios.blue,
                            title = strings.macroWakeSwipeTitle,
                            subtitle = strings.macroWakeSwipeSub,
                            checked = prefs.unlockWakeAndSwipeFirst,
                            onCheckedChange = onSetWakeAndSwipeFirst,
                            switchTestTag = "macro_wake_swipe_switch",
                        )

                        IosHairlineDivider()

                        IosGroupedToggleRow(
                            icon = Icons.Rounded.Shield,
                            iconTint = if (prefs.allowUnlockByVoice) ios.orange else ios.labelSecondary,
                            title = strings.voiceAllowUnlockTitle,
                            subtitle = strings.voiceAllowUnlockSub,
                            checked = prefs.allowUnlockByVoice,
                            onCheckedChange = { wantEnable ->
                                if (wantEnable) {
                                    showSecurityDialog = true
                                } else {
                                    onSetAllowUnlockByVoice(false)
                                }
                            },
                            switchTestTag = "macro_allow_unlock_voice_switch",
                        )
                    }
                }

                // "Test macro" Primary CTA
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ios.green,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("macro_test_button")
                        .iosBounceClick(onClick = onTestMacro),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFF04140B),
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.macroTestButton,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFF04140B),
                        )
                    }
                }
            }
        }
    }

    if (showSecurityDialog) {
        IosAlertDialog(
            title = strings.voiceUnlockSecurityTitle,
            message = strings.voiceUnlockSecurityMessage,
            confirmText = strings.voiceUnlockSecurityConfirm,
            confirmColor = ios.orange,
            dismissText = strings.recCancel,
            onConfirm = {
                showSecurityDialog = false
                onSetAllowUnlockByVoice(true)
            },
            onDismiss = { showSecurityDialog = false },
        )
    }
}

@Composable
private fun AccessibilityOnboardingCard(
    isEnabled: Boolean,
    strings: UiStrings,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val ios = LocalIosColors.current
    val badgeColor: Color = if (isEnabled) ios.green else ios.orange

    IosInsetGroupedCard(
        cornerRadius = 22.dp,
        modifier = Modifier.testTag("macro_a11y_onboarding_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IosSettingsIconBadge(icon = Icons.Rounded.AccessibilityNew, tint = badgeColor)
                Text(
                    text = strings.macroA11yCardTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = ios.labelPrimary,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = badgeColor.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = if (isEnabled) {
                            strings.macroA11yEnabledBadge
                        } else {
                            strings.macroA11yDisabledBadge
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Text(
                text = strings.macroA11yOnboardingSteps,
                style = MaterialTheme.typography.bodySmall,
                color = ios.labelSecondary,
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isEnabled) ios.secondaryFill else ios.blue,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("macro_open_a11y_settings_button")
                    .iosBounceClick(onClick = onOpenAccessibilitySettings),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = strings.macroOpenA11ySettings,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (isEnabled) ios.blue else Color(0xFF04140B),
                    )
                }
            }
        }
    }
}

@Composable
private fun InteractiveScreenshotCanvas(
    bitmap: ImageBitmap,
    markers: List<TapMarker>,
    onTapPlaceMarker: (xFraction: Float, yFraction: Float) -> Unit,
    onMarkerDragged: (id: String, xFraction: Float, yFraction: Float) -> Unit,
) {
    val ios = LocalIosColors.current
    val density = LocalDensity.current
    val aspect = (bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f))
        .coerceIn(0.35f, 2.2f)

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val latestOnTap by rememberUpdatedState(onTapPlaceMarker)
    val latestOnDrag by rememberUpdatedState(onMarkerDragged)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, ios.separator.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .onSizeChanged { canvasSize = it }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0 && size.height > 0) {
                        val xf = (offset.x / size.width.toFloat()).coerceIn(0.02f, 0.98f)
                        val yf = (offset.y / size.height.toFloat()).coerceIn(0.02f, 0.98f)
                        latestOnTap(xf, yf)
                    }
                }
            }
            .testTag("macro_screenshot_canvas"),
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )

        if (canvasSize.width > 0 && canvasSize.height > 0) {
            val touchBoxPx = with(density) { 48.dp.toPx() }
            val halfBox = touchBoxPx / 2f

            markers.forEachIndexed { index, marker ->
                var localX by remember(marker.id, marker.xFraction) {
                    mutableFloatStateOf(marker.xFraction)
                }
                var localY by remember(marker.id, marker.yFraction) {
                    mutableFloatStateOf(marker.yFraction)
                }

                val pxX = (localX * canvasSize.width - halfBox).roundToInt()
                val pxY = (localY * canvasSize.height - halfBox).roundToInt()

                Box(
                    modifier = Modifier
                        .offset { IntOffset(pxX, pxY) }
                        .size(48.dp)
                        .pointerInput(marker.id, canvasSize) {
                            detectDragGestures(
                                onDragEnd = {
                                    latestOnDrag(marker.id, localX, localY)
                                },
                                onDragCancel = {
                                    latestOnDrag(marker.id, localX, localY)
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    if (canvasSize.width > 0 && canvasSize.height > 0) {
                                        localX = (localX + dragAmount.x / canvasSize.width.toFloat())
                                            .coerceIn(0.02f, 0.98f)
                                        localY = (localY + dragAmount.y / canvasSize.height.toFloat())
                                            .coerceIn(0.02f, 0.98f)
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .shadow(6.dp, CircleShape)
                            .clip(CircleShape)
                            .background(ios.blue)
                            .border(2.5.dp, Color.White, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = (index + 1).toString(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFF04140B),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkerListRow(
    orderNumber: Int,
    marker: TapMarker,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    strings: UiStrings,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val ios = LocalIosColors.current
    val xPct = (marker.xFraction * 100f).roundToInt()
    val yPct = (marker.yFraction * 100f).roundToInt()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(ios.blue),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = orderNumber.toString(),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = Color(0xFF04140B),
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "#$orderNumber · X $xPct% · Y $yPct%",
                style = MaterialTheme.typography.bodyLarge,
                color = ios.labelPrimary,
            )
            Text(
                text = String.format(java.util.Locale.US, "(%.3f, %.3f)", marker.xFraction, marker.yFraction),
                style = MaterialTheme.typography.labelSmall,
                color = ios.labelTertiary,
            )
        }

        IconButton(
            onClick = onMoveUp,
            enabled = canMoveUp,
        ) {
            Icon(
                imageVector = Icons.Rounded.ArrowUpward,
                contentDescription = strings.macroMoveUpCd,
                tint = if (canMoveUp) ios.blue else ios.labelTertiary.copy(alpha = 0.35f),
            )
        }

        IconButton(
            onClick = onMoveDown,
            enabled = canMoveDown,
        ) {
            Icon(
                imageVector = Icons.Rounded.ArrowDownward,
                contentDescription = strings.macroMoveDownCd,
                tint = if (canMoveDown) ios.blue else ios.labelTertiary.copy(alpha = 0.35f),
            )
        }

        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Rounded.Delete,
                contentDescription = strings.macroDeleteMarkerCd,
                tint = ios.red,
            )
        }
    }
}
