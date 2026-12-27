package app.grocerylist.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLogicTest {
    @Test fun onboardingEntryPreservesPriorCompletion() {
        assertEquals(OnboardingEntry.Tour, onboardingEntry(walkthroughSeen = false, whatsNewSeen = false))
        assertEquals(OnboardingEntry.WhatsNew, onboardingEntry(walkthroughSeen = true, whatsNewSeen = false))
        assertEquals(OnboardingEntry.None, onboardingEntry(walkthroughSeen = true, whatsNewSeen = true))
        assertEquals(OnboardingEntry.Tour, onboardingEntry(walkthroughSeen = false, whatsNewSeen = true))
    }

    @Test fun onboardingNavigationAndCoverage() {
        assertEquals(TOUR_START, 0)
        assertEquals(1, tourNext(0, tourSteps.size))
        assertEquals(TOUR_CLOSED, tourNext(tourSteps.lastIndex, tourSteps.size))
        assertEquals(TOUR_CLOSED, tourBack(0))
        assertEquals(1, tourBack(2))
        assertEquals(9, tourSteps.size)
        assertEquals(
            listOf(
                "add an item", "check things off", "speak your list", "switch lists",
                "create a shared list", "invite and join", "home inventory",
                "predict restocks", "store reminders"
            ),
            tourSteps.map { it.title }
        )
        assertEquals(
            setOf(
                TARGET_ADD, TARGET_ITEM, TARGET_MIC, TARGET_LISTS,
                TARGET_KITCHEN, TARGET_LIST, TARGET_STORES
            ),
            tourSteps.map { it.target }.toSet()
        )
        assertTrue(tourSteps.last().permissionActions)
        assertTrue(tourSteps.filter { it.permissionActions }.size == 1)
        tourSteps.forEach { step ->
            assertTrue(step.body.isNotBlank())
            step.demo?.let { assertTrue(it.isNotBlank()) }
        }
    }

    @Test fun deniedPermissionsShowMissingAndSettingsRefreshState() {
        val denied = reminderStatusLines(alerts = false, precise = false, background = false)
        assertEquals(
            listOf(
                "notifications · missing",
                "precise location · missing",
                "background location · missing"
            ),
            denied
        )
        assertTrue(reminderStatusLines(alerts = true, precise = true, background = true).all { "enabled" in it })
        assertTrue(reminderStatusLines(alerts = true, precise = false, background = false)[1].contains("missing"))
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
        assertFalse(shouldOfferRetry(OTP_SENT_MESSAGE))
        assertTrue(shouldOfferRetry("connection unavailable · retry"))
        assertTrue(shouldOfferRetry("invite expired or already used"))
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
        assertEquals("you buy it about every 12 days. it has been 13.", rows[0].why)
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
