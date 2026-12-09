# Portal restore synthetic fixtures

Contract: `C:/Users/rajm7/orca/projects/Tech/omnia-iptv-restore-staging-contract.md`.

| File | Purpose |
|---|---|
| `document-portal.json` | Canonical synthetic document, exactly the contract example. |
| `document-replaced.json` | Replacement document for the replace/conflict path. |
| `error-400-invalid-request.json` | Malformed JSON, wrong schema, non-object config, bad condition. |
| `error-401-unauthorized.json` | Missing/wrong bearer or gateway key. |
| `error-404-not-found.json` | Wrong path, unowned profile, deleted profile. Identical on purpose. |
| `error-412-precondition-failed.json` | Stale `If-Match`, duplicate `If-None-Match: *`, delete with a stale ETag. |
| `error-413-payload-too-large.json` | Body over 262,144 UTF-8 bytes. |
| `error-415-unsupported-media-type.json` | PUT without `application/json`. |
| `error-428-precondition-required.json` | PUT or DELETE with no conditional header. |

`PortalRestoreFixtureServer` implements the contract in memory and loads these bodies, so the
tests exercise the written interface, not the eventual server. The over-size request case is
generated at test time (`262,145` bytes) instead of checking in a large file.

All values are synthetic: `portal.invalid` and `02:00:00:00:00:01`. No real credentials.
