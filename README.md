# Grocery

A no-nonsense grocery checklist that pings you whenever you arrive at the store.

## First run
Tap a checkbox to mark an item done, tap its name to edit, or tap × to delete. Undo add removes the last batch. The list and saved stores stay on the device.
On first launch, a short tour dims the list and highlights item entry and +, mic, a checklist row, and **stores**, with **back**, **next**, and **skip tour** on each step. If the list is empty, the tour shows an example row that is never saved. Separate screens then explain notifications, precise location, and background location before asking; each shows live status, opens Settings when the system won’t ask again, and can be skipped. Priority Do Not Disturb (Android) and Focus (iPhone) stay optional. The last screen sends a test arrival alert; tap it to open the list. Replay everything under **how to use**. Updating from an earlier version keeps your list, stores, and permissions and does not start the tour. Microphone and Speech Recognition access are requested only when you dictate and the platform needs it.

## Voice setup
Recommended: Use WisprFlow, if the device supports it.
With no relay configured, the mic uses your phone’s speech recognizer. Say “milk, next, eggs” when you need an explicit separator. The phone’s speech provider may use its own network service. The relay below is optional.

Run the included relay with Node.js 22+ on a machine you control. Set `OPENAI_API_KEY` and a random `GROCERY_RELAY_TOKEN` of at least 32 characters in the server environment, then run `node relay/server.mjs` from this directory. The relay listens on localhost port 8787 by default. Expose only its `/transcribe` route through an HTTPS reverse proxy with a certificate trusted by your phone. Configure the proxy to send a Content-Length header upstream. The app requires the full HTTPS URL and the relay token under **voice**. Keep the OpenAI key on the server.

With the relay configured, tap **mic**, say your groceries, then tap **stop**. A clip is capped at 20 seconds. The relay sends the audio and a grocery-list prompt to OpenAI `gpt-transcribe`. Grocery never sends the saved list or store locations through the relay. Try “next” between items if the transcription misses a pause. Typing and store reminders remain available offline.

## Save stores at current location

At a store, open **Stores**, name it, and tap **Save current location**. Under **Location settings → Permissions → Location**, choose **Allow all the time** and **Use precise location**. Enable **Store arrivals** in **Notification settings**. To allow reminders through Priority Do Not Disturb, use **Priority DND settings** to grant Grocery notification policy access. The active DND mode and channel settings control delivery.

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
