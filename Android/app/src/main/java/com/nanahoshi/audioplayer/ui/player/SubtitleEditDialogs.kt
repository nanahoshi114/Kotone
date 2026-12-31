package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.ui.adaptive.ContiguousDialogArea
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import com.nanahoshi.audioplayer.playback.SubtitleCue
import com.nanahoshi.audioplayer.playback.resolveCueEndMs
import com.nanahoshi.audioplayer.ui.components.AppOutlinedIconButton
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.AppTonalIconButton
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
    val hostView = LocalView.current
    val allowBackdropTap = remember { mutableStateOf(true) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.matchParentSize().pointerInput(onDismiss) {
                    detectTapGestures { if (allowBackdropTap.value) onDismiss() }
                },
            )
            ContiguousDialogArea(Modifier.fillMaxSize().safeDrawingPadding(), hostView) {
                CueEditContent(
                    editingOriginal = editField == "original",
                    editDraft = editDraft,
                    currentCue = currentCue,
                    trackDurationMs = trackDurationMs,
                    sharedGeneratedEdits = sharedGeneratedEdits,
                    onChange = onChange,
                    onSave = {
                        onDismiss()
                        if (editField == "original") onSaveCueEdit(editOrdinal, editDraft, null)
                        else onSaveCueEdit(editOrdinal, null, editDraft)
                    },
                    onDismiss = onDismiss,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    onActionsFit = { allowBackdropTap.value = it },
                )
            }
        }
    }
}

@Composable
internal fun CueEditContent(
    editingOriginal: Boolean,
    editDraft: String,
    currentCue: SubtitleCue?,
    trackDurationMs: Long,
    sharedGeneratedEdits: Boolean,
    onChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onActionsFit: (Boolean) -> Unit = {},
) {
    val title = stringResource(
        if (editingOriginal) R.string.subtitle_edit_original_title else R.string.subtitle_edit_translation_title,
    )
    val label = stringResource(
        if (editingOriginal) R.string.subtitle_edit_original_label else R.string.subtitle_edit_translation_label,
    )
    val invalid = editingOriginal && editDraft.isBlank()
    val requiredMessage = stringResource(R.string.subtitle_edit_original_required)
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        // A landscape IME can leave less than 100 dp. Keep a single field in composition
        // so moving the actions alongside it never drops focus or restarts input.
        val short = maxHeight < 220.dp
        // An obstructing system hint can leave less than one 48 dp action row. Hide the
        // actions instead of showing compressed buttons or letting a background tap dismiss.
        val actionsFit = maxHeight >= 48.dp
        SideEffect { onActionsFit(actionsFit) }
        val icons = maxWidth < (if (short) 420.dp else 280.dp)
        // The hint and actions share the width of their widest child. Reserve space for
        // the field after accounting for the surface padding and the gap between columns.
        val rowWidth = (maxWidth - 32.dp - 8.dp).coerceAtLeast(0.dp)
        val fieldFloor = minOf(96.dp, rowWidth * 0.3f)
        val message = when {
            invalid -> requiredMessage
            !editingOriginal -> stringResource(R.string.subtitle_edit_translation_clear_hint)
            else -> null
        }
        val hint: @Composable (Modifier) -> Unit = { placement ->
            if (message != null) {
                Text(
                    message,
                    modifier = placement,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val actions: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icons) {
                    AppOutlinedIconButton(onDismiss, Icons.Default.Close, stringResource(R.string.a11y_cancel_cue_edit))
                    AppTonalIconButton(onSave, Icons.Default.Check, stringResource(R.string.a11y_save_cue_edit), enabled = !invalid)
                } else {
                    AppTextButton(text = stringResource(R.string.common_cancel), onClick = onDismiss)
                    AppPrimaryButton(text = stringResource(R.string.common_save), enabled = !invalid, onClick = onSave)
                }
            }
        }
        Surface(
            // Preserve a full editing row behind the temporary clip. Do not constrain
            // the normal keyboard layout or change the IME/focus to dismiss a system hint.
            modifier = Modifier.then(
                if (actionsFit) Modifier else Modifier.requiredHeightIn(min = 96.dp),
            ).widthIn(max = if (short) 720.dp else 560.dp)
                .fillMaxWidth().semantics { paneTitle = title },
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                // Preserve room for both a large-font hint and 48 dp actions with the IME open.
                modifier = Modifier.padding(horizontal = 16.dp, vertical = if (short) 0.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val scroll = rememberScrollState()
                    Column(
                        modifier = Modifier.weight(1f).then(
                            if (short) Modifier else Modifier.verticalScroll(scroll),
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!short) {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            currentCue?.let { cue ->
                                val end = resolveCueEndMs(cue.endMs, cue.startMs, trackDurationMs) ?: cue.startMs
                                Text(
                                    stringResource(R.string.subtitle_unmatched_time, formatDuration(cue.startMs), formatDuration(end)),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        OutlinedTextField(
                            value = editDraft,
                            onValueChange = onChange,
                            label = if (short) null else ({ Text(label) }),
                            isError = invalid,
                            minLines = if (short) 1 else 2,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth().semantics {
                                if (short) contentDescription = label
                                if (invalid) error(requiredMessage)
                            },
                        )
                        if (!short && sharedGeneratedEdits) {
                            Text(
                                text = stringResource(R.string.subtitle_edit_generated_shared_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    // Keep the warning outside the scrolling body. Give buttons first claim on height.
                    if (short && actionsFit) {
                        Column(
                            modifier = Modifier.widthIn(max = (rowWidth - fieldFloor).coerceAtLeast(104.dp)),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            hint(Modifier.weight(1f, fill = false).width(IntrinsicSize.Max))
                            actions()
                        }
                    }
                }
                if (!short) {
                    hint(Modifier)
                    Box(Modifier.align(Alignment.End)) { actions() }
                }
            }
        }
    }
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
