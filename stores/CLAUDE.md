# Stores and voice Workers (`stores/`, `relay/`)

- Every request proves it comes from our signed app on a real phone (`relay/attest.mjs`, used by both). Never add a way around it, also not for tests.
- `APK_SIGNER` is the signing certificate. It is in `relay/`, `stores/`, `invites/` and `supabase/functions/gmail/`. A new signing key has to be accepted by all four before the first app that uses it.
- Daily and monthly limits protect a free plan and a fixed budget. Raising one is a spending decision for Avi.
- Google's list of attestation roots changes. Compare `roots` in `attest.mjs` with the published list before each release.
- Overture tiles are not in Git. Build them with `overture.py` before a deploy, or the stores Worker ships without data.
- Phones keep store ids, and coordinates for less than 30 days. Google requires that.
- Never log a location, an item or audio.
- Test: `node --test relay/*.test.mjs stores/*.test.mjs`, and `python3 stores/overture_test.py` with `duckdb` installed.
