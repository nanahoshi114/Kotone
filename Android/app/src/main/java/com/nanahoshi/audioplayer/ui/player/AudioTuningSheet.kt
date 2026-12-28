package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.playback.AbLoopState
import com.nanahoshi.audioplayer.playback.ChannelMode
import com.nanahoshi.audioplayer.playback.ChannelStatus
import com.nanahoshi.audioplayer.playback.PlaybackTuning
import com.nanahoshi.audioplayer.playback.SEEK_STEP_PRESETS_SECONDS
import com.nanahoshi.audioplayer.ui.components.AppFilterChip
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.ModalSheetHeader
import com.nanahoshi.audioplayer.ui.components.formatDuration
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val playbackSpeedPresets = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
internal val loudnessBoostPresetMbs = listOf(0, 300, 600, 900, 1200)
internal val pauseRewindSecondOptions = listOf(3, 5, 8, 10)

@Composable
internal fun formatLoudnessGainDb(levelMb: Int): String {
    val db = (levelMb.coerceIn(0, 1200) / 100f).roundToInt()
    return if (db <= 0) {
        stringResource(R.string.player_loudness_boost_gain_zero)
    } else {
        stringResource(R.string.player_loudness_boost_gain_plus, db)
    }
}

internal fun formatSpeedShort(speed: Float): String {
    val rounded = (speed * 100f).roundToInt() / 100f
    return when {
        abs(rounded - rounded.roundToInt()) < 0.005f -> String.format(Locale.US, "%.1f", rounded)
        abs(rounded * 10f - (rounded * 10f).roundToInt()) < 0.05f -> String.format(Locale.US, "%.1f", rounded)
        else -> String.format(Locale.US, "%.2f", rounded)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AudioTuningSheet(
    repeatMode: Int,
    onRepeatModeChange: (Int) -> Unit,
    playbackSpeed: Float,
    onPlaybackSpeedChange: (Float) -> Unit,
    channelMode: ChannelMode,
    channelStatus: ChannelStatus,
    onChannelModeChange: (ChannelMode) -> Unit,
    onDismiss: () -> Unit,
    abLoop: AbLoopState = AbLoopState(),
    onSetAbLoopA: () -> Unit = {},
    onSetAbLoopB: () -> Unit = {},
    onClearAbLoop: () -> Unit = {},
    playbackTuning: PlaybackTuning = PlaybackTuning(),
    onBalanceChange: (Float) -> Unit = {},
    onPeakProtectionChange: (Boolean) -> Unit = {},
    onLoudnessBoostEnabledChange: (Boolean) -> Unit = {},
    onLoudnessBoostLevelMbChange: (Int) -> Unit = {},
    onPauseRewindEnabledChange: (Boolean) -> Unit = {},
    onPauseRewindSecondsChange: (Int) -> Unit = {},
    onSeekStepSecondsChange: (Int) -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        sheetGesturesEnabled = false,
    ) {
        ModalSheetHeader(
            title = stringResource(R.string.player_audio_tuning),
            onDismiss = onDismiss,
            showDivider = false,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.player_repeat_mode),
                style = MaterialTheme.typography.titleMedium,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    Player.REPEAT_MODE_OFF to R.string.player_repeat_off,
                    Player.REPEAT_MODE_ONE to R.string.player_repeat_one,
                    Player.REPEAT_MODE_ALL to R.string.player_repeat_all,
                ).forEach { (mode, labelRes) ->
                    AppFilterChip(
                        selected = repeatMode == mode,
                        onClick = { onRepeatModeChange(mode) },
                        label = stringResource(labelRes),
                    )
                }
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.player_playback_speed),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.player_speed_value, playbackSpeed),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                playbackSpeedPresets.forEach { preset ->
                    AppFilterChip(
                        selected = abs(playbackSpeed - preset) < 0.02f,
                        onClick = { onPlaybackSpeedChange(preset) },
                        label = stringResource(R.string.player_speed_short, formatSpeedShort(preset)),
                    )
                }
            }
            Slider(
                value = playbackSpeed.coerceIn(0.75f, 2.0f),
                onValueChange = { raw ->
                    val snapped = ((raw * 20f).roundToInt() / 20f).coerceIn(0.75f, 2.0f)
                    onPlaybackSpeedChange(snapped)
                },
                valueRange = 0.75f..2.0f,
                modifier = Modifier.fillMaxWidth(),
            )
            HorizontalDivider()
            Text(
                text = stringResource(R.string.player_channel_mode),
                style = MaterialTheme.typography.titleMedium,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    ChannelMode.NORMAL to R.string.player_channel_normal,
                    ChannelMode.SWAP_LR to R.string.player_channel_swap_lr,
                    ChannelMode.MONO_MIX to R.string.player_channel_mono_mix,
                ).forEach { (mode, labelRes) ->
                    AppFilterChip(
                        selected = channelMode == mode,
                        onClick = { onChannelModeChange(mode) },
                        label = stringResource(labelRes),
                    )
                }
            }
            BalanceControls(playbackTuning.channelBalance, onBalanceChange)
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(playbackTuning.peakProtection, role = Role.Switch, onValueChange = onPeakProtectionChange),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(R.string.player_peak_protection), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.player_peak_protection_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = playbackTuning.peakProtection, onCheckedChange = null)
            }
            val needsPcm = channelMode != ChannelMode.NORMAL || playbackTuning.channelBalance != 0f ||
                playbackTuning.peakProtection
            if (needsPcm && channelStatus == ChannelStatus.BYPASSED) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(
                                if (playbackTuning.peakProtection) R.string.player_peak_bypassed
                                else R.string.player_channel_bypassed_notice,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = playbackTuning.loudnessBoostEnabled,
                        role = Role.Switch,
                        onValueChange = onLoudnessBoostEnabledChange,
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.player_loudness_boost),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (playbackTuning.loudnessBoostEnabled) {
                        Text(
                            text = formatLoudnessGainDb(playbackTuning.loudnessBoostLevelMb),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Switch(
                    checked = playbackTuning.loudnessBoostEnabled,
                    onCheckedChange = null,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                loudnessBoostPresetMbs.forEach { presetMb ->
                    AppFilterChip(
                        selected = playbackTuning.loudnessBoostLevelMb == presetMb,
                        enabled = playbackTuning.loudnessBoostEnabled,
                        onClick = { onLoudnessBoostLevelMbChange(presetMb) },
                        label = formatLoudnessGainDb(presetMb),
                    )
                }
            }
            Slider(
                value = playbackTuning.loudnessBoostLevelMb.coerceIn(0, 1200).toFloat(),
                onValueChange = { raw ->
                    val snapped = ((raw / 100f).roundToInt() * 100).coerceIn(0, 1200)
                    onLoudnessBoostLevelMbChange(snapped)
                },
                enabled = playbackTuning.loudnessBoostEnabled,
                valueRange = 0f..1200f,
                steps = 11,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.player_loudness_boost_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = playbackTuning.pauseRewindEnabled,
                        role = Role.Switch,
                        onValueChange = onPauseRewindEnabledChange,
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.player_pause_rewind),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Switch(
                    checked = playbackTuning.pauseRewindEnabled,
                    onCheckedChange = null,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pauseRewindSecondOptions.forEach { sec ->
                    AppFilterChip(
                        selected = playbackTuning.pauseRewindSeconds == sec,
                        enabled = playbackTuning.pauseRewindEnabled,
                        onClick = { onPauseRewindSecondsChange(sec) },
                        label = stringResource(R.string.player_pause_rewind_seconds_option, sec),
                    )
                }
            }
            Text(
                text = stringResource(R.string.player_pause_rewind_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            Text(
                text = stringResource(R.string.player_seek_step),
                style = MaterialTheme.typography.titleMedium,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SEEK_STEP_PRESETS_SECONDS.forEach { sec ->
                    AppFilterChip(
                        selected = playbackTuning.seekStepSeconds == sec,
                        onClick = { onSeekStepSecondsChange(sec) },
                        label = stringResource(R.string.player_seek_step_seconds_option, sec),
                    )
                }
            }
            HorizontalDivider()
            Text(
                text = stringResource(R.string.player_ab_loop),
                style = MaterialTheme.typography.titleMedium,
            )
            val abStatusText = when {
                abLoop.isActive && abLoop.pointAMs != null && abLoop.pointBMs != null -> stringResource(
                    R.string.player_ab_loop_range,
                    formatDuration(abLoop.pointAMs),
                    formatDuration(abLoop.pointBMs),
                )
                abLoop.hasA && abLoop.pointAMs != null -> stringResource(
                    R.string.player_ab_loop_point_a,
                    formatDuration(abLoop.pointAMs),
                )
                else -> stringResource(R.string.player_ab_loop_inactive)
            }
            Text(
                text = abStatusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (abLoop.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppOutlinedButton(
                    text = stringResource(R.string.player_ab_loop_set_a),
                    onClick = onSetAbLoopA,
                )
                AppOutlinedButton(
                    text = stringResource(R.string.player_ab_loop_set_b),
                    onClick = onSetAbLoopB,
                    enabled = abLoop.hasA,
                )
                AppOutlinedButton(
                    text = stringResource(R.string.player_ab_loop_clear),
                    onClick = onClearAbLoop,
                    enabled = abLoop.hasA || abLoop.isActive,
                    destructive = true,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BalanceControls(value: Float, change: (Float) -> Unit, modifier: Modifier = Modifier) {
    val center = stringResource(R.string.player_balance_center)
    val left = stringResource(R.string.player_balance_left)
    val right = stringResource(R.string.player_balance_right)
    val label = if (value == 0f) center else stringResource(
        R.string.player_balance_amount, if (value < 0f) left else right, (kotlin.math.abs(value) * 100).roundToInt(),
    )
    Column(modifier) {
        val title = stringResource(R.string.player_balance, label)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Slider(
            value = value,
            onValueChange = change,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = title },
            valueRange = -1f..1f,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((preset, text) in listOf(-1f to left, 0f to center, 1f to right)) {
                AppFilterChip(selected = value == preset, onClick = { change(preset) }, label = text)
            }
        }
    }
}
