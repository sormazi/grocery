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
        assertTrue(policy.contains("You can turn off automatic store detection in the app, or remove location access in your phone's settings"))
        assertTrue(policy.contains("Finding a store"))
        assertTrue(policy.contains("rounded to about 100 meters"))
        assertTrue(policy.contains("kinds of store you need"))
        assertTrue(policy.contains("Your items are not sent"))
        assertTrue(policy.contains("even when the app is closed or not in use"))

        assertTrue(onboarding.contains("backgroundLocationExplanation()"))
        assertTrue(screen.contains("backgroundLocationExplanation()"))
        assertTrue(onboarding.contains("save or find stores. finding sends your rough location to a map service."))
        assertTrue(screen.contains("Wingding collects your location in the background, even when the app is closed or not in use, to tell you when a store nearby may sell something on your lists."))
        assertTrue(screen.contains("It sends your location, rounded to about 100 meters, and the kinds of store you need to our server. Your items are not sent."))
        assertTrue(backgroundLocationExplanation(false).startsWith("Wingding collects your location in the background, even when the app is closed or not in use, to alert you when you arrive at a store you saved or asked to be reminded about once"))
        assertTrue(backgroundLocationExplanation(false).endsWith("reminded about once."))
        assertTrue(backgroundLocationExplanation(true).contains("and, if you turn on nearby stores, when a store near you may sell something on your lists."))
    }

    @Test fun everyBackgroundLocationFeatureHasItsOwnDisclosure() {
        val screen = repoFile("Android/app/src/main/java/app/grocerylist/local/GroceryScreen.kt")
        val all = backgroundLocationExplanation(true)
        assertTrue("saved store alerts are disclosed", all.contains("store you saved"))
        assertTrue("one-time reminders are disclosed", all.contains("reminded about once"))
        assertTrue("automatic store detection is disclosed", all.contains("store near you") && screen.contains("store nearby"))
        assertFalse("no stores server does not name nearby stores", "nearby stores" in backgroundLocationExplanation(false))
    }
}
