package com.nanahoshi.audioplayer.ui.settings

import com.nanahoshi.audioplayer.text.asString
import com.nanahoshi.audioplayer.data.whisperModelLabelRes
import com.nanahoshi.audioplayer.R
import androidx.compose.ui.res.stringResource
import android.app.Application
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTopBar
import com.nanahoshi.audioplayer.ui.components.ConfirmActionDialog
import com.nanahoshi.audioplayer.ui.components.RoundedProgress
import com.nanahoshi.audioplayer.ui.components.SecretTextField
import com.nanahoshi.audioplayer.ui.components.StatusBadge
import com.nanahoshi.audioplayer.ui.components.StatusTone
import com.nanahoshi.audioplayer.ui.theme.LocalReduceMotion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nanahoshi.audioplayer.data.CredentialStore
import com.nanahoshi.audioplayer.data.AudioProtocol
import com.nanahoshi.audioplayer.data.ModelService
import com.nanahoshi.audioplayer.data.ModelControls
import com.nanahoshi.audioplayer.data.ThinkingMode
import com.nanahoshi.audioplayer.data.QwenOmniThinking
import com.nanahoshi.audioplayer.data.effortOrDefault
import com.nanahoshi.audioplayer.data.options
import com.nanahoshi.audioplayer.data.parameters
import com.nanahoshi.audioplayer.data.SENSE_VOICE_MODEL
import com.nanahoshi.audioplayer.data.ModelDownloadSource
import com.nanahoshi.audioplayer.data.OfflineModelDownloadService
import com.nanahoshi.audioplayer.data.OfflineWhisperModel
import com.nanahoshi.audioplayer.data.OfflineWhisperModelState
import com.nanahoshi.audioplayer.data.PARAKEET_MODEL
import com.nanahoshi.audioplayer.data.TranslateEffort
import com.nanahoshi.audioplayer.data.TranslatePlatform
import com.nanahoshi.audioplayer.data.WHISPER_MODEL_GEMINI
import com.nanahoshi.audioplayer.data.WHISPER_MODEL_QWEN
import com.nanahoshi.audioplayer.data.WHISPER_MODEL_QWEN3
import com.nanahoshi.audioplayer.data.isCloudWhisperModel
import com.nanahoshi.audioplayer.data.isOnDeviceWhisperModel
import com.nanahoshi.audioplayer.data.qwen3Origin
import com.nanahoshi.audioplayer.data.whisperModelLabel
import com.nanahoshi.audioplayer.graph
import com.nanahoshi.audioplayer.ui.rememberNotificationPermissionRequester

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelSettingsScreen(
    onBack: () -> Unit,
    viewModel: ModelSettingsViewModel = viewModel(),
) {
    val notificationPermission = rememberNotificationPermissionRequester()
    var activeHelp by remember { mutableStateOf<ModelHelpTopic?>(null) }
    var confirmClearWhisper by remember { mutableStateOf(false) }
    var confirmClearTranslate by remember { mutableStateOf(false) }
    var showWhisperToken by rememberSaveable { mutableStateOf(false) }
    var showTranslateToken by rememberSaveable { mutableStateOf(false) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    val selectedPath = whisperSetupPath(viewModel.whisperModel)
    val reduceMotion = LocalReduceMotion.current
    val advancedEnter = if (reduceMotion) EnterTransition.None else fadeIn() + expandVertically()
    val advancedExit = if (reduceMotion) ExitTransition.None else fadeOut() + shrinkVertically()
    // 切换模型或平台后重新隐藏口令，避免复用上一项的可视状态。
    LaunchedEffect(viewModel.whisperModel) { showWhisperToken = false }
    LaunchedEffect(viewModel.translatePlatform) { showTranslateToken = false }
    activeHelp?.let { topic ->
        ModelHelpDialog(topic = topic, onDismiss = { activeHelp = null })
    }
    Column(Modifier.fillMaxSize()) {
        AppTopBar(title = stringResource(R.string.settings_whisper_translate_title), onBack = onBack)
        LazyColumn(
            Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "whisper-setup-paths") {
                WhisperSetupPathSelector(
                    selectedPath = selectedPath,
                    onSelectPath = { path ->
                        if (path != selectedPath) {
                            val defaultModel = when (path) {
                                WhisperSetupPath.ON_DEVICE -> SENSE_VOICE_MODEL
                                WhisperSetupPath.CLOUD -> WHISPER_MODEL_QWEN
                                WhisperSetupPath.SELF_HOSTED_LAN -> WHISPER_MODEL_QWEN3
                            }
                            viewModel.selectWhisperModel(defaultModel)
                        }
                    },
                )
            }
            item(key = "whisper") {
                SettingsCard(
                    title = stringResource(R.string.settings_whisper_card_title),
                    helpDescription = stringResource(R.string.a11y_whisper_config_help),
                    onHelp = { activeHelp = ModelHelpTopic.WHISPER_CONFIG },
                ) {
                    WhisperModelField(
                        path = selectedPath,
                        model = viewModel.whisperModel,
                        onModel = viewModel::selectWhisperModel,
                    )
                    val offlineModel = OfflineWhisperModel.fromId(viewModel.whisperModel)
                    if (offlineModel != null) {
                        val manager = viewModel.offlineModel(offlineModel)
                        val state by manager.state.collectAsStateWithLifecycle()
                        OfflineModelPanel(
                            model = offlineModel,
                            state = state,
                            onDownload = { source -> notificationPermission.run { viewModel.downloadOfflineModel(offlineModel, source) } },
                            onCancel = manager::cancelDownload,
                            onDelete = { viewModel.deleteOfflineModel(offlineModel) },
                        )
                        AppPrimaryButton(
                            text = stringResource(R.string.common_save),
                            onClick = viewModel::saveWhisper,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        SaveStatus(viewModel.whisperModified, state == OfflineWhisperModelState.Ready)
                    } else {
                        if (!isCloudWhisperModel(viewModel.whisperModel)) {
                            OutlinedTextField(
                                value = viewModel.whisperBase,
                                onValueChange = viewModel::editWhisperBase,
                                label = { Text(stringResource(R.string.settings_address_label)) },
                                singleLine = true,
                                supportingText = whisperAddressHint(viewModel.whisperModel),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (viewModel.whisperModel == WHISPER_MODEL_QWEN) {
                            SettingsOptionDropdown(
                                label = stringResource(R.string.catalog_service),
                                valueText = viewModel.whisperBase.removePrefix("https://"),
                                options = listOf(ModelService.BEIJING, ModelService.DASHSCOPE),
                                optionText = { it.origin.removePrefix("https://") },
                                onSelect = {
                                    showWhisperToken = false
                                    viewModel.selectQwenService(it)
                                },
                            )
                        }
                        SecretTextField(
                            value = viewModel.whisperToken,
                            onValueChange = viewModel::editWhisperKey,
                            label = stringResource(R.string.settings_api_key_label),
                            visible = showWhisperToken,
                            onToggleVisible = { showWhisperToken = !showWhisperToken },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                        ModelService.whisper(viewModel.whisperModel, viewModel.whisperBase)?.let { service ->
                            CloudModelPicker(viewModel.requests, service, viewModel.whisperToken,
                                viewModel.whisperModelName, whisper = true) { viewModel.whisperModelName = it }
                        }
                        FlowRow(
                            Modifier.fillMaxWidth().padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AppPrimaryButton(text = stringResource(R.string.common_save), onClick = viewModel::saveWhisper)
                            if (viewModel.canFillTranslateGoogleKey) {
                                AppOutlinedButton(
                                    text = stringResource(R.string.settings_fill_translate_api_key),
                                    onClick = {
                                        showWhisperToken = false
                                        viewModel.fillWhisperTokenFromTranslate()
                                    },
                                )
                            }
                            AppOutlinedButton(
                                text = stringResource(R.string.settings_clear),
                                onClick = { confirmClearWhisper = true },
                                destructive = true,
                            )
                        }
                        SaveStatus(viewModel.whisperModified, viewModel.whisperSaved)
                    }
                }
            }
            item(key = "translate-config") {
                SettingsCard(
                    title = stringResource(R.string.settings_translate_card_title),
                    helpDescription = stringResource(R.string.a11y_translate_config_help),
                    onHelp = { activeHelp = ModelHelpTopic.TRANSLATE_CONFIG },
                ) {
                    TranslatePlatformField(
                        platform = viewModel.translatePlatform,
                        onPlatform = viewModel::selectTranslatePlatform,
                    )
                    if (viewModel.translatePlatform == TranslatePlatform.QWEN) {
                        SettingsOptionDropdown(
                            label = stringResource(R.string.catalog_service),
                            valueText = viewModel.translateService.origin.removePrefix("https://"),
                            options = listOf(ModelService.QWEN, ModelService.BEIJING),
                            optionText = { it.origin.removePrefix("https://") },
                            onSelect = {
                                showTranslateToken = false
                                viewModel.selectTranslationService(it)
                            },
                        )
                    }
                    SecretTextField(
                        value = viewModel.translateToken,
                        onValueChange = viewModel::editTranslateKey,
                        label = stringResource(R.string.settings_api_key_label),
                        visible = showTranslateToken,
                        onToggleVisible = { showTranslateToken = !showTranslateToken },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    CloudModelPicker(viewModel.requests, viewModel.translateService,
                        viewModel.translateToken, viewModel.translateModel, whisper = false) { viewModel.translateModel = it }
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppPrimaryButton(text = stringResource(R.string.common_save), onClick = viewModel::saveTranslate)
                        AppOutlinedButton(
                            text = stringResource(R.string.settings_clear),
                            onClick = { confirmClearTranslate = true },
                            destructive = true,
                        )
                    }
                    SaveStatus(viewModel.translateModified, viewModel.translateSaved)
                }
            }
            item(key = "advanced-parameters") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { advancedExpanded = !advancedExpanded }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_model_advanced_title),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = stringResource(R.string.settings_model_advanced_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = stringResource(
                                    if (advancedExpanded) R.string.a11y_collapse_advanced_settings
                                    else R.string.a11y_expand_advanced_settings,
                                ),
                            )
                        }
                    }
                    AnimatedVisibility(
                        visible = advancedExpanded,
                        enter = advancedEnter,
                        exit = advancedExit,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            viewModel.draftOmniControls()?.let { controls ->
                                SettingsCard(
                                    title = stringResource(R.string.settings_whisper_behavior_title),
                                    helpDescription = stringResource(R.string.a11y_whisper_behavior_help),
                                    onHelp = { activeHelp = ModelHelpTopic.QWEN_BEHAVIOR },
                                ) {
                                    SettingsInlineSwitchRow(
                                        title = stringResource(R.string.settings_whisper_gemini_bilingual),
                                        checked = viewModel.qwenBilingual,
                                        onCheckedChange = viewModel::changeQwenBilingual,
                                    )
                                    val thinking = viewModel.qwenThinking(controls)
                                    ModelThinkingSettings(
                                        controls = controls,
                                        platform = TranslatePlatform.QWEN,
                                        checked = thinking.enabled == true,
                                        effort = thinking.effort.orEmpty(),
                                        toggle = viewModel::setQwenThinking,
                                        select = viewModel::setQwenEffort,
                                    )
                                }
                            }
                            if (viewModel.whisperModel == WHISPER_MODEL_GEMINI) {
                                SettingsCard(
                                    title = stringResource(R.string.settings_whisper_behavior_title),
                                    helpDescription = stringResource(R.string.a11y_whisper_behavior_help),
                                    onHelp = { activeHelp = ModelHelpTopic.WHISPER_BEHAVIOR },
                                ) {
                                    SettingsInlineSwitchRow(
                                        title = stringResource(R.string.settings_whisper_gemini_bilingual),
                                        checked = viewModel.whisperGeminiBilingual,
                                        onCheckedChange = viewModel::setWhisperGeminiBilingual,
                                    )
                                    ModelThinkingSettings(
                                        controls = viewModel.geminiControls(),
                                        platform = TranslatePlatform.GOOGLE_AI_STUDIO,
                                        fallbackOptions = viewModel.fallbackOptions(TranslatePlatform.GOOGLE_AI_STUDIO),
                                        checked = viewModel.whisperGeminiThinking,
                                        effort = viewModel.whisperGeminiEffort,
                                        toggle = viewModel::setWhisperGeminiThinking,
                                        select = viewModel::setWhisperGeminiEffort,
                                    )
                                    SettingsInlineSwitchRow(
                                        title = stringResource(R.string.settings_google_relax_safety),
                                        checked = viewModel.whisperGeminiRelaxSafety,
                                        onCheckedChange = viewModel::setWhisperGeminiRelaxSafety,
                                    )
                                    SettingsInlineSwitchRow(
                                        title = stringResource(R.string.settings_simplify_fillers),
                                        checked = viewModel.whisperGeminiSimplifyFillers,
                                        onCheckedChange = viewModel::setWhisperGeminiSimplifyFillers,
                                    )
                                }
                            }
                            SettingsCard(
                                title = stringResource(R.string.settings_translate_behavior_title),
                                helpDescription = stringResource(R.string.a11y_translate_behavior_help),
                                onHelp = { activeHelp = ModelHelpTopic.TRANSLATE_BEHAVIOR },
                            ) {
                                Text(
                                    stringResource(
                                        R.string.settings_translate_behavior_platform,
                                        stringResource(viewModel.activeTranslatePlatform.labelRes),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                                ModelThinkingSettings(
                                    controls = viewModel.translationControls(),
                                    platform = viewModel.activeTranslatePlatform,
                                    fallbackOptions = viewModel.fallbackOptions(viewModel.activeTranslatePlatform),
                                    checked = viewModel.translateThinking,
                                    effort = viewModel.translateEffort,
                                    toggle = viewModel::setThinking,
                                    select = viewModel::setEffort,
                                )
                                if (viewModel.activeTranslatePlatform == TranslatePlatform.GOOGLE_AI_STUDIO) {
                                    SettingsInlineSwitchRow(
                                        title = stringResource(R.string.settings_google_relax_safety),
                                        checked = viewModel.translateGoogleRelaxSafety,
                                        onCheckedChange = viewModel::setGoogleRelaxSafety,
                                    )
                                }
                                SettingsInlineSwitchRow(
                                    title = stringResource(R.string.settings_auto_polish),
                                    checked = viewModel.translateAutoPolish,
                                    onCheckedChange = viewModel::setAutoPolish,
                                )
                                SettingsInlineSwitchRow(
                                    title = stringResource(R.string.settings_simplify_fillers),
                                    checked = viewModel.translateSimplifyFillers,
                                    onCheckedChange = viewModel::setSimplifyFillers,
                                )
                                SettingsInlineSwitchRow(
                                    title = stringResource(R.string.settings_japanese_proofread),
                                    checked = viewModel.translateJapaneseProofread,
                                    onCheckedChange = viewModel::setJapaneseProofread,
                                )
                                SettingsInlineSwitchRow(
                                    title = stringResource(R.string.settings_japanese_merge),
                                    checked = viewModel.translateJapaneseMerge,
                                    onCheckedChange = viewModel::setJapaneseMerge,
                                )
                                if (viewModel.translateJapaneseMerge) {
                                    SettingsInlineSwitchRow(
                                        title = stringResource(R.string.settings_translate_tuning),
                                        checked = viewModel.translateAutoCorrect,
                                        onCheckedChange = viewModel::setAutoCorrect,
                                        modifier = Modifier.padding(start = 16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmClearWhisper) {
        val model = stringResource(whisperModelLabelRes(viewModel.whisperModel) ?: R.string.settings_model_sensevoice)
        val address = viewModel.savedWhisperBase()
        val savedModelName = viewModel.savedWhisperModelName()
        ConfirmActionDialog(
            title = stringResource(R.string.settings_clear_title),
            message = when {
                savedModelName != null -> stringResource(
                    R.string.settings_clear_whisper_message_with_model,
                    model,
                    savedModelName,
                )
                viewModel.whisperModel == WHISPER_MODEL_GEMINI ->
                    stringResource(R.string.settings_clear_whisper_message_no_address, model)
                address.isBlank() -> stringResource(R.string.settings_clear_whisper_message_no_address, model)
                else -> stringResource(R.string.settings_clear_whisper_message, model, address)
            },
            confirmLabel = stringResource(R.string.settings_clear),
            onConfirm = {
                confirmClearWhisper = false
                viewModel.clearWhisper()
            },
            onDismiss = { confirmClearWhisper = false },
        )
    }
    if (confirmClearTranslate) {
        ConfirmActionDialog(
            title = stringResource(R.string.settings_clear_title),
            message = stringResource(
                R.string.settings_clear_translate_message,
                stringResource(viewModel.translatePlatform.labelRes),
                viewModel.savedTranslateModel(),
            ),
            confirmLabel = stringResource(R.string.settings_clear),
            onConfirm = {
                confirmClearTranslate = false
                viewModel.clearTranslate()
            },
            onDismiss = { confirmClearTranslate = false },
        )
    }
}

@Composable
private fun SaveStatus(modified: Boolean, configured: Boolean) {
    Text(
        when {
            modified -> stringResource(R.string.settings_unsaved)
            configured -> stringResource(R.string.settings_saved)
            else -> stringResource(R.string.settings_unconfigured)
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (modified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

class ModelSettingsViewModel internal constructor(
    app: Application,
    private val credentials: CredentialStore,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, app.graph().credentials)

    private val graph by lazy { app.graph() }
    internal val requests = CatalogRequests(credentials.catalog, viewModelScope)
    var qwenBilingual by mutableStateOf(credentials.whisperQwenBilingual())
        private set

    fun changeQwenBilingual(enabled: Boolean) {
        credentials.saveWhisperQwenBilingual(enabled)
        qwenBilingual = enabled
    }

    internal fun selectQwenService(service: ModelService) {
        if (whisperBase == service.origin) return
        requests.detach(true)
        whisperBase = service.origin
        val saved = credentials.whisperService(WHISPER_MODEL_QWEN) == service
        whisperToken = if (saved) storedWhisperToken(whisperModel) else ""
        whisperModelName = if (saved) storedWhisperModelName(whisperModel) else ""
    }

    fun editWhisperBase(value: String) {
        if (whisperModel != WHISPER_MODEL_QWEN3 || value == whisperBase) return
        val origin = qwen3Origin(whisperBase)
        if (origin == null || origin != qwen3Origin(value)) whisperToken = ""
        whisperBase = value
    }

    fun editWhisperKey(key: String) {
        requests.detach(true)
        whisperToken = key
        if (isCloudWhisperModel(whisperModel)) whisperModelName = ""
    }

    fun editTranslateKey(key: String) {
        requests.detach(false)
        translateToken = key
        translateModel = ""
    }

    internal fun draftOmniControls(): ModelControls? {
        if (whisperModel != WHISPER_MODEL_QWEN) return null
        val service = ModelService.whisper(whisperModel, whisperBase) ?: return null
        return requests.directory(service.scope(whisperToken), service)?.models
            ?.find { it.id == whisperModelName && it.audio == AudioProtocol.OMNI }?.parameters(service)
    }

    private var qwenThinkingRevision by mutableIntStateOf(0)

    internal fun qwenThinking(controls: ModelControls): QwenOmniThinking {
        qwenThinkingRevision
        return credentials.qwenOmniThinking(whisperModelName, controls)
    }

    fun setQwenThinking(enabled: Boolean) {
        credentials.saveQwenOmniThinking(whisperModelName, enabled)
        qwenThinkingRevision++
    }

    fun setQwenEffort(effort: String) {
        credentials.saveQwenOmniEffort(whisperModelName, effort)
        qwenThinkingRevision++
    }

    internal fun geminiControls(): ModelControls? =
        requests.directory(ModelService.GOOGLE.scope(whisperToken), ModelService.GOOGLE)?.models?.find { it.id == whisperModelName }
            ?.parameters(ModelService.GOOGLE)

    internal fun translationControls(): ModelControls? {
        // Advanced settings describe the saved platform, never the unsaved draft.
        translateGoogleTokenVersion
        requests.activeVersion()
        return credentials.translationProfile(activeTranslatePlatform)?.parameters(ModelService.translation(activeTranslatePlatform))
    }

    internal fun offlineModel(model: OfflineWhisperModel) = graph.offlineWhisperModels.getValue(model)
    var whisperModel by mutableStateOf(credentials.resolvedWhisperModel())
    var whisperBase by mutableStateOf("")
        private set
    var whisperToken by mutableStateOf("")
        private set
    var whisperModelName by mutableStateOf("")

    init {
        val draft = storedWhisperDraft(whisperModel)
        whisperBase = draft.base
        whisperToken = draft.token
        whisperModelName = draft.modelName
    }

    val whisperSaved: Boolean
        get() {
            if (whisperModified || whisperToken.isBlank()) return false
            val service = ModelService.whisper(whisperModel, whisperBase) ?: return whisperBase.isNotBlank()
            return whisperModelName in requests.options(service.scope(whisperToken), service, true).orEmpty()
        }
    private val _whisperGeminiBilingual = mutableStateOf(credentials.whisperGeminiBilingual())
    val whisperGeminiBilingual: Boolean by _whisperGeminiBilingual
    private var thinkingRevision by mutableIntStateOf(0)
    val whisperGeminiThinking: Boolean get() {
        thinkingRevision
        return credentials.whisperGeminiThinking(geminiControls())
    }
    val whisperGeminiEffort: String get() {
        thinkingRevision
        return credentials.whisperGeminiEffort(geminiControls())
    }
    private val _whisperGeminiRelaxSafety = mutableStateOf(credentials.whisperGeminiRelaxSafety())
    val whisperGeminiRelaxSafety: Boolean by _whisperGeminiRelaxSafety
    private val _whisperGeminiSimplifyFillers = mutableStateOf(credentials.whisperGeminiSimplifyFillers())
    val whisperGeminiSimplifyFillers: Boolean by _whisperGeminiSimplifyFillers
    var translatePlatform by mutableStateOf(credentials.translatePlatform())
    internal var translateService by mutableStateOf(credentials.translationService(translatePlatform))
        private set
    var activeTranslatePlatform by mutableStateOf(credentials.translatePlatform())
        private set
    var translateToken by mutableStateOf(credentials.translateToken(translatePlatform).orEmpty())
        private set
    var translateModel by mutableStateOf(storedTranslation(translatePlatform))
    val translateSaved: Boolean
        get() {
            if (translateModified || translateToken.isBlank()) return false
            val id = translateService.scope(translateToken)
            return translateModel in requests.options(id, translateService, false).orEmpty()
        }
    private var translateGoogleTokenVersion by mutableIntStateOf(0)
    val translateThinking: Boolean get() {
        thinkingRevision
        translateGoogleTokenVersion
        requests.activeVersion()
        return credentials.translateThinking()
    }
    val translateEffort: String get() {
        thinkingRevision
        translateGoogleTokenVersion
        requests.activeVersion()
        return credentials.translateEffort(activeTranslatePlatform)
    }

    internal fun fallbackOptions(platform: TranslatePlatform): List<TranslateEffort> {
        requests.activeVersion()
        return platform.fallbackOptions(credentials.catalog.rules.current())
    }

    var translateGoogleRelaxSafety by mutableStateOf(credentials.translateGoogleRelaxSafety())
        private set
    var translateAutoPolish by mutableStateOf(credentials.translateAutoPolish())
        private set
    var translateSimplifyFillers by mutableStateOf(credentials.translateSimplifyFillers())
        private set
    var translateJapaneseProofread by mutableStateOf(credentials.translateJapaneseProofread())
        private set
    var translateJapaneseMerge by mutableStateOf(credentials.translateJapaneseMerge())
        private set
    var translateAutoCorrect by mutableStateOf(credentials.translateAutoCorrect())
        private set

    private var whisperBaseline by mutableStateOf(persistedWhisperBaseline())
    private var translateBaseline by mutableStateOf(persistedTranslateBaseline())
    private data class WhisperDraft(val base: String, val token: String, val modelName: String)
    private data class TranslateDraft(val service: ModelService, val token: String, val model: String)
    // 切换模型/平台但尚未保存时保留各自的编辑内容，避免下一次切换丢失输入。
    private val whisperDrafts = KeyedDraft<String, WhisperDraft>()
    private val translateDrafts = KeyedDraft<TranslatePlatform, TranslateDraft>()
    val whisperModified: Boolean
        get() = whisperBaseline.isModified(whisperModel, whisperBase, whisperToken, whisperModelName)
    val translateModified: Boolean
        get() = translateBaseline.isModified(translateService.name, translateToken, translateModel)
    val canFillTranslateGoogleKey: Boolean
        get() {
            translateGoogleTokenVersion
            if (whisperModel != WHISPER_MODEL_GEMINI) return false
            val translateKey = credentials.translateToken(TranslatePlatform.GOOGLE_AI_STUDIO)
                ?.takeIf { it.isNotBlank() } ?: return false
            return translateKey != whisperToken.trim()
        }

    private fun storedWhisperDraft(model: String): WhisperDraft {
        if (model == WHISPER_MODEL_QWEN3) {
            val (base, token) = credentials.qwen3Snapshot()
            return WhisperDraft(base.orEmpty(), token.orEmpty(), "")
        }
        return WhisperDraft(storedWhisperBase(model), storedWhisperToken(model), storedWhisperModelName(model))
    }

    private fun storedWhisperBase(model: String) = when {
        model == WHISPER_MODEL_QWEN -> requireNotNull(credentials.whisperService(model)).origin
        isOnDeviceWhisperModel(model) -> ""
        else -> credentials.whisperBaseUrl(model).orEmpty()
    }

    private fun storedWhisperToken(model: String) =
        if (isOnDeviceWhisperModel(model)) "" else credentials.whisperToken(model).orEmpty()

    private fun storedWhisperModelName(model: String) =
        if (isCloudWhisperModel(model) && credentials.whisperToken(model) != null)
            credentials.whisperModelName(model).let { if (model == WHISPER_MODEL_GEMINI) it.removePrefix("models/") else it }
        else ""

    private fun storedTranslation(platform: TranslatePlatform) =
        if (credentials.translateToken(platform) != null)
            credentials.translateModel(platform).let { if (platform == TranslatePlatform.GOOGLE_AI_STUDIO) it.removePrefix("models/") else it }
        else ""

    private fun persistedWhisperBaseline(): SettingsInputBaseline {
        val model = credentials.resolvedWhisperModel()
        val draft = storedWhisperDraft(model)
        return SettingsInputBaseline(model, draft.base, draft.token, draft.modelName)
    }

    private fun persistedTranslateBaseline(): SettingsInputBaseline {
        val platform = credentials.translatePlatform()
        return SettingsInputBaseline(credentials.translationService(platform).name,
            credentials.translateToken(platform).orEmpty(), storedTranslation(platform))
    }

    fun selectWhisperModel(id: String) {
        if (id == whisperModel) return
        whisperDrafts.stash(whisperModel, WhisperDraft(whisperBase, whisperToken, whisperModelName))
        applyWhisperModel(id)
    }

    private fun applyWhisperModel(id: String) {
        requests.detach(true)
        whisperModel = id
        val draft = whisperDrafts.restoreOr(id) { storedWhisperDraft(id) }
        whisperBase = draft.base
        whisperToken = draft.token
        whisperModelName = draft.modelName
        whisperBaseline = persistedWhisperBaseline()
    }

    fun saveWhisper() {
        if (whisperModel == WHISPER_MODEL_QWEN3) {
            if (qwen3Origin(whisperBase) == null) return graph.show(R.string.whisper_error_invalid_base)
            if (whisperToken.isBlank()) return graph.show(R.string.whisper_error_missing_key)
        }
        val service = ModelService.whisper(whisperModel, whisperBase)
        if (service != null && credentials.catalog.find(service, whisperToken, whisperModelName)?.audio == null) {
            graph.show(R.string.catalog_reselect)
            return
        }
        credentials.saveWhisper(whisperBase, whisperToken, whisperModel, whisperModelName)
        whisperDrafts.clear(whisperModel)
        applyWhisperModel(credentials.resolvedWhisperModel())
    }

    fun fillWhisperTokenFromTranslate() {
        val key = credentials.translateToken(TranslatePlatform.GOOGLE_AI_STUDIO)
            ?.takeIf { it.isNotBlank() } ?: return
        editWhisperKey(key)
    }

    fun setWhisperGeminiBilingual(enabled: Boolean) {
        credentials.saveWhisperGeminiBilingual(enabled)
        _whisperGeminiBilingual.value = credentials.whisperGeminiBilingual()
    }

    fun setWhisperGeminiThinking(enabled: Boolean) {
        credentials.saveWhisperGeminiThinking(enabled)
        thinkingRevision++
    }

    fun setWhisperGeminiEffort(value: String) {
        credentials.saveWhisperGeminiEffort(value)
        thinkingRevision++
    }

    fun setWhisperGeminiRelaxSafety(enabled: Boolean) {
        credentials.saveWhisperGeminiRelaxSafety(enabled)
        _whisperGeminiRelaxSafety.value = credentials.whisperGeminiRelaxSafety()
    }

    fun setWhisperGeminiSimplifyFillers(enabled: Boolean) {
        credentials.saveWhisperGeminiSimplifyFillers(enabled)
        _whisperGeminiSimplifyFillers.value = credentials.whisperGeminiSimplifyFillers()
    }

    internal fun deleteOfflineModel(model: OfflineWhisperModel) {
        graph.launchGuarded(viewModelScope, R.string.settings_model_error_delete) {
            if (!graph.whisper.deleteOfflineModel(model)) {
                graph.show(R.string.settings_model_in_use, whisperModelLabel(getApplication<Application>(), model.id))
            }
        }
    }

    internal fun downloadOfflineModel(model: OfflineWhisperModel, source: ModelDownloadSource) {
        if (!OfflineModelDownloadService.start(getApplication(), model, source)) {
            graph.show(R.string.settings_model_start_failed)
        }
    }

    fun clearWhisper() {
        credentials.clearWhisper(whisperModel)
        whisperDrafts.clear(whisperModel)
        applyWhisperModel(whisperModel)
    }

    internal fun selectTranslationService(service: ModelService) {
        if (translatePlatform != TranslatePlatform.QWEN || service == translateService) return
        require(service == ModelService.QWEN || service == ModelService.BEIJING)
        requests.detach(false)
        translateService = service
        val saved = service == credentials.translationService(translatePlatform)
        translateToken = if (saved) credentials.translateToken(translatePlatform).orEmpty() else ""
        translateModel = if (saved) storedTranslation(translatePlatform) else ""
    }

    fun selectTranslatePlatform(platform: TranslatePlatform) {
        if (platform == translatePlatform) return
        translateDrafts.stash(translatePlatform, TranslateDraft(translateService, translateToken, translateModel))
        applyTranslatePlatform(platform)
    }

    private fun applyTranslatePlatform(platform: TranslatePlatform) {
        requests.detach(false)
        translatePlatform = platform
        val draft = translateDrafts.restoreOr(platform) {
            TranslateDraft(credentials.translationService(platform), credentials.translateToken(platform).orEmpty(),
                storedTranslation(platform))
        }
        translateService = draft.service
        translateToken = draft.token
        translateModel = draft.model
        translateBaseline = persistedTranslateBaseline()
    }

    /** 清除确认里明确列出会清掉的自定义地址与模型名。 */
    fun savedWhisperBase(): String =
        if (isOnDeviceWhisperModel(whisperModel)) "" else credentials.whisperBaseUrl(whisperModel).orEmpty()

    fun savedWhisperModelName(): String? = storedWhisperModelName(whisperModel).ifBlank { null }

    fun savedTranslateModel(): String = credentials.translateModel(translatePlatform)

    fun saveTranslate() {
        val service = translateService
        if (credentials.catalog.find(service, translateToken, translateModel)?.language != true) {
            graph.show(R.string.catalog_reselect)
            return
        }
        credentials.saveTranslate(translatePlatform, translateToken, translateModel, service)
        translateDrafts.clear(translatePlatform)
        applyTranslatePlatform(credentials.translatePlatform())
        activeTranslatePlatform = credentials.translatePlatform()
        translateGoogleTokenVersion++
    }

    fun clearTranslate() {
        credentials.clearTranslate(translatePlatform)
        translateDrafts.clear(translatePlatform)
        applyTranslatePlatform(translatePlatform)
        translateGoogleTokenVersion++
    }

    fun setThinking(enabled: Boolean) {
        credentials.saveTranslateThinking(enabled)
        thinkingRevision++
    }

    fun setEffort(value: String) {
        credentials.saveTranslateEffort(activeTranslatePlatform, value)
        thinkingRevision++
    }

    fun setGoogleRelaxSafety(enabled: Boolean) {
        credentials.saveTranslateGoogleRelaxSafety(enabled)
        translateGoogleRelaxSafety = credentials.translateGoogleRelaxSafety()
    }

    fun setAutoPolish(enabled: Boolean) {
        credentials.saveTranslateAutoPolish(enabled)
        translateAutoPolish = credentials.translateAutoPolish()
    }

    fun setSimplifyFillers(enabled: Boolean) {
        credentials.saveTranslateSimplifyFillers(enabled)
        translateSimplifyFillers = credentials.translateSimplifyFillers()
    }

    fun setAutoCorrect(enabled: Boolean) {
        credentials.saveTranslateAutoCorrect(enabled)
        translateAutoCorrect = credentials.translateAutoCorrect()
    }

    fun setJapaneseProofread(enabled: Boolean) {
        credentials.saveTranslateJapaneseProofread(enabled)
        translateJapaneseProofread = credentials.translateJapaneseProofread()
    }

    fun setJapaneseMerge(enabled: Boolean) {
        credentials.saveTranslateJapaneseMerge(enabled)
        translateJapaneseMerge = credentials.translateJapaneseMerge()
    }
}

@Composable
private fun WhisperSetupPathSelector(
    selectedPath: WhisperSetupPath,
    onSelectPath: (WhisperSetupPath) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_whisper_path_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 4.dp),
        )
        WhisperSetupPath.entries.forEach { path ->
            val selected = path == selectedPath
            val (titleRes, descRes, icon) = when (path) {
                WhisperSetupPath.ON_DEVICE -> Triple(
                    R.string.settings_whisper_path_on_device_title,
                    R.string.settings_whisper_path_on_device_desc,
                    Icons.Default.PhoneAndroid,
                )
                WhisperSetupPath.CLOUD -> Triple(
                    R.string.settings_whisper_path_cloud_title,
                    R.string.settings_whisper_path_cloud_desc,
                    Icons.Default.Cloud,
                )
                WhisperSetupPath.SELF_HOSTED_LAN -> Triple(
                    R.string.settings_whisper_path_lan_title,
                    R.string.settings_whisper_path_lan_desc,
                    Icons.Default.Router,
                )
            }
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                contentColor = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onSelectPath(path) },
                    ),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, contentDescription = null)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(titleRes),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (selected) {
                                StatusBadge(
                                    text = stringResource(R.string.settings_whisper_path_selected),
                                    tone = StatusTone.Active,
                                )
                            }
                        }
                        Text(
                            text = stringResource(descRes),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WhisperModelField(path: WhisperSetupPath, model: String, onModel: (String) -> Unit) {
    val options = when (path) {
        WhisperSetupPath.ON_DEVICE -> listOf(SENSE_VOICE_MODEL, PARAKEET_MODEL)
        WhisperSetupPath.CLOUD -> listOf(WHISPER_MODEL_QWEN, WHISPER_MODEL_GEMINI)
        WhisperSetupPath.SELF_HOSTED_LAN -> listOf(WHISPER_MODEL_QWEN3)
    }
    SettingsOptionDropdown(
        label = stringResource(if (path == WhisperSetupPath.CLOUD) R.string.settings_platform_label else R.string.settings_model_label),
        valueText = stringResource(whisperModelLabelRes(model) ?: R.string.settings_model_sensevoice),
        options = options,
        optionText = { id -> stringResource(whisperModelLabelRes(id) ?: R.string.settings_model_sensevoice) },
        onSelect = onModel,
    )
}

@Composable
private fun TranslatePlatformField(platform: TranslatePlatform, onPlatform: (TranslatePlatform) -> Unit) {
    SettingsOptionDropdown(
        label = stringResource(R.string.settings_platform_label),
        valueText = stringResource(platform.labelRes),
        options = TranslatePlatform.entries,
        optionText = { item -> stringResource(item.labelRes) },
        onSelect = onPlatform,
    )
}

private fun whisperAddressHint(model: String): (@Composable () -> Unit)? = when (model) {
    WHISPER_MODEL_QWEN3 -> {
        { Text(stringResource(R.string.settings_base_required)) }
    }
    else -> null
}

@Composable
private fun OfflineModelPanel(
    model: OfflineWhisperModel,
    state: OfflineWhisperModelState,
    onDownload: (ModelDownloadSource) -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    var sourceDialog by rememberSaveable(model.id) { mutableStateOf(false) }
    if (sourceDialog) {
        ModelDownloadDialog(
            model = model,
            onDismiss = { sourceDialog = false },
            onDownload = {
                sourceDialog = false
                onDownload(it)
            },
        )
    }
    when (state) {
        OfflineWhisperModelState.NotDownloaded -> Column {
            Text(
                stringResource(R.string.settings_model_not_downloaded, model.installedMiB),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AppPrimaryButton(
                text = stringResource(R.string.settings_download_model),
                onClick = { sourceDialog = true },
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        is OfflineWhisperModelState.Downloading -> Column {
            val fraction = if (state.bytesTotal > 0L) {
                (state.bytesDone.toFloat() / state.bytesTotal).coerceIn(0f, 1f)
            } else {
                0f
            }
            RoundedProgress(
                progress = fraction,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                "${state.source.label} · ${(fraction * 100).toInt()}% · ${state.bytesDone / 1024 / 1024} / ${state.bytesTotal / 1024 / 1024} MiB",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            AppOutlinedButton(
                text = stringResource(R.string.settings_cancel_download),
                onClick = onCancel,
                compact = true,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        OfflineWhisperModelState.Ready -> {
            var confirmDelete by rememberSaveable(model.id) { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.settings_model_downloaded),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                AppOutlinedButton(
                    text = stringResource(R.string.settings_delete_model),
                    onClick = { confirmDelete = true },
                    destructive = true,
                    compact = true,
                )
            }
            if (confirmDelete) {
                ConfirmActionDialog(
                    title = stringResource(R.string.settings_delete_model_title),
                    message = stringResource(R.string.settings_delete_model_message, stringResource(whisperModelLabelRes(model.id) ?: R.string.settings_model_sensevoice)),
                    confirmLabel = stringResource(R.string.common_delete),
                    onConfirm = { confirmDelete = false; onDelete() },
                    onDismiss = { confirmDelete = false },
                )
            }
        }
        is OfflineWhisperModelState.Failed -> Column {
            Text(
                stringResource(R.string.settings_download_failed, state.message.asString()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            AppPrimaryButton(
                text = stringResource(R.string.common_retry),
                onClick = { sourceDialog = true },
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ModelDownloadDialog(
    model: OfflineWhisperModel,
    onDismiss: () -> Unit,
    onDownload: (ModelDownloadSource) -> Unit,
) {
    var source by rememberSaveable(model.id) { mutableStateOf(ModelDownloadSource.GitHub) }
    SettingsRadioDialog(
        title = stringResource(R.string.settings_choose_model_source),
        options = ModelDownloadSource.entries,
        selected = source,
        optionTitle = { it.label },
        optionSummary = { option ->
            stringResource(R.string.settings_model_size_summary, model.downloadMiB(option), model.installedMiB)
        },
        onSelect = { source = it },
        onDismiss = onDismiss,
        confirmLabel = stringResource(R.string.common_download),
        onConfirm = { onDownload(source) },
    )
}

@Composable
internal fun ModelThinkingSettings(
    controls: ModelControls?,
    platform: TranslatePlatform,
    checked: Boolean,
    effort: String,
    toggle: (Boolean) -> Unit,
    select: (String) -> Unit,
    fallbackOptions: List<TranslateEffort> = platform.efforts,
) {
    when (controls?.thinking) {
        ThinkingMode.ALWAYS, ThinkingMode.AUTO -> Text(
            stringResource(if (controls.thinking == ThinkingMode.ALWAYS) R.string.catalog_thinking_always
                else R.string.catalog_thinking_auto),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        ThinkingMode.NONE -> return
        else -> SettingsInlineSwitchRow(
            title = stringResource(R.string.settings_deep_thinking),
            checked = checked, onCheckedChange = toggle,
        )
    }
    val options = controls?.options() ?: fallbackOptions
    if ((checked || controls?.thinking == ThinkingMode.ALWAYS) && options.isNotEmpty()) {
        ThinkingEffortOptions(
            efforts = options,
            selectedEffort = controls?.effortOrDefault(platform, effort) ?: effort,
            onSelect = select,
        )
    }
}

@Composable
private fun ThinkingEffortOptions(
    efforts: List<TranslateEffort>,
    selectedEffort: String,
    onSelect: (String) -> Unit,
) {
    Text(stringResource(R.string.settings_thinking_effort), modifier = Modifier.padding(top = 4.dp))
    efforts.forEach { effort ->
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .selectable(
                    selected = effort.value == selectedEffort,
                    onClick = { onSelect(effort.value) },
                    role = Role.RadioButton,
                )
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = effort.value == selectedEffort,
                onClick = null,
            )
            Text(stringResource(effort.labelRes), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

private enum class ModelHelpTopic {
    WHISPER_CONFIG,
    WHISPER_BEHAVIOR,
    QWEN_BEHAVIOR,
    TRANSLATE_CONFIG,
    TRANSLATE_BEHAVIOR,
}

@Composable
private fun ModelHelpDialog(topic: ModelHelpTopic, onDismiss: () -> Unit) {
    val (titleRes, paragraphRes) = when (topic) {
        ModelHelpTopic.WHISPER_CONFIG -> R.string.settings_whisper_config_help_title to listOf(
            R.string.settings_whisper_help_intro,
            R.string.settings_whisper_help_qwen_audio,
            R.string.settings_whisper_help_google_ai_studio,
            R.string.settings_whisper_help_qwen3,
            R.string.settings_whisper_help_offline,
        )
        ModelHelpTopic.QWEN_BEHAVIOR -> R.string.settings_whisper_behavior_help_title to listOf(
            R.string.settings_whisper_help_gemini_bilingual,
            R.string.settings_whisper_help_qwen_thinking,
        )
        ModelHelpTopic.WHISPER_BEHAVIOR -> R.string.settings_whisper_behavior_help_title to listOf(
            R.string.settings_whisper_help_gemini_bilingual,
            R.string.settings_whisper_help_gemini_thinking,
            R.string.settings_whisper_help_gemini_relax_safety,
            R.string.settings_whisper_help_gemini_simplify_fillers,
        )
        ModelHelpTopic.TRANSLATE_CONFIG -> R.string.settings_translate_config_help_title to listOf(
            R.string.settings_translate_help_intro,
            R.string.settings_translate_help_default_models,
        )
        ModelHelpTopic.TRANSLATE_BEHAVIOR -> R.string.settings_translate_behavior_help_title to listOf(
            R.string.settings_translate_help_thinking,
            R.string.settings_translate_help_relax_safety,
            R.string.settings_translate_help_polish,
            R.string.settings_translate_help_simplify_fillers,
            R.string.settings_translate_help_proofread,
            R.string.settings_translate_help_merge,
            R.string.settings_translate_help_tuning,
        )
    }
    SettingsHelpDialog(
        title = stringResource(titleRes),
        paragraphs = paragraphRes.map { stringResource(it) },
        onDismiss = onDismiss,
    )
}
