# Family Hub on Android: five questions for the maintainer

Hi! We are building a native Android client for Family Hub in a separate repository. It talks to an unmodified hub
and copies the iPhone app's screens and wire formats. We do not fork family-hub, and we send nothing upstream
unless you ask for it.

Everything below was checked against **family-hub v1.11.0** (`bc9d1e6`) and **mcp-gatekeeper v0.9.0** (`7bf8229`).
Links point at those tags.

**What already works on a stock v1.11.0 hub, with no change from you:**
- The account, family, services, module-tab, form, setup and admin APIs.
- Sign-in with the app as its own authenticator (ES256, `fmt: none`, origin = `public_url`). The gatekeeper's
  `auth/testdata/app-authenticator.json` vector pins the format, and we test against it.
- Invites, device links and recovery links, redeemed directly through `register/finish` with
  `session_transport: "header"`. Attestation is only checked at the app-connect exchange
  ([gk auth/appconnect.go#L166](https://github.com/devXpro/mcp-gatekeeper/blob/v0.9.0/auth/appconnect.go#L166)).
- Sealed setup fields (RSA-OAEP-256).
- Confirmations with `requires: any`, polled from `GET /api/me/confirms` and approved after a step-up.

What does not work is below, most important first. Each item gives the smallest change we can see, and what we will
do until you decide. A "no" is a fine answer: we will design around it.

---

## 1. Pushes to Android: alerts, calls and pushed confirmations

**Blocked.** The Android app cannot register a device or receive any push. There are three reasons:
- **The device API accepts only `ios` and `watchos`.**
  - [internal/notify/devices.go#L240](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/devices.go#L240)
    checks the platform.
  - The same function also requires the name `iPhone` or `Apple Watch`
    ([#L252](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/devices.go#L252)) and a hex
    `voip_token` ([#L118](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/devices.go#L118)).
  - A test asserts that `android` is refused
    ([internal/notify/http_test.go#L215](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/http_test.go#L215)).
- **`FH_APP_BUNDLES` takes only `ios:` and `watchos:` entries**, so `android:…` stops the hub at start
  ([internal/notify/config.go#L74](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/config.go#L74)).
- **The relay speaks APNs only**
  ([cmd/pushrelay/main.go](https://github.com/devXpro/family-hub/blob/v1.11.0/cmd/pushrelay/main.go),
  [internal/pushrelay/apns/apns.go](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/pushrelay/apns/apns.go)).
  There is no route an app could poll for alerts or calls instead
  ([internal/notify/http.go#L48-L66](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/http.go#L48-L66)).

**The smallest change we can see:**
1. An `android` platform in `notify`, with an FCM registration token in place of `voip_token`/`alert_token`, and a
   neutral `name`, e.g. `Android phone`.
2. `FH_APP_BUNDLES=…,android:<applicationId>`.
3. An FCM HTTP v1 sender in the relay, next to APNs. FCM needs the service account of the Firebase project that owns
   the Android app.
4. The sealed payload stays exactly as it is (`r`/`s`, ChaCha20-Poly1305, AAD `fhpush1|<bundle>|<device>`). The app
   opens it in its messaging service and draws the notification itself, sending it as an FCM data-only message.

**Size.** FCM data messages are limited to 4096 bytes including keys. A call push may be up to 5120 bytes today
([docs/PUSH.md#L251](https://github.com/devXpro/family-hub/blob/v1.11.0/docs/PUSH.md#L251)), so Android calls would
need a smaller cap.

**Questions:**
- (a) Would you accept this in principle?
- (b) Who should run the FCM side: your relay with credentials we hand over, or a relay we run?
- (c) Is UnifiedPush (Web Push encryption) interesting to you as a no-Google alternative?

**Until then:** the Android app has no pushes. It polls confirmations while it is open, the way the web app does.
Settings say that pushes are iPhone-only for now.

## 2. Device keys on Android: `requires: device` confirmations and device-sealed forms

**Blocked.** Only an `ios` device may hold device keys, so only an `ios` device can confirm or hold the `agree` key
that sealed forms use:
- [internal/notify/confirms.go#L262](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/confirms.go#L262)
- [#L326](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/confirms.go#L326)
- [#L800-L806](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/notify/confirms.go#L800-L806)

For forms, the gate at [internal/tabs/forms.go#L174](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/tabs/forms.go#L174)
already lets any app session through (`fromApp`, [#L271](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/tabs/forms.go#L271)).
What refuses Android is the bundle check: `HoldsAgreeKey`
([#L238](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/tabs/forms.go#L238)) looks up `AgreeKIDs`,
which collects agree keys from `ios` devices only (#L326 above).

The formats themselves are platform-neutral:
- P-256 keys, a raw r‖s ECDSA signature, and HPKE DHKEM(P-256)/HKDF-SHA256/AES-256-GCM.
- `pkg/contract/confirm` has no Apple dependency.
- Android Keystore can hold both keys in hardware (TEE or StrongBox, API 31+ for ECDH). The signing key can need a
  strong biometric for every use, and it is invalidated when a new fingerprint or face is enrolled.

**The smallest change we can see:** let three places in `internal/notify/confirms.go` accept an `android` device
too: `canConfirm` (#L262), `AgreeKIDs` (#L326) and `setKeys` (#L800-L806). `internal/tabs/forms.go` needs no change. Ideally this is independent of item 1, so a device could register keys without any push token: the app already
finds open confirmations from the list.

**Questions:**
- (a) Is that acceptable?
- (b) Would you want proof that the keys are hardware-backed? For example, the Android Key Attestation certificate
  chain in `keys.proof`, verified offline the way App Attest is. Or is the current proof, a signature by the key
  itself, enough?

**Until then:**
- Android approves only `requires: any` confirmations (through `POST /api/me/confirms/{id}` after a step-up) and can
  deny any confirmation.
- A form with `seal: device` fields shows "fill this in on the iPhone app".

We will **not** register as `platform: "ios"` to get around the check, even though nothing on the server would stop
it.

## 3. App connect on hubs with App Attest (the default)

**Blocked.** `FH_APP_ATTEST_APP_IDS` defaults to the official iPhone app
([internal/gatekeeper/authconfig.go#L30](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/gatekeeper/authconfig.go#L30)).
The exchange then demands an Apple attestation that Android cannot produce
([gk auth/appconnect.go#L166-L176](https://github.com/devXpro/mcp-gatekeeper/blob/v0.9.0/auth/appconnect.go#L166-L176)).
Only `none` turns it off, and that drops the protection for the iPhone app too.

**The smallest change we can see:** an Android alternative in `auth.AppAttest`, verified offline like Apple's. The
app makes a Keystore key with `setAttestationChallenge(clientDataHash)`, using the same
`mcp-gatekeeper-app-connect-v1` binding. The server then:
- checks the chain against Google's attestation roots, including the new root that has signed since 2026-02-01;
- checks the package name and signing-certificate digest in `attestationApplicationId` against a list, e.g. a new
  `FH_APP_ATTEST_ANDROID_APPS=<package>:<sha256>`;
- checks the challenge.

There is one difference from App Attest. Google publishes a revocation list (`android.googleapis.com/attestation/status`),
and fetching it would be the hub's first outgoing call for this check. Play Integrity's standard request would need a
call to Google for every exchange.

**Questions:**
- (a) Is Key Attestation an acceptable design to you?
- (b) Should it live in the gatekeeper or in the hub?

**Until then:**
- Android never uses app connect on a hub that says `app_attest`. People add the phone with a device link from the
  web or another phone (QR code or the share sheet), or with an invite or recovery link.
- On a hub whose operator chose `none`, the app may use app connect through a Custom Tab with the same
  `familyhub://connect` callback.

## 4. How the Android app identifies itself

These are not blockers. They decide how the app shows up for people:
- **(a) AAGUID and product name.** May the Android app send the same AAGUID (`ea9ba5e2-db21-4c93-aa9f-5bff64a5b17f`)
  and the product `FamilyHub` in its User-Agent, so its passkeys and sessions read "Family Hub AI on Pixel 8"
  ([internal/gatekeeper/gatekeeper.go#L102-L104](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/gatekeeper/gatekeeper.go#L102-L104))?
  Or would you rather add a separate Android entry to `Apps`?
- **(b) Official or third-party?** Should this become an official Family Hub app, or stay a third-party client under
  its own name and package? This decides the `applicationId`, which is permanent on Google Play, and who owns the
  Firebase project in item 1.
- **(c) Play Store link.** `FH_APP_STORE_URL` accepts only `apps.apple.com`
  ([internal/core/applinks.go#L117](https://github.com/devXpro/family-hub/blob/v1.11.0/internal/core/applinks.go#L117)),
  and the web UI hides app buttons on Android
  ([gk ui/src/features/account/ConnectApp.tsx#L24](https://github.com/devXpro/mcp-gatekeeper/blob/v0.9.0/ui/src/features/account/ConnectApp.tsx#L24)).
  Would you want a Play Store link later? Low priority.

## 5. Checking Android's output in your CI (optional)

The Swift client writes `swift-vector.json`, and Go tests check it:
- [pkg/contract/sealed/swift_test.go](https://github.com/devXpro/family-hub/blob/v1.11.0/pkg/contract/sealed/swift_test.go)
- [pkg/contract/confirm/swift_test.go](https://github.com/devXpro/family-hub/blob/v1.11.0/pkg/contract/confirm/swift_test.go)

**Question:** would you take a `kotlin-vector.json` beside each, with the same two-line tests?

**Until then:** our CI runs your Go tests in a throwaway checkout of the tag, with our file in place of the Swift one.
The gatekeeper's `GK_APP_AUTH_VECTOR` run covers the authenticator.

---

Thank you! Short answers are perfect, e.g. "1: yes, our relay; 2: yes, no attestation; 3: later; 4a: same AAGUID".
