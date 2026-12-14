# Grocery

A no-nonsense grocery checklist that pings you whenever you arrive at the store.


### Cloudflare voice deployment

From relay/, deploy wrangler.jsonc with Wrangler 4. Store GEMINI_API_KEY and GROCERY_DEVICE_PUBLIC_KEY as Worker secrets. The Worker rejects requests until both are present. Set the Android build property groceryVoiceUrl to the deployed HTTPS URL followed by /infer. The first unauthorized mic attempt offers **copy public key**. Register that public key with **wrangler secret put GROCERY_DEVICE_PUBLIC_KEY**. This pilot trusts one device at a time. Replacing the public key removes the previous device's access. Signed requests expire after a minute. Replay detection is local to each Worker isolate.
