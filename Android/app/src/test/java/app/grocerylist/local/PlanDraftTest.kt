package app.grocerylist.local

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class PlanDraftTest {
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val device = { pair.private to "attestation" }
    private val address = "https://voice.example/draft"

    private class Sent(val url: String, val headers: Map<String, String>, val body: ByteArray)
    private fun call(answer: Pair<Int, ByteArray>, sent: MutableList<Sent> = mutableListOf()) =
        DraftCall { url, headers, body -> sent += Sent(url, headers, body); answer }

    @Test fun theAddress() {
        assertEquals("https://voice.example/draft", draftAddress("https://voice.example/infer"))
        assertEquals("https://voice.example:8443/draft", draftAddress("https://voice.example:8443/infer"))
        assertNull(draftAddress(""))
        assertNull(draftAddress("https://voice.example/other"))
    }

    @Test fun theBodyIsOnlyMealAndPeople() {
        val body = draftBody("tacos", 5)
        assertArrayEquals("""{"meal":"tacos","people":5}""".toByteArray(), body)
        val json = JSONObject(String(body))
        assertEquals(setOf("meal", "people"), json.keys().asSequence().toSet())
    }

    @Test fun theSignatureCoversWhatTheWorkerChecks() {
        // relay/worker.mjs verifies sha256 over x-time + "\n/draft\n" + the body bytes.
        val body = draftBody("tacos", 5)
        val payload = signedPayload("1767225600000", body)
        assertArrayEquals("1767225600000\n/draft\n".toByteArray() + body, payload)
        val sent = mutableListOf<Sent>()
        PlanDraft.draft("tacos", 5, address, call(200 to """{"items":["limes"]}""".toByteArray(), sent), device)
        val request = sent.single()
        val time = request.headers.getValue("X-Time")
        assertTrue(time.matches(Regex("\\d{13}")))
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(pair.public)
            update(signedPayload(time, request.body))
        }
        assertTrue(signature.verify(Base64.getDecoder().decode(request.headers.getValue("X-Signature"))))
        assertEquals("attestation", request.headers["X-Attestation"])
        assertEquals("application/json", request.headers["Content-Type"])
        assertArrayEquals(draftBody("tacos", 5), request.body)
    }

    @Test fun draftsAndFailures() {
        val sent = mutableListOf<Sent>()
        val messy = JSONObject().put("items", JSONArray(listOf("  Tacos ", "Limes", "limes", "x".repeat(50), "see://x", "www.foo", "a\nb")))
        val items = PlanDraft.draft("tacos", 5, address, call(200 to messy.toString().toByteArray(), sent), device)
        assertEquals(listOf("tacos", "limes"), items)
        assertEquals(1, sent.size)
        // Every failure and an empty list is "no draft", and there is never a second try.
        listOf(400, 401, 403, 404, 409, 429, 500, 502).forEach { code ->
            val tries = mutableListOf<Sent>()
            assertNull("$code", PlanDraft.draft("tacos", 5, address, call(code to ByteArray(0), tries), device))
            assertEquals(1, tries.size)
        }
        assertNull(PlanDraft.draft("tacos", 5, address, DraftCall { _, _, _ -> throw java.io.IOException("offline") }, device))
        assertNull(PlanDraft.draft("tacos", 5, address, call(200 to "not json".toByteArray()), device))
        assertNull(PlanDraft.draft("tacos", 5, address, call(200 to """{"items":"tacos"}""".toByteArray()), device))
        assertNull(PlanDraft.draft("tacos", 5, address, call(200 to """{"items":[]}""".toByteArray()), device))
        val junk = JSONObject().put("items", JSONArray(listOf("see://x", "www.a", "x".repeat(41))))
        assertNull(PlanDraft.draft("tacos", 5, address, call(200 to junk.toString().toByteArray()), device))
        // No address in the build means no draft, and nothing is sent.
        val quiet = mutableListOf<Sent>()
        assertNull(PlanDraft.draft("tacos", 5, null, call(200 to ByteArray(0), quiet), device))
        assertTrue(quiet.isEmpty())
        // The meal is trimmed before it is checked, signed and sent.
        val trimmed = mutableListOf<Sent>()
        PlanDraft.draft("  tacos ", 5, address, call(200 to """{"items":["limes"]}""".toByteArray(), trimmed), device)
        assertArrayEquals(draftBody("tacos", 5), trimmed.single().body)
        val longest = mutableListOf<Sent>()
        PlanDraft.draft(" ${"x".repeat(60)} ", 5, address, call(200 to ByteArray(0), longest), device)
        assertArrayEquals(draftBody("x".repeat(60), 5), longest.single().body)
        val blank = mutableListOf<Sent>()
        assertNull(PlanDraft.draft("   ", 5, address, call(200 to ByteArray(0), blank), device))
        assertTrue(blank.isEmpty())
        // Input the server would refuse is never sent.
        listOf("" to 5, "x".repeat(61) to 5, "tacos\nsunday" to 5, "tacos" to 0, "tacos" to 51).forEach { (meal, people) ->
            val tries = mutableListOf<Sent>()
            assertNull(PlanDraft.draft(meal, people, address, call(200 to ByteArray(0), tries), device))
            assertTrue(tries.isEmpty())
        }
    }

    @Test fun cleansLikeTheServer() {
        fun clean(vararg items: Any?) = cleanDraft(JSONArray(items.toList()))
        assertEquals(listOf("6 limes", "2 bags ice"), clean("  6 Limes ", "2 Bags Ice"))
        assertEquals(listOf("a"), clean("a", "A", " a "))
        assertEquals(20, clean(*(1..25).map { "item$it" }.toTypedArray()).size)
        // Dropped: empty, over 40, repeated, control characters, line breaks, links.
        assertEquals(emptyList<String>(), clean("", "   ", "x".repeat(41), "a\u0001b", "a\u2028b", "a\u2029b", "x://y", "www.z", 5, null))
    }
}
