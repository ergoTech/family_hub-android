# Test vectors

`:vectors` holds tests only: they read the copies here and compare them with what the Kotlin code in `:hubkit` gives.
Every copied file is pinned by its SHA-256, in `src/test/kotlin/familyhub/vectors/sealed/VectorCopiesTest.kt` or in
`SOURCES.md` (each section says which), so a changed copy fails `./gradlew check`. Copy a file again only from the
reference tag below, and update its hash everywhere it is written.

## Sealed fields (`sealed/`)

Source: [devXpro/family-hub](https://github.com/devXpro/family-hub), tag `v1.22.0` (`56c8df2`).

| File | Copied from | SHA-256 |
|---|---|---|
| `oaep-known-answers.json` | `ios/HubKit/Tests/HubKitTests/Sealed/Fixtures/oaep-known-answers.json` | `4a948e80fc77882b131bcb204181bb0ec76e3eec8e241b18b0bfdb78f9412f51` |
| `sealed-form-vector.json` | `docs/snippets/sealed-form-vector.json` | `9c50b944d38f51f223ee40d578c461f11293ff69c040aa73c87d967db1a45c27` |
| `webcrypto-vector.json` | `pkg/contract/sealed/testdata/webcrypto-vector.json` | `23e70314a81100a6654ccbb653d970162568831394f993b00ccdfffead8137e2` |
| `test-key.json` | `pkg/contract/sealed/testdata/test-key.json` | `58dd033dff020bf21699b1970b3fc0eaccdbad8da7523faf6f6579fdb9e857b1` |

`test-key.json` is the TEST-ONLY RSA 3072 key pair every sealed vector is sealed to; it is public in family-hub and
must never seal anything real.

`kotlin-vector.json` is ours, not a copy: a value sealed by `Sealed.seal` of `:hubkit` to the test key, in the format
of family-hub's `pkg/contract/sealed/testdata/swift-vector.json`. Go's `TestSwiftVector` opens it in place of that
file (CI job `reference`). It is not pinned: every regeneration gives another ciphertext. To make it again, from the
repository's root:

```sh
./gradlew :vectors:test --tests 'familyhub.vectors.sealed.SealedVectorTest.writeTheKotlinVector' \
    -PkotlinVectorOut=vectors/sealed/kotlin-vector.json
```

## Confirmations (`confirm/`)

`confirm-vector.json` is a copy of `docs/snippets/confirm-vector.json` of
[devXpro/family-hub](https://github.com/devXpro/family-hub), tag `v1.22.0` (`56c8df2`), pinned by its SHA-256 in
`SOURCES.md`. Its keys are throwaway ones from fixed seeds, public in family-hub, and must never sign or seal anything
real. `ConfirmVectorTest` checks all of it: the formats and signatures, what HubKit opens of the bundle and the
envelope, and every refusal; `ConfirmMintVectorTest` does the same for the file's `mint` (a password the phone makes).
`generate-vector.json`, a copy of `docs/snippets/generate-vector.json` of the same tag, holds what the password generator
makes of a known stream of random bytes; the same test checks it.
`prefill-vector.json`, a copy of `docs/snippets/prefill-vector.json` of tag `v1.23.0` (`dd9c9cf`), holds the sealed
prefill's cases: a form, the bundle offered with it, and what the phone makes of it. `SealedPrefillVectorTest` checks them.
`HpkeOnDeviceTest` of `:hubkit-android` takes the folder `confirm/` as its assets and opens
the same bundle and envelope with an Android device's own providers.

`kotlin-vector.json` is ours, not a copy, in the format of family-hub's `pkg/contract/confirm/testdata/swift-vector.json`.
Go's `TestSwiftVector` checks it in place of that file (CI job `reference`). The confirmations in it are those of
`confirm-vector.json`; ours are the proof of the device keys, the bundles (the login's, the forged one and the mint's new
one, with the values HubKit made for it), the envelopes, the request hashes and the signed decisions. It is not pinned:
every regeneration gives other bundles, envelopes, signatures and values. To make it again, from the repository's root:

```sh
./gradlew :vectors:test --tests 'familyhub.vectors.confirm.ConfirmKotlinVectorTest.writeTheKotlinVector' \
    -PkotlinVectorOut=vectors/confirm/kotlin-vector.json
```

### Pairings (`trust`)

`trust-vector.json` and `swift_trust_vector.json` are copies from `pkg/contract/confirm/testdata/` of
[devXpro/family-hub](https://github.com/devXpro/family-hub), tag `v1.22.0` (`56c8df2`), pinned by their SHA-256 in
`SOURCES.md`: a confirmation that pairs a receiver, its request tuple and hash and a signed approval, written by Go, and
another one with the hash the iPhone app computed. Their keys are those of `confirm-vector.json`.
`ConfirmTrustVectorTest` checks both and writes a pairing hashed by `:hubkit` to
`build/vectors-out/confirm-trust-vector.json`; the CI job `reference` hands it to Go's `TestSwiftTrustVector` in the
place of the iPhone app's file.

## App authenticator (`app-authenticator.json`)

Source: [devXpro/mcp-gatekeeper](https://github.com/devXpro/mcp-gatekeeper), tag `v0.12.1` (`ea77424`),
`auth/testdata/app-authenticator.json`. Pinned by its SHA-256 in `SOURCES.md` (checked by `VectorSourcesTest`, which
covers every row of it), not in `VectorCopiesTest.kt`. `AppAuthenticatorVectorTest` writes
our own vector of the same format to `build/vectors-out/app-authenticator.json`; the CI job `reference` hands it to the
gatekeeper's `TestAppAuthenticatorVector`.

## App connect attestation (`attest/`)

`caiman-sdk36-tee-ec-rkp.pem` is the Android Key Attestation chain of a Pixel 9 Pro, a copy from
[devXpro/mcp-gatekeeper](https://github.com/devXpro/mcp-gatekeeper), tag `v0.13.0` (`2cf0590`),
`auth/testdata/android-key-attestation/`, pinned by its SHA-256 in `SOURCES.md`. It comes from Google's
[android/keyattestation](https://github.com/android/keyattestation) (`testdata/caiman/sdk36/TEE_EC_RKP.pem`, commit
`32cdbd8`) under the Apache License 2.0, a copy of which is in `attest/LICENSE`.

`AppAttestVectorTest` sends that chain through `HubClient`'s app connect exchange and writes the body as it went over the
wire, with this app's hash of the hub's URL, the code and the verifier, to `build/vectors-out/app-connect-attestation.json`.
`attest/gatekeeper/kotlin_attest_test.go` is ours: the CI job `reference` copies it into `auth/` of a throwaway clone of the
gatekeeper, where it reads the body with the exchange's own code, verifies the chain under Google's roots, and checks that
the hash is the challenge the exchange wants and that another package or signing certificate is refused.

## Sealed pushes (`push/push-vector.json`)

Source: [devXpro/family-hub](https://github.com/devXpro/family-hub), tag `v1.22.0` (`56c8df2`),
`docs/snippets/push-vector.json`: 4 payloads the hub's Go sealer wrote and 4 that must not open. Pinned by its SHA-256
in `SOURCES.md`. `PushVectorTest` opens it on the JVM; `PushSealOnDeviceTest` of `:hubkit-android` takes the folder
`push/` as its assets and opens it with the cipher of an Android device. `PushVectorTest` also writes the same cases,
sealed by `PushSeal` of `:hubkit` under new nonces, to `build/vectors-out/push-vector.json`; the CI job `reference`
hands that file to the hub's `TestSealVectors` in the place of its own.

## Tab icons (`tabs/tab-icons.json`)

Source: [devXpro/family-hub](https://github.com/devXpro/family-hub), tag `v1.22.0` (`56c8df2`), `docs/snippets/tab-icons.json`:
the icon names a module's tab, its actions and its rows may use, each with its SF Symbol, its lucide icon and, for a file type, its colour. Pinned by its
SHA-256 in `SOURCES.md`.
`TabIconsVectorTest` checks `TabIcons` of `:hubkit` against it; `TabIconsTest` of `:app` reads the same file and checks
that every name has a drawable (`tools/lucide2android.py` makes them from the lucide column).

## People palette (`people-palette.json`)

Source: [devXpro/family-hub](https://github.com/devXpro/family-hub), tag `v1.22.0` (`56c8df2`),
`docs/snippets/people-palette.json`: the colours of the family's people, the family order and id → index cases. Pinned by
its SHA-256 in `SOURCES.md`. `PeoplePaletteVectorTest` checks `PeoplePalette` of `:hubkit` against it.
