package com.nanahoshi.audioplayer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.DlsiteDownloadMode
import com.nanahoshi.audioplayer.data.DlsiteDownloadRequests

@Composable
fun DlsiteDownloadDialog(requests: DlsiteDownloadRequests) {
    val pending by requests.pending.collectAsStateWithLifecycle()
    val prompt = pending ?: return
    key(prompt.id) {
        AdaptiveActionDialog(
            title = stringResource(R.string.dlsite_download_pick_title),
            onDismiss = { requests.answer(prompt.id, null) },
            actions = {
                AppTonalButton(
                    text = stringResource(R.string.dlsite_download_archive),
                    onClick = { requests.answer(prompt.id, DlsiteDownloadMode.ARCHIVE) },
                )
                if (prompt.allowPartial) {
                    AppOutlinedButton(
                        text = stringResource(R.string.dlsite_download_selected),
                        onClick = { requests.answer(prompt.id, DlsiteDownloadMode.PARTIAL) },
                    )
                }
            },
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(
                            if (prompt.allowPartial) R.string.dlsite_download_partial_warning
                            else R.string.dlsite_download_archive_required,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.dlsite_download_archive_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (prompt.workNames.isNotEmpty()) {
                        Text(prompt.workNames.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
