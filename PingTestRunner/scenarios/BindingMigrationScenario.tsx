/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

/**
 * E2E scenario: legacy device binding key migration.
 *
 * Deterministic testIDs:
 * - `migration-seed-btn`      — seeds legacy ForgeRock binding data (test only)
 * - `migration-run-btn`       — runs migrateLegacyKeys(options)
 * - `migration-keys-btn`      — runs getAllKeys() for post-migration validation
 * - `migration-sign-btn`      — signs a fixed challenge with the migrated key
 * - `migration-sign-result`   — JSON of the sign/verify round-trip outcome
 * - `migration-seed-state`    — 'seeded' | 'not-seeded' | error message
 * - `migration-result`        — JSON of the BindingMigrationResult union
 * - `migration-progress`      — last progress event as JSON (or 'no-events')
 * - `migration-keys-count`    — number of keys returned by getAllKeys()
 * - `migration-error`         — rejection message, when present
 *
 * Launch arguments:
 * - `PING_MIGRATION_ACCESS_GROUP`   — iOS keychain access group of the legacy app
 * - `PING_MIGRATION_USER_ID`        — seeded legacy user id (default 'migration-e2e-user')
 *
 * The seeder uses the test-only `LegacyBindingSeeder` native module, which
 * fabricates the exact legacy ForgeRock storage format (real key material +
 * legacy metadata) so the full migration round-trip is verifiable on a fresh
 * device without installing a legacy-SDK build.
 */
import React, { useCallback, useState } from 'react';
import {
  Button,
  NativeModules,
  Platform,
  ScrollView,
  StyleSheet,
  Text,
} from 'react-native';
import { LaunchArguments } from 'react-native-launch-arguments';
import BindingMigrationVerifier from './BindingMigrationVerifier';
import {
  migrateLegacyKeys,
  getAllKeys,
  deleteAllKeys,
  type BindingMigrationProgressEvent,
  type BindingMigrationResult,
  type UserKeyOption,
} from '@ping-identity/rn-binding';

interface MigrationLaunchArgs {
  PING_MIGRATION_ACCESS_GROUP?: string;
  PING_MIGRATION_USER_ID?: string;
  PING_MIGRATION_USERNAME?: string;
  PING_MIGRATION_AUTHENTICATION_TYPE?: string;
  PING_MIGRATION_JOURNEY?: string;
}

const args = LaunchArguments.value<MigrationLaunchArgs>();

const DEFAULT_USER_ID = 'migration-e2e-user';
const DEFAULT_USERNAME = 'Migration E2E User';

interface SeederModule {
  seed(
    userId: string,
    username: string,
  ): Promise<{
    alias: string;
    userId: string;
    username: string;
    kid: string;
  }>;
  cleanup(userId: string): Promise<null>;
  isSeeded(userId: string): Promise<boolean>;
  signVerify(userId: string): Promise<{
    verified: boolean;
    alias: string;
    algorithm: string;
    migratedKeyId?: string;
  }>;
}

function getSeederModule(): SeederModule | undefined {
  return NativeModules.LegacyBindingSeeder as SeederModule | undefined;
}

function renderResult(result: BindingMigrationResult): string {
  return JSON.stringify(result);
}

export default function BindingMigrationScenario(): React.JSX.Element {
  const [result, setResult] = useState<BindingMigrationResult | null>(null);
  const [progress, setProgress] = useState<string>('no-events');
  const [keysCount, setKeysCount] = useState<number | null>(null);
  const [seedState, setSeedState] = useState<string>('not-seeded');
  const [error, setError] = useState<string | null>(null);
  const [signResult, setSignResult] = useState<string | null>(null);
  const [selectedKey, setSelectedKey] = useState<UserKeyOption | null>(null);

  const userId = args.PING_MIGRATION_USER_ID ?? DEFAULT_USER_ID;
  const authenticationType = args.PING_MIGRATION_AUTHENTICATION_TYPE ?? 'NONE';

  const findKey = useCallback(
    (keys: UserKeyOption[]): UserKeyOption | undefined => {
      if (args.PING_MIGRATION_USERNAME) {
        return keys.find(
          (key) =>
            key.username === args.PING_MIGRATION_USERNAME &&
            key.authenticationType === authenticationType,
        );
      }
      return keys.find((key) => key.userId === userId) ?? keys[0];
    },
    [userId, authenticationType],
  );

  const handleSeed = useCallback(async () => {
    setError(null);
    try {
      const seeder = getSeederModule();
      if (!seeder) {
        setError('LegacyBindingSeeder native module not available');
        setSeedState('seeder-unavailable');
        return;
      }
      await seeder.cleanup(userId);
      // Clear migrated storage too, so each seeded round-trip starts clean.
      await deleteAllKeys();
      await seeder.seed(userId, DEFAULT_USERNAME);
      setSeedState('seeded');
    } catch (e) {
      setSeedState('seeder-unavailable');
      setError(e instanceof Error ? e.message : String(e));
    }
  }, [userId]);

  const handleRun = useCallback(async () => {
    setError(null);
    setResult(null);
    setProgress('no-events');
    setKeysCount(null);
    try {
      const outcome = await migrateLegacyKeys({
        accessGroup: args.PING_MIGRATION_ACCESS_GROUP,
        onProgress: (event: BindingMigrationProgressEvent) => {
          setProgress(JSON.stringify(event));
        },
      });
      setResult(outcome);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, []);

  const handleGetKeys = useCallback(async () => {
    setError(null);
    try {
      const keys = await getAllKeys();
      setKeysCount(keys.length);
      const migratedKey = findKey(keys);
      setSelectedKey(migratedKey ?? null);
      if (args.PING_MIGRATION_USERNAME && !migratedKey) {
        throw new Error(
          `No migrated key for ${args.PING_MIGRATION_USERNAME} with authentication type ${authenticationType}`,
        );
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, [findKey, authenticationType]);

  const handleSignVerify = useCallback(async () => {
    setError(null);
    setSignResult(null);
    try {
      const seeder = getSeederModule();
      if (!seeder) {
        setError('LegacyBindingSeeder native module not available');
        return;
      }
      const keys = await getAllKeys();
      const migratedKey = findKey(keys);
      if (!migratedKey) {
        throw new Error('Migrate the legacy user before signing');
      }
      const verification = await seeder.signVerify(migratedKey.userId);
      setSignResult(JSON.stringify(verification));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, [findKey]);

  return (
    <ScrollView
      contentContainerStyle={[
        styles.container,
        { paddingTop: Platform.OS === 'android' ? 40 : 16 },
      ]}
    >
      <Text testID="migration-seed-state">{seedState}</Text>
      <Button
        testID="migration-seed-btn"
        title="Seed Legacy Data"
        onPress={handleSeed}
      />
      <Button
        testID="migration-run-btn"
        title="Run Migration"
        onPress={handleRun}
      />
      <Button
        testID="migration-keys-btn"
        title="Get All Keys"
        onPress={handleGetKeys}
      />
      <Button
        testID="migration-sign-btn"
        title="Sign With Migrated Key"
        onPress={handleSignVerify}
      />
      {result !== null && (
        <Text testID="migration-result">{renderResult(result)}</Text>
      )}
      <Text testID="migration-progress">{progress}</Text>
      {keysCount !== null && (
        <Text testID="migration-keys-count">{String(keysCount)}</Text>
      )}
      {selectedKey !== null && (
        <Text testID="migration-selected-key">
          {JSON.stringify(selectedKey)}
        </Text>
      )}
      {signResult !== null && (
        <Text testID="migration-sign-result">{signResult}</Text>
      )}
      {error !== null && <Text testID="migration-error">{error}</Text>}
      <BindingMigrationVerifier
        username={args.PING_MIGRATION_USERNAME}
        migrationCompleted={result !== null}
        journeyName={args.PING_MIGRATION_JOURNEY}
      />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: {
    padding: 16,
    gap: 12,
  },
});
