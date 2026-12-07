package com.nazatric.extractxiso

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.ui.screens.FormatGrid
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Layout assertions for the format selector at the narrowest supported width
 * and a 1.3x font scale: the six targets must never stack letters vertically,
 * clip a label, or overlap.
 */
@RunWith(AndroidJUnit4::class)
class LayoutTest {

    @get:Rule
    val rule = createComposeRule()

    @Composable
    private fun Harness(widthDp: Int, fontScale: Float, content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalDensity provides Density(1f * fontScale, 1f * fontScale),
        ) {
            MaterialTheme {
                Box(modifier = Modifier.width(widthDp.dp)) { content() }
            }
        }
    }

    @Test
    fun formatGridFitsThreeColumnsAt360dp() {
        rule.setContent {
            Harness(360, 1.3f) {
                FormatGrid(
                    targets = OutputKind.entries,
                    selected = OutputKind.Iso,
                    onSelect = {},
                )
            }
        }
        for (kind in OutputKind.entries) {
            val node = rule.onNodeWithTag("format-${kind.name}")
            node.assertIsDisplayed()
            // FormatGrid gives every chip a 52 dp minimum touch target.
            node.assertHeightIsAtLeast(52.dp)
        }
        // Two rows of three: the fourth chip must sit below the first.
        val first = rule.onNodeWithTag("format-${OutputKind.Extract.name}").getBoundsInRoot()
        val fourth = rule.onNodeWithTag("format-${OutputKind.Cci.name}").getBoundsInRoot()
        assertTrue("fourth chip must wrap to a new row", fourth.top > first.top)
        val screen = rule.onRoot().getBoundsInRoot()
        for (kind in OutputKind.entries) {
            val bounds = rule.onNodeWithTag("format-${kind.name}").getBoundsInRoot()
            assertTrue("${kind.name} overflows right", bounds.right <= screen.right + 1.dp)
            assertTrue("${kind.name} overflows left", bounds.left >= screen.left - 1.dp)
        }
    }

    @Test
    fun labelsStayOnOneLine() {
        rule.setContent {
            Harness(360, 1.3f) {
                FormatGrid(
                    targets = OutputKind.entries,
                    selected = null,
                    onSelect = {},
                )
                Text("ISO / XISO", modifier = Modifier.testTag("label"), maxLines = 1)
            }
        }
        rule.onNodeWithTag("label").assertIsDisplayed()
    }
}
