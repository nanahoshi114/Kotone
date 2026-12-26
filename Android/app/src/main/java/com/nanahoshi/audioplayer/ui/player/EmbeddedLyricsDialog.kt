package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.theme.SubtitleReader

@Composable
internal fun EmbeddedLyricsDialog(
    lyrics: String,
    fontScale: Float,
    lineSpacing: Float,
    onDismiss: () -> Unit,
) {
    val description = stringResource(R.string.a11y_embedded_lyrics_read)
    val safeScale = fontScale.coerceIn(0.75f, 2f)
    val scaledStyle = SubtitleReader.copy(
        fontSize = SubtitleReader.fontSize * safeScale,
        lineHeight = SubtitleReader.lineHeight * safeScale * lineSpacing.coerceIn(0.75f, 2f),
    )
    // Keep long tags scrollable without laying out one huge paragraph.
    val lines = remember(lyrics) {
        buildList {
            for (line in lyrics.lineSequence()) {
                var start = 0
                while (line.length - start > 512) {
                    val end = if (line[start + 511].isHighSurrogate()) start + 511 else start + 512
                    add(line.substring(start, end))
                    start = end
                }
                add(line.substring(start))
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_embedded_lyrics)) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .semantics { paneTitle = description },
            ) {
                items(lines) { line ->
                    Text(
                        text = line,
                        style = scaledStyle,
                        color = MaterialTheme.colorScheme.onSurface,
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
