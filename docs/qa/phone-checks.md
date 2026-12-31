# Phone checks

Five checks for two Android phones. Follow each one in order. Use made-up list names, items and names in reports. Do not write passwords, sign-in codes or real email addresses in screenshots or reports.

## Before you start

- You need two phones with the same Grocery build. Both need the list server settings (`SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY`). Check 1 needs a build with Gmail sign-in on (`-PGROCERY_GMAIL_SIGN_IN=true`). Check 2 needs a build with `google-services.json`, or notifications are off and `notify me` does not appear.
- Check 1 starts on one phone that is not signed in. Do check 1 first, then set up `friday shop` below for checks 2 to 5.
- This guide calls the phone A person `maya` and the phone B person `sam`. On screen, Grocery shows the part of each account's email address before `@`, and an invite shows the name typed for it. Where this guide says `maya` or `sam`, read the name your phones show.

## Set up `friday shop` after check 1

1. On phone A, tap the top of the list (the line with `[lists]`), tap `> new list`, type `friday shop`, turn on `share with others`, and tap `create`.
2. On phone A, tap the top of the list again and tap `invite`. Type a name, for example `maya`, and tap `invite` in the dialog. Android's share sheet opens: send the link to phone B.
3. On phone B, open the link. If it asks you to sign in, sign in: tap `join with gmail` (or use an email code). It joins by itself. If it shows `join`, tap `join`.

## If a check does not work

Take a screenshot of what you see. Send back:

- the check number and the step number;
- the phone model and Android version for each phone;
- the time, with your time zone, and about how long you waited;
- what happened instead, with the exact words on screen.

Do not send passwords, sign-in codes or real email addresses.

## 1. Gmail sign-in

Use one phone that is not signed in. Without Gmail sign-in in the build, the `use my gmail` button does not appear.

1. Open Grocery. If the tutorial is showing, tap `skip`, or `done` on the last page. Tap `settings` at the bottom of the list.
2. Tap `> sign in`.
3. Tap `use my gmail`. Android opens its own account sheet.
4. Pick a Google account with a Gmail address, and allow it to share the address.

What should happen: Grocery goes back to the list and shows `signed in.` for a few seconds. Open `settings` again: the row says `> account`. Tap `> account`: it shows `signed in` and `> sign out`.

If it does not happen, send back: what you see, and whether it said `couldn't confirm a gmail address. use an email code.` or asked for an email code instead. Say if the Google account is not a Gmail address.

## 2. A notification when another member changes the list

Before you start: both phones are signed in, and phone B is not on `friday shop` when phone A makes the change.

1. On phone B, allow notifications for Grocery in Android settings (Settings > Apps > Grocery > Notifications).
2. On phone B, open `friday shop`. Tap the top of the list, then tap `> list settings`. Check `notify me`: it must show `[x]` and `when others change this list`. If it shows `[ ]` or `tap to allow notifications`, tap it once and allow notifications if Android asks.
3. In the same sheet, tap `personal` (the row with `[ ] personal`), or close Grocery. Grocery does not notify for a list that is open on screen.
4. On phone A, open `friday shop`, type `eggs` in `add an item`, and tap `+`.
5. Wait up to one minute.

What should happen: phone B gets one notification. Its title is `friday shop` and its text is like `maya added eggs` (with your phone A name). Tap it: `friday shop` opens and the notification goes away.

If it does not happen, send back: a screenshot of phone B's notification shade, a screenshot of phone A's list, and whether `notify me` on phone B showed `[x]` or `[ ]`.

## 3. "seen" on two phones

1. On both phones, open `friday shop`, tap the top of the list, then tap `> list settings`.
2. On both phones, tap `show seen` so it shows `[x]`, then close the sheet (tap above it or press Back).
3. On phone A, type `eggs` in `add an item` and tap `+`. Leave both lists open.
4. Wait until `eggs` shows on phone B, then wait up to one minute more.

What should happen: phone A shows `seen` after `eggs`. Tap `eggs` on phone A: the `edit item` window shows a line that starts with `seen by` and the other person's name, for example `seen by sam`. Where this guide says `sam`, read your phone B name.

If it does not happen, send back: screenshots of both lists and of the `edit item` window on phone A. Say whether both `show seen` rows showed `[x]`, whether phone B showed `eggs`, and how long you waited.

## 4. Claiming an item on two phones

1. On both phones, open `friday shop`. On phone A, type `milk` in an `add an item` and tap `+`.
2. Wait until `milk` shows on phone B. On phone A, tap `milk` to open `edit item`, then tap `i'll get this`.
3. Wait up to one minute. On phone B, tap `milk`.
4. Check the `edit item` window on phone B: it says `maya is getting this.` and has the button `i'll get this instead`. Tap `i'll get this instead`.
5. Wait up to one minute. On phone A, tap `milk`.

What should happen: after step 2, phone A shows `milk · you` and phone B shows `milk · maya` (your phone A name). After step 4, phone B shows `milk · you`. After step 5, phone A shows `milk · sam` (your phone B name) and its `edit item` window says `sam is getting this.` with the button `i'll get this instead`.

If it does not happen, send back: screenshots of both lists and both `edit item` windows. Say what name appears after `·` on each phone, and how long you waited.

## 5. A change in airplane mode arrives once

Use an item that is not on either list yet, for example `bread`.

1. On phone B, open `friday shop` and leave it open. On phone A, open `friday shop`, wait for the list, then turn on airplane mode.
2. On phone A, type `bread` in `add an item` and tap `+`. `bread` appears on phone A. If the line `offline · changes sync later.` appears, that is normal.
3. Close Grocery completely on phone A: open Android's recent apps and swipe Grocery away. Leave it closed.
4. Turn airplane mode off on phone A. Do not open Grocery on phone A. Wait up to two minutes.

What should happen: phone B shows `bread` once, and no second copy appears. Open Grocery on phone A: `bread` is there once, with no error.

If it does not happen, send back: say if phone B got `bread` at all, got it more than once, or got it only after you opened Grocery on phone A. Send screenshots of both lists, the phone models and Android versions, the time the signal returned, and whether you swiped Grocery away.
