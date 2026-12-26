package com.nanahoshi.audioplayer.ui.player

import com.nanahoshi.audioplayer.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import com.nanahoshi.audioplayer.playback.SubtitleCue
import com.nanahoshi.audioplayer.playback.resolveCueEndMs
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.formatDuration

@Composable
internal fun CueEditDialog(
    editOrdinal: Int,
    editField: String,
    editDraft: String,
    currentCue: SubtitleCue?,
    trackDurationMs: Long,
    sharedGeneratedEdits: Boolean,
    onChange: (String) -> Unit,
    onSaveCueEdit: (Int, String?, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val editingOriginal = editField == "original"
    val requiredMessage = stringResource(R.string.subtitle_edit_original_required)
    AlertDialog(
        onDismissRequest = {
            onDismiss()
        },
        title = {
            Text(
                stringResource(
                    if (editingOriginal) R.string.subtitle_edit_original_title
                    else R.string.subtitle_edit_translation_title,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                currentCue?.let { cue ->
                    Text(
                        stringResource(R.string.subtitle_unmatched_time, formatDuration(cue.startMs),
                            formatDuration(resolveCueEndMs(cue.endMs, cue.startMs, trackDurationMs) ?: cue.startMs)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = onChange,
                    label = {
                        Text(
                            stringResource(
                                if (editingOriginal) R.string.subtitle_edit_original_label
                                else R.string.subtitle_edit_translation_label,
                            ),
                        )
                    },
                    isError = editingOriginal && editDraft.isBlank(),
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (editingOriginal && editDraft.isBlank()) {
                    Text(
                        text = requiredMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (!editingOriginal) {
                    Text(
                        text = stringResource(R.string.subtitle_edit_translation_clear_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (sharedGeneratedEdits) {
                    Text(
                        text = stringResource(R.string.subtitle_edit_generated_shared_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            AppPrimaryButton(
                text = stringResource(R.string.common_save),
                enabled = !editingOriginal || editDraft.isNotBlank(),
                onClick = {
                    val ordinal = editOrdinal
                    val original = editingOriginal
                    val draft = editDraft
                    onDismiss()
                    if (original) onSaveCueEdit(ordinal, draft, null)
                    else onSaveCueEdit(ordinal, null, draft)
                },
            )
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.common_cancel),
                onClick = {
                    onDismiss()
                },
            )
        },
    )
}

@Composable
internal fun UnmatchedEditsDialog(
    unmatchedEdits: List<SubtitleCueEditEntity>,
    trackDurationMs: Long,
    onDeleteUnmatchedEdit: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onDismiss() },
        title = { Text(stringResource(R.string.subtitle_unmatched_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.subtitle_unmatched_message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (unmatchedEdits.isEmpty()) {
                    Text(
                        text = stringResource(R.string.subtitle_unmatched_empty),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                unmatchedEdits.forEach { edit ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.subtitle_unmatched_ordinal, edit.cueOrdinal + 1),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                AppTextButton(
                                    text = stringResource(R.string.subtitle_unmatched_delete),
                                    destructive = true,
                                    onClick = { onDeleteUnmatchedEdit(edit.id) },
                                )
                            }
                            Text(
                                text = stringResource(
                                    R.string.subtitle_unmatched_time,
                                    formatDuration(edit.origStartMs.coerceAtLeast(0L)),
                                    formatDuration(resolveCueEndMs(edit.origEndMs, edit.origStartMs, trackDurationMs) ?: edit.origStartMs),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            edit.editedText?.takeIf { it.isNotEmpty() }?.let { text ->
                                Text(
                                    text = stringResource(R.string.subtitle_unmatched_original_preview, text),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            edit.editedTranslation?.let { translation ->
                                Text(
                                    text = if (translation.isEmpty()) {
                                        stringResource(R.string.subtitle_unmatched_translation_cleared_preview)
                                    } else {
                                        stringResource(R.string.subtitle_unmatched_translation_preview, translation)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppTextButton(
                text = stringResource(R.string.common_close),
                onClick = { onDismiss() },
            )
        },
    )
}
