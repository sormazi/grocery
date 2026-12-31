package app.grocerylist.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app's location words must say the same as the published privacy policy. */
class LocationPolicyTest {
    private fun repoFile(path: String): String {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, path) }.first(File::exists)
        return file.readText()
    }

    @Test fun disclosuresMatchThePrivacyPolicy() {
        val policy = repoFile("invites/policy.mjs")
        val onboarding = repoFile("Android/app/src/main/java/app/grocerylist/local/Onboarding.kt")
        val screen = repoFile("Android/app/src/main/java/app/grocerylist/local/GroceryScreen.kt")

        // The policy promises these, and the app's disclosures say the same.
        assertTrue(policy.contains("Location is optional."))
        assertTrue(policy.contains("Store reminders"))
        assertTrue(policy.contains("Noticing stores automatically"))
        assertTrue(policy.contains("You can turn off automatic store detection in the app, or remove location access in Android settings"))
        assertTrue(policy.contains("Finding a store"))
        assertTrue(policy.contains("rounded to about 100 meters"))
        assertTrue(policy.contains("kinds of store you need"))
        assertTrue(policy.contains("Your items are not sent"))
        assertTrue(policy.contains("even when the app is closed or not in use"))

        assertTrue(onboarding.contains("Grocery collects your location in the background, even when the app is closed or not in use, to alert you when you arrive at a saved store."))
        assertTrue(onboarding.contains("save or find stores. finding sends your rough location to a map service."))
        assertTrue(screen.contains("Grocery uses your location in the background, even when the app is closed or not in use, to alert you when you arrive at a saved store."))
        assertTrue(screen.contains("Grocery collects your location in the background, even when the app is closed or not in use, to tell you when a store nearby may sell something on your lists."))
        assertTrue(screen.contains("It sends your location, rounded to about 100 meters, and the kinds of store you need to our server. Your items are not sent."))
    }

    @Test fun everyBackgroundLocationFeatureHasItsOwnDisclosure() {
        val onboarding = repoFile("Android/app/src/main/java/app/grocerylist/local/Onboarding.kt")
        val screen = repoFile("Android/app/src/main/java/app/grocerylist/local/GroceryScreen.kt")
        assertTrue("saved store alerts are disclosed", onboarding.contains("saved store"))
        assertTrue("automatic store detection is disclosed", screen.contains("store nearby"))
    }
}
