package com.nanahoshi.audioplayer.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.*
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.pressScale
import kotlinx.coroutines.*

internal data class ModelChoice(val model: CatalogModel, val recommended: Boolean)

// Only reorder eligible rows. Never add an ID to the account directory or change the saved selection.
internal fun ModelDirectory.pickerChoices(whisper: Boolean, recommendedIds: List<String>): List<ModelChoice> {
    val remaining = eligible(whisper).associateByTo(linkedMapOf()) { it.id }
    return buildList {
        for (id in recommendedIds) remaining.remove(id)?.let { add(ModelChoice(it, true)) }
        for (model in remaining.values) add(ModelChoice(model, false))
    }
}

@Composable
private fun modelLabel(id: String, recommended: Boolean) =
    if (recommended) stringResource(R.string.catalog_recommended_model, id) else id

/** Lives with the settings drafts, not a lazy-list item. Dismiss/rotation never starts another fetch. */
internal class CatalogRequests(
    private val catalog: ModelCatalog,
    private val scope: CoroutineScope,
    private val fetch: suspend (ModelService, String) -> ModelDirectory = { service, key -> fetchDirectory(service, key) },
) {
    private val requests = mutableStateMapOf<String, Job>()
    private val failures = mutableStateMapOf<String, Int>()
    private val fallback = mutableStateMapOf<String, Boolean>()
    private val owners = mutableMapOf<Boolean, String>()
    private var revision by mutableIntStateOf(0)

    fun directory(id: String, service: ModelService): ModelDirectory? {
        revision
        return catalog.stored(id, service)
    }

    fun options(id: String, service: ModelService, whisper: Boolean) = directory(id, service)?.options(whisper)
    fun recommendedIds(service: ModelService, whisper: Boolean): List<String> {
        revision
        return catalog.rules.current().recommendedIds(service, whisper)
    }

    fun replacement(service: ModelService, selected: String): String? {
        revision
        return catalog.rules.current().defaults(service).aliases[selected]
    }

    fun usingFallback(id: String) = fallback[id] == true
    fun activeVersion(): Long {
        revision
        return catalog.rules.current().version
    }

    fun loading(id: String) = id in requests
    fun failure(id: String) = failures[id]

    fun detach(whisper: Boolean) {
        val id = owners.remove(whisper) ?: return
        if (id !in owners.values) {
            requests.remove(id)?.cancel()
            failures.remove(id)
            fallback.remove(id)
        }
    }

    fun open(whisper: Boolean, service: ModelService, key: String, refresh: Boolean) {
        if (key.isBlank()) return
        val id = service.scope(key)
        if (owners[whisper] != id) detach(whisper)
        owners[whisper] = id
        if (loading(id) || (!refresh && catalog.stored(id, service) != null)) return
        failures.remove(id)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val (directory, update) = coroutineScope {
                    val ruleCheck = async(start = CoroutineStart.UNDISPATCHED) { catalog.rules.check() }
                    fetch(service, key.trim()) to ruleCheck.await()
                }
                ensureActive()
                if (requests[id] === coroutineContext.job) {
                    fallback[id] = !catalog.rules.install(update)
                    catalog.publish(id, directory)
                    revision++
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                failures[id] = when (error) {
                    is DirectoryAuthFailure -> R.string.catalog_auth
                    is DirectoryFormatFailure -> R.string.catalog_invalid
                    else -> R.string.catalog_failed
                }
            } finally {
                if (requests[id] === coroutineContext.job) requests.remove(id)
            }
        }
        requests[id] = job
        job.start()
    }
}

/** Match the settings dropdown, but use non-editable text so long IDs ellipsize instead of scrolling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelDropdownField(
    value: String,
    enabled: Boolean,
    expanded: Boolean,
    onOpen: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val colors = OutlinedTextFieldDefaults.colors()
    val labelInset = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() / 2 }
    Box(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp + labelInset)
            .heightIn(min = OutlinedTextFieldDefaults.MinHeight)
            .pressScale(interactions)
            .clickable(
                enabled = enabled,
                role = Role.DropdownList,
                onClickLabel = stringResource(R.string.catalog_choose),
                interactionSource = interactions,
                indication = LocalIndication.current,
                onClick = onOpen,
            ),
        propagateMinConstraints = true,
    ) {
        OutlinedTextFieldDefaults.DecorationBox(
            value = value,
            enabled = enabled,
            singleLine = true,
            visualTransformation = VisualTransformation.None,
            interactionSource = interactions,
            colors = colors,
            label = { Text(stringResource(R.string.catalog_model_label)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            innerTextField = {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) colors.unfocusedTextColor else colors.disabledTextColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
    }
}

@Composable
internal fun CloudModelPicker(
    requests: CatalogRequests,
    service: ModelService,
    token: String,
    selected: String,
    whisper: Boolean,
    onSelect: (String) -> Unit,
) {
    val id = remember(service, token) { service.scope(token) }
    var open by rememberSaveable(id) { mutableStateOf(false) }
    val directory = requests.directory(id, service)
    val recommendedIds = requests.recommendedIds(service, whisper)
    val options = remember(directory, whisper, recommendedIds) { directory?.pickerChoices(whisper, recommendedIds) }
    val selection = options?.find { it.model.id == selected }
    val loading = requests.loading(id)
    val failure = requests.failure(id)
    val invalid = selected.isNotBlank() && options != null && selection == null
    val replacement = if (invalid) requests.replacement(service, selected)?.takeIf { target ->
        options.orEmpty().any { it.model.id == target }
    } else null
    val reselect = if (replacement != null) stringResource(R.string.catalog_replacement, replacement)
        else stringResource(R.string.catalog_reselect)
    val choose = stringResource(R.string.catalog_choose)
    ModelDropdownField(
        value = if (selected.isBlank()) choose else modelLabel(selected, selection?.recommended == true),
        enabled = token.isNotBlank(),
        expanded = open,
        onOpen = {
            open = true
            requests.open(whisper, service, token, refresh = false)
        },
    )
    if (invalid || (options == null && token.isNotBlank())) {
        Text(
            if (invalid) reselect else stringResource(R.string.catalog_first),
            style = MaterialTheme.typography.bodySmall,
            color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(choose) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                val subtitle = when {
                    directory == null -> R.string.catalog_rules_explain
                    directory.evidence == null -> R.string.catalog_rules_legacy
                    requests.usingFallback(id) -> R.string.catalog_rules_offline
                    else -> R.string.catalog_rules_version
                }
                Text(
                    if (directory?.evidence == null) stringResource(subtitle)
                    else stringResource(subtitle, requests.activeVersion()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (loading) Text(stringResource(R.string.catalog_loading))
                if (failure != null) Text(stringResource(failure), color = MaterialTheme.colorScheme.error)
                if (invalid) Text(reselect, color = MaterialTheme.colorScheme.error)
                if (!loading && options?.isEmpty() == true) Text(stringResource(R.string.catalog_empty))
                options.orEmpty().forEach { (profile, recommended) ->
                    val model = profile.id
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = selected == model, enabled = !loading, role = Role.RadioButton,
                            onClick = { onSelect(model); open = false },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == model, onClick = null, enabled = !loading)
                        Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
                            Text(modelLabel(model, recommended), style = MaterialTheme.typography.bodyLarge)
                            if (whisper && service.nativeQwen) {
                                @StringRes val type = when (profile.audio) {
                                    AudioProtocol.FILE -> R.string.catalog_file
                                    AudioProtocol.SHORT -> R.string.catalog_short
                                    else -> R.string.catalog_omni
                                }
                                Text(stringResource(type), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppOutlinedButton(
                text = stringResource(if (failure != null) R.string.catalog_retry else R.string.catalog_refresh),
                enabled = !loading,
                onClick = { requests.open(whisper, service, token, refresh = true) },
            )
        },
        dismissButton = {
            AppTextButton(text = stringResource(R.string.catalog_close), onClick = { open = false })
        },
    )
}
