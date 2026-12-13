# Grocery

A no-nonsense grocery checklist that pings you whenever you arrive at the store.

## First run
Tap a checkbox to mark an item done, tap its name to edit, or tap × to delete. Undo add removes the last batch. The list and saved stores stay on the device.
The first-run tour highlights controls on the real shopping list. Choose **skip** to start shopping, or **how to use** to replay it. After the tour, review notifications, precise location, and background location one at a time. **Next** lets you continue without granting a permission. The setup shows updated permission status when you return from Settings and ends with **Test arrival alert**. The Stores panel also shows permission status. Android’s built-in voice provider handles its own microphone permission.

## Voice setup
Recommended: Use WisprFlow, if the device supports it.
On Android, the mic uses your phone’s speech recognizer. Say “milk, next, eggs” when you need an explicit separator. The phone’s speech provider may use its own network service.

On iOS, with the relay configured, tap **mic**, say your groceries, then tap **stop**. A clip is capped at 20 seconds. The relay sends the audio and a grocery-list prompt to OpenAI `gpt-transcribe`. Grocery never sends the saved list or store locations through the relay. Try “next” between items if the transcription misses a pause. Typing and store reminders remain available offline.

## Save stores at current location

At a store, open **Stores**, name it, and tap **Save current location**. Under **Location settings → Permissions → Location**, choose **Allow all the time** and **Use precise location**. Enable **Store arrivals** in **Notification settings**. To allow reminders through Priority Do Not Disturb, use **Priority DND settings** to grant Grocery notification policy access. The active DND mode and channel settings control delivery.

On Android, **find a store** searches nearby on demand. Use a city or ZIP if needed. The lookup sends an approximate search center to the Photon geocoding service, which uses OpenStreetMap data. Grocery matches items to store categories locally, so the results are estimates. Select a result and tap **save store** to add it to your saved stores. Tap **remind once** to get your current unchecked list on arrival. The reminder clears on arrival or cancellation.

New Android installs use the alarm-volume store arrival channel with three pings and two vibration pulses. Upgrades keep the existing channel and its system settings. Use **Test arrival alert** in Stores to check delivery.

## Save stores in advance

Open **Stores**, enter a name and full street address (include the city), tap **Find address**, and select the matching result. On Android, tap **Save store** to confirm. On iPhone, tapping the result saves it. Repeat for each branch. You can also paste a decimal coordinate pair such as `37.54, -77.43` from Maps. Address lookup uses your device's geocoding service and may require internet access. Coordinate entry works offline. Grant background location and notification permissions once so saved stores can trigger alerts.

## Android

Requires Android 10+ with Google Play services for geofencing. Install Grocery.apk by opening it on the phone and allowing installs from that source if prompted. Alternatively run `adb install -r Grocery.apk`.

## iPhone

1. Install full Xcode with iOS platform support and open `iOS/Grocery.xcodeproj`. The app targets iOS 17+.
2. Sign in under **Xcode → Settings → Accounts**. In the Grocery target's **Signing & Capabilities**, enable automatic signing and select your **Personal Team**. If the bundle ID is taken, replace it with a unique one.
3. Connect and trust your iPhone, enable **Developer Mode** if prompted, select it as the run destination, and press **Run**. Reinstall from Xcode when the free signing profile expires after seven days. Keep the bundle ID the same to preserve the existing app data.
4. To save a store you are currently visiting, open **Stores**, name it, and tap **Save current location**. Tap **Enable reminders**, allow notifications, and choose **Always** and **Precise Location** in Grocery's settings.

Grocery uses Time Sensitive delivery when iOS enables it. With a signing team that supports it, add **Time Sensitive Notifications** under **Signing & Capabilities** and allow Time Sensitive alerts in your chosen Focus. The project leaves that capability off for free Personal Team signing. For a Personal Team build, add Grocery to **Settings → Focus → [your Focus] → Apps → Allow Notifications From**.

Reminders use a 150-meter radius around the saved location. When saving your current location, leave the area and then return to test. Set an unchecked item first. Arrival alerts can be delayed, and your lock-screen preview settings control whether item names are shown. Tap the notice to open the list.

### Android household memory

In **Stores → household memory**, enable local history. Tap the name of a checked item and choose **confirm purchase** once per shopping cycle. Checking an item alone records a check. Four confirmed dates provide three intervals. Grocery suggests up to three overdue items using the median gap, ignores intervals under a day, and hides dismissed or undone suggestions for seven days. Disable to pause recording or choose **erase history** twice to disable and clear it. The SQLite events table stores item ID, normalized name, previous name on edits, action, input source and UTC epoch milliseconds. Formatted imports include Wispr and pasted lists.

### Android contextual mic pilot

The default build uses Android dictation. For the single-device Gemini pilot use Node 22+ and a private HTTPS deployment. Use a trusted TLS reverse proxy to forward only POST /infer to 127.0.0.1:8788. Disable request body logging and disk buffering. Limit request sizes to 640044 bytes and rate-limit requests.

1. Build Android with Gradle property `-PgroceryVoiceUrl=https://your-host.example/infer`. Only the endpoint is compiled in.
2. Install and record a brief non-sensitive test clip with mic, then stop. Read the device public key using `adb logcat -d -s GroceryEnrollment:I`. The initial unenrolled request falls back to phone dictation. Re-enroll after clearing data or reinstalling.
3. On the server set GEMINI_API_KEY and GROCERY_DEVICE_PUBLIC_KEY (base64 from that device) through your secret manager. Run `node relay/infer.mjs`. The server verifies signed clips and timestamps. Use one process for replay protection.
4. Tap mic, speak and tap stop within 20 seconds. This sends the clip to the relay and Gemini for one inference. Grocery and the relay hold audio in memory only. Provider processing follows the provider's terms. The server logs counts, estimated USD and upstream latency when available. The phone handles ambiguous items under review. If the service fails, repeat the request in Android dictation.

### Cloudflare voice deployment

From relay/, deploy wrangler.jsonc with Wrangler 4. Store GEMINI_API_KEY and GROCERY_DEVICE_PUBLIC_KEY as Worker secrets. The Worker rejects requests until both are present. Set the Android build property groceryVoiceUrl to the deployed HTTPS URL followed by /infer. The first unauthorized mic attempt offers **copy public key**. Register that public key with **wrangler secret put GROCERY_DEVICE_PUBLIC_KEY**. This pilot trusts one device at a time. Replacing the public key removes the previous device's access. Signed requests expire after a minute. Replay detection is local to each Worker isolate.
