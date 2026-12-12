# Discovery fixtures: recorded answers of a real hub

Each `hub-v1.11.0-*.json` is the body of `GET /.well-known/family-hub`, byte for byte, as a real Family Hub v1.11.0
(`devXpro/family-hub` tag `v1.11.0`, commit `bc9d1e6`) answered it. The hub was built from a copy of the clone with
`go build ./cmd/hub` and run (`hub serve`) with a throwaway MongoDB, on a loopback port, with
`FH_PUBLIC_URL=https://hub.example.org` and the settings below. Nothing was edited afterwards.

| File | Settings besides the base ones | What it shows |
|---|---|---|
| `hub-v1.11.0-default.json` | `FH_APP_SCHEME=familyhub`, `FH_APP_STORE_URL=https://apps.apple.com/app/id0000000000`, `FH_APP_NAME=Family Hub` | the default App Attest: `app_connect` and `app_attest` both true |
| `hub-v1.11.0-no-app-links.json` | none | `"app": null`; `app_connect` and `app_attest` are still true (the attest default does not depend on the app links) |
| `hub-v1.11.0-attest-none.json` | `FH_APP_SCHEME=familyhub`, `FH_APP_ATTEST_APP_IDS=none` | `app_connect` true and no `app_attest` key; `app_store_url` is `null` |

The response headers were `200`, `Content-Type: application/json`, `Cache-Control: no-store`. The values are the
settings above and the hub's own constants; the hub's keys, database and the host name are not in the document.
