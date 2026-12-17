[![Ping Identity](https://www.pingidentity.com/content/dam/picr/nav/Ping-Logo-2.svg)](https://github.com/ForgeRock/ping-react-native-sdk)

# Migrating device binding keys from the ForgeRock SDKs

Migrate existing ForgeRock device-binding keys to `@ping-identity/rn-binding`
without re-binding. Existing keys continue to verify against the same
server-side device records. No migration-specific Journey is required.

## Before upgrading

Preserve the legacy app's installed data and identity:

- **Android:** application ID and signing key.
- **iOS:** bundle ID, development team, signing identity, and keychain entitlements.

Do not uninstall the legacy app during an in-place upgrade test; uninstalling can
remove its binding data.

## Migrate

**Android:** migration runs automatically at app startup. No app code is required.
An explicit `migrateLegacyKeys` call is optional for progress or outcome reporting.

**iOS:** call `migrateLegacyKeys` **before creating a Journey client or binding or
signing**. This prevents native automatic migration from using the wrong access
group before your explicit configuration.

```tsx
import { migrateLegacyKeys } from '@ping-identity/rn-binding';

const result = await migrateLegacyKeys();
console.log(result.type); // 'migrated' or 'not-needed'
```

If the legacy iOS app used a shared keychain access group, include it in the new
app's entitlements and pass it explicitly:

```tsx
await migrateLegacyKeys({
  accessGroup: '<TEAM_ID>.com.myapp.shared',
});
```

Configure custom user-key storage before migration when needed.

## Options and outcomes

| Option                     | Android                                    | iOS                           |
| -------------------------- | ------------------------------------------ | ----------------------------- |
| `accessGroup`              | Rejected                                   | Supported                     |
| `cleanupLegacyData: false` | Rejected; legacy data is always cleaned up | Supported                     |
| `onProgress`               | Intermediate progress events               | No native progress events     |
| `logger`                   | JS-side logging                            | Forwarded to native migration |
| `userKeyStorage`           | Rejected                                   | Supported                     |

Unsupported options and invalid storage handles reject with
`BINDING_INVALID_CONFIG`. Keychain access and other migration failures reject
with `BINDING_MIGRATION_ERROR`.

`migrated` means native migration wrote keys into new storage. `not-needed` means
there was no legacy data or this invocation wrote no keys, including previous
migration or Android startup migration.

If an iOS attempt fails or an earlier automatic attempt used the wrong access
group, restart the app before retrying. Retry explicit migration before using a
Journey client or calling bind/sign.

## Do not re-bind

**A new Ping bind replaces a migrated key.** It requires the server to accept a
fresh registration; do not use bind to finish migration.

`signForJourney` does not clear migrated keys and is the correct verification
operation. On Android, binding, signing, and key-management calls wait for
startup migration to complete before accessing binding storage.

Following the native SDK, Android retains the current registration when the same
user ID already exists, skips that legacy metadata record, and performs normal
cleanup. A nonempty current App PIN credential is preserved. When that current
registration uses another authentication type, no legacy App PIN credential is
required. After requesting App PIN file cleanup, migration checks that the file is
absent and rejects before legacy metadata cleanup if it remains. After a migration
failure, binding, signing, and key-management operations continue with normal SDK
behavior; they do not implicitly retry migration.

## Validate and roll out

1. Compare the expected legacy identifiers with `getAllKeys()` after migration.
   The stored user ID can be a server-assigned ID rather than the login username.
2. Verify the ordinary signing Journey succeeds without requesting a new bind.
3. **iOS staged rollout:** use `cleanupLegacyData: false` while validating. Later,
   in a fresh app process, migrate with the default cleanup to remove legacy data.
4. **Android rollback:** preserve the previous legacy app build. Migration removes
   legacy metadata, so a downgraded legacy app cannot use the migrated registration.

## Testing

See the [automated migration tests](../../PingTestRunner/e2e/binding-migration.test.ts)
and [live signing scenario](../../PingTestRunner/scenarios/BindingMigrationVerifier.tsx).
