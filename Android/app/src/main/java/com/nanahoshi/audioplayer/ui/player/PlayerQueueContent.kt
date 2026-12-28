package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.playback.QueueUndoEvent
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.EmptyState
import com.nanahoshi.audioplayer.ui.components.ModalSheetHeader
import com.nanahoshi.audioplayer.ui.components.ReorderableRowSurface
import com.nanahoshi.audioplayer.ui.components.StatusBadge
import com.nanahoshi.audioplayer.ui.components.StatusTone
import com.nanahoshi.audioplayer.ui.components.rememberOptimisticReorderList
import com.nanahoshi.audioplayer.ui.components.reorderableAnimateModifier
import com.nanahoshi.audioplayer.ui.theme.LocalReduceMotion
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerQueueContent(
    queue: List<QueuedTrack>,
    queueItemId: Long,
    queueEditingLocked: Boolean,
    queueUndoEvent: QueueUndoEvent?,
    listState: LazyListState,
    lastCentered: androidx.compose.runtime.MutableState<Long?>,
    viewModel: PlayerViewModel,
    embedded: Boolean,
    onClear: () -> Unit,
    closeQueue: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val optimisticQueue = rememberOptimisticReorderList(
        sourceItems = queue,
        keyOf = { it.queueItemId },
        enabled = !queueEditingLocked,
    ) { orderedIds ->
        viewModel.client.reorder(orderedIds)
    }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        if (optimisticQueue.onMove(from.index, to.index)) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    LaunchedEffect(queueItemId, optimisticQueue.items.isEmpty()) {
        if (optimisticQueue.isDragging || lastCentered.value == queueItemId) return@LaunchedEffect
        val index = optimisticQueue.items.indexOfFirst { it.queueItemId == queueItemId }
        if (index >= 0) {
            listState.scrollToItem(index)
            lastCentered.value = queueItemId
        }
    }
    Column(if (embedded) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
        val clear: @Composable () -> Unit = {
            AppOutlinedButton(
                text = stringResource(R.string.player_clear_queue),
                onClick = onClear,
                enabled = queue.isNotEmpty() && !queueEditingLocked,
                destructive = true,
                compact = true,
            )
        }
        if (embedded) {
            if (!queueEditingLocked) Box(Modifier.align(Alignment.End).padding(horizontal = 12.dp)) { clear() }
        } else {
            ModalSheetHeader(
                title = stringResource(R.string.player_queue_title),
                onDismiss = closeQueue,
                showDivider = false,
                trailing = { clear() },
            )
        }
        if (queueEditingLocked) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusBadge(
                        text = stringResource(R.string.player_trial_badge),
                        tone = StatusTone.Active,
                    )
                    Text(
                        text = stringResource(R.string.player_trial_queue_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        } else if (!queueEditingLocked) {
            queueUndoEvent?.let { undoEvent ->
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.player_queue_switched),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        AppOutlinedButton(
                            text = stringResource(R.string.player_queue_undo),
                            onClick = { viewModel.client.undoLastQueueReplace(undoEvent.token) },
                            compact = true,
                        )
                        IconButton(onClick = { viewModel.client.dismissQueueUndo(undoEvent.token) }) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.a11y_dismiss_hint),
                            )
                        }
                    }
                }
            }
        }
        if (optimisticQueue.items.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.player_queue_empty_title),
                message = stringResource(R.string.player_queue_empty_message),
                modifier = Modifier.padding(bottom = 24.dp),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = if (embedded) Modifier.fillMaxWidth().weight(1f)
                else Modifier.fillMaxWidth().heightIn(max = 480.dp).navigationBarsPadding(),
            ) {
                itemsIndexed(optimisticQueue.items, key = { _, item -> item.queueItemId }) { index, item ->
                    ReorderableItem(
                        reorderState,
                        key = item.queueItemId,
                        animateItemModifier = reorderableAnimateModifier(reduceMotion),
                    ) { isDragging ->
                        val playing = item.queueItemId == queueItemId
                        ReorderableRowSurface(
                            isDragging = isDragging,
                            reduceMotion = reduceMotion,
                            color = when {
                                playing -> MaterialTheme.colorScheme.secondaryContainer
                                isDragging -> MaterialTheme.colorScheme.surfaceContainerHigh
                                else -> Color.Transparent
                            },
                        ) {
                            ListItem(
                                headlineContent = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = item.artist?.takeIf { it.isNotBlank() }?.let { artist ->
                                    { Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Default.DragHandle,
                                        contentDescription = stringResource(R.string.a11y_drag_sort),
                                        tint = if (queueEditingLocked) {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                        } else {
                                            LocalContentColor.current
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .then(
                                                if (queueEditingLocked) {
                                                    Modifier
                                                } else {
                                                    Modifier.draggableHandle(
                                                        onDragStarted = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            optimisticQueue.onDragStarted()
                                                        },
                                                        onDragStopped = { optimisticQueue.onDragStopped() },
                                                    )
                                                },
                                            )
                                            .padding(12.dp),
                                    )
                                },
                                trailingContent = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (playing) {
                                            AppOutlinedButton(
                                                text = stringResource(R.string.player_restart_from_beginning),
                                                onClick = {
                                                    viewModel.client.playQueueItem(item.queueItemId, restartIfCurrent = true)
                                                    closeQueue()
                                                },
                                                compact = true,
                                            )
                                        }
                                        IconButton(
                                            onClick = { viewModel.client.remove(index, item.queueItemId) },
                                            enabled = !queueEditingLocked,
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.a11y_queue_remove))
                                        }
                                    }
                                },
                                modifier = Modifier.clickable {
                                    viewModel.client.playQueueItem(item.queueItemId, restartIfCurrent = false)
                                    closeQueue()
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
