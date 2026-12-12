# Icon fixtures

`school.png` and `hello.png` are the module icons of the iOS FakeHub (`FakeData.icons` in
`ios/HubKit/Sources/HubKit/Fakes/FakeHubSeed.swift`, `devXpro/family-hub` tag `v1.11.0`, commit `bc9d1e6`), decoded from
the base64 there and not edited. Both are 128 × 128.

| File | Bytes | Hub hash (first 8 bytes of SHA-256) |
|---|---|---|
| `school.png` | 476 | `98f7e2d3ca0c09d2` |
| `hello.png` | 287 | `7f4712f6c774af28` |

The hashes are the ones `IconTests.swift` expects and the ones the SHA-256 of each file gives.
