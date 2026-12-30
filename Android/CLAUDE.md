# Android

Code: `app/src/main/java/app/grocerylist/local/`. Read `UX.md` before any screen.

- Follow one change end to end before editing sync: `GroceryActivity.kt` → `Household.kt` → `HouseApi.kt` → `grocery_v2` → `HouseLog.kt`.
- Each list has its own SQLite file: `memory.db` is personal, `private-*.db` are more lists on this phone, `shared-*.db` are caches of the server. Suggestions stay separate because of this.
- `Memory.queue` does database work and `Household.network` does requests. Both run one task at a time. Do not add a second network queue: two refreshes at once sign people out.
- `versionCode` never goes below 26, and rises for every build given to someone. Android refuses a lower one.
- Build settings (`SUPABASE_URL` and others in `app/build.gradle`) hide a feature when missing. A build without any must still work.
- A new network call needs a timeout, an offline answer, and plain wording in `friendlyMessage`.
- Robolectric hangs on a text field inside a dialog. Test the logic, and say that screen was not tested.
- Check screens at 320 dp wide with 1.5x text.
- Maven Central can answer 429. Use the mirror at `maven-central.storage-download.googleapis.com/maven2` from an init script, not in the repository.
