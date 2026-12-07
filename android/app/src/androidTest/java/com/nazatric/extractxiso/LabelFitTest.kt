package com.nazatric.extractxiso

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.ui.screens.ChoiceGrid
import com.nazatric.extractxiso.ui.screens.DefaultFormatGrid
import com.nazatric.extractxiso.ui.screens.DestinationRow
import com.nazatric.extractxiso.ui.screens.FormatGrid
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every static label the user sees must render whole at the narrowest
 * supported width (360 dp) with a 1.3x font scale: no ellipsis, no hard
 * clipping, no letter-per-line wrapping.  The assertions read the real
 * TextLayoutResult of each label, so a visually truncated word fails the test
 * even though its semantics text stays complete.
 */
@RunWith(AndroidJUnit4::class)
class LabelFitTest {

    @get:Rule
    val rule = createComposeRule()

    @Composable
    private fun Harness(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(1.3f, 1.3f)) {
            MaterialTheme {
                Box(modifier = Modifier.width(360.dp)) { content() }
            }
        }
    }

    private fun assertLabelFits(label: String) {
        val results = mutableListOf<TextLayoutResult>()
        rule.onNode(hasText(label, substring = false))
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                action(results)
            }
        assertTrue("$label: no TextLayoutResult was provided", results.isNotEmpty())
        assertFalse(
            "$label must not be clipped or ellipsized",
            results.first().hasVisualOverflow,
        )
    }

    @Test
    fun formatGridLabelsFitAt360dpAnd13xFont() {
        rule.setContent {
            Harness {
                // The main screen gives the list 16 dp of horizontal padding.
                Column(Modifier.padding(horizontal = 16.dp)) {
                    FormatGrid(
                        targets = OutputKind.entries,
                        selected = OutputKind.Iso,
                        onSelect = {},
                    )
                }
            }
        }
        OutputKind.entries.forEach { kind -> assertLabelFits(kind.label) }
    }

    @Test
    fun settingsFormatGridLabelsFitInsideItsCard() {
        rule.setContent {
            Harness {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        DefaultFormatGrid(selected = OutputKind.Iso, onSelect = {})
                    }
                }
            }
        }
        OutputKind.entries.forEach { kind -> assertLabelFits(kind.label) }
    }

    @Test
    fun overwriteChoicesFitInsideTheAdvancedCard() {
        rule.setContent {
            Harness {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        ChoiceGrid(
                            options = OverwritePolicy.entries.map { it.label.substringBefore(' ') },
                            selected = OverwritePolicy.Overwrite.ordinal,
                            onSelected = {},
                        )
                    }
                }
            }
        }
        listOf("Ask", "Skip", "Overwrite", "Keep").forEach { label -> assertLabelFits(label) }
    }

    @Test
    fun compressionChoicesFitInsideTheConversionCard() {
        rule.setContent {
            Harness {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        ChoiceGrid(
                            options = CompressionLevel.entries.map { it.label },
                            selected = CompressionLevel.Balanced.ordinal,
                            onSelected = {},
                        )
                    }
                }
            }
        }
        listOf("Fast", "Balanced", "Max").forEach { label -> assertLabelFits(label) }
    }

    @Test
    fun destinationLabelsFitAt360dpAnd13xFont() {
        rule.setContent {
            Harness {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    DestinationRow(destination = null, onPick = {})
                }
            }
        }
        assertLabelFits("Not selected")
        assertLabelFits("Choose Output Folder")
    }
}
