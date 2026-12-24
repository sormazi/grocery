package app.grocerylist.local

import org.junit.Assert.*
import org.junit.Test

class DirectoryTest {
    @Test fun strictInvitations() {
        val id="9b996031-f933-4ec1-876d-292b5f373302"
        for (input in listOf(id,INVITE_URL+id,"grocerylist://join/$id","https://sormazi.github.io/grocery/join/$id"))
            assertEquals(id,inviteCode(input))
        for (input in listOf("https://other.example/join/$id","grocerylist://join/$id?x", "0-0-0-0-0"))
            assertNull(inviteCode(input))
    }
    @Test fun personalAndTemporaryStaySeparate() {
        val entries=summaries("""[{"id":"one","name":"party","temporary":true,"owner":"a"},
            {"id":"two","name":"party","temporary":false,"owner":"b"}]""")
        assertEquals(listOf(null,"one","two"),entries.map { it.id })
        assertEquals(listOf(false,true,false),entries.map { it.temporary })
    }
}
