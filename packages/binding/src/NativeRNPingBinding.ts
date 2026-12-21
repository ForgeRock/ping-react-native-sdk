/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
import type { TurboModule } from 'react-native';
import { NativeModules, TurboModuleRegistry } from 'react-native';
import { BindingError } from './types';
import type {
  BindingClientConfig,
  BindingJourneyBindOptions,
  BindingJourneyResult,
  BindingJourneySignOptions,
  BindingMigrationResult,
  UserKeyOption,
} from './types';

/**
 * Native module specification for RNPingBinding.
 *
 * Defines the interface contract for the native Binding module.
 * Extends TurboModule for New Architecture (Fabric) support.
 *
 * This interface is implemented by native code on both iOS and Android platforms,
 * providing device binding and signing-verifier capabilities.
 *
 * @interface
 */
/* eslint-disable @typescript-eslint/no-wrapper-object-types -- RN TurboModule codegen requires Object in native spec signatures. */
export interface Spec extends TurboModule {
  /**
   * Executes a Journey-scoped DeviceBindingCallback resolved from a Journey instance id.
   *
   * @remarks
   * When the ceremony fails after native execution has started, the rejection carries
   * an optional `userInfo.clientError` string. It is absent for rejections raised before
   * native execution (`BINDING_UI_UNAVAILABLE`, `BINDING_CALLBACK_NOT_FOUND`).
   *
   * @param journeyId - Native Journey instance id.
   * @param options - Bind callback execution options.
   * @param config - Per-client binding runtime configuration payload.
   * @returns A promise that resolves to a Journey success payload.
   * @throws A native bridge rejection when binding cannot start or fails during
   * native execution.
   */
  bindForJourney(
    journeyId: string,
    options: Object,
    config: Object,
  ): Promise<Object>;

  /**
   * Executes a Journey-scoped DeviceSigningVerifierCallback resolved from a Journey instance id.
   *
   * @remarks
   * When the ceremony fails after native signing has started, the rejection carries
   * an optional `userInfo.clientError` string. It is absent for rejections raised before
   * native signing (`BINDING_UI_UNAVAILABLE`, `BINDING_CALLBACK_NOT_FOUND`).
   *
   * @param journeyId - Native Journey instance id.
   * @param options - Sign callback execution options.
   * @param config - Per-client binding runtime configuration payload.
   * @returns A promise that resolves to a Journey success payload.
   * @throws A native bridge rejection when signing cannot start or fails during
   * native execution.
   */
  signForJourney(
    journeyId: string,
    options: Object,
    config: Object,
  ): Promise<Object>;

  /**
   * Resolves a pending PIN collection request with the user-entered PIN.
   *
   * @param requestId - Opaque request id emitted with RNPingBinding_PinRequired.
   * @param pin - The PIN string entered by the user.
   */
  resolvePin(requestId: string, pin: string): void;

  /**
   * Cancels a pending PIN collection request.
   *
   * @param requestId - Opaque request id emitted with RNPingBinding_PinRequired.
   */
  cancelPin(requestId: string): void;

  /**
   * Resolves a pending user key selection request with the selected key id.
   *
   * @param requestId - Opaque request id emitted with RNPingBinding_UserKeyRequired.
   * @param keyId - The `id` of the selected UserKeyOption.
   */
  selectUserKey(requestId: string, keyId: string): void;

  /**
   * Cancels a pending user key selection request.
   *
   * @param requestId - Opaque request id emitted with RNPingBinding_UserKeyRequired.
   */
  cancelUserKey(requestId: string): void;

  /**
   * Returns all locally stored device binding keys.
   *
   * @returns A promise resolving to an array of stored user key payloads.
   */
  getAllKeys(): Promise<Object>;

  /**
   * Deletes a single locally stored device binding key by userId and keyId.
   *
   * @param userId - The user identifier associated with the key.
   * @param keyId - The unique key identifier (kid).
   * @returns A promise that resolves when the key has been deleted.
   */
  deleteKey(userId: string, keyId: string): Promise<Object>;

  /**
   * Deletes all locally stored device binding keys.
   *
   * @returns A promise that resolves when all keys have been deleted.
   */
  deleteAllKeys(): Promise<Object>;

  /**
   * Migrates legacy ForgeRock device binding keys into the new SDK storage.
   *
   * @param options - Migration options payload (callId, accessGroup, cleanupLegacyData).
   * @param config - Per-call binding runtime configuration payload.
   * @returns A promise resolving to a migration result payload.
   */
  migrateLegacyKeys(options: Object, config: Object): Promise<Object>;
}
/* eslint-enable @typescript-eslint/no-wrapper-object-types */

/**
 * Native configuration shape sent over the bridge.
 */
export type NativeBindingConfig = {
  /** Optional native logger handle id resolved by JavaScript. */
  loggerId?: string;
  /** Optional registered user-key storage handle id. */
  userKeyStorageId?: string;
};

/**
 * Resolves the native module by probing TurboModule first, then falling back to the classic bridge module.
 * Result is cached — the native module does not change at runtime.
 *
 * @returns The resolved native binding module.
 * @throws Error when the native module is unavailable.
 */
let _nativeModule: Spec | null = null;
export function getNativeModule(): Spec {
  if (_nativeModule) return _nativeModule;

  const turbo = TurboModuleRegistry.get<Spec>('RNPingBinding');
  if (turbo) {
    _nativeModule = turbo;
    return _nativeModule;
  }

  const classic = NativeModules.RNPingBindingClassic as Spec | undefined;
  if (classic) {
    _nativeModule = classic;
    return _nativeModule;
  }

  const availableModules =
    '\nAvailable NativeModules: ' + JSON.stringify(Object.keys(NativeModules));
  throw new Error(
    '[@ping-identity/rn-binding] Native module RNPingBinding not found.\n' +
      'Ensure the library is linked correctly and the app has been rebuilt.' +
      availableModules,
  );
}

/**
 * Casts bind options to a codegen-compatible object.
 *
 * @param options - Journey bind callback execution options.
 * @returns Codegen-compatible object.
 */
export function toNativeBindOptions(
  options: BindingJourneyBindOptions,
): Record<string, unknown> {
  return options as unknown as Record<string, unknown>;
}

const RESERVED_CLAIM_NAMES = new Set([
  'sub',
  'exp',
  'iat',
  'nbf',
  'iss',
  'challenge',
]);

/**
 * Casts sign options to a codegen-compatible object after validating custom claims.
 *
 * @param options - Journey sign callback execution options.
 * @returns Codegen-compatible object.
 * @throws {BindingError} With code `BINDING_INVALID_CONFIG` and type
 * `argument_error` when custom claims contain a reserved JWT claim name.
 */
export function toNativeSignOptions(
  options: BindingJourneySignOptions,
): Record<string, unknown> {
  const reservedClaimNames = Object.keys(options.claims ?? {}).filter((name) =>
    RESERVED_CLAIM_NAMES.has(name),
  );
  if (reservedClaimNames.length > 0) {
    throw new BindingError(
      `Reserved claim names are not allowed: ${reservedClaimNames.join(', ')}`,
      'BINDING_INVALID_CONFIG',
      'argument_error',
    );
  }
  return options as unknown as Record<string, unknown>;
}

/**
 * Casts configure options to a codegen-compatible object.
 *
 * @param config - Resolved per-client binding configuration.
 * @returns Codegen-compatible object.
 */
export function toNativeConfigOptions(
  config: BindingClientConfig,
): Record<string, unknown> {
  return config as unknown as Record<string, unknown>;
}

/**
 * Casts the native payload to a Journey success result type.
 *
 * @param result - Native result payload.
 * @returns Typed Journey result.
 */
export function fromNativeJourneyResult(result: object): BindingJourneyResult {
  return result as unknown as BindingJourneyResult;
}

/**
 * Casts the native user keys array payload to a typed array.
 *
 * @param result - Native result payload.
 * @returns Typed array of user key options.
 */
export function fromNativeUserKeys(result: object): UserKeyOption[] {
  return result as unknown as UserKeyOption[];
}

/**
 * Casts migration options to a codegen-compatible object.
 *
 * @param options - Migration options including the call identifier.
 * @returns Codegen-compatible object.
 */
export function toNativeMigrationOptions(options: {
  callId: string;
  accessGroup?: string;
  cleanupLegacyData?: boolean;
}): Record<string, unknown> {
  return options as unknown as Record<string, unknown>;
}

/**
 * Casts the native payload to a typed migration result.
 *
 * @param result - Native result payload.
 * @returns Typed migration result.
 */
export function fromNativeMigrationResult(
  result: object,
): BindingMigrationResult {
  return result as unknown as BindingMigrationResult;
}
