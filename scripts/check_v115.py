from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def source(path):
    return (ROOT / path).read_text()

def contains(path, *needles):
    text = source(path)
    for needle in needles:
        assert needle in text, f"{path}: missing {needle!r}"
    return text

migration = contains(
    "supabase/migrations/202606150001_shared_households.sql",
    "create table public.households",
    "create table public.household_members",
    "create table public.household_invites",
    "create table public.shared_list_items",
    "create table public.shared_inventory_items",
    "create table public.shared_purchases",
    "enable row level security",
    "security definer",
    "extensions.digest(v_token, 'sha256')",
    "extensions.gen_random_bytes(32)",
    "expires_at <= now()",
    "public.is_household_member(p_household_id)",
    "on conflict (household_id, trip_id, item_id) do nothing",
)
assert migration.count("alter table public.") >= 8

client = contains(
    "Android/app/src/main/java/app/grocerylist/local/Households.kt",
    '"/auth/v1/otp"',
    '"/auth/v1/verify"',
    '"AES/GCM/NoPadding"',
    '"AndroidKeyStore"',
    '"/realtime/v1/websocket',
    '"/functions/v1/delete-account"',
    '"sync_outbox"',
)
assert "google" not in client.lower().replace("google play", "")
purchase_merge = client[client.index("for (purchase in snapshot.purchases)"):]
assert "INSERT OR IGNORE INTO stock" not in purchase_merge
assert 'if (event == "postgres_changes") onChanged()' in client
assert "phx_reply" not in client
arrival_method = client[client.index("fun refreshArrivalList"):client.index("fun pushChanges")]
assert "saveList" not in arrival_method

activity = source("Android/app/src/main/java/app/grocerylist/local/GroceryActivity.kt")
assert 'val migrationConfirmed = cloud.migrationConfirmed(householdId)' in activity
assert 'if (migrationConfirmed) {' in activity
assert 'cloud.markMigrationConfirmed(current.id)' in activity
assert "observeSharedClock(snapshot, current.id" in activity
assert "!migrationConfirmed && local.id != cloud.id" in client
request_code = activity[activity.index("internal fun requestEmailCode"):activity.index("internal fun verifyEmailCode")]
assert "signedInEmail =" not in request_code

reminders_source = contains(
    "Android/app/src/main/java/app/grocerylist/local/Reminders.kt",
    "householdItems ?: data.items",
)
assert "refreshArrivalList" in reminders_source
arrival_check = reminders_source[reminders_source.index("private fun confirmArrival"):reminders_source.index("class RestoreReminders")]
assert ".addOnFailureListener" not in arrival_check

contains(
    "Android/app/src/main/java/app/grocerylist/local/Memory.kt",
    'SQLiteOpenHelper(context, "memory.db", null, 3)',
    'CREATE TABLE sync_outbox',
    'CREATE TABLE sync_clock',
    '"list_delete"',
    '"list_upsert"',
    'internal fun purchaseEntityId(tripId: String, itemId: String)',
    "COALESCE((SELECT s.name FROM stock s WHERE s.id=e.stock_id),e.name)",
)
contains(
    "Android/app/src/main/java/app/grocerylist/local/Inventory.kt",
    'queueCloudChange(context, "purchase", purchaseEntityId(trip.id, item.id)',
    'queueCloudChange(context, "purchase_delete", purchaseEntityId(trip.id, item.id)',
)
reminders = contains(
    "Android/app/src/main/java/app/grocerylist/local/Reminders.kt",
    '.setCircularRegion(store.lat, store.lon, 150f)',
    '.setLoiteringDelay(15_000)',
    '.setMaxUpdateAgeMillis(0)',
    '.setDurationMillis(3_500)',
    'fix.accuracy <= 15f',
    'distance <= 35f',
)
receiver = reminders[reminders.index('class ArrivalReceiver'):reminders.index('    @SuppressLint("MissingPermission")', reminders.index('class ArrivalReceiver'))]
assert 'reminders.notify(store, data.items)' not in receiver

android_sources = "\n".join(
    path.read_text(errors="replace")
    for path in (ROOT / "Android/app/src/main").rglob("*.kt")
)
assert "SUPABASE_SERVICE_ROLE_KEY" not in android_sources
assert "google_sign_in" not in android_sources.lower()

print("v1.15 static checks passed")
