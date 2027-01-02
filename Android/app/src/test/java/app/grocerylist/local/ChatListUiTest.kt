package app.grocerylist.local

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ChatListUiTest {
    private val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : TestRule {
        override fun apply(base: org.junit.runners.model.Statement, description: Description) =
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

    @Test fun chatOfferZeroDrawsNothing() {
        compose.setContent { ChatOffer(emptyList(), made = false, enabled = true, onClick = {}) }
        compose.onNodeWithText("make a list").assertDoesNotExist()
        compose.onNodeWithText("0 to buy").assertDoesNotExist()
    }

    @Test fun chatOfferOneUsesSingular() {
        compose.setContent { ChatOffer(listOf("ice"), made = false, enabled = true, onClick = {}) }
        compose.onNodeWithText("1 to buy").assertExists()
        compose.onNodeWithText("make a list").assertExists()
    }

    @Test fun chatOfferFiveUsesPlural() {
        compose.setContent { ChatOffer(listOf("ice", "chips", "wine", "limes", "salsa"), made = false, enabled = true, onClick = {}) }
        compose.onNodeWithText("5 to buy").assertExists()
        compose.onNodeWithText("make a list").assertExists()
    }

    @Test fun chatOfferMadeUsesNewWordingAndAdd() {
        val names = mutableStateOf(listOf("ice"))
        compose.setContent { ChatOffer(names.value, made = true, enabled = true, onClick = {}) }
        compose.onNodeWithText("to buy: ice").assertExists()
        compose.onNodeWithText("add").assertExists()
        compose.runOnIdle { names.value = listOf("ice", "limes") }
        compose.onNodeWithText("to buy: ice, limes").assertExists()
        compose.onNodeWithText("add").assertExists()
    }

    @Test fun chatOfferButtonFitsAt320DpWithLargerText() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                ChatOffer(
                    listOf("ice", "chips"),
                    made = false,
                    enabled = true,
                    onClick = {},
                    modifier = Modifier.width(320.dp).testTag("offer")
                )
            }
        }
        compose.onNodeWithTag("offer").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("make a list").assertIsDisplayed()
        val row = compose.onNodeWithTag("offer").fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText("make a list").fetchSemanticsNode().boundsInRoot
        assertTrue(button.left >= row.left - 0.5f)
        assertTrue(button.right <= row.right + 0.5f)
        assertTrue(button.top >= row.top - 0.5f)
        assertTrue(button.bottom <= row.bottom + 0.5f)
    }

    @Test fun chatPreviewUntickingOnePickLeavesItOutOfMake() {
        val picks = listOf(
            ChatPick("wine", listOf("line-1")),
            ChatPick("bread", listOf("line-2")),
            ChatPick("olive oil", listOf("line-3"))
        )
        var made: List<ChatPick>? = null
        compose.setContent { ChatPreviewContent(picks, onMake = { made = it }) }
        compose.onNodeWithText("to buy").assertExists()
        compose.onNodeWithText("everyone on this list sees it. the chat stays.").assertExists()
        compose.onNode(isToggleable() and hasText("wine")).assertIsOn()
        compose.onNode(isToggleable() and hasText("bread")).assertIsOn()
        compose.onNode(isToggleable() and hasText("wine")).assertIsOn().performClick()
        compose.onNode(isToggleable() and hasText("wine")).assertIsOff()
        compose.onNodeWithText("make a list").performClick()
        compose.runOnIdle { assertEquals(listOf(picks[1], picks[2]), made) }
    }

    @Test fun chatPreviewNewPicksStartTicked() {
        val picks = mutableStateOf(
            listOf(ChatPick("wine", listOf("line-1")), ChatPick("bread", listOf("line-2")))
        )
        var made: List<ChatPick>? = null
        compose.setContent { ChatPreviewContent(picks.value, onMake = { made = it }) }
        compose.onNode(isToggleable() and hasText("wine")).assertIsOn().performClick()
        compose.runOnIdle { picks.value = picks.value + ChatPick("milk", listOf("line-4")) }
        compose.onNode(isToggleable() and hasText("wine")).assertIsOff()
        compose.onNode(isToggleable() and hasText("milk")).assertIsOn()
        compose.onNode(isToggleable() and hasText("bread")).assertIsOn()
        compose.onNodeWithText("make a list").performClick()
        compose.runOnIdle { assertEquals(listOf(picks.value[1], picks.value[2]), made) }
    }

    @Test fun chatPreviewButtonDisabledWhenNothingTicked() {
        val picks = listOf(ChatPick("wine", listOf("line-1")), ChatPick("bread", listOf("line-2")))
        compose.setContent { ChatPreviewContent(picks, onMake = {}) }
        compose.onNode(isToggleable() and hasText("wine")).assertIsOn().performClick()
        compose.onNode(isToggleable() and hasText("bread")).assertIsOn().performClick()
        compose.onNode(isToggleable() and hasText("wine")).assertIsOff()
        compose.onNode(isToggleable() and hasText("bread")).assertIsOff()
        compose.onNodeWithText("make a list").assertIsNotEnabled()
    }

    @Test fun chatLineEditDeleteAndBoughtState() {
        val bought = mutableStateOf(false)
        var edits = 0
        var deletes = 0
        compose.setContent {
            ChatLine(
                "wine",
                bought = bought.value,
                adder = Adder("a", "alex"),
                seen = true,
                onEdit = { edits++ },
                onDelete = { deletes++ }
            )
        }
        compose.onNodeWithContentDescription("added by alex").assertExists()
        compose.onNodeWithContentDescription("seen by everyone").assertExists()
        compose.onNode(hasText("wine") and hasClickAction()).performClick()
        compose.runOnIdle { assertEquals(1, edits) }
        compose.onNodeWithContentDescription("Delete wine").performClick()
        compose.runOnIdle { assertEquals(1, deletes) }
        compose.onNode(hasText("wine") and hasClickAction())
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        compose.runOnIdle { bought.value = true }
        compose.onNode(hasText("wine") and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "bought"))
    }
    @Test fun chatPreviewButtonStaysVisibleWithManyPicksAt320Dp() {
        val picks = (1..20).map { ChatPick("item $it with a long name", listOf("line-$it")) }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                Box(Modifier.width(320.dp).height(480.dp).testTag("preview")) {
                    ChatPreviewContent(picks, onMake = {})
                }
            }
        }
        compose.onNodeWithText("make a list").assertIsDisplayed()
        val box = compose.onNodeWithTag("preview").fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText("make a list").fetchSemanticsNode().boundsInRoot
        assertTrue(button.left >= box.left - 0.5f)
        assertTrue(button.right <= box.right + 0.5f)
        assertTrue(button.bottom <= box.bottom + 0.5f)
    }

    @Test fun chatLineLongNameAndDeleteStayOnScreenAt320Dp() {
        val longName = "a very long item name that needs to wrap at a narrow width"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                ChatLine(
                    longName,
                    bought = false,
                    adder = Adder("a", "alex"),
                    seen = true,
                    onEdit = {},
                    onDelete = {},
                    modifier = Modifier.width(320.dp).testTag("line")
                )
            }
        }
        compose.onNodeWithText(longName).assertExists()
        val line = compose.onNodeWithTag("line").fetchSemanticsNode().boundsInRoot
        val delete = compose.onNodeWithContentDescription("Delete $longName").fetchSemanticsNode().boundsInRoot
        assertTrue(delete.left >= line.left - 0.5f)
        assertTrue(delete.right <= line.right + 0.5f)
    }


    @Test fun theClaimButtonSaysWhatItDoes() {
        val getter = mutableStateOf<Adder?>(null)
        val tapped = mutableListOf<Boolean>()
        compose.setContent { ClaimButton(getter.value) { tapped += it } }
        compose.onNodeWithText("i'll get this").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { getter.value = Adder("M", "maya") }
        compose.onNodeWithText("maya is getting this.").assertExists()
        compose.onNodeWithText("i'll get this instead").performClick()
        compose.runOnIdle { getter.value = Adder("Av", "you", isYou = true) }
        compose.onNodeWithText("you're getting this.").assertExists()
        compose.onNodeWithText("i can't get this").performClick()
        compose.runOnIdle { assertEquals(listOf(true, true, false), tapped) }
    }

    @Test fun whatIsNotAnItemCanBeSaidOnASmallScreenWithLargeText() {
        val picks = listOf(ChatPick("wine", listOf("line-1")), ChatPick("bread", listOf("line-2")))
        var refused = emptyList<ChatPick>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                Box(Modifier.width(320.dp)) { ChatPreviewContent(picks, onMake = {}, onRefuse = { refused = it }) }
            }
        }
        compose.onNodeWithText("> these aren't items").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(picks, refused)
        compose.onNode(isToggleable() and hasText("wine")).assertIsOn().performClick()
        compose.onNodeWithText("> unticked aren't items").performClick()
        assertEquals(picks.take(1), refused)
    }
}
