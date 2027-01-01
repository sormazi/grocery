# Google Play location notes

Pages read live on 2026-12-31 (English pages):

- [Understanding location in the background permissions](https://support.google.com/googleplay/android-developer/answer/9799150) — the background location declaration form (one location-based feature only), prominent in-app disclosure rules (must include "location", one of "background", "when the app is closed", "always in use" or "when the app is not in use", and list all background-location features), the 30-second video (declared feature used while the app is not in use, prominent disclosure, runtime prompt), and a privacy policy linked in the app and store listing.
- [Minimum Scope: Foreground Location Access and the Location Button](https://support.google.com/googleplay/android-developer/answer/17033915) — all apps requesting `ACCESS_FINE_LOCATION` must complete a Play Console declaration. It asks which user-facing features require precise location (use cases include **Area specific actions** for geofencing) and why `ACCESS_COARSE_LOCATION` or the location button is not enough. The declaration is available from December 2026 and mandatory January 27, 2027; it is not tied to a target API. The location button is mandatory for apps targeting Android 17 (API 37+) for one-time or infrequent foreground requests and does not work for background location.
- [Preview: Permissions and APIs that Access Sensitive Information](https://support.google.com/googleplay/android-developer/answer/16909972) — effective January 27, 2027, apps targeting Android 17 (API 37+) must use the Android location button for one-time or infrequent requests and submit a declaration to use `ACCESS_FINE_LOCATION`; apps using `ACCESS_FINE_LOCATION` must complete the Play Console declaration.
- [Policy announcement: October 29, 2026](https://support.google.com/googleplay/android-developer/answer/18100766) — confirms the location policy is mandatory January 27, 2027: location button for apps targeting Android 17 (API 37+) on one-time or infrequent requests, and the `ACCESS_FINE_LOCATION` declaration for all apps using it.

The app targets API 36 (`Android/app/build.gradle`) and requests `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION` and `ACCESS_BACKGROUND_LOCATION` (`Android/app/src/main/AndroidManifest.xml`); it adds or removes no permission. The Android location button is for API 37+. Both Play Console declarations below apply now because the app requests background location and `ACCESS_FINE_LOCATION`. The exact Play Console form fields and review outcome are **Unverified** until the forms are opened.

## Background location form: the one feature

**One-feature answer:** alerts when you arrive at a store you saved.

**Form answer (ready to paste):**

> Wingding is a shopping list app that alerts you when you arrive at a store you saved, so the list you are about to use is on your phone at the door. The phone checks whether it is inside a 150 m area around a saved store and shows a notification with your open items only after confirming the arrival with a precise, recent location fix. It cannot work without background location because the phone is in a pocket and the app is closed, and Android only delivers these area alerts to the app in the background when background location is allowed. Arriving at a saved store with the open list is the main use of the shopping list in the store.

**Why it cannot work without background location:** a saved-store alert is only useful when the phone is in a pocket or bag and the app is closed. The app registers geofences around saved stores with Google Play services; Android only delivers enter, dwell and exit events to the app in the background when both precise and background location are granted, and Android requires background location for that. The receiver only shows a local notification after checking the phone is actually at the store. Without background location, Android will not deliver those geofence events while the app is closed, and in this build no geofence is registered without both permissions, so no saved-store alert can fire at all.

**Why it is central to a grocery list:** Wingding is a shopping list used in stores. Saving the stores someone shops at and getting the open items when they arrive is the main reason the list knows about location: the phone reminds them at the door, with the list they are about to use. The alert itself sends no location anywhere; saved store names and coordinates leave the phone only in daily online backup if the user has backup on.

The app also has an optional "nearby stores" feature that notices stores the user has not saved. It is off until the user turns it on and uses background location too; its table row is below. The background-location declaration still declares one feature only: alerts when you arrive at a store you saved.

## Every location use

| Use | Approximate or precise | App open or background | What leaves the phone | Why approximate is not enough |
|---|---|---|---|---|
| Saved store alerts (`Reminders.kt`: `register`, `ArrivalReceiver`) | Precise (`ACCESS_FINE_LOCATION`) and background (`ACCESS_BACKGROUND_LOCATION`) required; `register` registers nothing without both. Geofences have a 150 m radius, 45 s dwell, and the arrival check asks for a high-accuracy fix, accepting only distance 0–40 m, accuracy 0–30 m, age 0–10 s and speed 0–4 m/s (`closeEnough`). | Both. Geofences continue when Wingding is closed or not in use; the receiver posts a local notification. | Nothing for the alert itself. Google Play services on the phone evaluates the geofence and the app does not send the location anywhere. Saved store names and coordinates are included in daily online backup only if the user has backup on (`invites/policy.mjs`). | Coarse location is around a neighborhood, not a store entrance. Android geofencing needs fine location, and the 150 m fence plus the 40 m/30 m arrival check cannot be met by a fix that may be a kilometer or more off. |
| One-time reminder (`Reminders.kt`: `oneTimeStore`, `ArrivalReceiver`) | Precise and background required, same geofence and `closeEnough` checks as saved store alerts (`register` receives the one-time store too). | Both. The geofence works while the app is closed; the alert is a local notification and the reminder clears after it fires. | Nothing for the alert itself. One-time reminders are not included in online backup (`invites/policy.mjs` says backups leave out reminders). | Same as saved store alerts: Android geofencing needs fine location and the arrival check is a 40 m distance with an accuracy of at most 30 m. A coarse fix cannot tell arriving at the store from being nearby. |
| Saving the store you are at (`GroceryActivity.kt`: `saveStore`, `locateStore`) | Precise only. The button asks for a high-accuracy current location (`PRIORITY_HIGH_ACCURACY`) and rejects a fix unless it has accuracy of at most 125 m and is no older than 60 s. With only approximate location, the app shows "allow precise location in android settings." instead of saving the spot. | App open only (foreground), while the user taps "save my location". | Nothing leaves the phone when the store is captured. The saved store and its coordinates are later included in online backup if backup is on (`invites/policy.mjs`); saving by address sends the typed address to the phone's address lookup service instead. | Approximate location can be kilometers off. A saved store's coordinates anchor its 150 m geofence and its 40 m arrival check, so a coarse capture would put the store in the wrong place and make the arrival alert fire at the wrong place or never. |
| Finding stores (`StoreFinder.kt`: `findNearbyStores`; `GroceryActivity.kt`: `discoverStores`, `locateForDiscovery`) | Works with precise or approximate location. It uses high accuracy when precise is granted and balanced power when only approximate is granted, then rounds the search center to 3 decimal degrees (about 100 m). A typed city or ZIP uses the typed address, not the phone's location. | App open only. | "near me": the rounded latitude and longitude (about 100 m), a bounding box and fixed store-category search terms go to Photon (`photon.komoot.io`, run by komoot). Items are not sent. A typed address goes to the phone's address lookup service (usually Google), and the resulting rounded coordinates go to Photon. | Approximate is enough for this feature and is supported: the request is rounded to about 100 m and searches a wide area. A coarse center can shift distances and ranking by a few kilometers, but the list still works. |
| Noticing stores automatically (`Nearby.kt`: `refresh`, `arm`, `event`, `arrive`; `RelayStores.kt`) | Precise and background required (`ready` checks both). Store geofences have a 120 m radius and 60 s dwell; area geofences use 90 s dwell/exit; on arrival it requires an accuracy of at most 50 m and speed at most 2 m/s. Background searches use balanced power and the dwell check uses high accuracy. | Background when the user turns "nearby stores" on, and off otherwise. The geofences and area fence work while the app is closed; `NearbyReceiver` handles events. | The rounded latitude and longitude (3 decimals, about 100 m) and the kinds of store needed (for example grocery, pharmacy, hardware) go to our own stores Worker on Cloudflare (`RelayStores.near`); items are not sent. The Worker does not save or log the location; it keeps an app ID and request count for abuse limits. The app keeps store IDs and places on the phone for at most 29 days. | Coarse location cannot detect a 120 m dwell at a specific store or meet the 50 m accuracy check, and Android geofencing needs fine location. Approximate would also make it hard to tell walking past a store from stopping at it; the rounded request itself does not need more than about 100 m. |

## Precise-location form (Minimum Scope)

The declaration applies to all apps requesting `ACCESS_FINE_LOCATION`, not only apps targeting Android 17 (API 37+). Page `answer/17033915` says it is available from December 2026 and mandatory January 27, 2027; page `answer/18100766` confirms the same. Only the Android location button is limited to apps targeting API 37+. The exact Play Console form fields and validation are **Unverified**.

**Question 1: Which user-facing features in your app require `ACCESS_FINE_LOCATION`?**

Select **Area specific actions** (geofencing: triggering an action when a user enters or leaves a specific area). The features are:

> Alerts when you arrive at a store you saved; a one-time reminder for a store; and, if the user turns it on, noticing stores automatically when the user stops at a store nearby. These use geofences around stores. Saving the store you are at also needs a precise fix to place its area. Finding stores works with coarse location and does not require fine location.

If the form allows another use case, select **Other** for saving the store you are at (it requires a fix accurate to 125 m to place the arrival area). If only one can be selected, choose **Area specific actions**.

**Question 2: Explain why `ACCESS_COARSE_LOCATION` or `LocationButton` is not sufficient and you need ongoing `ACCESS_FINE_LOCATION`.**

> Saved-store alerts and nearby-store notices use geofences: the app checks a 150 m area around a saved store (120 m for nearby stores) and confirms arrival with a precise, recent fix no more than 40 m from the store and accurate to 30 m (or 100 m away and accurate to 50 m for nearby stores). Coarse location can be off by a kilometer or more, so it cannot tell arriving at a store from passing nearby, and Android needs fine location for geofences. The Android location button gives only a one-time foreground location and does not work for background location, so it cannot replace ongoing precise location for alerts while the app is closed. Saving the store you are at also requires a fix accurate to 125 m to place its area. Finding stores works with coarse location, and the rest of the app works without location. The app targets API 36; the Android location button will be considered when it targets API 37.

## Video script for the background location declaration (30 seconds or less)

Record two clips on the same fresh install of the build you will submit, then join them into one video of 30 seconds or less. Keep personal data off the screen; use an invented test store (not a real place name if the video will be public). Save the test store beforehand **by address**.

**Clip 1 — fresh install, explanation and Android prompts (about 13 seconds):**

- **0:00–0:03** — Open Wingding for the first time. The permissions screen is showing "precise location" and what it is for: "save or find stores. finding sends your rough location to a map service." Tap **continue**.
- **0:03–0:07** — Android's foreground location prompt appears. Choose while using the app (allow precise location).
- **0:07–0:11** — The next screen is headed "store alerts" and shows the prominent explanation: "Wingding collects your location in the background, even when the app is closed or not in use, to alert you when you arrive at a store you saved or asked to be reminded about once and, if you turn on nearby stores, when a store near you may sell something on your lists." (A build without the stores server shows the shorter sentence ending "…reminded about once.") Hold on this screen so the words are readable. Tap **continue**.
- **0:11–0:13** — Android's background location prompt appears (on Android 11+ this may be the system location screen; show the choice such as "allow all the time"). Choose it.

**Clip 2 — same install, saved store and closed-app alert (about 14 seconds):**

- **0:00–0:04** — Open Wingding and show the Stores screen with the invented test store already saved by address. Go to the home screen and swipe Wingding away so the app is closed.
- **0:04–0:14** — Arrive at the saved test store (or move the test phone to its saved coordinates). The phone shows the notification for that store with the open items while the app is closed. End with the notification visible.

Join the clips into one video. It must show the prominent disclosure before the background permission prompt, the prompt itself, and the alert arriving while the app is closed. Total length must be 30 seconds or less; no narration is needed.

**Save the test store by address, not "save my location":** when a store is saved with "save my location" while standing in it, the app marks that store as already visited and the arrival check skips stores already in a visit. The alert stays silent until the person leaves the geofence and comes back on the next visit. Saving by address avoids that for the video.

## Store listing sentence

Wingding uses background location to alert you when you arrive at a store you saved and, if you turn it on, to tell you when a nearby store may sell something on your list, even when the app is closed or not in use.

## What Avi does by hand

1. Record the video on a real phone: two clips on the same fresh install, using an invented test store saved beforehand **by address**, then join them into one video of 30 seconds or less. Show the explanation (the sentence naming saved stores, one-time reminders and nearby stores in a build with the stores server), the Android prompts, the app closed and the alert arriving. Do not save the test store with "save my location" for the video; it stays silent until the next visit.
2. Open the privacy policy link and check that it shows the **Location and stores** section. The policy page is already public; no secrets to set.
3. In Play Console, submit the background location declaration: select the background location use, enter the one-feature answer **"alerts when you arrive at a store you saved"** (paste the form answer above), add the video link, and point to the privacy policy URL.
4. In Play Console, submit the precise-location (Minimum Scope) declaration: select **Area specific actions** (and **Other** for saving the store you are at if the form allows another use case) and paste the Question 2 justification. This declaration is due January 27, 2027 for apps requesting `ACCESS_FINE_LOCATION`, even while the app targets API 36.
5. Put the store-listing sentence above in the listing and keep Data safety consistent with the policy.
6. Keep the app targeting API 36 for this submission; the Android 17 location button is future work for API 37.
