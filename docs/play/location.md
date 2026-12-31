# Google Play location notes

Pages read on 2026-12-31:

- [Declare access to background location](https://support.google.com/googleplay/android-developer/answer/9799150) — the background location declaration, prominent in-app disclosure rules (it must include the word "location" and one of "background", "when the app is closed", "always in use" or "when the app is not in use", and must name every feature that uses background location) and the requirement for a short video.
- [Location permissions for Android 17+](https://support.google.com/googleplay/android-developer/answer/16909972) — the preview of the Android 17 (API 37+) rules: the Android location button for one-time or infrequent requests, and a Play Console declaration to keep `ACCESS_FINE_LOCATION` where coarse location or the location button is not enough. The page says the change is effective January 27, 2027 for apps targeting API 37+.

The app in this repository targets API 36 (`Android/app/build.gradle`), so it stays on the background location declaration only for now. It adds or removes no location permission (`Android/app/src/main/AndroidManifest.xml`: `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`). The Android location button is for API 37.

## Background location form: the one feature

**Form answer:** alerts when you arrive at a store you saved.

**Why it cannot work closed:** a saved-store alert is only useful when the phone is in a pocket or bag and the app is closed. The app registers geofences around saved stores with Google Play services (`Reminders.register` in `Reminders.kt`); Android only delivers enter, dwell and exit events to the app in the background when both precise and background location are granted. Android requires `ACCESS_BACKGROUND_LOCATION` for that, and the receiver (`ArrivalReceiver`) only shows a local notification after checking the phone is actually at the store. Without background location, Android will not deliver those geofence events while the app is closed, and in this build `Reminders.register` returns without both permissions, so no saved-store alert can fire at all. The alert therefore cannot work closed without background location.

**Why it is central to a grocery list:** Grocery is a shopping list used in stores. Saving the stores someone shops at and getting the open items when they arrive is the main reason the list knows about location: the phone reminds them at the door, with the list they are about to use. The alert itself sends no location anywhere; saved store names and coordinates leave the phone only in daily online backup if the user has backup on.

The app also has an optional "nearby stores" feature that notices stores the user has not saved (`Nearby.kt`). It is off until the user turns it on and uses background location too; its use and disclosure are described below.

## Every location use

| Use | Approximate or precise | App open or background | What leaves the phone | Why approximate is not enough |
|---|---|---|---|---|
| Saved store alerts (`Reminders.kt`: `register`, `ArrivalReceiver`) | Precise (`ACCESS_FINE_LOCATION`) and background (`ACCESS_BACKGROUND_LOCATION`) required; `register` registers nothing without both. Geofences have a 150 m radius, 45 s dwell, and the arrival check asks for a high-accuracy fix, accepting only distance 0–40 m, accuracy 0–30 m, age 0–10 s and speed 0–4 m/s (`closeEnough`). | Both. Geofences continue when Grocery is closed or not in use; the receiver posts a local notification. | Nothing for the alert itself. Google Play services on the phone evaluates the geofence and the app does not send the location anywhere. Saved store names and coordinates are included in daily online backup only if the user has backup on (`invites/policy.mjs`). | Coarse location is around a neighborhood, not a store entrance. Android geofencing needs fine location, and the 150 m fence plus the 40 m/30 m arrival check cannot be met by a fix that may be a kilometer or more off. |
| One-time reminder (`Reminders.kt`: `oneTimeStore`, `ArrivalReceiver`) | Precise and background required, same geofence and `closeEnough` checks as saved store alerts (`register` receives the one-time store too). | Both. The geofence works while the app is closed; the alert is a local notification and the reminder clears after it fires. | Nothing for the alert itself. One-time reminders are not included in online backup (`invites/policy.mjs` says backups leave out reminders). | Same as saved store alerts: Android geofencing needs fine location and the arrival check is a 40 m distance with an accuracy of at most 30 m. A coarse fix cannot tell arriving at the store from being nearby. |
| Saving the store you are at (`GroceryActivity.kt`: `saveStore`, `locateStore`) | Precise only. The button asks for a high-accuracy current location (`PRIORITY_HIGH_ACCURACY`) and rejects a fix unless it has accuracy of at most 125 m and is no older than 60 s. With only approximate location, the app shows "allow precise location in android settings." instead of saving the spot. | App open only (foreground), while the user taps "save my location". | Nothing leaves the phone when the store is captured. The saved store and its coordinates are later included in online backup if backup is on (`invites/policy.mjs`); saving by address sends the typed address to the phone's address lookup service instead. | Approximate location can be kilometers off. A saved store's coordinates anchor its 150 m geofence and its 40 m arrival check, so a coarse capture would put the store in the wrong place and make the arrival alert fire at the wrong place or never. |
| Finding stores (`StoreFinder.kt`: `findNearbyStores`; `GroceryActivity.kt`: `discoverStores`, `locateForDiscovery`) | Works with precise or approximate location. It uses high accuracy when precise is granted and balanced power when only approximate is granted, then rounds the search center to 3 decimal degrees (about 100 m). A typed city or ZIP uses the typed address, not the phone's location. | App open only. | "near me": the rounded latitude and longitude (about 100 m), a bounding box and fixed store-category search terms go to Photon (`photon.komoot.io`, run by komoot). Items are not sent. A typed address goes to the phone's address lookup service (usually Google), and the resulting rounded coordinates go to Photon. | Approximate is enough for this feature and is supported: the request is rounded to about 100 m and searches a wide area. A coarse center can shift distances and ranking by a few kilometers, but the list still works. |
| Noticing stores automatically (`Nearby.kt`: `refresh`, `arm`, `event`, `arrive`; `RelayStores.kt`) | Precise and background required (`ready` checks both). Store geofences have a 120 m radius and 60 s dwell; area geofences use 90 s dwell/exit; on arrival it requires an accuracy of at most 50 m and speed at most 2 m/s. Background searches use balanced power and the dwell check uses high accuracy. | Background when the user turns "nearby stores" on, and off otherwise. The geofences and area fence work while the app is closed; `NearbyReceiver` handles events. | The rounded latitude and longitude (3 decimals, about 100 m) and the kinds of store needed (for example grocery, pharmacy, hardware) go to our own stores Worker on Cloudflare (`RelayStores.near`); items are not sent. The Worker does not save or log the location; it keeps an app ID and request count for abuse limits. The app keeps store IDs and places on the phone for at most 29 days. | Coarse location cannot detect a 120 m dwell at a specific store or meet the 50 m accuracy check, and Android geofencing needs fine location. Approximate would also make it hard to tell walking past a store from stopping at it; the rounded request itself does not need more than about 100 m. |

## Precise location if Google asks at target API 36

**Do the pages require it at API 36?** No. The Android 17 page (`answer/16909972`) is a preview for apps targeting API 37+ effective January 27, 2027; this app targets API 36. The background location page (`answer/9799150`) asks for the background declaration, disclosure and video, not the API 37 precise-location declaration. Whether a reviewer asks for a precise-location explanation anyway at API 36 is **Unverified**.

If Google asks, use this answer:

> Grocery uses precise location for two things: alerts when you arrive at a store you saved, and noticing stores you did not save after you turn that option on. Both use Android geofences (150 m and 120 m) and confirm arrival with a fresh fix: saved stores must be within 40 m with an accuracy of at most 30 m, and nearby stores within 100 m with an accuracy of at most 50 m, so coarse location, which can be off by a kilometer or more, cannot tell arriving at a store from passing nearby. Saving the store you are at also captures a spot that must be accurate to 125 m to place its geofence. Finding stores works with approximate location and rounds the request to about 100 m before sending it; the rest of the app works if location is refused. The app targets API 36 and does not use a foreground service; it will use the Android location button when it targets API 37.

## Video script for the background location declaration (30 seconds or less)

Record on a test phone with a fresh install, in one continuous screen recording, with no personal data on screen. Use a test saved store, not a real place name if the video will be public.

- **0:00–0:03** — Open Grocery for the first time. The permissions screen is showing "precise location" and what it is for: "save or find stores. finding sends your rough location to a map service." Tap **continue**.
- **0:03–0:08** — Android's location permission prompt appears. Choose while using the app (allow precise location). If Google asks for the foreground prompt, this is it.
- **0:08–0:15** — The next screen is headed "store alerts" and shows the prominent explanation: "Grocery collects your location in the background, even when the app is closed or not in use, to alert you when you arrive at a saved store." Hold on this screen so the words are readable. Tap **continue**.
- **0:15–0:20** — Android's background location prompt appears (on Android 11+ this may be the system location screen; show the choice such as "allow all the time"). Choose it.
- **0:20–0:24** — The list opens. Open **stores** and show a store already saved for this test (or add one by address).
- **0:24–0:30** — Go to the home screen and swipe Grocery away so the app is closed. Arrive at the saved test store (or move the test phone to its coordinates). The phone shows the notification for that store with the open items, while the app is not open. End with the notification visible.

The video must show the disclosure before the permission prompt, the prompt itself, and the alert arriving while the app is closed. Keep it at or under 30 seconds; no narration is needed.

## Store listing sentence

Grocery uses background location to alert you when you arrive at a store you saved and, if you turn it on, to tell you when a nearby store may sell something on your list, even when the app is closed or not in use.

## What Avi does by hand

1. Record the video on a real phone following the script above, with a fresh install and invented test store data. Keep it at 30 seconds or less and check that the disclosure, the Android prompt and the closed-app alert are all readable.
2. Make sure the privacy policy page is published and has the Location and stores section (`invites/PRIVACY.md`: set the three Worker secrets, including `POLICY_DATE`). The policy is not changed in this ticket.
3. In Play Console, open the app's **Location permissions** / background location declaration, select the background location use, enter the one-feature answer **"alerts when you arrive at a store you saved"**, paste the video link, and point to the privacy policy URL.
4. Update the store listing with the sentence above.
5. Keep the app targeting API 36 for this submission; do not add the Android 17 location button until the app moves to API 37.
