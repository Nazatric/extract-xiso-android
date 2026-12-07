package com.nazatric.extractxiso

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nazatric.extractxiso.core.CompressionLevel
import com.nazatric.extractxiso.core.DestinationSelection
import com.nazatric.extractxiso.core.OutputKind
import com.nazatric.extractxiso.core.OverwritePolicy
import com.nazatric.extractxiso.core.QueueItem
import com.nazatric.extractxiso.core.SourceSelection
import com.nazatric.extractxiso.ui.screens.QueueList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QueueLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    private fun item(name: String, target: OutputKind = OutputKind.Iso) = QueueItem(
        id = name,
        source = SourceSelection.Document("content://doc/$name", "$name.iso"),
        destination = DestinationSelection("content://tree/out", "Downloads"),
        target = target,
        baseName = name,
        compression = CompressionLevel.Balanced,
        overwrite = OverwritePolicy.Ask,
    )

    @Test
    fun queueRowsRenderAtNarrowWidth() {
        val items = listOf(item("a"), item("b", OutputKind.Zar), item("c", OutputKind.God))
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1.3f, 1.3f)) {
                MaterialTheme {
                    Box(modifier = Modifier.width(360.dp)) {
                        QueueList(
                            items = items,
                            onRemove = {},
                            onMoveUp = {},
                            onMoveDown = {},
                            onRetry = {},
                            modifier = Modifier.testTag("queue"),
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("queue").assertIsDisplayed()
    }
}
