package com.nanahoshi.audioplayer.ui.player

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.playback.LoadedSubtitles
import com.nanahoshi.audioplayer.playback.SubtitleDisplayMode
import com.nanahoshi.audioplayer.playback.SubtitleExportFormat
import com.nanahoshi.audioplayer.playback.SubtitleExportSnapshot
import com.nanahoshi.audioplayer.playback.hasTranslation
import com.nanahoshi.audioplayer.text.asString
import com.nanahoshi.audioplayer.ui.components.AppFilterChip
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.ConfirmActionDialog
import com.nanahoshi.audioplayer.ui.components.InfoNoticeDialog
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
internal fun ReaderStyleDialog(
    fontScale: Float,
    lineSpacing: Float,
    onFontScaleChange: (Float) -> Unit,
    onLineSpacingChange: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_reader_style_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.player_reader_font_scale, (fontScale * 100f).roundToInt()),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = fontScale.coerceIn(0.75f, 2.0f),
                    onValueChange = { raw ->
                        onFontScaleChange(((raw * 20f).roundToInt() / 20f).coerceIn(0.75f, 2.0f))
                    },
                    valueRange = 0.75f..2.0f,
                )
                Text(
                    text = stringResource(R.string.player_reader_line_spacing, lineSpacing),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = lineSpacing.coerceIn(0.75f, 2.0f),
                    onValueChange = { raw ->
                        onLineSpacingChange(((raw * 20f).roundToInt() / 20f).coerceIn(0.75f, 2.0f))
                    },
                    valueRange = 0.75f..2.0f,
                )
            }
        },
        confirmButton = {
            AppPrimaryButton(
                text = stringResource(R.string.common_done),
                onClick = onDismiss,
            )
        },
        dismissButton = {
            AppOutlinedButton(
                text = stringResource(R.string.player_reader_style_reset),
                onClick = {
                    onFontScaleChange(1.0f)
                    onLineSpacingChange(1.0f)
                },
            )
        },
    )
}

@Composable
internal fun SubtitleManageDialog(
    regenerateAllowed: Boolean,
    hasManualBinding: Boolean,
    canDeleteChinese: Boolean,
    canDeleteOriginal: Boolean,
    canDeleteGenerated: Boolean,
    onRegenerate: () -> Unit,
    onClearBinding: () -> Unit,
    onDeleteChinese: () -> Unit,
    onDeleteOriginal: () -> Unit,
    onDeleteGenerated: () -> Unit,
    onDismiss: () -> Unit,
    canExport: Boolean = false,
    onExport: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_subtitle_manage_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canExport && onExport != null) {
                    AppOutlinedButton(
                        text = stringResource(R.string.player_export_subtitles),
                        onClick = {
                            onDismiss()
                            onExport()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    HorizontalDivider()
                }
                Text(
                    text = stringResource(R.string.player_subtitle_manage_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (regenerateAllowed) {
                    AppOutlinedButton(
                        text = stringResource(R.string.player_regenerate_subtitle),
                        onClick = {
                            onDismiss()
                            onRegenerate()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (hasManualBinding) {
                    AppOutlinedButton(
                        text = stringResource(R.string.player_clear_subtitle_binding),
                        onClick = {
                            onDismiss()
                            onClearBinding()
                        },
                        destructive = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (canDeleteChinese) {
                    AppOutlinedButton(
                        text = stringResource(R.string.player_delete_chinese_subtitle),
                        onClick = {
                            onDismiss()
                            onDeleteChinese()
                        },
                        destructive = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (canDeleteOriginal) {
                    AppOutlinedButton(
                        text = stringResource(R.string.player_delete_original_subtitle),
                        onClick = {
                            onDismiss()
                            onDeleteOriginal()
                        },
                        destructive = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (canDeleteGenerated) {
                    AppOutlinedButton(
                        text = stringResource(R.string.player_delete_generated_subtitle),
                        onClick = {
                            onDismiss()
                            onDeleteGenerated()
                        },
                        destructive = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.common_close),
                onClick = onDismiss,
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleExportDialog(
    snapshot: SubtitleExportSnapshot,
    initialMode: SubtitleDisplayMode,
    saveEnabled: Boolean,
    onSave: (SubtitleExportFormat, SubtitleDisplayMode, Boolean) -> Unit,
    onShare: suspend (SubtitleExportFormat, SubtitleDisplayMode, Boolean) -> Pair<File, Uri>?,
    onShareStarted: (File) -> Unit,
    onReleaseShareDir: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasTranslation = remember(snapshot) { snapshot.unshiftedCues.hasTranslation() }
    var format by remember(snapshot) { mutableStateOf(SubtitleExportFormat.SRT) }
    var displayMode by remember(snapshot) {
        mutableStateOf(if (hasTranslation) initialMode else SubtitleDisplayMode.ORIGINAL)
    }
    var includeOffset by remember(snapshot) { mutableStateOf(true) }
    var sharing by remember { mutableStateOf(false) }
    val exportTitle = stringResource(R.string.player_subtitle_export_title)
    val shareUnavailableText = stringResource(R.string.player_subtitle_export_share_unavailable)

    AlertDialog(
        onDismissRequest = { if (!sharing) onDismiss() },
        title = { Text(exportTitle) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.player_subtitle_export_format),
                    style = MaterialTheme.typography.titleMedium,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        SubtitleExportFormat.SRT to R.string.player_subtitle_export_format_srt,
                        SubtitleExportFormat.LRC to R.string.player_subtitle_export_format_lrc,
                    ).forEach { (option, labelRes) ->
                        AppFilterChip(
                            selected = format == option,
                            enabled = !sharing,
                            onClick = { format = option },
                            label = stringResource(labelRes),
                        )
                    }
                }
                if (hasTranslation) {
                    Text(
                        text = stringResource(R.string.player_subtitle_export_mode),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            SubtitleDisplayMode.ORIGINAL to R.string.player_subtitle_export_mode_original,
                            SubtitleDisplayMode.TRANSLATED to R.string.player_subtitle_export_mode_translated,
                            SubtitleDisplayMode.BILINGUAL to R.string.player_subtitle_export_mode_bilingual,
                        ).forEach { (option, labelRes) ->
                            AppFilterChip(
                                selected = displayMode == option,
                                enabled = !sharing,
                                onClick = { displayMode = option },
                                label = stringResource(labelRes),
                            )
                        }
                    }
                }
                if (snapshot.appliedOffsetMs != 0L) {
                    val offsetText = stringResource(
                        R.string.subtitle_picker_offset_value,
                        snapshot.appliedOffsetMs / 1000f,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = includeOffset,
                                enabled = !sharing,
                                role = Role.Switch,
                                onValueChange = { includeOffset = it },
                            ),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.player_subtitle_export_include_offset, offsetText),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                        )
                        Switch(
                            checked = includeOffset,
                            onCheckedChange = null,
                            enabled = !sharing,
                        )
                    }
                }
            }
        },
        confirmButton = {
            AppOutlinedButton(
                text = stringResource(R.string.player_subtitle_export_share),
                leadingIcon = Icons.Default.Share,
                enabled = !sharing,
                onClick = {
                    if (sharing) return@AppOutlinedButton
                    sharing = true
                    scope.launch {
                        try {
                            val prepared = onShare(format, displayMode, includeOffset)
                            if (prepared != null) {
                                val (dir, uri) = prepared
                                try {
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        clipData = ClipData.newRawUri("subtitle", uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, exportTitle)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                } catch (_: RuntimeException) {
                                    onReleaseShareDir(dir)
                                    Toast.makeText(context, shareUnavailableText, Toast.LENGTH_SHORT).show()
                                    return@launch
                                }
                                onShareStarted(dir)
                                onDismiss()
                            }
                        } finally {
                            sharing = false
                        }
                    }
                },
            )
            AppPrimaryButton(
                text = stringResource(R.string.player_subtitle_export_save),
                enabled = !sharing && saveEnabled,
                onClick = { onSave(format, displayMode, includeOffset) },
            )
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.common_cancel),
                enabled = !sharing,
                onClick = onDismiss,
            )
        },
    )
}

/** 字幕选择弹层的目标曲目解析结果；Loading 期间不闪示「未入库曲目」。 */
internal sealed interface SubtitlePickerResolution {
    data object Loading : SubtitlePickerResolution
    data object Unlisted : SubtitlePickerResolution
    data class Ready(val track: TrackEntity) : SubtitlePickerResolution
}

internal enum class SubtitleDeleteMode { ALL_GENERATED, CHINESE_ONLY, ORIGINAL_ONLY }

internal data class PendingSubtitleDelete(
    val row: QueuedTrack,
    val mode: SubtitleDeleteMode,
    val shown: LoadedSubtitles?,
)

@Composable
internal fun WhisperPromptDialog(viewModel: PlayerViewModel) {
    when (val prompt = viewModel.whisperPrompt) {
        WhisperPrompt.NeedSettings -> InfoNoticeDialog(
            message = stringResource(R.string.player_whisper_setup_help),
            confirmLabel = stringResource(R.string.player_got_it),
            onDismiss = viewModel::dismissWhisperPrompt,
        )
        is WhisperPrompt.NeedModelDownload -> InfoNoticeDialog(
            message = com.nanahoshi.audioplayer.data.missingOfflineWhisperModelMessage(prompt.model).asString(),
            confirmLabel = stringResource(R.string.player_got_it),
            onDismiss = viewModel::dismissWhisperPrompt,
        )
        is WhisperPrompt.NeedDownload -> ConfirmActionDialog(
            message = stringResource(R.string.player_download_for_subtitle),
            confirmLabel = stringResource(R.string.common_download),
            destructive = false,
            onConfirm = viewModel::confirmWhisperDownload,
            onDismiss = viewModel::dismissWhisperPrompt,
        )
        null -> Unit
    }
    if (viewModel.translatePrompt) {
        InfoNoticeDialog(
            message = stringResource(R.string.player_translate_setup_help),
            confirmLabel = stringResource(R.string.player_got_it),
            onDismiss = viewModel::dismissTranslatePrompt,
        )
    }
}
