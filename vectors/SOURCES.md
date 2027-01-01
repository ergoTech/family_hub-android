# Test vectors: sources

The files listed here are byte-for-byte copies of test vectors from the reference repositories (read-only, never
changed here). Each row gives the file, where it was copied from, the tag and the SHA-256 of the copy.
`VectorSourcesTest` fails when a file's SHA-256 differs from its row, when a row names a missing file, or when a
`.json` file next to this one or in `push/` has no row.

To check a row by hand: `shasum -a 256 vectors/<file>`.

| File | Source | Tag | SHA-256 |
|---|---|---|---|
| `app-authenticator.json` | `devXpro/mcp-gatekeeper`: `auth/testdata/app-authenticator.json` | `v0.12.1` (`ea77424`) | `7e1b4dce9c422c79f68b8aa9fb745d96df447dc6262ab76b33a45e946f2f38a8` |
| `attest/caiman-sdk36-tee-ec-rkp.pem` | `devXpro/mcp-gatekeeper`: `auth/testdata/android-key-attestation/caiman-sdk36-tee-ec-rkp.pem` | `v0.13.0` (`2cf0590`) | `6194cd75cea7bb635d898be13cb72880771f7192f90fa9507279c95c86a395ec` |
| `confirm/confirm-vector.json` | `devXpro/family-hub`: `docs/snippets/confirm-vector.json` | `v1.22.0` (`56c8df2`) | `0931133b41f42be4b33ca9399d49a60824d0c0bb527a00c91244b32047d3d3ea` |
| `confirm/generate-vector.json` | `devXpro/family-hub`: `docs/snippets/generate-vector.json` | `v1.22.0` (`56c8df2`) | `d8ee6cd089e50b02245b974a7eae4b3979bb0455820e11105452a4d8867637c9` |
| `confirm/prefill-vector.json` | `devXpro/family-hub`: `docs/snippets/prefill-vector.json` | `v1.23.0` (`dd9c9cf`) | `1a394e8c0b95632d532f91c4930ce6edb19a8501bbfe1f4b935d92337e44ccb7` |
| `confirm/trust-vector.json` | `devXpro/family-hub`: `pkg/contract/confirm/testdata/trust-vector.json` | `v1.22.0` (`56c8df2`) | `cc16c5e49ccb6925ca88a7f57893c1fa05c5d9ca77f1b2012c282abd506098c6` |
| `confirm/swift_trust_vector.json` | `devXpro/family-hub`: `pkg/contract/confirm/testdata/swift_trust_vector.json` | `v1.22.0` (`56c8df2`) | `8ec9c87fa17b88bdc6a74910439bd7ad43d7ef528628f9791a1de0278afd7c6a` |
| `push/push-vector.json` | `devXpro/family-hub`: `docs/snippets/push-vector.json` | `v1.22.0` (`56c8df2`) | `301a189da3ccc177c87e8bbaad0385dcc88a602d5d056e40f7de8fd7ead8b87d` |
| `people-palette.json` | `devXpro/family-hub`: `docs/snippets/people-palette.json` | `v1.22.0` (`56c8df2`) | `0f1b195e9029926fb2d245ce6dc75845e529a05f5ff51dea87c1062b50a29b0c` |
| `tabs/tab-icons.json` | `devXpro/family-hub`: `docs/snippets/tab-icons.json` | `v1.22.0` (`56c8df2`) | `222a96b4f2de5e539dd69fb7773221580e80cf4f9f893835f3c085989f3be20c` |
