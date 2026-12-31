package com.nanahoshi.audioplayer.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nanahoshi.audioplayer.R

@Composable
fun BookmarkEditDialog(
    initialNote: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = stringResource(R.string.bookmark_edit_title),
) {
    val noteState = rememberSaveable(initialNote) { mutableStateOf(initialNote.take(120)) }
    BookmarkEditDialog(noteState, onSave, onDismiss, title)
}

@Composable
internal fun BookmarkEditDialog(
    noteState: MutableState<String>,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String,
) {
    var note by noteState
    val dialogTitle: @Composable () -> Unit = {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
    }
    val actions: @Composable () -> Unit = {
        AppTextButton(text = stringResource(R.string.common_cancel), onClick = onDismiss)
        AppPrimaryButton(
            text = stringResource(R.string.common_save),
            onClick = { onSave(note.trim()) },
        )
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier.safeDrawingPadding().padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val inline = maxHeight < 240.dp && maxWidth >= 600.dp
            Surface(
                modifier = Modifier.widthIn(max = if (inline) 720.dp else 560.dp)
                    .fillMaxWidth().semantics { paneTitle = title },
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = if (inline) 4.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!inline) dialogTitle()
                    // Keep the same editor and focus when the keyboard changes the available height.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (inline) dialogTitle()
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it.take(120) },
                            label = { Text(stringResource(R.string.player_bookmark_note_label)) },
                            placeholder = { Text(stringResource(R.string.player_bookmark_note_placeholder)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        if (inline) actions()
                    }
                    if (!inline) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) { actions() }
                    }
                }
            }
        }
    }
}

@Composable
fun BookmarkExportDialog(
    text: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val exportTitle = stringResource(R.string.bookmark_export_title)
    val copiedMessage = stringResource(R.string.bookmark_export_copied)
    val hasContent = text.isNotBlank()
    AdaptiveActionDialog(
        title = exportTitle,
        onDismiss = onDismiss,
        dismissLabel = stringResource(R.string.common_close),
        actions = {
            if (hasContent) {
                AppTonalButton(
                    text = stringResource(R.string.bookmark_export_copy),
                    leadingIcon = Icons.Default.ContentCopy,
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        val copied = clipboard != null && runCatching {
                            clipboard.setPrimaryClip(ClipData.newPlainText(exportTitle, text))
                        }.isSuccess
                        if (copied) {
                            Toast.makeText(context, copiedMessage, Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                AppOutlinedButton(
                    text = stringResource(R.string.bookmark_export_share),
                    leadingIcon = Icons.Default.Share,
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(intent, exportTitle))
                        }
                    },
                )
            }
        },
    ) {
        item {
            if (hasContent) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                        )
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.bookmark_export_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
