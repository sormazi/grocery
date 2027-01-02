package app.grocerylist.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLogicTest {
    @Test fun permissionsAreAskedOnceAndLocationAllTheTimeLast() {
        fun step(reached: Setup, missing: Boolean, precise: Boolean, background: Boolean = false) = setupStep(reached, missing, precise, background)
        assertEquals(Setup.Ask, step(Setup.Ask, missing = true, precise = false))
        assertEquals(Setup.Ask, step(Setup.Ask, missing = true, precise = true))
        assertEquals(Setup.Background, step(Setup.Ask, missing = false, precise = true))
        assertEquals(Setup.Done, step(Setup.Ask, missing = false, precise = true, background = true))
        // Turned down: Android has nothing more to offer, and it isn't asked again.
        assertEquals(Setup.Done, step(Setup.Background, missing = true, precise = false))
        assertEquals(Setup.Background, step(Setup.Background, missing = true, precise = true))
        assertEquals(Setup.Done, step(Setup.Done, missing = true, precise = true))
    }

    @Test fun anUpdateTeachesOnlyWhatIsNewOrChanged() {
        val all = Lesson.entries.map(Lesson::key).toSet()
        assertEquals(Lesson.entries.toList(), lessonsDue(emptySet()))
        assertEquals(emptyList<Lesson>(), lessonsDue(all))
        assertEquals(listOf(Lesson.Stores), lessonsDue(all - Lesson.Stores.key))
        assertEquals(listOf(Lesson.Speak), lessonsDue(all - Lesson.Speak.key + "speak: how it used to work."))
    }

    @Test fun tourNavigation() {
        assertEquals(1, tourNext(0, 3))
        assertEquals(TOUR_CLOSED, tourNext(2, 3))
        assertEquals(TOUR_CLOSED, tourNext(0, 1))
        assertEquals(TOUR_CLOSED, tourBack(0))
        assertEquals(1, tourBack(2))
        // One short sentence each, so nobody has to stop and read.
        Lesson.entries.forEach { assertTrue(it.title, it.body.isNotBlank() && it.body.length <= 70) }
        assertEquals(Lesson.entries.size, Lesson.entries.map(Lesson::key).toSet().size)
    }

    @Test fun codesOfEveryLengthFitAndAreSentByThemselvesOnlyWhenWhole() {
        assertEquals("123456", cleanCode(" 123 456\n"))
        assertEquals("12345678", cleanCode("1234 5678"))
        assertEquals("https://x.supabase.co/auth/v1/verify?token=a", cleanCode("https://x.supabase.co/auth/v1/verify?token=a "))
        // A typed six could be the start of an eight, a pasted six is whole.
        assertFalse(codeComplete("123456", "12345"))
        assertTrue(codeComplete("123456", ""))
        assertTrue(codeComplete("12345678", "1234567"))
        assertTrue(codeComplete("12345678", ""))
        assertFalse(codeComplete("1234", ""))
    }

    @Test fun listLabelsAlwaysDistinguishPersonalAndShared() {
        assertEquals("personal list", listDisplayName(ListSummary(null, "personal", false, null)))
        assertEquals(
            "shared · camping",
            listDisplayName(ListSummary("id-1", "camping", false, "owner"))
        )
        assertTrue(
            listDisplayName(ListSummary("id-2", "beach trip", true, "owner")).contains("temporary")
        )
        assertEquals("4 open", listOpenCountText(ListSummary(null, "personal", false, null, 4), true, 4))
        assertEquals("– open", listOpenCountText(ListSummary("id-1", "camping", false, "owner", null), false, 2))
        assertEquals("2 open", listOpenCountText(ListSummary("id-1", "camping", false, "owner", null), true, 2))
    }

    @Test fun listNameValidationTrimsAndBoundsLength() {
        assertNull(validateListName("  beach trip  "))
        assertNull(validateListName("x".repeat(48)))
        assertEquals("use 1–48 characters", validateListName("   "))
        assertEquals("use 1–48 characters", validateListName("x".repeat(49)))
        assertEquals("use 1–48 characters", validateListName("bad\nname"))
    }

    @Test fun invitationLinksAndCodesAreStrict() {
        val id = "9b996031-f933-4ec1-876d-292b5f373302"
        for (input in listOf(
            id,
            "grocerylist://join/$id",
            INVITE_URL + id,
            "https://grocery-invite.grocery-pilot-7c61985.workers.dev/grocery/join/$id",
            "https://sormazi.github.io/grocery/join/$id",
            "  ${id.uppercase()}  "
        )) {
            assertEquals(id, parseInviteInput(input))
        }
        for (input in listOf(
            "",
            "https://other.example/join/$id",
            "grocerylist://join/$id?x=1",
            "not-a-code",
            "join/$id"
        )) {
            assertNull(parseInviteInput(input))
        }
    }

    @Test fun aSharedInviteSaysWhichListAndCanBePastedWhole() {
        val id = "9b996031-f933-4ec1-876d-292b5f373302"
        assertEquals("add to our list \"friday party\". no app needed:\n$INVITE_URL$id", inviteText(id, "friday party", true))
        assertFalse("a link from an older server can't add", "add" in inviteText(id, "home", false).substringBefore("\n"))
        for (after in listOf("", " see you there", "\nthanks")) assertEquals(id, parseInviteInput(inviteText(id, "home", true) + after))
        assertEquals("pasted into one line", id, parseInviteInput(inviteText(id, "home", true).replace("\n", "")))
        val old = "https://grocery-invite.grocery-pilot-7c61985.workers.dev/grocery/join/"
        assertEquals("a message from an older version", id, parseInviteInput("add to our list \"home\". no app needed:\n$old$id see you"))
        assertNull(parseInviteInput("see ${INVITE_URL}nothing"))
        assertEquals("this list is full. it has 50 members.", friendlyMessage("list full"))
    }

    @Test fun emailValidationAndFriendlyMessages() {
        assertTrue(emailLooksValid("person@example.com"))
        assertTrue(emailLooksValid(" person+list@example.co.uk "))
        assertFalse(emailLooksValid(""))
        assertFalse(emailLooksValid("person"))
        assertFalse(emailLooksValid("person@"))
        assertFalse(emailLooksValid("@example.com"))
        assertEquals(
            "check your email for a sign-in code.",
            friendlyMessage(OTP_SENT_MESSAGE)
        )
        assertEquals("wrong or expired code. try again or resend.", friendlyMessage("invalid or expired sign-in link or code"))
    }

    @Test fun renamedPersonalListShowsItsNewNameEverywhere() {
        assertEquals("pantry", listDisplayName(ListSummary(null, "pantry", false, null)))
        assertEquals(listOf("pantry"), summaries("[]", "pantry").map { it.name })
        assertEquals("personal", summaries("[]").single().name)
    }

    @Test fun lastChangeReadsNaturally() {
        val now = 1_000_000_000_000L
        val minute = 60_000L
        assertEquals("no changes yet", ago(null, now))
        assertEquals("last change just now", ago(now + minute, now))
        assertEquals("last change 5 min ago", ago(now - 5 * minute, now))
        assertEquals("last change 1 hour ago", ago(now - 60 * minute, now))
        assertEquals("last change 47 hours ago", ago(now - 47 * 60 * minute, now))
        assertEquals("last change 2 days ago", ago(now - 48 * 60 * minute, now))
    }

    @Test fun restockCardSkipsListedItemsAndNeverRepeatsOne() {
        val stock = listOf(
            Stock("a", "tea", "kitchen", "low"), Stock("b", "chilli crisp", "kitchen", "out"),
            Stock("c", "milk", "kitchen", "have"), Stock("d", "soap", "bathroom", "out")
        )
        val nudges = listOf(Nudge("coffee", 12, .8, 13), Nudge("tea", 9, .7, 9), Nudge("milk", 7, .7, 8))
        val rows = lowItems(nudges, stock, listOf(Item("Milk"), Item("soap")))
        assertEquals(listOf("coffee", "chilli crisp", "tea"), rows.map { it.name })
        assertEquals("usually every 12 days. it has been 13.", rows[0].why)
        assertNull(rows[2].nudge)
        assertTrue(lowItems(emptyList(), emptyList(), emptyList()).isEmpty())
    }

    @Test fun rhythmBarOnlyMarksDaysPastTheUsualGap() {
        assertEquals(RHYTHM_CELLS, usualCells(12, 12))
        assertEquals(RHYTHM_CELLS - 1, usualCells(12, 13))
        assertEquals(6, usualCells(7, 14))
    }

    @Test fun presenceCountsPhonesNotJustPeople() {
        fun people(vararg refs: Pair<String, String>) = org.json.JSONObject().apply {
            refs.groupBy({ it.first }, { it.second }).forEach { (user, list) ->
                put(user, org.json.JSONObject().put("metas", org.json.JSONArray(list.map { org.json.JSONObject().put("phx_ref", it) })))
            }
        }
        val presence = Presence()
        presence.receive("presence_state", people("sam" to "1", "leo" to "2", "leo" to "3"))
        assertEquals(setOf("sam", "leo"), presence.users)
        presence.receive("presence_diff", org.json.JSONObject().put("leaves", people("leo" to "2")))
        assertEquals(setOf("sam", "leo"), presence.users)
        presence.receive("presence_diff", org.json.JSONObject().put("joins", people("priya" to "4")).put("leaves", people("leo" to "3")))
        assertEquals(setOf("sam", "priya"), presence.users)
        presence.receive("presence_state", people("sam" to "9"))
        assertEquals(setOf("sam"), presence.users)
    }
}
