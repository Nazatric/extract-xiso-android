package com.nazatric.extractxiso

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nazatric.extractxiso.core.AppSettings
import com.nazatric.extractxiso.core.ThemeMode
import com.nazatric.extractxiso.ui.AppTopBar
import com.nazatric.extractxiso.ui.theme.ExtractXisoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression tests for the OLED theme contract and for the top bar keeping
 * its content clear of the status bar.
 */
@RunWith(AndroidJUnit4::class)
class InsetsAndThemeTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun oledDarkThemeUsesPureBlackSurfaces() {
        var scheme: ColorScheme? = null
        rule.setContent {
            ExtractXisoTheme(
                settings = AppSettings(
                    themeMode = ThemeMode.Dark,
                    dynamicColor = false,
                    oledBlack = true,
                ),
            ) {
                scheme = MaterialTheme.colorScheme
            }
        }
        val colors = requireNotNull(scheme)
        assertEquals(Color.Black, colors.background)
        assertEquals(Color.Black, colors.surface)
        assertEquals(Color.Black, colors.surfaceContainerLowest)
        assertEquals(Color(0xFF0A0A0A), colors.surfaceContainerLow)
        assertEquals(Color(0xFF121212), colors.surfaceContainer)
        assertEquals(Color(0xFF1A1A1A), colors.surfaceContainerHigh)
        assertEquals(Color(0xFF222222), colors.surfaceContainerHighest)
        // Accents and content colours stay untouched so cards and text remain
        // distinguishable against the pitch black background.
        assertNotEquals(Color.Black, colors.primary)
        assertNotEquals(Color.Black, colors.onSurface)
        assertNotEquals(Color.Black, colors.secondaryContainer)
    }

    @Test
    fun darkThemeWithoutOledIsNotPitchBlack() {
        var scheme: ColorScheme? = null
        rule.setContent {
            ExtractXisoTheme(
                settings = AppSettings(
                    themeMode = ThemeMode.Dark,
                    dynamicColor = false,
                    oledBlack = false,
                ),
            ) {
                scheme = MaterialTheme.colorScheme
            }
        }
        assertNotEquals(Color.Black, requireNotNull(scheme).background)
    }

    @Test
    fun topAppBarContentSitsBelowTheStatusBarInset() {
        rule.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth()) {
                    AppTopBar(
                        title = "extract-xiso",
                        subtitle = "Xbox image toolkit",
                        windowInsets = WindowInsets(top = 24.dp),
                        modifier = Modifier.testTag("bar"),
                    )
                }
            }
        }
        val bar = rule.onNodeWithTag("bar").getBoundsInRoot()
        val title = rule.onNodeWithText("extract-xiso").getBoundsInRoot()
        val inset = with(rule.density) { 24.dp.toPx() }
        assertTrue(
            "title must render below the status bar inset (title.top=${title.top}, " +
                "bar.top=${bar.top}, inset=$inset)",
            title.top >= bar.top + inset - 1f,
        )
    }
}
