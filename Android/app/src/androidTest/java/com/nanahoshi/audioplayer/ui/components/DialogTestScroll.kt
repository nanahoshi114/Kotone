package com.nanahoshi.audioplayer.ui.components

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule

/** Pinned actions are outside the lazy list; inline ones may not be composed yet. */
internal fun ComposeTestRule.hasPinnedDialogAction(label: String): Boolean {
    val pinned = hasText(label) and hasClickAction() and !hasAnyAncestor(hasScrollToIndexAction())
    return onAllNodes(pinned).fetchSemanticsNodes().isNotEmpty()
}

/** Returns true if the list was used, so callers can go back to the first option. */
internal fun ComposeTestRule.revealDialogAction(label: String): Boolean {
    if (hasPinnedDialogAction(label)) return false
    val target = hasText(label) and hasClickAction()
    onNode(hasScrollToIndexAction()).performScrollToNode(target)
    onNode(target).performScrollTo()
    return true
}
