package com.hyperlyrics.mm.ui.tabs

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hyperlyrics.mm.common.AccentColorMode
import com.hyperlyrics.mm.common.AppStrings
import com.hyperlyrics.mm.common.ExpandedThemeStyle
import com.hyperlyrics.mm.common.MinimalLyricSlot
import com.hyperlyrics.mm.common.ModuleSettings
import com.hyperlyrics.mm.lyrics.model.TrackLyrics
import com.hyperlyrics.mm.lyrics.sync.LyricsTimelineEngine
import com.hyperlyrics.mm.ui.components.CardDivider
import com.hyperlyrics.mm.ui.components.SectionHeader
import com.hyperlyrics.mm.ui.components.SegmentedChoiceRow
import com.hyperlyrics.mm.ui.components.SettingSliderRow
import com.hyperlyrics.mm.ui.components.SettingSwitchRow
import com.hyperlyrics.mm.ui.components.SettingsGroupCard
import com.hyperlyrics.mm.ui.theme.YtmColors
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun IslandTab(
    settings: ModuleSettings,
    strings: AppStrings,
    previewTrack: TrackLyrics,
    onUpdateSettings: ((ModuleSettings) -> ModuleSettings) -> Unit
) {
    var showScreenOffPreview by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Section 1: Expanded Hyper Island (Split Player + Pin/Keep-Open Float Mode)
        SectionHeader(strings.sectionExpanded)
        SettingsGroupCard {
            SettingSwitchRow(
                title = strings.expandedSplitTitle,
                subtitle = strings.expandedSplitSubtitle,
                checked = settings.expandedLyricsEnabled,
                onCheckedChange = { v -> onUpdateSettings { it.copy(expandedLyricsEnabled = v) } }
            )
            if (settings.expandedLyricsEnabled) {
                CardDivider()
                SettingSwitchRow(
                    title = strings.pinExpandedTitle,
                    subtitle = strings.pinExpandedSubtitle,
                    checked = settings.pinExpandedIslandEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(pinExpandedIslandEnabled = v) } }
                )
                CardDivider()
                SettingSwitchRow(
                    title = strings.pinExpandedButtonTitle,
                    subtitle = strings.pinExpandedButtonSubtitle,
                    checked = settings.showPinButtonOnIsland,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(showPinButtonOnIsland = v) } }
                )
                CardDivider()
                SegmentedChoiceRow(
                    title = strings.themeTitle,
                    options = listOf(
                        ExpandedThemeStyle.YTM_DYNAMIC to strings.themeYtmDynamic,
                        ExpandedThemeStyle.YTM_PURE_DARK to strings.themeYtmDark,
                        ExpandedThemeStyle.HYPEROS_NATIVE to strings.themeNativeGlass
                    ),
                    selected = settings.expandedThemeStyle,
                    onSelect = { style -> onUpdateSettings { it.copy(expandedThemeStyle = style) } }
                )
                CardDivider()
                SegmentedChoiceRow(
                    title = strings.accentTitle,
                    options = listOf(
                        AccentColorMode.YTM_CRIMSON to strings.accentCrimson,
                        AccentColorMode.YTM_WHITE to strings.accentWhite,
                        AccentColorMode.ALBUM_ADAPTIVE to strings.accentAlbum
                    ),
                    selected = settings.accentColorMode,
                    onSelect = { mode -> onUpdateSettings { it.copy(accentColorMode = mode) } }
                )
                CardDivider()
                SettingSliderRow(
                    title = strings.splitRatioTitle,
                    valueLabel = "${settings.leftPaneRatioPercent}% / ${100 - settings.leftPaneRatioPercent}%",
                    value = settings.leftPaneRatioPercent.toFloat(),
                    valueRange = 38f..52f,
                    steps = 13,
                    onValueChange = { v ->
                        onUpdateSettings { it.copy(leftPaneRatioPercent = v.roundToInt()) }
                    }
                )
                CardDivider()
                SettingSliderRow(
                    title = strings.expandedFontTitle,
                    valueLabel = "${"%.1f".format(settings.expandedFontSizeSp)} sp",
                    value = settings.expandedFontSizeSp,
                    valueRange = 11f..18f,
                    steps = 13,
                    onValueChange = { v ->
                        val snapped = (v * 2f).roundToInt() / 2f
                        onUpdateSettings { it.copy(expandedFontSizeSp = snapped) }
                    }
                )
                CardDivider()
                SettingSwitchRow(
                    title = strings.showLikeTitle,
                    subtitle = strings.showLikeSubtitle,
                    checked = settings.showLikeButton,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(showLikeButton = v) } }
                )
                CardDivider()
                SettingSwitchRow(
                    title = strings.tapToSeekTitle,
                    subtitle = strings.tapToSeekSubtitle,
                    checked = settings.tapLyricToSeek,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(tapLyricToSeek = v) } }
                )
                CardDivider()
                SettingSwitchRow(
                    title = strings.interludeDotsTitle,
                    subtitle = strings.interludeDotsSubtitle,
                    checked = settings.showInterludeDots,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(showInterludeDots = v) } }
                )
            }
        }

        // Section 2: Minimal / Collapsed Island
        SectionHeader(strings.sectionMinimal)
        SettingsGroupCard {
            SettingSwitchRow(
                title = strings.minimalEnabledTitle,
                subtitle = strings.minimalEnabledSubtitle,
                checked = settings.minimalLyricsEnabled,
                onCheckedChange = { v -> onUpdateSettings { it.copy(minimalLyricsEnabled = v) } }
            )
            if (settings.minimalLyricsEnabled) {
                CardDivider()
                SegmentedChoiceRow(
                    title = strings.minimalSlotTitle,
                    options = listOf(
                        MinimalLyricSlot.RIGHT to strings.slotRight,
                        MinimalLyricSlot.LEFT to strings.slotLeft
                    ),
                    selected = settings.minimalSlot,
                    onSelect = { slot -> onUpdateSettings { it.copy(minimalSlot = slot) } }
                )
                CardDivider()
                SettingSliderRow(
                    title = strings.minimalFontTitle,
                    valueLabel = "${"%.1f".format(settings.minimalFontSizeSp)} sp",
                    value = settings.minimalFontSizeSp,
                    valueRange = 9.0f..13.5f,
                    steps = 8,
                    onValueChange = { v ->
                        val snapped = (v * 2f).roundToInt() / 2f
                        onUpdateSettings { it.copy(minimalFontSizeSp = snapped) }
                    }
                )
                CardDivider()
                SettingSliderRow(
                    title = strings.minimalMaxWidthTitle,
                    valueLabel = "${settings.minimalMaxWidthDp} dp",
                    value = settings.minimalMaxWidthDp.toFloat(),
                    valueRange = 80f..200f,
                    steps = 23,
                    onValueChange = { v ->
                        onUpdateSettings { it.copy(minimalMaxWidthDp = (v / 5f).roundToInt() * 5) }
                    }
                )
                CardDivider()
                SettingSwitchRow(
                    title = strings.unlockWidthTitle,
                    subtitle = strings.unlockWidthSubtitle,
                    checked = settings.unlockIslandWidthLimit,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(unlockIslandWidthLimit = v) } }
                )
            }
        }

        // Section 3: Screen-Off Flowing Lyrics (Pure-Black OLED Canvas, Zero AOD Trigger)
        SectionHeader(strings.sectionScreenOff)
        SettingsGroupCard {
            SettingSwitchRow(
                title = strings.screenOffEnabledTitle,
                subtitle = strings.screenOffEnabledSubtitle,
                checked = settings.screenOffLyricsEnabled,
                onCheckedChange = { v -> onUpdateSettings { it.copy(screenOffLyricsEnabled = v) } }
            )
            if (settings.screenOffLyricsEnabled) {
                CardDivider()
                SettingSliderRow(
                    title = strings.screenOffBrightnessTitle,
                    valueLabel = "${settings.screenOffBrightnessPercent}%",
                    value = settings.screenOffBrightnessPercent.toFloat(),
                    valueRange = 5f..40f,
                    steps = 34,
                    onValueChange = { v ->
                        onUpdateSettings { it.copy(screenOffBrightnessPercent = v.roundToInt()) }
                    }
                )
                CardDivider()
                SettingSliderRow(
                    title = strings.screenOffFontTitle,
                    valueLabel = "${"%.0f".format(settings.screenOffFontSizeSp)} sp",
                    value = settings.screenOffFontSizeSp,
                    valueRange = 18f..32f,
                    steps = 13,
                    onValueChange = { v ->
                        onUpdateSettings { it.copy(screenOffFontSizeSp = v.roundToInt().toFloat()) }
                    }
                )
                CardDivider()
                SettingSwitchRow(
                    title = strings.screenOffTrackInfoTitle,
                    subtitle = strings.screenOffTrackInfoSubtitle,
                    checked = settings.screenOffShowTrackInfo,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(screenOffShowTrackInfo = v) } }
                )
                CardDivider()
                SegmentedChoiceRow(
                    title = strings.screenOffTimeoutTitle,
                    options = listOf(
                        5 to strings.screenOffTimeout5m,
                        15 to strings.screenOffTimeout15m,
                        30 to strings.screenOffTimeout30m,
                        0 to strings.screenOffTimeoutUnlimited
                    ),
                    selected = settings.screenOffTimeoutMinutes,
                    onSelect = { mins -> onUpdateSettings { it.copy(screenOffTimeoutMinutes = mins) } }
                )
                CardDivider()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    OutlinedButton(
                        onClick = { showScreenOffPreview = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = YtmColors.CrimsonSoft,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = strings.screenOffPreviewBtn,
                            color = Color.White,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }
        }
    }

    if (showScreenOffPreview) {
        ScreenOffLyricsPreviewDialog(
            settings = settings,
            track = previewTrack,
            strings = strings,
            onDismiss = { showScreenOffPreview = false }
        )
    }
}

@Composable
private fun ScreenOffLyricsPreviewDialog(
    settings: ModuleSettings,
    track: TrackLyrics,
    strings: AppStrings,
    onDismiss: () -> Unit
) {
    val maxDuration = remember(track) {
        val lastEnd = track.lines.maxOfOrNull { maxOf(it.endTimeMs, it.startTimeMs + 3500L) } ?: 36_000L
        if (track.durationMs > 0L && track.durationMs <= lastEnd + 30_000L) track.durationMs else lastEnd.coerceAtLeast(10_000L)
    }
    var positionMs by remember(track) {
        val firstVocal = track.lines.firstOrNull { !it.isInterlude }?.startTimeMs ?: 0L
        mutableLongStateOf(firstVocal)
    }
    LaunchedEffect(track) {
        while (true) {
            delay(80L)
            val next = positionMs + 80L
            positionMs = if (next >= maxDuration) {
                track.lines.firstOrNull { !it.isInterlude }?.startTimeMs ?: 0L
            } else {
                next
            }
        }
    }
    val snapshot = remember(track, positionMs, settings.syncOffsetMs) {
        LyricsTimelineEngine.resolve(track, positionMs, settings.syncOffsetMs, maxDuration)
    }
    val listState = rememberLazyListState()
    LaunchedEffect(snapshot.activeIndex) {
        if (snapshot.activeIndex in track.lines.indices) {
            listState.animateScrollToItem((snapshot.activeIndex - 2).coerceAtLeast(0))
        }
    }

    // Visual preview dimmer reflecting chosen screen-off brightness percentage
    val visualAlpha = (0.45f + (settings.screenOffBrightnessPercent / 40f) * 0.55f).coerceIn(0.45f, 1f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable { onDismiss() }
                .padding(horizontal = 28.dp, vertical = 64.dp)
                .alpha(visualAlpha),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (settings.screenOffShowTrackInfo) {
                Text(
                    text = track.title,
                    color = Color(0x66FFFFFF),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = track.artist,
                    color = Color(0x47FFFFFF),
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.16f to Color.Black,
                                0.80f to Color.Black,
                                1f to Color.Transparent
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    item { Spacer(modifier = Modifier.height(90.dp)) }
                    itemsIndexed(track.lines) { index, line ->
                        val isActive = index == snapshot.activeIndex
                        val targetAlpha = when {
                            isActive -> 0.96f
                            index < snapshot.activeIndex -> 0.22f
                            index == snapshot.activeIndex + 1 -> 0.40f
                            else -> 0.16f
                        }
                        val animatedAlpha by animateFloatAsState(
                            targetValue = targetAlpha,
                            animationSpec = tween(260),
                            label = "screen_off_preview_alpha"
                        )
                        Text(
                            text = if (line.isInterlude) "• • •" else line.text,
                            color = if (line.isInterlude && isActive) YtmColors.Crimson else Color.White,
                            fontSize = if (isActive) settings.screenOffFontSizeSp.sp else (settings.screenOffFontSizeSp * 0.84f).sp,
                            lineHeight = (settings.screenOffFontSizeSp * 1.26f).sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(animatedAlpha)
                        )
                    }
                    item { Spacer(modifier = Modifier.height(90.dp)) }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = strings.screenOffWakeHint,
                color = Color(0x55FFFFFF),
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}
