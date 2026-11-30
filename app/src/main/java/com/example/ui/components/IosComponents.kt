package com.example.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.audio.BtInputDevice
import com.example.audio.PairedBtDevice
import com.example.ui.i18n.UiStrings
import com.example.ui.theme.LocalIosColors
import kotlin.math.PI
import kotlin.math.sin

/**
 * Spring press scale-down (0.96f) for tactile iOS button feel.
 */
fun Modifier.iosBounceClick(
    enabled: Boolean = true,
    scaleDown: Float = 0.96f,
    onClick: () -> Unit,
): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "ios_press_scale",
    )
    val haptics = LocalHapticFeedback.current

    this
        .scale(scale)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    waitForUpOrCancellation()
                    pressed = false
                }
            }
        }
        .clickable(
            enabled = enabled,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        )
}

/**
 * Authentic Apple iOS 17/18 pill switch (#34C759 green ON, gray OFF) with bouncy spring thumb & haptics.
 */
@Composable
fun IosSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    large: Boolean = false,
    contentDescriptionText: String? = null,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current

    val trackWidth = if (large) 64.dp else 52.dp
    val trackHeight = if (large) 38.dp else 32.dp
    val thumbDiameter = if (large) 32.dp else 27.dp
    val thumbPadding = if (large) 3.dp else 2.5.dp

    val trackColor by animateColorAsState(
        targetValue = if (checked) ios.green else ios.switchTrackOff,
        animationSpec = tween(durationMillis = 200),
        label = "ios_switch_track",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackWidth - thumbDiameter - thumbPadding * 2 else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "ios_switch_thumb",
    )

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .alpha(if (enabled) 1f else 0.45f)
            .semantics {
                if (contentDescriptionText != null) {
                    contentDescription = contentDescriptionText
                }
            }
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(!checked)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(trackWidth)
                .height(trackHeight)
                .clip(CircleShape)
                .background(trackColor)
                .padding(thumbPadding),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(thumbDiameter)
                    .shadow(
                        elevation = 3.dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = 0.22f),
                        spotColor = Color.Black.copy(alpha = 0.25f),
                    )
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

@Composable
fun IosSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = ios.labelTertiary,
        modifier = modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp, top = 4.dp),
    )
}

@Composable
fun IosInsetGroupedCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIosColors.current
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (ios.isDark) 0.dp else 10.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.06f),
                spotColor = Color.Black.copy(alpha = 0.08f),
            ),
        shape = shape,
        color = ios.cardSurface,
    ) {
        Column(content = content)
    }
}

@Composable
fun IosHairlineDivider(
    startIndent: Dp = 60.dp,
) {
    val ios = LocalIosColors.current
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent),
        thickness = 0.5.dp,
        color = ios.separator.copy(alpha = if (ios.isDark) 0.7f else 0.55f),
    )
}

@Composable
fun IosSettingsIconBadge(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
fun IosGroupedNavigationRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    valueText: String? = null,
    valueColor: Color? = null,
    showChevron: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosSettingsIconBadge(icon = icon, tint = iconTint)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = ios.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.labelSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!valueText.isNullOrBlank()) {
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium,
                color = valueColor ?: ios.labelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ios.labelTertiary.copy(alpha = 0.7f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
fun IosGroupedToggleRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    switchTestTag: String? = null,
) {
    val ios = LocalIosColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosSettingsIconBadge(icon = icon, tint = iconTint)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = ios.labelPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.labelSecondary,
                )
            }
        }
        IosSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            contentDescriptionText = title,
            modifier = if (switchTestTag != null) Modifier.testTag(switchTestTag) else Modifier,
        )
    }
}

/**
 * Translucent frosted iOS top navigation bar with blur (API 31+) & smooth collapsed title fade-in.
 */
@Composable
fun IosFrostedTopBar(
    title: String,
    collapsedFraction: Float,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val showCollapsed = collapsedFraction > 0.35f
    val barAlpha by animateFloatAsState(
        targetValue = if (showCollapsed) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "top_bar_alpha",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Frosted glass backdrop
        if (barAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(barAlpha)
                    .then(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.blur(24.dp)
                        } else {
                            Modifier
                        },
                    )
                    .background(ios.glassChrome),
            )
            HorizontalDivider(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .alpha(barAlpha),
                thickness = 0.5.dp,
                color = ios.separator.copy(alpha = 0.5f),
            )
        }

        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = ios.labelPrimary,
            modifier = Modifier.alpha(barAlpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

data class IosTabItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
    val testTag: String,
)

/**
 * Translucent frosted iOS bottom tab bar with blur layer (API 31+) and safe navigation bar insets.
 */
@Composable
fun IosFrostedBottomTabBar(
    tabs: List<IosTabItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current

    Box(modifier = modifier.fillMaxWidth()) {
        // Frosted backdrop extending into navigation bar inset
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Modifier.blur(26.dp)
                    } else {
                        Modifier
                    },
                )
                .background(ios.glassChrome),
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    if (ios.isDark) Color(0xD8141416) else Color(0xDCF8F8FA),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = ios.separator.copy(alpha = 0.55f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val selected = tab.id == selectedId
                    val tint by animateColorAsState(
                        targetValue = if (selected) ios.blue else ios.labelTertiary,
                        animationSpec = tween(160),
                        label = "tab_tint_${tab.id}",
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.06f else 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                        label = "tab_scale_${tab.id}",
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .testTag(tab.testTag)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    if (!selected) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onSelect(tab.id)
                                },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier
                                    .size(24.dp)
                                    .scale(iconScale),
                            )
                            if (tab.badgeCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .offset(x = 8.dp, y = (-3).dp)
                                        .clip(CircleShape)
                                        .background(ios.red)
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                ) {
                                    Text(
                                        text = if (tab.badgeCount > 99) "99+" else tab.badgeCount.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = tint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Gentle animated acoustic waveform for active Bluetooth mic / recording feedback.
 */
@Composable
fun GentleWaveformView(
    active: Boolean,
    accentColor: Color,
    amplitudes: List<Float>? = null,
    barCount: Int = 28,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val transition = rememberInfiniteTransition(label = "gentle_wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wave_phase",
    )

    val idleColor = ios.separator.copy(alpha = 0.45f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp),
    ) {
        val count = amplitudes?.size?.coerceAtLeast(1) ?: barCount
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2.5f)
        val centerY = size.height / 2f

        for (i in 0 until count) {
            val norm = when {
                !active -> 0.14f
                amplitudes != null -> amplitudes[i].coerceIn(0.12f, 1f)
                else -> {
                    val env = sin(PI * (i.toFloat() / (count - 1).coerceAtLeast(1))).toFloat()
                    val wave = 0.5f + 0.5f * sin(phase + i * 0.55f)
                    (0.16f + 0.72f * env * wave).coerceIn(0.14f, 0.95f)
                }
            }
            val barH = (size.height * norm).coerceAtLeast(4.dp.toPx())
            val x = i * (barWidth + gap)
            val top = centerY - barH / 2f
            drawRoundRect(
                color = if (active) accentColor.copy(alpha = 0.38f + 0.62f * norm) else idleColor,
                topLeft = Offset(x, top),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

/**
 * Apple iOS-style centered alert dialog with rounded corners and hairline action dividers.
 */
@Composable
fun IosAlertDialog(
    title: String,
    message: String,
    confirmText: String,
    confirmColor: Color,
    dismissText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ios = LocalIosColors.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = ios.cardSurface,
            modifier = Modifier.fillMaxWidth(0.9f),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = ios.labelPrimary,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ios.labelSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = ios.separator.copy(alpha = 0.6f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = dismissText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = ios.blue,
                        )
                    }
                    VerticalDivider(thickness = 0.5.dp, color = ios.separator.copy(alpha = 0.6f))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .testTag("ios_dialog_confirm")
                            .clickable(onClick = onConfirm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = confirmText,
                            style = MaterialTheme.typography.titleLarge,
                            color = confirmColor,
                        )
                    }
                }
            }
        }
    }
}

/**
 * iOS-style ModalBottomSheet with drag handle for choosing preferred earbuds from connected & paired devices.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EarbudPickerBottomSheet(
    strings: UiStrings,
    connectedDevices: List<BtInputDevice>,
    pairedDevices: List<PairedBtDevice>,
    selectedAddress: String?,
    selectedName: String?,
    onSelect: (address: String?, name: String?) -> Unit,
    onRefresh: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ios = LocalIosColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ios.groupedBackground,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = ios.separator) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.sheetTitleEarbuds,
                    style = MaterialTheme.typography.headlineMedium,
                    color = ios.labelPrimary,
                )
                IconButton(onClick = onRefresh) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = strings.refresh,
                        tint = ios.blue,
                    )
                }
            }

            // Auto / Any Connected option
            val isAnySelected = selectedAddress.isNullOrBlank() && selectedName.isNullOrBlank()
            IosInsetGroupedCard {
                EarbudSheetRow(
                    title = strings.sheetAnyDevice,
                    badgeText = null,
                    badgeColor = ios.blue,
                    isSelected = isAnySelected,
                    onClick = {
                        onSelect(null, null)
                        onDismiss()
                    },
                )
            }

            if (connectedDevices.isNotEmpty()) {
                Column {
                    IosSectionHeader(title = strings.sheetConnectedSection)
                    IosInsetGroupedCard {
                        connectedDevices.forEachIndexed { idx, device ->
                            val isSelected = (!selectedAddress.isNullOrBlank() &&
                                device.address.equals(selectedAddress, ignoreCase = true)) ||
                                (!selectedName.isNullOrBlank() &&
                                    device.name.equals(selectedName, ignoreCase = true))
                            EarbudSheetRow(
                                title = device.name,
                                badgeText = strings.sheetConnectedTag,
                                badgeColor = ios.green,
                                isSelected = isSelected,
                                onClick = {
                                    onSelect(device.address ?: "id:${device.id}", device.name)
                                    onDismiss()
                                },
                            )
                            if (idx < connectedDevices.lastIndex) {
                                IosHairlineDivider()
                            }
                        }
                    }
                }
            }

            val remainingPaired = pairedDevices.filter { paired ->
                connectedDevices.none { conn ->
                    (!conn.address.isNullOrBlank() && conn.address.equals(paired.address, ignoreCase = true)) ||
                        conn.name.equals(paired.name, ignoreCase = true)
                }
            }

            if (remainingPaired.isNotEmpty()) {
                Column {
                    IosSectionHeader(title = strings.sheetPairedSection)
                    IosInsetGroupedCard {
                        remainingPaired.forEachIndexed { idx, paired ->
                            val isSelected = (!selectedAddress.isNullOrBlank() &&
                                paired.address.equals(selectedAddress, ignoreCase = true)) ||
                                (!selectedName.isNullOrBlank() &&
                                    paired.name.equals(selectedName, ignoreCase = true))
                            EarbudSheetRow(
                                title = paired.name,
                                badgeText = strings.sheetPairedTag,
                                badgeColor = ios.labelTertiary,
                                isSelected = isSelected,
                                onClick = {
                                    onSelect(paired.address, paired.name)
                                    onDismiss()
                                },
                            )
                            if (idx < remainingPaired.lastIndex) {
                                IosHairlineDivider()
                            }
                        }
                    }
                }
            }

            if (connectedDevices.isEmpty() && pairedDevices.isEmpty()) {
                IosInsetGroupedCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IosSettingsIconBadge(icon = Icons.Rounded.BluetoothAudio, tint = ios.blue)
                        Text(
                            text = strings.sheetEmptyTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = ios.labelPrimary,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = strings.sheetEmptyBody,
                            style = MaterialTheme.typography.bodySmall,
                            color = ios.labelSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // Open Android Bluetooth Settings button
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = ios.blue.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .iosBounceClick {
                        onDismiss()
                        onOpenBluetoothSettings()
                    },
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bluetooth,
                        contentDescription = null,
                        tint = ios.blue,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = strings.bluetoothSettings,
                        style = MaterialTheme.typography.titleMedium,
                        color = ios.blue,
                    )
                }
            }
        }
    }
}

@Composable
private fun EarbudSheetRow(
    title: String,
    badgeText: String?,
    badgeColor: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosSettingsIconBadge(
            icon = Icons.Rounded.HeadsetMic,
            tint = if (isSelected) ios.blue else ios.labelSecondary,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = ios.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badgeText != null) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.bodySmall,
                    color = badgeColor,
                )
            }
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = ios.blue,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
