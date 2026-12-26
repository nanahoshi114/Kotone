package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.playback.SubtitleCue
import com.nanahoshi.audioplayer.playback.SubtitleDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private data class EditTrackFixture(
    val mediaId: Long,
    val cues: List<SubtitleCue>,
    val baseCueCount: Int,
    val displayOrdinals: List<Int>,
    val editScopeKey: String,
    val editRevision: String,
)

private data class SavedCueEdit(
    val ordinal: Int,
    val original: String?,
    val translation: String?,
)

@Composable
private fun SubtitleReaderForEdit(
    track: EditTrackFixture,
    onSaveCueEdit: (Int, String?, String?) -> Unit,
) {
    SubtitleReader(
        mediaId = track.mediaId,
        cues = track.cues,
        positionMs = track.cues.first().startMs,
        displayMode = SubtitleDisplayMode.ORIGINAL,
        translating = false,
        canDelete = false,
        onDisplayMode = {},
        onTranslate = {},
        onStop = {},
        polishing = false,
        onPolish = {},
        onStopPolish = {},
        onDelete = {},
        onSeek = {},
        onBack = {},
        canTranslate = false,
        baseCueCount = track.baseCueCount,
        displayOrdinals = track.displayOrdinals,
        editScopeKey = track.editScopeKey,
        editRevision = track.editRevision,
        onSaveCueEdit = onSaveCueEdit,
    )
}

private fun projectedTrackA() = EditTrackFixture(
    mediaId = 41L,
    cues = listOf(
        SubtitleCue(2000L, 3000L, "two line", "dos translation"),
        SubtitleCue(3000L, 4000L, "three line", "tres translation"),
    ),
    baseCueCount = 4,
    displayOrdinals = listOf(2, 3),
    editScopeKey = "subtitle:track-a:rev-1",
    editRevision = "rev-1",
)

private fun projectedTrackB() = EditTrackFixture(
    mediaId = 42L,
    cues = listOf(SubtitleCue(5000L, 6000L, "fresh cue", "nueva translation")),
    baseCueCount = 2,
    displayOrdinals = listOf(1),
    editScopeKey = "subtitle:track-b:rev-1",
    editRevision = "rev-1",
)

@RunWith(AndroidJUnit4::class)
class SubtitleEditUiAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun resource(id: Int): String = context.getString(id)

    private fun editorText(): String = compose.onNode(hasSetTextAction())
        .fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    private fun openLongPressEdit(line: String, actionRes: Int, editorTitleRes: Int) {
        compose.onNodeWithText(line).performTouchInput { longClick() }
        compose.onNodeWithText(resource(R.string.subtitle_line_action_title)).assertIsDisplayed()
        compose.onNodeWithText(resource(actionRes)).assertIsDisplayed().performClick()
        compose.onNodeWithText(resource(editorTitleRes)).assertIsDisplayed()
    }

    @Test
    fun originalBlankIsRejectedAndSaveUsesProjectedOrdinal() {
        val track = projectedTrackA()
        val saved = mutableListOf<SavedCueEdit>()
        compose.setContent {
            MaterialTheme {
                SubtitleReaderForEdit(track) { ordinal, original, translation ->
                    saved += SavedCueEdit(ordinal, original, translation)
                }
            }
        }

        openLongPressEdit(
            line = "two line",
            actionRes = R.string.subtitle_line_edit_original,
            editorTitleRes = R.string.subtitle_edit_original_title,
        )
        assertEquals("two line", editorText())

        compose.onNode(hasSetTextAction()).performTextReplacement("  \n\t ")
        assertEquals("  \n\t ", editorText())
        compose.onNodeWithText(resource(R.string.subtitle_edit_original_required)).assertIsDisplayed()
        compose.onNodeWithText(resource(R.string.common_save)).assertIsNotEnabled()
        compose.runOnIdle { assertEquals(emptyList<SavedCueEdit>(), saved) }

        compose.onNode(hasSetTextAction()).performTextReplacement("two revised")
        compose.onNodeWithText(resource(R.string.subtitle_edit_original_required)).assertDoesNotExist()
        compose.onNodeWithText(resource(R.string.common_save)).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(SavedCueEdit(2, "two revised", null)), saved) }
        compose.onNodeWithText(resource(R.string.subtitle_edit_original_title)).assertDoesNotExist()
    }

    @Test
    fun clearingTranslationSavesEmptyDraftForProjectedOrdinal() {
        val track = projectedTrackA()
        val saved = mutableListOf<SavedCueEdit>()
        compose.setContent {
            MaterialTheme {
                SubtitleReaderForEdit(track) { ordinal, original, translation ->
                    saved += SavedCueEdit(ordinal, original, translation)
                }
            }
        }

        openLongPressEdit(
            line = "three line",
            actionRes = R.string.subtitle_line_edit_translation,
            editorTitleRes = R.string.subtitle_edit_translation_title,
        )
        assertEquals("tres translation", editorText())
        compose.onNodeWithText(resource(R.string.subtitle_edit_translation_clear_hint)).assertIsDisplayed()

        compose.onNode(hasSetTextAction()).performTextClearance()
        assertEquals("", editorText())
        compose.onNodeWithText(resource(R.string.subtitle_edit_translation_clear_hint)).assertIsDisplayed()
        compose.onNodeWithText(resource(R.string.common_save)).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(SavedCueEdit(3, null, "")), saved) }
        compose.onNodeWithText(resource(R.string.subtitle_edit_translation_title)).assertDoesNotExist()
    }

    @Test
    fun draftRestoresAndTrackSwitchNeverCarriesItToTheNextSong() {
        val track = mutableStateOf(projectedTrackA())
        val saved = mutableListOf<SavedCueEdit>()
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            MaterialTheme {
                SubtitleReaderForEdit(track.value) { ordinal, original, translation ->
                    saved += SavedCueEdit(ordinal, original, translation)
                }
            }
        }

        openLongPressEdit(
            line = "two line",
            actionRes = R.string.subtitle_line_edit_original,
            editorTitleRes = R.string.subtitle_edit_original_title,
        )
        compose.onNode(hasSetTextAction()).performTextReplacement("draft for track A")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(resource(R.string.subtitle_edit_original_title)).assertIsDisplayed()
        assertEquals("draft for track A", editorText())

        compose.runOnIdle { track.value = projectedTrackB() }
        compose.onNodeWithText(resource(R.string.subtitle_edit_original_title)).assertDoesNotExist()
        compose.onNodeWithText(resource(R.string.subtitle_edit_original_label)).assertDoesNotExist()

        openLongPressEdit(
            line = "fresh cue",
            actionRes = R.string.subtitle_line_edit_original,
            editorTitleRes = R.string.subtitle_edit_original_title,
        )
        assertEquals("fresh cue", editorText())
        compose.onNode(hasSetTextAction()).performTextReplacement("draft for track B")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(resource(R.string.subtitle_edit_original_title)).assertIsDisplayed()
        assertEquals("draft for track B", editorText())
        compose.onNodeWithText(resource(R.string.common_save)).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(SavedCueEdit(1, "draft for track B", null)), saved) }
    }

    @Test
    fun editRemainsReachableAndSavableOnNarrowScreenWithLargeFont() {
        val track = projectedTrackA()
        val saved = mutableListOf<SavedCueEdit>()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
            ) {
                MaterialTheme {
                    Box(Modifier.width(280.dp).fillMaxHeight()) {
                        SubtitleReaderForEdit(track) { ordinal, original, translation ->
                            saved += SavedCueEdit(ordinal, original, translation)
                        }
                    }
                }
            }
        }

        openLongPressEdit(
            line = "two line",
            actionRes = R.string.subtitle_line_edit_original,
            editorTitleRes = R.string.subtitle_edit_original_title,
        )
        assertEquals("two line", editorText())
        compose.onNode(hasSetTextAction()).performTextReplacement("narrow revised")
        compose.onNodeWithText(resource(R.string.common_save)).assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(SavedCueEdit(2, "narrow revised", null)), saved) }
    }
}
