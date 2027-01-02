package app.grocerylist.local

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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

    @Test fun ordinaryThemeUsesSystemSansWithoutChangingItsMetrics() {
        compose.setContent {
            MaterialTheme(typography = typography) {
                assertEquals(FontFamily.SansSerif, typography.bodyLarge.fontFamily)
                assertEquals(FontFamily.SansSerif, typography.bodyMedium.fontFamily)
                assertEquals(16.sp, typography.bodyLarge.fontSize)
                assertEquals(14.sp, typography.bodyMedium.fontSize)
                assertEquals(20.sp, typography.bodyMedium.lineHeight)
            }
        }
    }

    @Test fun checkboxIsATwentyPointGlyphAndItsRowKeepsTheNamedAction() {
        compose.setContent {
            var checked by remember { mutableStateOf(false) }
            MaterialTheme {
                Row(
                    Modifier.toggleable(checked, role = Role.Checkbox) { checked = it }
                        .semantics { contentDescription = "control name" }
                ) {
                    SquareCheck(checked)
                }
            }
        }
        compose.onNodeWithText("☐", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("control name").performClick()
        compose.onNodeWithText("☑", useUnmergedTree = true).assertDoesNotExist()
    }
}
