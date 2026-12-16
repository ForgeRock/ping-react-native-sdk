---
'@ping-identity/rn-binding': minor
'@ping-identity/rn-journey': patch
---

feat(rn-binding): migrate legacy ForgeRock device binding keys (SDKS-5419)

Adds `migrateLegacyKeys(options?)` with `migrated` and `not-needed` results so users
can retain legacy bindings without re-binding. Android migrates at startup with
progress events; iOS supports configurable keychain access groups.

Also fixes Android signing-error propagation and iOS Journey starts with omitted options.
