package app.grocerylist.local

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TypographyTest {
    private val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : TestRule {
        override fun apply(base: org.junit.runners.model.Statement, description: org.junit.runner.Description) =
            object : org.junit.runners.model.Statement() {
                override fun evaluate() {
                    val app = ApplicationProvider.getApplicationContext<Application>()
                    shadowOf(app.packageManager).addActivityIfNotPresent(
                        ComponentName(app.packageName, ComponentActivity::class.java.name)
                    )
                    base.evaluate()
                }
            }
    }).around(compose)

    @Test fun textIsInThePhonesOwnFontAtTheSameSizes() {
        val styles = with(typography) { listOf(headlineSmall, bodyLarge, bodyMedium, bodySmall, labelLarge) }
        styles.forEach {
            assertEquals(FontFamily.Default, it.fontFamily)
            assertEquals("digits of equal width", "tnum", it.fontFeatureSettings)
        }
        assertEquals(listOf(20.sp, 16.sp, 14.sp, 12.sp, 14.sp), styles.map { it.fontSize })
        assertEquals(listOf(28.sp, 20.sp, 16.sp), with(typography) { listOf(headlineSmall, bodyMedium, bodySmall) }.map { it.lineHeight })
        assertEquals(FontWeight.SemiBold, typography.labelLarge.fontWeight)
        assertNotEquals(FontFamily.Default, titleFont)
    }

    @Test fun theBoxIsDrawnAndItsRowSaysWhatItIs() {
        var checked by mutableStateOf(false)
        compose.setContent {
            Row(
                Modifier.toggleable(checked, role = Role.Checkbox) { checked = it }
                    .semantics(mergeDescendants = true) { contentDescription = "control name" }
            ) {
                DrawnBox(checked, Modifier.testTag("box"))
            }
        }
        compose.onNodeWithTag("box", useUnmergedTree = true).assertWidthIsEqualTo(22.dp).assertHeightIsEqualTo(22.dp)
        compose.onNodeWithContentDescription("control name").assertIsOff().performClick().assertIsOn()
    }
}
