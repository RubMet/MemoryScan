package de.memoryscan.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import de.memoryscan.app.ui.ZoomState
import de.memoryscan.app.ui.zoomable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Gesten der Großansicht, eingebettet ins Blättern wie in der App. */
class ZoomTest {
    @get:Rule
    val rule = createComposeRule()

    private val zooms = List(3) { ZoomState() }
    private val pager = PagerState { 3 }

    @Before
    fun show() = rule.setContent {
        HorizontalPager(pager, Modifier.size(300.dp).testTag("pager")) { page ->
            Box(Modifier.fillMaxSize().zoomable(zooms[page]))
        }
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag("pager").performTouchInput(block)
        rule.waitForIdle()
    }

    @Test
    fun swipeTurnsPageWhenNotZoomed() {
        touch { swipeLeft() }
        assertEquals(1, pager.settledPage)
        assertFalse(zooms.any { it.isZoomed })
    }

    @Test
    fun doubleTapZoomsAndBack() {
        touch { doubleClick(Offset(width * .25f, height * .5f)) }
        assertEquals(2.5f, zooms[0].scale, 0.01f)
        // Links getippt, also wandert das Bild nach rechts.
        assertTrue(zooms[0].offset.x > 0)
        touch { doubleClick() }
        assertEquals(1f, zooms[0].scale, 0.01f)
        assertEquals(Offset.Zero, zooms[0].offset)
    }

    @Test
    fun pinchZoomsWithoutTurningPage() {
        touch {
            pinch(
                Offset(centerX - 40, centerY), Offset(centerX - 160, centerY),
                Offset(centerX + 40, centerY), Offset(centerX + 160, centerY),
            )
        }
        assertTrue("${zooms[0].scale}", zooms[0].scale > 2f)
        assertEquals(0, pager.settledPage)
    }

    @Test
    fun zoomedImageMovesFirstAndTurnsPageAtEdge() {
        touch { doubleClick() }
        val before = zooms[0].offset.x
        touch { swipeLeft(startX = width * .7f, endX = width * .4f, durationMillis = 400) }
        assertTrue(zooms[0].offset.x < before)
        assertEquals(0, pager.settledPage)
        // Bis zum rechten Rand schieben, danach blättert die nächste Wischbewegung.
        repeat(3) { if (pager.settledPage == 0) touch { swipeLeft() } }
        assertEquals(1, pager.settledPage)
    }
}
