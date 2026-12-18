package com.nanahoshi.audioplayer.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.BedtimeAnchor
import com.nanahoshi.audioplayer.playback.SleepTimerState
import com.nanahoshi.audioplayer.ui.components.AppFilterChip
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.AppTonalButton
import com.nanahoshi.audioplayer.ui.components.LabelBadge
import com.nanahoshi.audioplayer.ui.components.formatDuration
import com.nanahoshi.audioplayer.ui.theme.LocalReduceMotion

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepTimerDialog(
    onDismiss: () -> Unit,
    onStartMinutes: (Int) -> Unit,
    onStartCustomMs: (Long) -> Unit,
    onStartAtTrackEnd: () -> Unit,
    onStartAtChapterEnd: () -> Unit,
    sleepTimerState: SleepTimerState = SleepTimerState.Off,
    remainingMs: Long? = null,
    hasChapters: Boolean = false,
    onCancelTimer: (() -> Unit)? = null,
    bedtimeAnchor: BedtimeAnchor? = null,
    onRestoreBedtimeAnchor: (() -> Unit)? = null,
    onExtendTimer: (() -> Unit)? = null,
) {
    var customExpanded by remember { mutableStateOf(false) }
    var minutes by remember { mutableStateOf("") }
    var seconds by remember { mutableStateOf("") }
    val reduce = LocalReduceMotion.current
    val input = validateSleepTimerInput(minutes, seconds)
    val active = sleepTimerState != SleepTimerState.Off || remainingMs != null
    val activeText = when (sleepTimerState) {
        is SleepTimerState.EndOfTrack -> stringResource(R.string.player_sleep_active_end_of_track)
        is SleepTimerState.EndOfChapter -> stringResource(R.string.player_sleep_active_end_of_chapter)
        is SleepTimerState.Minutes -> stringResource(
            R.string.player_sleep_timer_active_remaining,
            formatDuration(remainingMs ?: sleepTimerState.totalMs),
        )
        SleepTimerState.Off -> remainingMs?.let {
            stringResource(R.string.player_sleep_timer_active_remaining, formatDuration(it))
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_sleep_timer)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (active && activeText != null) {
                    val canExtend = sleepTimerState is SleepTimerState.Minutes && onExtendTimer != null
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(bottom = if (onCancelTimer != null) 0.dp else 12.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.Timer,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = activeText,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (canExtend) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    AppOutlinedButton(
                                        text = stringResource(R.string.player_sleep_extend_10m),
                                        onClick = onExtendTimer,
                                        compact = true,
                                    )
                                }
                            }
                        }
                    }
                    if (onCancelTimer != null) {
                        AppTonalButton(
                            text = stringResource(R.string.player_cancel_timer),
                            onClick = {
                                onCancelTimer()
                                onDismiss()
                            },
                            destructive = true,
                            leadingIcon = Icons.Default.Close,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
                        )
                    }
                }
                if (bedtimeAnchor != null && onRestoreBedtimeAnchor != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.player_bedtime_anchor_card_title),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = bedtimeAnchor.titleSnapshot.ifBlank {
                                        stringResource(R.string.player_now_playing)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                LabelBadge(
                                    text = formatDuration(bedtimeAnchor.positionMs),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                AppOutlinedButton(
                                    text = stringResource(R.string.player_bedtime_anchor_restore),
                                    onClick = {
                                        onRestoreBedtimeAnchor()
                                        onDismiss()
                                    },
                                    compact = true,
                                )
                            }
                        }
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    sleepTimerPresets.forEach { preset ->
                        val isPresetActive = (sleepTimerState as? SleepTimerState.Minutes)?.totalMs == preset * 60_000L
                        AppFilterChip(
                            selected = isPresetActive,
                            onClick = {
                                onStartMinutes(preset)
                                onDismiss()
                            },
                            label = stringResource(R.string.player_timer_preset_minutes, preset),
                        )
                    }
                    AppFilterChip(
                        selected = sleepTimerState is SleepTimerState.EndOfTrack,
                        onClick = {
                            onStartAtTrackEnd()
                            onDismiss()
                        },
                        label = stringResource(R.string.player_sleep_end_of_track),
                    )
                    if (hasChapters) {
                        AppFilterChip(
                            selected = sleepTimerState is SleepTimerState.EndOfChapter,
                            onClick = {
                                onStartAtChapterEnd()
                                onDismiss()
                            },
                            label = stringResource(R.string.player_sleep_end_of_chapter),
                        )
                    }
                }
                AppTextButton(
                    text = stringResource(R.string.player_sleep_custom_duration),
                    onClick = { customExpanded = !customExpanded },
                    trailingIcon = if (customExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    modifier = Modifier.padding(top = 8.dp).align(Alignment.CenterHorizontally),
                )
                AnimatedVisibility(
                    visible = customExpanded,
                    enter = if (reduce) EnterTransition.None else expandVertically() + fadeIn(),
                    exit = if (reduce) ExitTransition.None else shrinkVertically() + fadeOut(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = minutes,
                            onValueChange = { minutes = it.filter(Char::isDigit).take(4) },
                            label = { Text(stringResource(R.string.player_timer_minutes)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = seconds,
                            onValueChange = { seconds = it.filter(Char::isDigit).take(2) },
                            label = { Text(stringResource(R.string.player_timer_seconds)) },
                            singleLine = true,
                            isError = input.secondsOutOfRange,
                            supportingText = if (input.secondsOutOfRange) {
                                { Text(stringResource(R.string.player_timer_seconds_error)) }
                            } else {
                                null
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (customExpanded) {
                AppPrimaryButton(
                    text = stringResource(R.string.player_start_timer),
                    onClick = {
                        onStartCustomMs(input.totalMs)
                        onDismiss()
                    },
                    enabled = input.valid,
                )
            }
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.common_close),
                onClick = onDismiss,
            )
        },
    )
}

private val sleepTimerPresets = listOf(15, 30, 45, 60)
