/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
import {
  createBindingClient,
  getAllKeys,
  deleteKey,
  deleteAllKeys,
  migrateLegacyKeys,
  BindingError,
} from '../index';
import { PingError } from '@ping-identity/rn-types';
import type { BindingUserKeyStorageHandle } from '@ping-identity/rn-types';
import { DeviceEventEmitter } from 'react-native';
import type {
  BindingConfig,
  BindingMigrationOptions,
  UserKeyStorage,
} from '../index';

jest.mock('react-native', () => ({
  DeviceEventEmitter: {
    addListener: jest.fn(),
  },
  NativeModules: {},
  TurboModuleRegistry: {
    get: jest.fn(),
  },
}));

jest.mock('../NativeRNPingBinding', () => ({
  __esModule: true,
  getNativeModule: jest.fn(),
  toNativeConfigOptions: jest.fn((options) => options),
  toNativeBindOptions: jest.fn((options) => options),
  toNativeSignOptions: jest.fn((options) => options),
  toNativeMigrationOptions: jest.fn((options) => options),
  fromNativeJourneyResult: jest.fn((result) => result),
  fromNativeUserKeys: jest.fn((result) => result),
  fromNativeMigrationResult: jest.fn((result) => result),
}));

import { getNativeModule } from '../NativeRNPingBinding';

const sharedStorageHandle = {
  id: 'binding-storage-1',
  kind: 'binding_user_key_storage',
} as BindingUserKeyStorageHandle;

describe('Binding API', () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  it('accepts shared storage handles in client and migration configs at compile time', () => {
    const clientConfig: BindingConfig = {
      userKeyStorage: sharedStorageHandle satisfies UserKeyStorage,
    };
    const migrationOptions: BindingMigrationOptions = {
      userKeyStorage: sharedStorageHandle satisfies UserKeyStorage,
    };

    expect(clientConfig.userKeyStorage).toBe(migrationOptions.userKeyStorage);
  });

  it('createBindingClient returns operations that forward to native', async () => {
    const bindNative = jest.fn().mockResolvedValue({ type: 'success' });
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient();

    await expect(client.bindForJourney(journey)).resolves.toEqual({
      type: 'success',
    });
    expect(journey.getId).toHaveBeenCalledTimes(1);
    expect(bindNative).toHaveBeenCalledWith(
      'journey-123',
      {
        index: undefined,
        deviceName: undefined,
        signingAlgorithm: undefined,
        appPin: undefined,
        biometric: undefined,
        jwt: undefined,
      },
      {
        loggerId: undefined,
        hasPinCollector: false,
        hasUserKeySelector: false,
        userKeyStorageId: undefined,
      },
    );
  });

  it('createBindingClient resolves per-client config once', async () => {
    const logger = {
      nativeHandle: { id: 'logger-1' },
      changeLevel: jest.fn(),
      debug: jest.fn(),
      info: jest.fn(),
      warn: jest.fn(),
      error: jest.fn(),
    };

    const bindNative = jest.fn().mockResolvedValue({ type: 'success' });
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient({ logger });

    await client.bindForJourney(journey);
    expect(bindNative).toHaveBeenCalledWith(
      'journey-123',
      {
        index: undefined,
        deviceName: undefined,
        signingAlgorithm: undefined,
        appPin: undefined,
        biometric: undefined,
        jwt: undefined,
      },
      {
        loggerId: 'logger-1',
        hasPinCollector: false,
        hasUserKeySelector: false,
        userKeyStorageId: undefined,
      },
    );
  });

  it('bindForJourney forwards all per-call options to native', async () => {
    const bindNative = jest.fn().mockResolvedValue({ type: 'success' });
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient();

    await client.bindForJourney(journey, {
      index: 2,
      deviceName: 'Pixel',
      signingAlgorithm: 'RS256',
      appPin: { maxAttempts: 3, keystoreType: 'PKCS12' },
      biometric: {
        android: { strongBoxPreferred: true },
        ios: { keyTag: 'bio-key' },
      },
      jwt: { issueTimeEpochSeconds: 1000 },
    });

    expect(bindNative).toHaveBeenCalledWith(
      'journey-123',
      {
        index: 2,
        deviceName: 'Pixel',
        signingAlgorithm: 'RS256',
        appPin: { maxAttempts: 3, keystoreType: 'PKCS12' },
        biometric: {
          android: { strongBoxPreferred: true },
          ios: { keyTag: 'bio-key' },
        },
        jwt: { issueTimeEpochSeconds: 1000 },
      },
      {
        loggerId: undefined,
        hasPinCollector: false,
        hasUserKeySelector: false,
        userKeyStorageId: undefined,
      },
    );
  });

  it('bindForJourney rejects when native rejects', async () => {
    const nativeError = {
      error: 'BINDING_UI_UNAVAILABLE',
      type: 'binding_error',
      message: 'UI unavailable',
    };
    const bindNative = jest.fn().mockRejectedValue(nativeError);
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient();

    const err = await client.bindForJourney(journey).catch((e) => e);
    expect(err).toBeInstanceOf(Error);
    expect(err).toBeInstanceOf(PingError);
    expect(err).toBeInstanceOf(BindingError);
    expect(err.code).toBe('BINDING_UI_UNAVAILABLE');
  });

  it('signForJourney forwards all per-call options to native', async () => {
    const signNative = jest.fn().mockResolvedValue({ type: 'success' });
    (getNativeModule as jest.Mock).mockReturnValue({
      signForJourney: signNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-xyz') };
    const client = createBindingClient({
      logger: {
        nativeHandle: { id: 'logger-2' },
        changeLevel: jest.fn(),
        debug: jest.fn(),
        info: jest.fn(),
        warn: jest.fn(),
        error: jest.fn(),
      },
    });

    await client.signForJourney(journey, {
      index: 1,
      claims: { app_version: '1.0' },
      signingAlgorithm: 'RS384',
      appPin: { maxAttempts: 5, keystoreType: 'PKCS12' },
      biometric: {
        android: { strongBoxPreferred: false },
        ios: { keyTag: 'bio-key' },
      },
      jwt: { issueTimeEpochSeconds: 1000 },
    });

    expect(signNative).toHaveBeenCalledWith(
      'journey-xyz',
      {
        index: 1,
        claims: { app_version: '1.0' },
        signingAlgorithm: 'RS384',
        appPin: { maxAttempts: 5, keystoreType: 'PKCS12' },
        biometric: {
          android: { strongBoxPreferred: false },
          ios: { keyTag: 'bio-key' },
        },
        jwt: { issueTimeEpochSeconds: 1000 },
      },
      {
        loggerId: 'logger-2',
        hasPinCollector: false,
        hasUserKeySelector: false,
        userKeyStorageId: undefined,
      },
    );
  });

  it('signForJourney rejects when native rejects', async () => {
    const nativeError = {
      error: 'BINDING_NOT_REGISTERED',
      type: 'binding_error',
      message: 'not registered',
    };
    const signNative = jest.fn().mockRejectedValue(nativeError);
    (getNativeModule as jest.Mock).mockReturnValue({
      signForJourney: signNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient();

    const err = await client.signForJourney(journey).catch((e) => e);
    expect(err).toBeInstanceOf(BindingError);
    expect(err.code).toBe('BINDING_NOT_REGISTERED');
  });

  it('normalizes blank logger id to undefined', async () => {
    const bindNative = jest.fn().mockResolvedValue({ type: 'success' });
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient({
      logger: {
        nativeHandle: { id: '   ' },
        changeLevel: jest.fn(),
        debug: jest.fn(),
        info: jest.fn(),
        warn: jest.fn(),
        error: jest.fn(),
      },
    });

    await client.bindForJourney(journey);
    expect(bindNative).toHaveBeenCalledWith('journey-123', expect.any(Object), {
      loggerId: undefined,
      hasPinCollector: false,
      hasUserKeySelector: false,
      userKeyStorageId: undefined,
    });
  });

  it('logs operation lifecycle on success', async () => {
    const bindNative = jest.fn().mockResolvedValue({ type: 'success' });
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const logger = {
      nativeHandle: { id: 'logger-1' },
      changeLevel: jest.fn(),
      debug: jest.fn(),
      info: jest.fn(),
      warn: jest.fn(),
      error: jest.fn(),
    };

    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient({ logger });
    await client.bindForJourney(journey);

    expect(logger.info).toHaveBeenCalledWith('Binding createClient success');
    expect(logger.info).toHaveBeenCalledWith(
      'Binding bindForJourney requested',
    );
    expect(logger.debug).toHaveBeenCalledWith('Binding bindForJourney success');
  });

  it('logs operation failure before rethrowing', async () => {
    const nativeError = {
      error: 'BINDING_BIND_ERROR',
      type: 'binding_error',
      message: 'bind failed',
    };
    const bindNative = jest.fn().mockRejectedValue(nativeError);
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const logger = {
      nativeHandle: { id: 'logger-1' },
      changeLevel: jest.fn(),
      debug: jest.fn(),
      info: jest.fn(),
      warn: jest.fn(),
      error: jest.fn(),
    };

    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient({ logger });
    const err = await client.bindForJourney(journey).catch((e) => e);
    expect(err).toBeInstanceOf(BindingError);
    expect(err.code).toBe('BINDING_BIND_ERROR');
    expect(logger.error).toHaveBeenCalledWith('Binding bindForJourney failed');
  });

  it('forwards userKeyStorage id from client config', async () => {
    const bindNative = jest.fn().mockResolvedValue({ type: 'success' });
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-123') };
    const client = createBindingClient({
      userKeyStorage: sharedStorageHandle,
    });

    await client.bindForJourney(journey);

    expect(bindNative).toHaveBeenCalledWith(
      'journey-123',
      expect.any(Object),
      expect.objectContaining({ userKeyStorageId: 'binding-storage-1' }),
    );
  });

  it('does not forward unsupported top-level UI aliases', async () => {
    const bindNative = jest.fn().mockResolvedValue({ type: 'success' });
    (getNativeModule as jest.Mock).mockReturnValue({
      bindForJourney: bindNative,
    });
    const journey = { getId: jest.fn().mockResolvedValue('journey-invalid') };
    const configWithLegacyAliases = {
      pinCollector: async () => '1234',
      userKeySelector: async (keys: unknown[]) => keys[0],
    } as unknown as Parameters<typeof createBindingClient>[0];
    const client = createBindingClient(configWithLegacyAliases);

    await client.bindForJourney(journey);

    expect(bindNative).toHaveBeenCalledWith(
      'journey-invalid',
      {
        index: undefined,
        deviceName: undefined,
        signingAlgorithm: undefined,
        appPin: undefined,
        biometric: undefined,
        jwt: undefined,
      },
      {
        loggerId: undefined,
        hasPinCollector: false,
        hasUserKeySelector: false,
        userKeyStorageId: undefined,
      },
    );
  });

  describe('getAllKeys', () => {
    it('resolves with mapped user key array from native', async () => {
      const nativeKeys = [
        {
          id: 'kid-1',
          userId: 'user-1',
          username: 'alice',
          authenticationType: 'BIOMETRIC_ONLY',
        },
        {
          id: 'kid-2',
          userId: 'user-2',
          username: 'bob',
          authenticationType: 'APPLICATION_PIN',
        },
      ];
      const getAllKeysNative = jest.fn().mockResolvedValue(nativeKeys);
      (getNativeModule as jest.Mock).mockReturnValue({
        getAllKeys: getAllKeysNative,
      });

      const result = await getAllKeys();

      expect(getAllKeysNative).toHaveBeenCalledTimes(1);
      expect(result).toEqual(nativeKeys);
    });

    it('rejects when native rejects', async () => {
      const nativeError = {
        error: 'BINDING_ERROR',
        type: 'binding_error',
        message: 'error',
      };
      (getNativeModule as jest.Mock).mockReturnValue({
        getAllKeys: jest.fn().mockRejectedValue(nativeError),
      });

      const err = await getAllKeys().catch((e) => e);
      expect(err).toBeInstanceOf(BindingError);
      expect(err.code).toBe('BINDING_ERROR');
    });
  });

  describe('deleteKey', () => {
    it('passes userId and id to native deleteKey', async () => {
      const deleteKeyNative = jest.fn().mockResolvedValue(null);
      (getNativeModule as jest.Mock).mockReturnValue({
        deleteKey: deleteKeyNative,
      });

      await deleteKey({
        id: 'kid-1',
        userId: 'user-1',
        username: 'alice',
        authenticationType: 'BIOMETRIC_ONLY',
      });

      expect(deleteKeyNative).toHaveBeenCalledWith('user-1', 'kid-1');
    });

    it('rejects when native rejects', async () => {
      const nativeError = {
        error: 'BINDING_KEY_DELETE_ERROR',
        type: 'binding_error',
        message: 'delete error',
      };
      (getNativeModule as jest.Mock).mockReturnValue({
        deleteKey: jest.fn().mockRejectedValue(nativeError),
      });

      const err = await deleteKey({
        id: 'kid-1',
        userId: 'user-1',
        username: 'alice',
        authenticationType: 'BIOMETRIC_ONLY',
      }).catch((e) => e);
      expect(err).toBeInstanceOf(BindingError);
      expect(err.code).toBe('BINDING_KEY_DELETE_ERROR');
    });
  });

  describe('deleteAllKeys', () => {
    it('calls native deleteAllKeys', async () => {
      const deleteAllKeysNative = jest.fn().mockResolvedValue(null);
      (getNativeModule as jest.Mock).mockReturnValue({
        deleteAllKeys: deleteAllKeysNative,
      });

      await deleteAllKeys();

      expect(deleteAllKeysNative).toHaveBeenCalledTimes(1);
    });

    it('rejects when native rejects', async () => {
      const nativeError = {
        error: 'BINDING_KEY_DELETE_ERROR',
        type: 'binding_error',
        message: 'delete all error',
      };
      (getNativeModule as jest.Mock).mockReturnValue({
        deleteAllKeys: jest.fn().mockRejectedValue(nativeError),
      });

      const err = await deleteAllKeys().catch((e) => e);
      expect(err).toBeInstanceOf(BindingError);
      expect(err.code).toBe('BINDING_KEY_DELETE_ERROR');
    });
  });

  describe('migrateLegacyKeys', () => {
    it('forwards options and resolved config to native', async () => {
      const migrateNative = jest.fn().mockResolvedValue({ type: 'not-needed' });
      (getNativeModule as jest.Mock).mockReturnValue({
        migrateLegacyKeys: migrateNative,
      });

      const result = await migrateLegacyKeys({
        accessGroup: 'TEAMID.com.myapp.shared',
        cleanupLegacyData: false,
      });

      expect(result).toEqual({ type: 'not-needed' });
      expect(migrateNative).toHaveBeenCalledWith(
        {
          callId: expect.any(String),
          accessGroup: 'TEAMID.com.myapp.shared',
          cleanupLegacyData: false,
        },
        {
          loggerId: undefined,
          userKeyStorageId: undefined,
        },
      );
    });

    it('forwards userKeyStorage id and logger id to native', async () => {
      const migrateNative = jest.fn().mockResolvedValue({
        type: 'migrated',
        message: 'Migration completed successfully',
      });
      (getNativeModule as jest.Mock).mockReturnValue({
        migrateLegacyKeys: migrateNative,
      });
      const logger = {
        nativeHandle: { id: 'logger-9' },
        changeLevel: jest.fn(),
        debug: jest.fn(),
        info: jest.fn(),
        warn: jest.fn(),
        error: jest.fn(),
      };

      const result = await migrateLegacyKeys({
        logger,
        userKeyStorage: {
          id: 'binding-storage-1',
          kind: 'binding_user_key_storage',
        } as never,
      });

      expect(result).toEqual({
        type: 'migrated',
        message: 'Migration completed successfully',
      });
      expect(migrateNative).toHaveBeenCalledWith(
        expect.objectContaining({ callId: expect.any(String) }),
        {
          loggerId: 'logger-9',
          userKeyStorageId: 'binding-storage-1',
        },
      );
    });

    it('omits accessGroup and cleanupLegacyData when absent', async () => {
      const migrateNative = jest.fn().mockResolvedValue({ type: 'not-needed' });
      (getNativeModule as jest.Mock).mockReturnValue({
        migrateLegacyKeys: migrateNative,
      });

      await migrateLegacyKeys();

      expect(migrateNative).toHaveBeenCalledWith(
        { callId: expect.any(String) },
        {
          loggerId: undefined,
          userKeyStorageId: undefined,
        },
      );
    });

    it('normalizes a blank logger id to undefined', async () => {
      const migrateNative = jest.fn().mockResolvedValue({ type: 'not-needed' });
      (getNativeModule as jest.Mock).mockReturnValue({
        migrateLegacyKeys: migrateNative,
      });

      await migrateLegacyKeys({
        logger: {
          nativeHandle: { id: '   ' },
          changeLevel: jest.fn(),
          debug: jest.fn(),
          info: jest.fn(),
          warn: jest.fn(),
          error: jest.fn(),
        },
      });

      expect(migrateNative).toHaveBeenCalledWith(
        expect.any(Object),
        expect.objectContaining({ loggerId: undefined }),
      );
    });

    it('subscribes before the native call and filters events by callId', async () => {
      const listeners: Array<(event: unknown) => void> = [];
      const remove = jest.fn(() => {
        listeners.length = 0;
      });
      (DeviceEventEmitter.addListener as jest.Mock).mockImplementation(
        (_event: unknown, handler: (event: unknown) => void) => {
          listeners.push(handler);
          return { remove };
        },
      );

      let resolveNative: (value: unknown) => void;
      const migrateNative = jest.fn(
        () =>
          new Promise((resolve) => {
            resolveNative = resolve;
          }),
      );
      (getNativeModule as jest.Mock).mockReturnValue({
        migrateLegacyKeys: migrateNative,
      });

      const onProgress = jest.fn();
      const promise = migrateLegacyKeys({ onProgress });

      // Subscription must exist before the native call is made.
      expect(DeviceEventEmitter.addListener).toHaveBeenCalledTimes(1);
      expect(listeners).toHaveLength(1);
      const emit = (event: unknown) => listeners[0]?.(event);

      const captured = (
        migrateNative.mock.calls as unknown as Array<[{ callId: string }]>
      )[0]?.[0];
      expect(captured).toBeDefined();
      const callId = captured!.callId;
      // Events for another call are filtered out.
      emit({ callId: 'other-call', status: 'started' });
      expect(onProgress).not.toHaveBeenCalled();
      // Matching events are forwarded.
      emit({ callId, status: 'started' });
      emit({
        callId,
        status: 'in-progress',
        currentStep: 1,
        totalSteps: 3,
      });
      expect(onProgress).toHaveBeenCalledTimes(2);

      resolveNative!({ type: 'migrated', message: 'done' });
      await expect(promise).resolves.toEqual({
        type: 'migrated',
        message: 'done',
      });
      // Subscription removed after settlement.
      expect(remove).toHaveBeenCalledTimes(1);
      // Late events after settlement are not forwarded.
      emit({ callId, status: 'success' });
      expect(onProgress).toHaveBeenCalledTimes(2);
    });

    it('removes the subscription when native rejects', async () => {
      const listeners: Array<(event: unknown) => void> = [];
      const remove = jest.fn(() => {
        listeners.length = 0;
      });
      (DeviceEventEmitter.addListener as jest.Mock).mockImplementation(
        (_event: unknown, handler: (event: unknown) => void) => {
          listeners.push(handler);
          return { remove };
        },
      );
      const nativeError = {
        error: 'BINDING_MIGRATION_ERROR',
        type: 'binding_error',
        message: 'migration failed',
      };
      (getNativeModule as jest.Mock).mockReturnValue({
        migrateLegacyKeys: jest.fn().mockRejectedValue(nativeError),
      });

      const err = await migrateLegacyKeys({
        onProgress: jest.fn(),
      }).catch((e) => e);
      expect(err).toBeInstanceOf(BindingError);
      expect(err.code).toBe('BINDING_MIGRATION_ERROR');
      expect(remove).toHaveBeenCalledTimes(1);
      expect(listeners).toHaveLength(0);
    });

    it('does not subscribe when onProgress is omitted', async () => {
      const migrateNative = jest.fn().mockResolvedValue({ type: 'not-needed' });
      (getNativeModule as jest.Mock).mockReturnValue({
        migrateLegacyKeys: migrateNative,
      });

      await migrateLegacyKeys();

      expect(DeviceEventEmitter.addListener).not.toHaveBeenCalled();
    });
  });
});
