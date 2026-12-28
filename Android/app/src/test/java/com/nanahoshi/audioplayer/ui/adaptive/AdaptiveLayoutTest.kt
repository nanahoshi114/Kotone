package com.nanahoshi.audioplayer.ui.adaptive

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {
    private fun player(w: Int, h: Int, t: Int = 0, fold: Divider? = null) =
        layoutFor(AdaptiveRole.Player, w.dp, h.dp, t.dp, fold)
    private fun detail(w: Int, h: Int, fold: Divider? = null) =
        layoutFor(AdaptiveRole.Detail, w.dp, h.dp, divider = fold)

    @Test fun compactPlayerChecksBothAxesAfterInset() {
        assertFalse(player(360, 800).split)
        assertFalse(player(639, 320).split)
        assertFalse(player(640, 320, 41).split)
        assertFalse(player(800, 800).split)
        val info = player(640, 320, 40)
        assertTrue(info.split && info.compact)
        assertEquals(320.dp, info.leftWidth)
        assertEquals(400.dp, player(800, 360).leftWidth)
    }

    @Test fun standardPlayerTakesPrecedenceAndSupportsTallWindows() {
        assertTrue(player(840, 479).compact)
        assertFalse(player(840, 480).compact)
        assertEquals(840.dp * .44f, player(840, 480).leftWidth)
        assertTrue(player(900, 1200).split)
    }

    @Test fun shellAndContentMeasureIndependently() {
        assertFalse(useNavigationRail(839.dp, 480.dp))
        assertFalse(useNavigationRail(840.dp, 479.dp))
        assertTrue(useNavigationRail(840.dp, 480.dp))
        assertFalse(detail(840 - 121, 600).split)
        assertFalse(detail(720, 399).split)
        assertEquals(288.dp, detail(720, 400).leftWidth)
        assertEquals(512.dp, detail(1280, 800).leftWidth)
    }

    @Test fun railThresholdCountsOnlyVisibleWidthAndRespectsLogicalStart() {
        assertFalse(useNavigationRail(850.dp, 600.dp, Divider(415.dp, 435.dp)))
        for (start in listOf(320, 500)) { // logical start on either side of an asymmetric fold
            val cut = Divider(start.dp, (start + 20).dp)
            assertFalse(useNavigationRail(859.dp, 480.dp, cut))
            assertTrue(useNavigationRail(860.dp, 480.dp, cut))
        }
        assertTrue(useNavigationRail(840.dp, 480.dp, Divider(420.dp, 420.dp)))
        assertFalse(useNavigationRail(900.dp, 480.dp, Divider(100.dp, 110.dp)))
        assertTrue(useNavigationRail(840.dp, 480.dp))
    }

    @Test fun separatingFoldReplacesFractionAndExcludesOcclusion() {
        val info = player(980, 600, fold = Divider(462.dp, 482.dp))
        assertEquals(462.dp, info.leftWidth)
        assertEquals(20.dp, info.gap)
        assertEquals(498.dp, info.width - info.leftWidth - info.gap)
        assertEquals(380.dp, detail(900, 600, Divider(380.dp, 380.dp)).leftWidth)
    }

    @Test fun notEnoughSpaceUsesLargerContinuousRegionWithoutOverlap() {
        val left = detail(900, 600, Divider(550.dp, 560.dp))
        assertFalse(left.split)
        assertEquals(550.dp, left.width)
        assertEquals(0.dp, left.offset)
        val right = player(900, 600, fold = Divider(240.dp, 260.dp))
        assertFalse(right.split)
        assertEquals(640.dp, right.width)
        assertEquals(260.dp, right.offset)
        assertFalse(detail(720, 500, Divider(300.dp, 312.dp)).split)
    }

    @Test fun partiallyClippedHingeStillProtectsTheObstructedEdge() {
        val start = detail(780, 500, Divider((-12).dp, 14.dp))
        assertEquals(14.dp, start.offset)
        assertEquals(766.dp, start.width)
        assertFalse(start.split)
        val end = player(800, 360, fold = Divider(792.dp, 830.dp))
        assertFalse(end.split)
        assertEquals(792.dp, end.width)
    }

    @Test fun horizontalFoldForcesOnePaneAndHandlesOffscreenBoundaries() {
        assertEquals(SafeSpan(415.dp, 585.dp), Divider(400.dp, 415.dp).largerSide(1000.dp))
        assertFalse(layoutFor(AdaptiveRole.Detail, 900.dp, 585.dp, forceSingle = true).split)
        assertEquals(player(900, 600), player(900, 600, fold = Divider((-20).dp, (-5).dp)))
    }
}
