package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.db.UserBookmarkEntity
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppTonalButton
import com.nanahoshi.audioplayer.ui.components.BookmarkEditDialog
import com.nanahoshi.audioplayer.ui.components.EmptyState
import com.nanahoshi.audioplayer.ui.components.LabelBadge
import com.nanahoshi.audioplayer.ui.components.ModalSheetHeader
import com.nanahoshi.audioplayer.ui.components.formatDuration

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BookmarksSheet(
    contentKey: String?,
    bookmarks: List<UserBookmarkEntity>,
    trialActive: Boolean,
    onJump: (UserBookmarkEntity) -> Unit,
    onAddBookmark: (note: String) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onDismiss: () -> Unit,
    onEditBookmark: (Long, String) -> Unit = { _, _ -> },
    onAbLoopBookmark: ((Long, Long) -> Unit)? = null,
    onExportBookmarks: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var note by remember(contentKey) { mutableStateOf("") }
    var editingBookmark by remember { mutableStateOf<UserBookmarkEntity?>(null) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        sheetGesturesEnabled = false,
    ) {
        ModalSheetHeader(
            title = stringResource(R.string.player_bookmarks),
            onDismiss = onDismiss,
            showDivider = false,
            trailing = if (bookmarks.isNotEmpty() && onExportBookmarks != null) {
                {
                    AppOutlinedButton(
                        text = stringResource(R.string.bookmark_export_action),
                        onClick = onExportBookmarks,
                        compact = true,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                }
            } else {
                null
            },
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            if (trialActive) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.player_bookmark_trial_disabled),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(120) },
                        label = { Text(stringResource(R.string.player_bookmark_note_label)) },
                        placeholder = { Text(stringResource(R.string.player_bookmark_note_placeholder)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    AppTonalButton(
                        text = stringResource(R.string.player_add_bookmark),
                        leadingIcon = Icons.Default.BookmarkAdd,
                        onClick = {
                            onAddBookmark(note.trim())
                            note = ""
                        },
                    )
                }
            }
            if (bookmarks.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.player_bookmarks_empty_title),
                    message = stringResource(R.string.player_bookmarks_empty_message),
                    modifier = Modifier.padding(bottom = 24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                ) {
                    items(bookmarks, key = { it.id }) { bookmark ->
                        val endMs = bookmark.endPositionMs?.takeIf { it > bookmark.positionMs }
                        val badgeText = if (endMs != null) {
                            stringResource(
                                R.string.bookmark_range_badge,
                                formatDuration(bookmark.positionMs),
                                formatDuration(endMs),
                            )
                        } else {
                            formatDuration(bookmark.positionMs)
                        }
                        val excerptText = bookmark.subtitleExcerpt?.takeIf { it.isNotBlank() && bookmark.note.isNotBlank() }
                        val showAbButton = endMs != null && onAbLoopBookmark != null
                        ListItem(
                            headlineContent = {
                                FlowRow(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LabelBadge(
                                        text = badgeText,
                                        color = if (endMs != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                    )
                                    val titleText = bookmark.note.takeIf { it.isNotBlank() }
                                        ?: bookmark.subtitleExcerpt?.takeIf { it.isNotBlank() }
                                    if (titleText != null) {
                                        Text(
                                            text = titleText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            },
                            supportingContent = if (excerptText != null || showAbButton) {
                                {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (excerptText != null) {
                                            Text(
                                                text = excerptText,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (endMs != null && onAbLoopBookmark != null) {
                                            AppOutlinedButton(
                                                text = stringResource(R.string.bookmark_ab_loop),
                                                onClick = {
                                                    onAbLoopBookmark(bookmark.positionMs, endMs)
                                                    onDismiss()
                                                },
                                                compact = true,
                                            )
                                        }
                                    }
                                }
                            } else {
                                null
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { editingBookmark = bookmark }) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = stringResource(R.string.a11y_bookmark_edit),
                                        )
                                    }
                                    IconButton(onClick = { onDeleteBookmark(bookmark.id) }) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = stringResource(R.string.a11y_player_delete_bookmark),
                                        )
                                    }
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                onJump(bookmark)
                                onDismiss()
                            },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    editingBookmark?.let { target ->
        BookmarkEditDialog(
            initialNote = target.note,
            onSave = { updated ->
                onEditBookmark(target.id, updated)
                editingBookmark = null
            },
            onDismiss = { editingBookmark = null },
        )
    }
}
