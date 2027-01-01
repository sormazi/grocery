# Signing and Play (for Avi)

Pages read live on 2026-12-31:

- [apksigner](https://developer.android.com/tools/apksigner) — `rotate`, `sign --lineage`, `--rotation-min-sdk-version`, and `verify --print-certs`.
- [Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756) — upload key, app signing key, supplying our own key, key upgrades and upload-key reset.
- [Sign your app](https://developer.android.com/studio/publish/app-signing) — Android Studio and `keytool` background linked from the apksigner page.
- [APK Signature Scheme v3 rotation](https://developer.android.com/about/versions/pie/android-9.0#apk-key-rotation) — key rotation support from Android 9 (API 28).

## The short version

- **You make the key and you keep it.** Make one new RSA 4096 app signing key. Keep two offline copies. **No agent and no GitHub job ever holds the private key, its password or a keystore file.** The repository is public: only public fingerprints and the rotation lineage go in or with the app, never the key.
- **One key for GitHub and Play.** The same new app signing key signs the GitHub APK and is enrolled as our own app signing key with Play App Signing. Make a separate **upload key** for uploading app bundles to Play; Google can reset a lost upload key, but a custom app signing key that you manage and lose cannot be reset.
- **The order is fixed:** servers first, then two phones, then the public. Do not publish a new-key app until the servers accept both keys and two real phones have updated from today's public APK to a rotated one.
- Today's public APK is signed with the **debug key**. To keep existing installs updating, the new APK must carry an **APK Signature Scheme v3 rotation lineage** from that old debug key to the new key. Keep the old debug key until rotation is done.

## What you make, offline

1. **New app signing key:** RSA 4096, with a long validity, kept in a keystore you control. For example, with `keytool` from the JDK:

   ```sh
   keytool -genkeypair -keystore grocery-app-signing.jks -alias grocery-app \
     -keyalg RSA -keysize 4096 -validity 10000
   ```

   Use a strong password and do not paste it into the repository, a chat, an issue, or a script. A fingerprint (SHA-256) is public and is not a secret.
2. **Separate upload key:** a second keystore for signing Play app bundles. Play requires an RSA key of 2048 bits or more. This one is only for uploading to Play; Google reset it if it is lost.
3. **Two offline copies:** copy the new app signing keystore **and** its password to two separate offline places (for example two encrypted drives kept apart). Test that both copies open before you rely on them. Keep the old debug keystore and the rotation lineage file safe too.
4. **Fingerprints:** print the new key's SHA-256 certificate fingerprint with `keytool -list -v` or from the signed APK with `apksigner verify --print-certs`. The servers need that fingerprint alongside today's.

## Steps in order

### 1. Servers first (can be undone before a new-key app is public)

Add the new fingerprint **next to the old one** in all four places, then deploy them:

- relay Worker (`relay/wrangler.jsonc`, `APK_SIGNER`)
- stores Worker (`stores/wrangler.jsonc`, `APK_SIGNER`)
- invite Worker (`invites/worker.mjs`, the fingerprint used by `/.well-known/assetlinks.json`)
- Gmail function (`supabase/functions/gmail/gmail.mjs`, `APPS`)

Each place takes a list of fingerprints now, and a single plain value still works. The `contracts` check fails if the four copies differ. The old public app must keep working unchanged; check that `assetlinks.json` lists both fingerprints and that the old app can still reach the relay, stores and Gmail sign-in.

This step can be undone (back to the old fingerprint alone) only while no new-key app is in public hands. Once a new-key app is public, the servers must keep accepting both keys.

### 2. Two phones (can be undone by reinstalling on the test phones)

Make the rotation lineage from the old debug key to the new app signing key, then sign a test APK with the new key, the lineage, and **`--rotation-min-sdk-version 28`**:

```sh
apksigner rotate --out grocery-lineage \
  --old-signer --ks <old-debug-keystore> \
  --new-signer --ks <new-app-signing-keystore>

apksigner sign \
  --ks <old-debug-keystore> --next-signer --ks <new-app-signing-keystore> \
  --lineage grocery-lineage \
  --rotation-min-sdk-version 28 \
  --out grocery-rotated.apk <unsigned-apk>
```

Why `--rotation-min-sdk-version 28`: our minimum is API 29, and Android 10–12L (API 29–32) otherwise do not use the rotated key in the v3 block; the apksigner page notes the 28 setting when a rotated key has been used on Android 12L or lower. The default targets Android 13 (API 33) and higher. `apksigner verify --print-certs` should show the new certificate and the lineage back to the old one.

Install the **current public APK** on two real phones first, then install the rotated APK over it as an update (not an uninstall). Use one older supported phone and one newer phone. On both:

- the update installs without removing the app;
- the lists are still there after opening;
- the relay, stores and Gmail sign-in still accept the app;
- `apksigner verify` reports the v3 rotation for the APK.

If this fails, fix it here. The test phones can be reset or reinstalled; nothing public has changed yet.

### 3. The public (cannot be undone)

**Enrolling the key with Play cannot be undone.** Play enrolls new apps with Google-generated quantum-ready hybrid keys by default in 2026. Before the first release is rolled out to open testing or production, use **Change key** on the Play app signing page and provide a copy of **our own** app signing key (the same RSA 4096 key you made above), following Play's instructions. Do not let the first open testing or production release go out with a different app signing key: later GitHub and Play builds must update each other. Play's page says a custom app signing key that you manage cannot be reset if you lose it, so confirm both offline copies first. Exact Play Console screens and current key options are listed under **Unverified** below.

**Signing the public builds:**

- **GitHub APK:** you sign the release APK with the new app signing key and the same rotation lineage. No GitHub Action or agent does this; the key never leaves your hands.
- **Play:** sign the app bundle with the separate upload key and upload it to Play. Google signs the delivered app with the app signing key enrolled above. If a release includes the lineage, check whether Play keeps it for updates from the sideloaded app (see **Unverified**).

Publishing is **cannot be undone**: once anyone installs an app signed with the new key, every later update must be signed with the same key or a newer rotation lineage from it. Keep the new keystore, its two copies, the old debug key and the lineage file safe permanently. Keep both fingerprints on the servers for as long as old installs exist.

## Cannot be undone

- **Enrolling the new app signing key with Play App Signing** — an enrolled signing key cannot be undone; a custom key lost by you cannot be reset by Google.
- **Publishing a build signed with the new key** — existing installs can only update with the same key or a valid rotation lineage from it.
- **Losing the new app signing key or both offline copies** — existing installs can no longer be updated. Making a third copy is cheap; do it.

The server configuration change and the two-phone test are reversible as described above.

## Unverified

- No key has been made and no Play enrollment has been done yet. The actual fingerprints, lineage and Play Console screens are not seen here; Play's wording and whether choosing our own RSA 4096 key replaces or combines with its default quantum-ready hybrid signing are **Unverified**.
- Updating from today's public debug-signed APK to a rotated new-key APK on a real phone was not tested. Rotation worked with throwaway keys on December 29, 2026 ([RFC 001](../rfcs/001-paved-road-ci-staging-and-release.md)); what Key Attestation reports after rotation is also **Unverified**.
- Whether Play preserves a custom v3 rotation lineage when it re-signs for Play, so that someone with the sideloaded debug-signed app can update from Play, is **Unverified**.
- Current tool and Play page behavior may change; the links above were read on 2026-12-31.
