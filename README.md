# Grocery

A no-nonsense grocery checklist that pings you whenever you arrive at the store.


### Cloudflare voice deployment

From relay/, deploy wrangler.jsonc with Wrangler 4. Store GEMINI_API_KEY and GROCERY_DEVICE_PUBLIC_KEY as Worker secrets. The Worker rejects requests until both are present. Set the Android build property groceryVoiceUrl to the deployed HTTPS URL followed by /infer. The first unauthorized mic attempt offers **copy public key**. Register that public key with **wrangler secret put GROCERY_DEVICE_PUBLIC_KEY**. This pilot trusts one device at a time. Replacing the public key removes the previous device's access. Signed requests expire after a minute. Replay detection is local to each Worker isolate.

## Automatic store detection
Off until a build has a stores server and the user turns it on under **stores**. The server in `stores/` holds the Google key, checks each phone the same way the voice server does, and stops at 4,500 calls a month for each of the two Google calls it makes (5,000 a month are free). `google.mjs` is the only file that knows the provider.

1. In [Google Cloud](https://console.cloud.google.com/), create a project, turn on billing and enable **Places API (New)**.
2. Under **APIs & Services > Credentials**, create an API key. Set **API restrictions** to **Places API (New)** only. Leave **Application restrictions** at none, because the server has no fixed address. The key never goes in the app.
3. Under **Places API (New) > Quotas**, set the per-day limits for the Nearby Search (SearchNearby) and Place Details (GetPlace) methods to 150 each, and the other methods to 0. 150 a day stays under 5,000 a month. This is a second stop in case the server's cap fails.
4. Under **Billing > Budgets & alerts**, add a $1 budget. It only sends email and doesn't stop spending.
5. From `stores/`, run `npx wrangler deploy`, then `npx wrangler secret put GOOGLE_PLACES_KEY` and paste the key at its hidden prompt. Never commit it or put it in chat.
6. Build with `-PgroceryStoresUrl=https://<worker address>/stores`.

`APK_SIGNER` must match the certificate that signs the app, so it changes when the Play signing key does.

The phone keeps Google place IDs and coordinates only, and erases the coordinates before 30 days. Names are looked up on arrival, shown with the Google Maps credit and not saved.

Tests: `node stores/worker.test.mjs`
