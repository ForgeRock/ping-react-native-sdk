/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
import {
  fromNativeJourneyResult,
  fromNativeMigrationResult,
  fromNativeUserKeys,
  getNativeModule,
  toNativeBindOptions,
  toNativeConfigOptions,
  toNativeMigrationOptions,
  toNativeSignOptions,
} from './NativeRNPingBinding';
import { DeviceEventEmitter } from 'react-native';
import type { EmitterSubscription } from 'react-native';
import type { LoggerInstance } from '@ping-identity/rn-types';
import type {
  BindingClient,
  BindingClientConfig,
  BindingConfig,
  BindingMigrationOptions,
  BindingMigrationProgressEvent,
  BindingMigrationResult,
  BindingPrompt,
  UserKeyOption,
  BindingJourneyBindOptions,
  BindingJourneyResult,
  BindingJourneySignOptions,
  JourneyInstance,
} from './types';
import { BindingError } from './types';

type PinRequiredEvent = {
  requestId: string;
  title: string;
  subtitle: string;
  description: string;
};

type UserKeyRequiredEvent = {
  requestId: string;
  userKeys: UserKeyOption[];
};

const PIN_REQUIRED_EVENT = 'RNPingBinding_PinRequired';
const USER_KEY_REQUIRED_EVENT = 'RNPingBinding_UserKeyRequired';
const MIGRATION_PROGRESS_EVENT = 'RNPingBinding_MigrationProgress';

let _migrationCallCounter = 0;

function nextMigrationCallId(): string {
  _migrationCallCounter += 1;
  return `migration-${_migrationCallCounter}-${Math.random()
    .toString(36)
    .slice(2, 8)}`;
}

// TODO: Move collectors inside the client instance and route events by requestId so
// multiple concurrent clients with different ui callbacks are each handled correctly.
let _activePinCollector: ((prompt: BindingPrompt) => Promise<string>) | null =
  null;
let _pinListenerSetup = false;

let _activeUserKeySelector:
  | ((keys: UserKeyOption[]) => Promise<UserKeyOption>)
  | null = null;
let _userKeySelectorListenerSetup = false;

function ensurePinListenerSetup(): void {
  if (_pinListenerSetup) return;
  _pinListenerSetup = true;
  DeviceEventEmitter.addListener(
    PIN_REQUIRED_EVENT,
    async (event: PinRequiredEvent) => {
      const collector = _activePinCollector;
      if (!collector) {
        getNativeModule().cancelPin(event.requestId);
        return;
      }
      try {
        const pin = await collector({
          title: event.title,
          subtitle: event.subtitle,
          description: event.description,
        });
        getNativeModule().resolvePin(event.requestId, pin);
      } catch {
        getNativeModule().cancelPin(event.requestId);
      }
    },
  );
}

function ensureUserKeySelectorListenerSetup(): void {
  if (_userKeySelectorListenerSetup) return;
  _userKeySelectorListenerSetup = true;
  DeviceEventEmitter.addListener(
    USER_KEY_REQUIRED_EVENT,
    async (event: UserKeyRequiredEvent) => {
      const selector = _activeUserKeySelector;
      if (!selector) {
        getNativeModule().cancelUserKey(event.requestId);
        return;
      }
      try {
        const selected = await selector(event.userKeys);
        getNativeModule().selectUserKey(event.requestId, selected.id);
      } catch {
        getNativeModule().cancelUserKey(event.requestId);
      }
    },
  );
}

const noopLogger: LoggerInstance = {
  nativeHandle: { id: '' },
  changeLevel: () => {},
  error: () => {},
  warn: () => {},
  info: () => {},
  debug: () => {},
};

/**
 * Creates a reusable Binding client instance.
 *
 * @param config - Runtime binding configuration payload.
 * @returns A Binding client bound to the resolved configuration.
 * @throws Error when the native Binding module is unavailable.
 *
 * @remarks
 * Logger integration is optional and uses `logger(...).nativeHandle.id` when provided.
 */
export function createBindingClient(config: BindingConfig = {}): BindingClient {
  const logger = config.logger ?? noopLogger;

  if (config.ui?.pinCollector) {
    _activePinCollector = config.ui.pinCollector;
    ensurePinListenerSetup();
  }
  if (config.ui?.userKeySelector) {
    _activeUserKeySelector = config.ui.userKeySelector;
    ensureUserKeySelectorListenerSetup();
  }

  const resolvedConfig: BindingClientConfig = {
    loggerId: logger.nativeHandle?.id?.trim() || undefined,
    hasPinCollector: Boolean(config.ui?.pinCollector),
    hasUserKeySelector: Boolean(config.ui?.userKeySelector),
    userKeyStorageId: config.userKeyStorage?.id,
  };

  logger.debug(
    `Binding createClient config ${JSON.stringify(
      { hasLogger: Boolean(resolvedConfig.loggerId) },
      null,
      2,
    )}`,
  );
  logger.info('Binding createClient success');

  return {
    /**
     * Executes an active Journey DeviceBindingCallback.
     *
     * @remarks
     * When the ceremony fails after native binding has started, the rejection
     * exposes the native SDK's `clientError` as `BindingError.clientError`.
     * It is `undefined` when the failure happened before native execution
     * (`BINDING_UI_UNAVAILABLE`, `BINDING_CALLBACK_NOT_FOUND`).
     *
     * @param journey - Active Journey instance.
     * @param options - Optional bind callback execution options.
     * @returns A promise that resolves when callback execution succeeds.
     * @throws {BindingError} When native callback execution fails.
     */
    async bindForJourney(
      journey: JourneyInstance,
      options: BindingJourneyBindOptions = {},
    ): Promise<BindingJourneyResult> {
      logger.info('Binding bindForJourney requested');
      try {
        const journeyId = await journey.getId();
        const result = await getNativeModule().bindForJourney(
          journeyId,
          toNativeBindOptions({
            index: options.index,
            deviceName: options.deviceName,
            signingAlgorithm: options.signingAlgorithm,
            appPin: options.appPin,
            biometric: options.biometric,
            jwt: options.jwt,
          }),
          toNativeConfigOptions(resolvedConfig),
        );
        logger.debug('Binding bindForJourney success');
        return fromNativeJourneyResult(result);
      } catch (error) {
        logger.error('Binding bindForJourney failed');
        throw BindingError.from(error);
      }
    },

    /**
     * Executes an active Journey DeviceSigningVerifierCallback.
     *
     * @remarks
     * When the ceremony fails after native signing has started, the native SDK
     * records a `clientError` on the callback (`Abort`, `Timeout`,
     * `Unsupported` or `ClientNotRegistered`) and the rejection exposes it as
     * `BindingError.clientError`. Catch the rejection and still call
     * `journey.next(...)` so the server can route on it.
     * `BINDING_UI_UNAVAILABLE` and `BINDING_CALLBACK_NOT_FOUND` are rejected
     * before native signing starts: nothing is recorded and `clientError` is
     * `undefined`, so rethrow those instead of submitting. The rejection code
     * for the same failure can differ between iOS and Android.
     *
     * @param journey - Active Journey instance.
     * @param options - Optional sign callback execution options.
     * @returns A promise that resolves when callback execution succeeds.
     * @throws {BindingError} When the ceremony cannot start
     * (`BINDING_UI_UNAVAILABLE`, `BINDING_CALLBACK_NOT_FOUND`) or fails after
     * native signing starts. Reserved claim names are rejected before native
     * signing with `BINDING_INVALID_CONFIG`, type `argument_error`, and no
     * `clientError`.
     *
     * @example
     * ```ts
     * try {
     *   await binding.signForJourney(journey, { index: 0 });
     * } catch (err) {
     *   if (!(err instanceof BindingError) || err.clientError === undefined) {
     *     throw err;
     *   }
     * }
     * await journey.next({});
     * ```
     */
    async signForJourney(
      journey: JourneyInstance,
      options: BindingJourneySignOptions = {},
    ): Promise<BindingJourneyResult> {
      logger.info('Binding signForJourney requested');
      try {
        const nativeOptions = toNativeSignOptions({
          index: options.index,
          claims: options.claims,
          signingAlgorithm: options.signingAlgorithm,
          appPin: options.appPin,
          biometric: options.biometric,
          jwt: options.jwt,
        });
        const journeyId = await journey.getId();
        const result = await getNativeModule().signForJourney(
          journeyId,
          nativeOptions,
          toNativeConfigOptions(resolvedConfig),
        );
        logger.debug('Binding signForJourney success');
        return fromNativeJourneyResult(result);
      } catch (error) {
        logger.error('Binding signForJourney failed');
        throw BindingError.from(error);
      }
    },
  };
}

/**
 * Returns all locally stored device binding keys.
 *
 * @returns A promise resolving to an array of stored user key options.
 * @throws BindingError when the native module is unavailable or the operation fails.
 */
export async function getAllKeys(): Promise<UserKeyOption[]> {
  try {
    const result = await getNativeModule().getAllKeys();
    return fromNativeUserKeys(result);
  } catch (error) {
    throw BindingError.from(error);
  }
}

/**
 * Deletes a single locally stored device binding key.
 *
 * @param key - The user key option to delete, as returned by {@link getAllKeys}.
 * @returns A promise that resolves when the key has been deleted.
 * @throws BindingError when the key is not found or deletion fails.
 */
export async function deleteKey(key: UserKeyOption): Promise<void> {
  try {
    await getNativeModule().deleteKey(key.userId, key.id);
  } catch (error) {
    throw BindingError.from(error);
  }
}

/**
 * Deletes all locally stored device binding keys.
 *
 * @returns A promise that resolves when all keys have been deleted.
 * @throws BindingError when the native module is unavailable or the operation fails.
 */
export async function deleteAllKeys(): Promise<void> {
  try {
    await getNativeModule().deleteAllKeys();
  } catch (error) {
    throw BindingError.from(error);
  }
}

/**
 * Migrates legacy ForgeRock device binding keys into the new SDK storage.
 *
 * @param options - Optional migration options.
 * @returns A promise resolving to a {@link BindingMigrationResult}.
 * @throws BindingError when the native module is unavailable or migration fails.
 *
 * @remarks
 * Call this before creating any Journey client or running bind/sign on iOS.
 * The native iOS SDK auto-migrates (without an access group) at first Journey
 * creation, bind, or sign, and its run-once marker would then skip a later
 * migration that specifies `accessGroup`.
 *
 * On Android, migration also runs automatically at app startup with no
 * app-developer code; this explicit call is idempotent and is useful for
 * surfacing progress or a migration outcome to the user.
 *
 * Only Android emits progress events to `onProgress`; iOS emits none because
 * its native migration has no progress primitive.
 * `message` on a `migrated` result is Android-only.
 */
export async function migrateLegacyKeys(
  options: BindingMigrationOptions = {},
): Promise<BindingMigrationResult> {
  const logger = options.logger ?? noopLogger;
  const callId = nextMigrationCallId();
  const resolvedConfig: BindingClientConfig = {
    loggerId: logger.nativeHandle?.id?.trim() || undefined,
    userKeyStorageId: options.userKeyStorage?.id,
  };

  logger.debug('Binding migrateLegacyKeys requested');

  let subscription: EmitterSubscription | null = null;
  if (options.onProgress) {
    const onProgress = options.onProgress;
    subscription = DeviceEventEmitter.addListener(
      MIGRATION_PROGRESS_EVENT,
      (event: BindingMigrationProgressEvent) => {
        if (event?.callId !== callId) return;
        onProgress(event);
      },
    );
  }

  try {
    const result = await getNativeModule().migrateLegacyKeys(
      toNativeMigrationOptions({
        callId,
        accessGroup: options.accessGroup,
        cleanupLegacyData: options.cleanupLegacyData,
      }),
      toNativeConfigOptions(resolvedConfig),
    );
    logger.info('Binding migrateLegacyKeys succeeded');
    return fromNativeMigrationResult(result);
  } catch (error) {
    logger.error('Binding migrateLegacyKeys failed');
    throw BindingError.from(error);
  } finally {
    subscription?.remove();
  }
}

export { BindingError } from './types';
export type {
  BindingAppPinConfig,
  BindingBiometricAndroidConfig,
  BindingBiometricBindConfig,
  BindingBiometricIosBindConfig,
  BindingBiometricIosSignConfig,
  BindingBiometricSignConfig,
  BindingClient,
  BindingClientConfig,
  BindingClientErrorName,
  BindingConfig,
  BindingErrorCode,
  BindingJourneyBindOptions,
  BindingJourneyResult,
  BindingJourneySignOptions,
  BindingJwtConfig,
  BindingMigrationOptions,
  BindingMigrationProgressEvent,
  BindingMigrationResult,
  BindingPrompt,
  BindingUiConfig,
  UserKeyOption,
  UserKeyStorage,
  JourneyInstance,
} from './types';
