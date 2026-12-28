# Grocery

Before designing or revising any UI, read UX.md in the repo root and apply it. When you finish a screen, name which rules drove the layout. After building a screen, audit it against UX.md rule by rule, list violations with file/line, and fix them.

When you add, change or remove a feature in the Android app, update its step in `Lesson` (Android/app/src/main/java/app/grocerylist/local/Onboarding.kt) in the same change, then run `./gradlew checkTour` in Android/. A step with new wording is shown once to everyone who updates, so don't reword one for no reason. Release builds run the same check. No debugging tools on screens people see.
