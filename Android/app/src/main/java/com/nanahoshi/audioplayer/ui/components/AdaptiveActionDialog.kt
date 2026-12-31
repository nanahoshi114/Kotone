package com.nanahoshi.audioplayer.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nanahoshi.audioplayer.R

/** Keep every action in one wrapping row. Let the entire dialog scroll if the controls may crowd out the body. */
@Composable
internal fun AdaptiveActionDialog(
    title: String,
    onDismiss: (() -> Unit)?,
    dismissLabel: String = stringResource(R.string.common_cancel),
    actions: @Composable () -> Unit,
    body: LazyListScope.() -> Unit,
) {
    // A running task has an explicit cancel action, not a dismissible window.
    Dialog(
        onDismissRequest = { onDismiss?.invoke() },
        properties = DialogProperties(
            dismissOnBackPress = onDismiss != null,
            dismissOnClickOutside = onDismiss != null,
            usePlatformDefaultWidth = false,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            val compact = maxHeight < 480.dp
            // A wrapped heading and three action rows can leave less than one line of body text.
            val scrollAll = maxWidth < 280.dp || maxHeight < 240.dp ||
                (maxWidth < 560.dp && maxHeight < 420.dp)
            val gap = if (compact) 8.dp else 16.dp
            Surface(
                modifier = Modifier.widthIn(max = if (compact) 720.dp else 560.dp)
                    .fillMaxWidth()
                    .semantics { paneTitle = title },
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = if (compact) 16.dp else 24.dp,
                        vertical = if (compact) 12.dp else 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    if (!scrollAll) DialogHeading(title)
                    // A new confirmation step must start at its heading, not the old action row.
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 460.dp),
                        state = key(title) { rememberLazyListState() },
                    ) {
                        if (scrollAll) item(key = "dialog-title") {
                            DialogHeading(title)
                            Spacer(Modifier.height(gap))
                        }
                        body()
                        if (scrollAll) item(key = "dialog-actions") {
                            Spacer(Modifier.height(gap))
                            DialogActions(onDismiss, dismissLabel, actions)
                        }
                    }
                    if (!scrollAll) DialogActions(onDismiss, dismissLabel, actions)
                }
            }
        }
    }
}

@Composable
private fun DialogHeading(title: String) {
    Text(
        title,
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun DialogActions(
    onDismiss: (() -> Unit)?,
    dismissLabel: String,
    actions: @Composable () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onDismiss != null) AppTextButton(dismissLabel, onClick = onDismiss)
        actions()
    }
}
