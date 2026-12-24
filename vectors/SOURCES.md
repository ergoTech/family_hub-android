# Test vectors: sources

The files listed here are byte-for-byte copies of test vectors from the reference repositories (read-only, never
changed here). Each row gives the file, where it was copied from, the tag and the SHA-256 of the copy.
`VectorSourcesTest` fails when a file's SHA-256 differs from its row, when a row names a missing file, or when a
`.json` file next to this one or in `push/` has no row.

To check a row by hand: `shasum -a 256 vectors/<file>`.

| File | Source | Tag | SHA-256 |
|---|---|---|---|
| `app-authenticator.json` | `devXpro/mcp-gatekeeper`: `auth/testdata/app-authenticator.json` | `v0.11.0` (`46f9b5d`) | `7e1b4dce9c422c79f68b8aa9fb745d96df447dc6262ab76b33a45e946f2f38a8` |
| `confirm/confirm-vector.json` | `devXpro/family-hub`: `docs/snippets/confirm-vector.json` | `v1.17.1` (`bce1f7f`) | `f4c8a6979535cf2bf81949ecc1dc90823cca9ef01d52e24ba6814b19c1c68400` |
| `confirm/trust-vector.json` | `devXpro/family-hub`: `pkg/contract/confirm/testdata/trust-vector.json` | `v1.17.1` (`bce1f7f`) | `cc16c5e49ccb6925ca88a7f57893c1fa05c5d9ca77f1b2012c282abd506098c6` |
| `confirm/swift_trust_vector.json` | `devXpro/family-hub`: `pkg/contract/confirm/testdata/swift_trust_vector.json` | `v1.17.1` (`bce1f7f`) | `8ec9c87fa17b88bdc6a74910439bd7ad43d7ef528628f9791a1de0278afd7c6a` |
| `push/push-vector.json` | `devXpro/family-hub`: `docs/snippets/push-vector.json` | `v1.17.1` (`bce1f7f`) | `e245f18c712a707de5e51c4ac3270279a098943f0673f0ddd7edc96a907f03cf` |
| `people-palette.json` | `devXpro/family-hub`: `docs/snippets/people-palette.json` | `v1.17.1` (`bce1f7f`) | `0f1b195e9029926fb2d245ce6dc75845e529a05f5ff51dea87c1062b50a29b0c` |
| `tabs/tab-icons.json` | `devXpro/family-hub`: `docs/snippets/tab-icons.json` | `v1.17.1` (`bce1f7f`) | `f214fbe312a5d3acc57820bceee9d95e532194768476e55c5942b6642ccf57e8` |
