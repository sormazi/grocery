# Grocery

A no-nonsense grocery checklist that pings you whenever you arrive at the store.


### Cloudflare voice deployment

From relay/, deploy wrangler.jsonc with Wrangler 4. Store GEMINI_API_KEY and GROCERY_DEVICE_PUBLIC_KEY as Worker secrets. The Worker rejects requests until both are present. Set the Android build property groceryVoiceUrl to the deployed HTTPS URL followed by /infer. The first unauthorized mic attempt offers **copy public key**. Register that public key with **wrangler secret put GROCERY_DEVICE_PUBLIC_KEY**. This pilot trusts one device at a time. Replacing the public key removes the previous device's access. Signed requests expire after a minute. Replay detection is local to each Worker isolate.

## Automatic store detection
Off until a build has a stores server and the user turns it on under **stores**. The server in `stores/` checks each phone the same way the voice server does and stops at 4,500 calls a month for each of its two calls. `PROVIDER` in `wrangler.jsonc` picks where stores come from. The app doesn't change with it.

### Overture (in use)
Free open data, served from our own files, so there is no key and no bill. It is as current as the last build, and some closed or misplaced stores get through.

1. Pick a release from `s3://overturemaps-us-west-2/release/` and download its `theme=places/type=place/` files (about 13 GB, no account needed).
2. `pip install duckdb`, then from `stores/` run `python3 overture.py <release> '<folder>/*.parquet'`. It drops closed, doubtful, junk and duplicate entries and writes `tiles/` (about 70 MB, not committed).
3. Run `npx wrangler deploy` from `stores/`. The files fit Cloudflare's free plan.
4. Build with `-PgroceryStoresUrl=https://<worker address>/stores`.

Overture publishes monthly and removes old releases. Repeat steps 1 to 3 to refresh.

Places data from [Overture Maps Foundation](https://overturemaps.org), including Meta, Microsoft, AllThePlaces and others under CDLA Permissive 2.0 or CC0, and Foursquare (Copyright 2024 Foursquare Labs, Inc., Apache 2.0), changed by the filtering above.

### Google Places (planned before the Play launch)
`google.mjs` is the only file that knows Google. 5,000 of each call are free a month.

1. In [Google Cloud](https://console.cloud.google.com/), create a project, turn on billing and enable **Places API (New)**.
2. Under **APIs & Services > Credentials**, create an API key. Set **API restrictions** to **Places API (New)** only. Leave **Application restrictions** at none, because the server has no fixed address. The key never goes in the app.
3. Under **Places API (New) > Quotas**, set the per-day limits for the Nearby Search (SearchNearby) and Place Details (GetPlace) methods to 150 each, and the other methods to 0. 150 a day stays under 5,000 a month. This is a second stop in case the server's cap fails.
4. Under **Billing > Budgets & alerts**, add a $1 budget. It only sends email and doesn't stop spending.
5. From `stores/`, run `npx wrangler secret put GOOGLE_PLACES_KEY` and paste the key at its hidden prompt. Never commit it or put it in chat.
6. Set `PROVIDER` to `google` and run `npx wrangler deploy`. Keep `tiles/` in place, because phones may hold Overture stores for up to 30 days.

### Both
`APK_SIGNER` must match the certificate that signs the app, so it changes when the Play signing key does.

The phone keeps store IDs and coordinates only, and erases the coordinates before 30 days, which Google requires. Names are looked up on arrival, shown with the provider's credit and not saved.

Tests: `node stores/worker.test.mjs` and `python3 stores/overture_test.py`
