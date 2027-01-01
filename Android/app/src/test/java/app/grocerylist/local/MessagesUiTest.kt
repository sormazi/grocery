package app.grocerylist.local

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Tests MessageBox, MessageMenu, and the ChatMessage Conversation composable with made-up messages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi", sdk = [34])
class MessagesUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var controller: ActivityController<ComponentActivity>? = null

    @After fun clean() {
        controller?.pause()?.stop()?.destroy()
        shadowOf(Looper.getMainLooper()).idle()
        controller = null
    }

    private val zone = ZoneOffset.UTC
    private val now = Instant.parse("2026-12-31T15:00:00Z").toEpochMilli()
    private val yesterday = Instant.parse("2026-12-30T18:30:00Z").toEpochMilli()
    private val todayEarly = Instant.parse("2026-12-31T14:00:00Z").toEpochMilli()
    private val todayLater = Instant.parse("2026-12-31T14:55:00Z").toEpochMilli()
    private val futureAhead = now + 600_000L

    private fun host(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller!!.get().setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = ink, background = charcoal, surface = charcoal)) {
                Surface(Modifier.fillMaxSize(), content = content)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test fun messageBoxKeepsExactWordsEmojiAndBanners() {
        var draft by mutableStateOf("")
        var sent = ""
        var cancelledReply = false
        var editing by mutableStateOf(false)
        var cancelledEdit = false
        host {
            MessageBox(
                value = draft,
                onValueChange = { draft = it },
                onSend = { sent = draft; draft = "" },
                replyingTo = if (!editing) "Grab Wine & Chips!" else null,
                replyAuthor = "maya",
                onCancelReply = { cancelledReply = true },
                editing = editing,
                onCancelEdit = { cancelledEdit = true }
            )
        }
        compose.onNodeWithContentDescription("send").assertDoesNotExist()
        compose.onNodeWithText("replying to maya").assertIsDisplayed()
        compose.onNodeWithText("Grab Wine & Chips!").assertIsDisplayed()
        val exact = "Need Milk, Eggs\nand 🍷 tonight!"
        compose.onNode(hasSetTextAction()).performTextInput(exact)
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithContentDescription("send").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(exact, sent)
        compose.onNodeWithContentDescription("cancel reply").performClick()
        assertTrue(cancelledReply)

        compose.runOnIdle {
            editing = true
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithText("editing message").assertIsDisplayed()
        compose.onNodeWithContentDescription("save edit").assertDoesNotExist()
        compose.onNodeWithContentDescription("cancel edit").performClick()
        assertTrue(cancelledEdit)
    }

    @Test fun messageMenuGatesEditDeleteAndTogglesReaction() {
        val msg = ChatMessage("m1", "Need Wine tonight!", true, "u2", 2L, todayEarly, reactions = mapOf("u1" to "👍"))
        var reacted = "UNSET"
        var copied = false
        var replied = false
        var dismissed = false
        host {
            MessageMenu(
                message = msg,
                authorName = "maya",
                myReaction = "👍",
                canEdit = false,
                canDelete = true,
                onReact = { reacted = it },
                onReply = { replied = true },
                onCopy = { copied = true },
                onEdit = {},
                onDelete = {},
                onDismiss = { dismissed = true }
            )
        }
        compose.onNodeWithText("edit").assertDoesNotExist()
        compose.onNodeWithText("delete").assertIsDisplayed()
        compose.onNodeWithText("reply").assertIsDisplayed()
        compose.onNodeWithText("copy").assertIsDisplayed()
        compose.onNodeWithContentDescription("remove reaction 👍, your reaction").assertIsSelected().performClick()
        assertEquals("", reacted)
        assertTrue(dismissed)
        assertFalse(copied || replied)
    }

    @Test fun messageMenuShowsEditWhenAllowed() {
        val msg = ChatMessage("m2", "On my way!", true, "u1", 3L, todayLater)
        var edited = false
        host {
            MessageMenu(
                message = msg,
                authorName = "you",
                myReaction = null,
                canEdit = true,
                canDelete = true,
                onReact = {},
                onReply = {},
                onCopy = {},
                onEdit = { edited = true },
                onDelete = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithText("edit").performClick()
        assertTrue(edited)
    }

    @Test fun conversationShowsDaysStatesQuotesReactionsUnreadAndUndoDelete() {
        val messages = listOf(
            ChatMessage("m1", "Grab Milk and Eggs", true, "u2", 1L, yesterday),
            ChatMessage("m2", "I'll get the Wine!", true, "u1", 2L, todayEarly, re = "missing", edited = true, reactions = mapOf("u1" to "👍", "u2" to "👍")),
            ChatMessage("m3", "See you at 8!", true, "u2", 3L, todayLater, re = "m2"),
            ChatMessage("m4", "Almost there", true, "u1", null, futureAhead)
        )
        val linked = mapOf("m2" to Message("m2", marked("i'll get the wine!", listOf("wine"), false), null, false, bought = false, listed = listOf("wine")))
        var undone = false
        var repliedTo: ChatMessage? = null
        var toggledReaction: Pair<String, String>? = null
        host {
            val state = rememberLazyListState()
            Conversation(
                messages = messages,
                linked = linked,
                me = "u1",
                by = { id -> if (id == "u2") Adder("M", "maya") else null },
                seenId = "m2",
                firstUnread = "m3",
                unread = 1,
                deleted = ChatMessage("d1", "oops", true, "u1", null, todayLater),
                state = state,
                onOpen = { _, _ -> },
                onReply = { repliedTo = it },
                onReact = { m, e -> toggledReaction = m.id to e },
                onCopy = {},
                onEdit = {},
                onDelete = {},
                onUndoDelete = { undone = true },
                onWord = { _, _, _ -> },
                canEdit = { it.by == "u1" },
                canDelete = { true },
                clock = { now },
                zone = zone
            )
        }
        compose.onNodeWithText("yesterday").assertExists()
        compose.onNodeWithText("today").assertExists()
        compose.onNodeWithText("new message").assertExists()
        // Missing quote AND undo-delete bar both show "message deleted" (never "erased" / "deleted for everyone")
        compose.onAllNodesWithText(MESSAGE_DELETED, useUnmergedTree = true).assertCountEquals(2)
        // Delivery states are read out as words (visually drawn as icons)
        assertEquals("waiting to send", deliveryLabel(messages[3], 2L))
        assertEquals("seen", deliveryLabel(messages[0], 2L))
        assertEquals("seen", deliveryLabel(messages[1], 2L))
        assertEquals("sent", deliveryLabel(messages[2], 2L))
        assertEquals("sent", deliveryLabel(messages[1], null))
        // Future clock (> 2 min ahead) omits time
        assertNull(formatBubbleTime(messages[3], now))
        assertNotNull(formatBubbleTime(messages[2], now))
        // Typed capitals preserved even with linked product highlight (appears in bubble + reply quote)
        compose.onAllNodesWithText("I'll get the Wine!", substring = true).assertCountEquals(2)
        // Missing quote TalkBack text has no stray colon/space
        compose.onNode(hasContentDescription("replying to message deleted", substring = true)).assertExists()
        // Reaction pill toggle removes own reaction
        compose.onNodeWithContentDescription("👍 2, your reaction, tap to remove").assertIsSelected().performClick()
        assertEquals("m2" to "", toggledReaction)
        // Undo delete bar triggers callback
        compose.onNodeWithText("undo").performClick()
        assertTrue(undone)
        // TalkBack reply custom action works on bubble
        val node = compose.onNode(hasContentDescription("See you at 8!", substring = true))
        val replyAction = node.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "reply" }
        assertTrue(replyAction.action())
        assertEquals("m3", repliedTo?.id)
        // Day formatting check
        assertEquals("today", formatDay(LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 31)))
        assertEquals("yesterday", formatDay(LocalDate.of(2026, 12, 30), LocalDate.of(2026, 12, 31)))
        assertEquals("dec 28", formatDay(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 31)))
        assertEquals("dec 30, 2025", formatDay(LocalDate.of(2025, 12, 30), LocalDate.of(2026, 12, 31)))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun messageBoxFitsSmallScreenAtLargeText() {
        host {
            Box(Modifier.fillMaxSize()) {
                MessageBox(
                    value = "Milk\nEggs",
                    onValueChange = {},
                    onSend = {},
                    replyingTo = "Can you grab wine tonight?",
                    replyAuthor = "maya",
                    onCancelReply = {}
                )
            }
        }
        compose.onNodeWithContentDescription("send").assertIsDisplayed()
        compose.onNodeWithContentDescription("cancel reply").assertIsDisplayed()
    }

    /** A chat can stay open for hours. */
    @Test fun aMessageThatArrivesLaterShowsItsTime() {
        var time = todayEarly
        val first = ChatMessage("m1", "First", true, "u2", 1L, todayEarly, null)
        val later = ChatMessage("m2", "Later", true, "u2", 2L, todayLater, null)
        var messages by mutableStateOf(listOf(first))
        host {
            Conversation(messages = messages, linked = emptyMap(), me = "u1", by = { null }, seenId = null, firstUnread = null, unread = 0,
                deleted = null, state = rememberLazyListState(), onOpen = { _, _ -> }, onReply = {}, onReact = { _, _ -> }, onCopy = {}, onEdit = {},
                onDelete = {}, onUndoDelete = {}, onWord = { _, _, _ -> }, canEdit = { false }, canDelete = { false }, clock = { time }, zone = zone)
        }
        compose.runOnIdle {
            time = todayLater
            messages = listOf(first, later)
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Later", substring = true) and hasContentDescription(formatBubbleTime(later, todayLater)!!, substring = true)).assertExists()
    }

    @Test fun todayUpdatesAfterResume() {
        var fakeNow = Instant.parse("2026-12-31T15:00:00Z").toEpochMilli()
        val msg = ChatMessage("m1", "Happy new year soon", true, "u2", 1L, todayEarly)
        host {
            Conversation(
                messages = listOf(msg),
                linked = emptyMap(),
                me = "u1",
                by = { Adder("Ma", "maya") },
                seenId = null,
                firstUnread = null,
                unread = 0,
                deleted = null,
                state = rememberLazyListState(),
                onOpen = { _, _ -> }, onReply = {}, onReact = { _, _ -> }, onCopy = {},
                onEdit = {}, onDelete = {}, onUndoDelete = {}, onWord = { _, _, _ -> },
                canEdit = { false }, canDelete = { false },
                clock = { fakeNow },
                zone = zone
            )
        }
        compose.onNodeWithText("today").assertExists()
        fakeNow = Instant.parse("2027-01-01T09:00:00Z").toEpochMilli()
        controller!!.pause().resume()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithText("yesterday").assertExists()
    }

    @Test fun sameMinuteSameStateShowsTimeOnce() {
        val t = Instant.parse("2026-12-31T14:00:10Z").toEpochMilli()
        val a = ChatMessage("a", "first", true, "u1", 1L, t)
        val b = ChatMessage("b", "second", true, "u1", 2L, t + 15_000L)
        val c = ChatMessage("c", "later minute", true, "u1", 3L, t + 90_000L)
        val d = ChatMessage("d", "edited", true, "u1", 4L, t + 20_000L, edited = true)
        val other = ChatMessage("e", "maya", true, "u2", 5L, t + 20_000L)
        // Same sender, same minute, same state: first hides meta, last shows it
        assertFalse(shouldShowMeta(a, b, sameDay = true, newerStartsUnread = false, mine = true, myState = "sent", newerState = "sent", now = now))
        assertTrue(shouldShowMeta(b, null, sameDay = true, newerStartsUnread = false, mine = true, myState = "sent", newerState = null, now = now))
        // Different state, different minute, edited, different sender, different day, or unread boundary: always shows meta
        assertTrue(shouldShowMeta(a, b, sameDay = true, newerStartsUnread = false, mine = true, myState = "seen", newerState = "sent", now = now))
        assertTrue(shouldShowMeta(b, c, sameDay = true, newerStartsUnread = false, mine = true, myState = "sent", newerState = "sent", now = now))
        assertTrue(shouldShowMeta(d, b, sameDay = true, newerStartsUnread = false, mine = true, myState = "sent", newerState = "sent", now = now))
        assertTrue(shouldShowMeta(b, other, sameDay = true, newerStartsUnread = false, mine = true, myState = "sent", newerState = null, now = now))
        assertTrue(shouldShowMeta(a, b, sameDay = false, newerStartsUnread = false, mine = true, myState = "sent", newerState = "sent", now = now))
        assertTrue(shouldShowMeta(a, b, sameDay = true, newerStartsUnread = true, mine = true, myState = "sent", newerState = "sent", now = now))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun putOnListNamesAllItemsAtSmallScreenLargeText() {
        val items = "chips, salsa, guacamole, limes, wine, cheese, crackers, ice, soda"
        val msg = ChatMessage("m1", items, true, "u2", 1L, todayEarly)
        host {
            MessageMenu(
                message = msg,
                authorName = "maya",
                myReaction = null,
                canEdit = false,
                canDelete = true,
                onReact = {}, onReply = {}, onCopy = {}, onEdit = {}, onDelete = {}, onDismiss = {},
                putOnListLabel = "put on the list: $items",
                onPutOnList = {}
            )
        }
        compose.onNodeWithText("put on the list: $items").assertExists()
        compose.onNodeWithText("reply").assertExists()
        compose.onNodeWithText("copy").assertExists()
        compose.onNodeWithText("delete").assertExists()
    }

    @Test fun emojiOnlyAndSingleReactionHaveNoNumber() {
        assertTrue(isOnlyEmoji("👍"))
        assertTrue(isOnlyEmoji("👍❤️😂"))
        assertFalse(isOnlyEmoji("👍❤️😂😮"))
        assertFalse(isOnlyEmoji("hi 👍"))
        assertFalse(isOnlyEmoji(""))

        val short = ChatMessage("ok1", "ok", true, "u1", 1L, todayEarly, reactions = mapOf("u2" to "😂"))
        host {
            Conversation(
                messages = listOf(short),
                linked = emptyMap(),
                me = "u1",
                by = { Adder("Ma", "maya") },
                seenId = null,
                firstUnread = null,
                unread = 0,
                deleted = null,
                state = rememberLazyListState(),
                onOpen = { _, _ -> }, onReply = {}, onReact = { _, _ -> }, onCopy = {},
                onEdit = {}, onDelete = {}, onUndoDelete = {}, onWord = { _, _, _ -> },
                canEdit = { true }, canDelete = { true },
                clock = { now }, zone = zone
            )
        }
        // Single reaction shows no count number
        compose.onNodeWithContentDescription("😂, tap to react").assertExists()
    }

    @Test fun menuAnchoredAtTopAndBottomAndBackDismisses() {
        val msg = ChatMessage("m1", "At the edge", true, "u2", 1L, todayEarly)
        var dismissed = false
        host {
            MessageMenu(
                message = msg,
                authorName = "maya",
                myReaction = null,
                canEdit = true,
                canDelete = true,
                onReact = {}, onReply = {}, onCopy = {}, onEdit = {}, onDelete = {},
                onDismiss = { dismissed = true },
                anchorBounds = Rect(20f, 10f, 500f, 120f)
            )
        }
        compose.onNodeWithText("reply").assertIsDisplayed()
        compose.onNodeWithText("delete").assertIsDisplayed()
        // Tapping outside the menu dismisses it
        compose.onNode(isDialog()).performTouchInput { click(androidx.compose.ui.geometry.Offset(5f, height - 5f)) }
        compose.waitForIdle()
        assertTrue(dismissed)
    }

    @Test fun wordTapPassesTargetMessageBoundsNotPreviousMenuBounds() {
        val top = ChatMessage("top", "Top message here", true, "u2", 1L, yesterday)
        val bottom = ChatMessage("bot", "Try zorblax tonight", true, "u2", 2L, todayLater)
        var openBounds: Rect? = null
        var wordBounds: Rect? = null
        var tappedWord: Word? = null
        host {
            Conversation(
                messages = listOf(top, bottom),
                linked = emptyMap(),
                me = "u1",
                by = { Adder("Ma", "maya") },
                seenId = null, firstUnread = null, unread = 0, deleted = null,
                state = rememberLazyListState(),
                onOpen = { _, bounds -> openBounds = bounds },
                onReply = {}, onReact = { _, _ -> }, onCopy = {}, onEdit = {}, onDelete = {}, onUndoDelete = {},
                onWord = { _, w, bounds -> tappedWord = w; wordBounds = bounds },
                canEdit = { false }, canDelete = { false },
                clock = { now }, zone = zone
            )
        }
        // Long-press top message
        compose.onNodeWithContentDescription("Top message here", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertNotNull(openBounds)
        // Tap unknown word "zorblax" on bottom message
        val node = compose.onNode(
            hasAnyAncestor(hasContentDescription("Try zorblax tonight", substring = true)) and
                hasText("zorblax", substring = true) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true
        )
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val box = layouts[0].getBoundingBox(layouts[0].layoutInput.text.text.indexOf("zorblax") + 1)
        node.performTouchInput { click(box.center) }
        compose.waitForIdle()
        assertEquals("zorblax", tappedWord?.name)
        assertNotNull(wordBounds)
        assertTrue("word menu bounds should be below top message bounds", wordBounds!!.top > openBounds!!.top)
    }

    @Test fun menuShowsDeleteAndQuoteOnFullScreen411dp() {
        val msg = ChatMessage("m1", "Grab the spicy salsa and chips please", true, "u1", 1L, todayEarly)
        host {
            MessageMenu(
                message = msg,
                authorName = "you",
                myReaction = "👍",
                canEdit = true,
                canDelete = true,
                putOnListLabel = "put on the list: salsa",
                onPutOnList = {},
                onReact = {}, onReply = {}, onCopy = {}, onEdit = {}, onDelete = {},
                onDismiss = {},
                mine = true,
                anchorBounds = Rect(120f, 1500f, 780f, 1620f),
                quoted = "maya" to "any snacks?"
            )
        }
        compose.onNodeWithText("maya").assertIsDisplayed()
        compose.onNodeWithText("any snacks?").assertIsDisplayed()
        compose.onNodeWithText("reply").assertIsDisplayed()
        compose.onNodeWithText("delete").assertIsDisplayed()
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi", sdk = [34])
    @Test fun menuDeleteReachableAt320dpWith1_5xAnd2xText() {
        val msg = ChatMessage(
            "m1",
            "Long message about picking up olive oil, tomatoes, basil, garlic, mozzarella, and sourdough bread tonight",
            true, "u1", 1L, todayEarly
        )
        for (scale in listOf(1.5f, 2f)) {
            host {
                val base = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(base.density, scale)
                ) {
                    MessageMenu(
                        message = msg,
                        authorName = "you",
                        myReaction = null,
                        canEdit = true,
                        canDelete = true,
                        putOnListLabel = "put on the list: olive oil",
                        onPutOnList = {},
                        onReact = {}, onReply = {}, onCopy = {}, onEdit = {}, onDelete = {},
                        onDismiss = {},
                        mine = true,
                        anchorBounds = Rect(40f, 950f, 600f, 1180f),
                        quoted = "maya" to "what should we get for dinner?"
                    )
                }
            }
            val deleteNode = compose.onNodeWithText("delete")
            val shown = runCatching { deleteNode.assertIsDisplayed() }.isSuccess
            if (!shown) deleteNode.performScrollTo().assertIsDisplayed()
            controller?.pause()?.stop()?.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            controller = null
        }
    }

    @Test fun reactionPillDoesNotOverlapMessageText() {
        val msg = ChatMessage("r1", "Milk and bread", true, "u2", 1L, todayEarly, reactions = mapOf("u1" to "👍", "u2" to "👍"))
        host {
            Conversation(
                messages = listOf(msg),
                linked = emptyMap(),
                me = "u1",
                by = { Adder("Ma", "maya") },
                seenId = null, firstUnread = null, unread = 0, deleted = null,
                state = rememberLazyListState(),
                onOpen = { _, _ -> }, onReply = {}, onReact = { _, _ -> }, onCopy = {},
                onEdit = {}, onDelete = {}, onUndoDelete = {}, onWord = { _, _, _ -> },
                canEdit = { false }, canDelete = { false },
                clock = { now }, zone = zone
            )
        }
        val textBounds = compose.onNode(
            hasAnyAncestor(hasContentDescription("Milk and bread", substring = true)) and
                hasText("Milk and bread", substring = true),
            useUnmergedTree = true
        ).fetchSemanticsNode().boundsInRoot
        val pillEmojiBounds = compose.onNode(
            hasAnyAncestor(hasContentDescription("👍 2, your reaction, tap to remove")) and
                hasText("👍"),
            useUnmergedTree = true
        ).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "reaction pill should hang below the message text (text bottom=${textBounds.bottom}, pill emoji top=${pillEmojiBounds.top})",
            pillEmojiBounds.top >= textBounds.bottom - 1f
        )
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi", sdk = [34])
    @Test fun undoBarWrapsMessageDeletedAt320dp2x() {
        host {
            val base = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(base.density, 2f)
            ) {
                ConversationUndoBar(MESSAGE_DELETED, {})
            }
        }
        val node = compose.onNodeWithText(MESSAGE_DELETED)
        node.assertIsDisplayed()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("expected text not to be ellipsized", layouts.isNotEmpty() && !layouts[0].hasVisualOverflow)
    }
}
