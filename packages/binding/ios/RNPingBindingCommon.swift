/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
import Foundation
import PingJourneyPlugin
import PingBinding
import PingStorage
import PingLogger
import React
import RNPingCore

/// Actor that owns all pending PIN and user-key completion handlers.
/// Replaces the previous NSLock + nonisolated(unsafe) static vars pattern.
actor BindingEventStore {
  static let shared = BindingEventStore()

  private var pendingPinRequests: [String: @Sendable (String?) -> Void] = [:]
  private var pendingUserKeyRequests: [String: @Sendable (String?) -> Void] = [:]

  func storePinCompletion(requestId: String, completion: @escaping @Sendable (String?) -> Void) {
    pendingPinRequests[requestId] = completion
  }

  func resolvePin(requestId: String, pin: String) {
    pendingPinRequests.removeValue(forKey: requestId)?(pin)
  }

  func cancelPin(requestId: String) {
    pendingPinRequests.removeValue(forKey: requestId)?(nil)
  }

  func storeUserKeyCompletion(requestId: String, completion: @escaping @Sendable (String?) -> Void) {
    pendingUserKeyRequests[requestId] = completion
  }

  func resolveUserKey(requestId: String, keyId: String) {
    pendingUserKeyRequests.removeValue(forKey: requestId)?(keyId)
  }

  func cancelUserKey(requestId: String) {
    pendingUserKeyRequests.removeValue(forKey: requestId)?(nil)
  }
}

/// Shared device binding and signing-verifier execution logic for React Native iOS bridges.
///
/// Delegates to focused extension files:
/// - `BindingEventBridge.swift`  — bridge collectors and event emission
/// - `BindingOptionParser.swift` — option/config parsing and DeviceBindingConfig application
/// - `BindingErrorMapper.swift`  — error code resolution and journey result payload
///
/// PIN and user-key completion state is owned by `BindingEventStore` (actor).
@objcMembers
public class RNPingBindingCommon: NSObject {

  /// Posts a `RNPingBinding_NativeEmit` notification that the ObjC emitter gate forwards to
  /// `RCTDeviceEventEmitter`, making it available to JS `DeviceEventEmitter` on both architectures.
  ///
  /// - Parameters:
  ///   - name: The event name (e.g. `RNPingBinding_PinRequired`).
  ///   - body: The event payload dictionary.
  static func emitEvent(_ name: String, body: [String: Any]) {
    NotificationCenter.default.post(
      name: nativeEmitNotification,
      object: nil,
      userInfo: ["eventName": name, "eventBody": body]
    )
  }

  /// Fulfils the pending PIN request identified by `requestId` with the provided `pin`.
  /// Called from the JS-facing ObjC bridge when the user confirms a PIN.
  @objc public static func resolvePin(requestId: String, pin: String) {
    Task { await BindingEventStore.shared.resolvePin(requestId: requestId, pin: pin) }
  }

  /// Cancels the pending PIN request identified by `requestId` (completes with `nil`).
  /// Called from the JS-facing ObjC bridge when the user dismisses the PIN dialog.
  @objc public static func cancelPin(requestId: String) {
    Task { await BindingEventStore.shared.cancelPin(requestId: requestId) }
  }

  /// Fulfils the pending user-key selection request identified by `requestId` with `keyId`.
  /// Called from the JS-facing ObjC bridge when the user selects a key.
  @objc public static func resolveUserKey(requestId: String, keyId: String) {
    Task { await BindingEventStore.shared.resolveUserKey(requestId: requestId, keyId: keyId) }
  }

  /// Cancels the pending user-key selection request identified by `requestId` (completes with `nil`).
  /// Called from the JS-facing ObjC bridge when the user dismisses the key selector.
  @objc public static func cancelUserKey(requestId: String) {
    Task { await BindingEventStore.shared.cancelUserKey(requestId: requestId) }
  }

  // MARK: - Journey operations

  /// Executes a `DeviceBindingCallback` for the active journey identified by `journeyId`.
  ///
  /// - Parameters:
  ///   - journeyId: The identifier of the active journey session.
  ///   - options: Binding options (deviceName, appPin, biometric, jwt).
  ///   - config: Per-call config (loggerId, hasPinCollector, userKeyStorageId).
  ///   - resolver: Promise resolver called on success with `{ "type": "success" }`.
  ///   - rejecter: Promise rejecter called on failure with a `BindingErrorCode`.
  @objc
  @MainActor
  public static func bindForJourney(
    _ journeyId: String,
    options: NSDictionary,
    config: NSDictionary,
    resolver: @escaping RCTPromiseResolveBlock,
    rejecter: @escaping RCTPromiseRejectBlock
  ) {
    let handlers = PromiseBridge<NSDictionary>(resolver: resolver, rejecter: rejecter)
    if journeyId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      handlers.reject(GenericError(
        type: .argumentError,
        error: BindingErrorCode.callbackNotFound.rawValue,
        message: "Journey id must not be empty for device binding."
      ))
      return
    }

    let callbackIndex = parseCallbackIndex(options)
    let loggerId = parseLoggerId(config)
    let hasPinCollector = config["hasPinCollector"] as? Bool == true
    let userKeyStorageId = parseStringConfig(config, key: "userKeyStorageId")

    guard PresentationAnchorResolver.resolveForegroundWindowAnchor() != nil else {
      handlers.reject(GenericError(
        type: .bindingError,
        error: BindingErrorCode.uiUnavailable.rawValue,
        message: "No active application window is available for Journey device binding."
      ))
      return
    }

    Task { @MainActor in
      guard let callback = await resolveDeviceBindingCallback(journeyId: journeyId, index: callbackIndex) else {
        handlers.reject(GenericError(
          type: .stateError,
          error: BindingErrorCode.callbackNotFound.rawValue,
          message: "No active DeviceBindingCallback found for journey \(journeyId)."
        ))
        return
      }
      let jsDeviceName = parseStringOption(options, key: "deviceName")
      let resolvedLogger = await resolveLoggerFromCore(loggerId)
      let parsedAppPin = parseAppPinOptions(options)
      let parsedBiometric = parseBiometricOptions(options)
      let parsedJwt = parseJwtOptions(options)
      let resolvedUserKeyStorage = await resolveUserKeyStorageFromCore(userKeyStorageId)

      // TODO-PARITY SDKS-5815: Native success retains the previous clientError;
      // no public reset is available. Do not retry the same callback after a failure.
      let result = await callback.bind { @Sendable config in
        setLoggerIfSupported(config as AnyObject, logger: resolvedLogger)
        if let name = jsDeviceName { config.deviceName = name }
        applyCommonBindingConfig(
          nativeConfig: config, appPin: parsedAppPin, biometric: parsedBiometric,
          jwt: parsedJwt, resolvedUserKeyStorage: resolvedUserKeyStorage
        )
        if hasPinCollector {
          let bridgeConfig = buildBridgeAppPinConfig(
            title: callback.title,
            subtitle: callback.subtitle,
            description: callback.description,
            appPin: parsedAppPin
          )
          config.authenticatorConfig = bridgeConfig
        }
      }
      switch result {
      case .success:
        handlers.resolve(createJourneyResultPayload(type: "success"))
      case .failure(let error):
        let rejection = makeRejection(for: error, defaultCode: .bindError) {
          resolvedLogger?.w($0, error: nil)
        }
        handlers.reject(rejection.error, underlying: rejection.underlying)
      }
    }
  }

  /// Executes a `DeviceSigningVerifierCallback` for the active journey identified by `journeyId`.
  ///
  /// - Parameters:
  ///   - journeyId: The identifier of the active journey session.
  ///   - options: Signing options (claims, appPin, biometric, jwt).
  ///   - config: Per-call config (loggerId, hasPinCollector, hasUserKeySelector, userKeyStorageId).
  ///   - resolver: Promise resolver called on success with `{ "type": "success" }`.
  ///   - rejecter: Promise rejecter called on failure with a `BindingErrorCode`.
  @objc
  @MainActor
  public static func signForJourney(
    _ journeyId: String,
    options: NSDictionary,
    config: NSDictionary,
    resolver: @escaping RCTPromiseResolveBlock,
    rejecter: @escaping RCTPromiseRejectBlock
  ) {
    let handlers = PromiseBridge<NSDictionary>(resolver: resolver, rejecter: rejecter)
    if journeyId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      handlers.reject(GenericError(
        type: .argumentError,
        error: BindingErrorCode.callbackNotFound.rawValue,
        message: "Journey id must not be empty for device signing."
      ))
      return
    }

    let callbackIndex = parseCallbackIndex(options)
    let loggerId = parseLoggerId(config)
    let hasPinCollector = config["hasPinCollector"] as? Bool == true
    let hasUserKeySelector = config["hasUserKeySelector"] as? Bool == true
    let userKeyStorageId = parseStringConfig(config, key: "userKeyStorageId")

    guard PresentationAnchorResolver.resolveForegroundWindowAnchor() != nil else {
      handlers.reject(GenericError(
        type: .bindingError,
        error: BindingErrorCode.uiUnavailable.rawValue,
        message: "No active application window is available for Journey device signing."
      ))
      return
    }

    Task { @MainActor in
      guard let callback = await resolveDeviceSigningVerifierCallback(journeyId: journeyId, index: callbackIndex) else {
        handlers.reject(GenericError(
          type: .stateError,
          error: BindingErrorCode.callbackNotFound.rawValue,
          message: "No active DeviceSigningVerifierCallback found for journey \(journeyId)."
        ))
        return
      }
      // `[String: Any]` is not Sendable in strict concurrency, but the dict
      // is constructed locally from JS primitives and only read inside the
      // closure — safe to bridge with `nonisolated(unsafe)`.
      nonisolated(unsafe) let jsClaims = parseClaims(options)
      let resolvedLogger = await resolveLoggerFromCore(loggerId)
      let parsedAppPin = parseAppPinOptions(options)
      let parsedBiometric = parseBiometricOptions(options)
      let parsedJwt = parseJwtOptions(options)
      let resolvedUserKeyStorage = await resolveUserKeyStorageFromCore(userKeyStorageId)

      // TODO-PARITY SDKS-5815: Native success retains the previous clientError;
      // no public reset is available. Do not retry the same callback after a failure.
      let result = await callback.sign { @Sendable config in
        setLoggerIfSupported(config as AnyObject, logger: resolvedLogger)
        if !jsClaims.isEmpty { config.claims = jsClaims }
        applyCommonBindingConfig(
          nativeConfig: config, appPin: parsedAppPin, biometric: parsedBiometric,
          jwt: parsedJwt, resolvedUserKeyStorage: resolvedUserKeyStorage
        )
        if hasPinCollector {
          let bridgeConfig = buildBridgeAppPinConfig(
            title: callback.title,
            subtitle: callback.subtitle,
            description: callback.description,
            appPin: parsedAppPin
          )
          config.authenticatorConfig = bridgeConfig
        }
        if hasUserKeySelector {
          config.userKeySelector = BridgeUserKeySelector()
        }
      }
      switch result {
      case .success:
        handlers.resolve(createJourneyResultPayload(type: "success"))
      case .failure(let error):
        let rejection = makeRejection(for: error, defaultCode: .signError) {
          resolvedLogger?.w($0, error: nil)
        }
        handlers.reject(rejection.error, underlying: rejection.underlying)
      }
    }
  }

  // MARK: - Key management

  /// Returns all locally stored device binding keys as a JS array.
  ///
  /// Each element is a dict with `id`, `userId`, `username`, and `authenticationType`.
  ///
  /// - Parameters:
  ///   - resolver: Promise resolver called with the array on success.
  ///   - rejecter: Promise rejecter called with `BINDING_KEY_READ_ERROR` on failure.
  @objc
  public static func getAllKeys(
    resolver: @escaping RCTPromiseResolveBlock,
    rejecter: @escaping RCTPromiseRejectBlock
  ) {
    let handlers = PromiseBridge<NSArray>(resolver: resolver, rejecter: rejecter)
    Task {
      do {
        let keys = try await BindingModule.getAllKeys()
        let result: NSArray = keys.map { RNPingBindingCommon.serializeUserKey($0) } as NSArray
        handlers.resolve(result)
      } catch {
        handlers.reject(
          GenericError(type: .bindingError, error: BindingErrorCode.keyReadError.rawValue, message: error.localizedDescription),
          underlying: error as NSError
        )
      }
    }
  }

  /// Converts a `UserKey` into a bridge-safe dictionary for the JS layer.
  ///
  /// Extracted from the `getAllKeys` inline closure so tests can assert bridge key names directly.
  static func serializeUserKey(_ key: UserKey) -> [String: Any] {
    ["id": key.id, "userId": key.userId, "username": key.username, "authenticationType": key.authType.rawValue]
  }

  /// Deletes the device binding key identified by `userId` and `keyId` from the Keychain.
  ///
  /// - Parameters:
  ///   - userId: The user ID associated with the key.
  ///   - keyId: The unique key ID.
  ///   - resolver: Promise resolver called with `null` on success.
  ///   - rejecter: Promise rejecter called with `BINDING_KEY_DELETE_ERROR` when the key is not found
  ///     or deletion fails.
  @objc
  public static func deleteKey(
    userId: String,
    keyId: String,
    resolver: @escaping RCTPromiseResolveBlock,
    rejecter: @escaping RCTPromiseRejectBlock
  ) {
    let handlers = PromiseBridge<NSNull>(resolver: resolver, rejecter: rejecter)
    Task {
      do {
        let keys = try await BindingModule.getAllKeys()
        guard let key = keys.first(where: { $0.id == keyId && $0.userId == userId }) else {
          handlers.reject(GenericError(
            type: .stateError,
            error: BindingErrorCode.keyDeleteError.rawValue,
            message: "No binding key found."
          ))
          return
        }
        try await BindingModule.deleteKey(key)
        handlers.resolve(NSNull())
      } catch {
        handlers.reject(
          GenericError(type: .bindingError, error: BindingErrorCode.keyDeleteError.rawValue, message: error.localizedDescription),
          underlying: error as NSError
        )
      }
    }
  }

  /// Deletes all locally stored device binding keys from the Keychain.
  ///
  /// - Parameters:
  ///   - resolver: Promise resolver called with `null` on success.
  ///   - rejecter: Promise rejecter called with `BINDING_KEY_DELETE_ERROR` on failure.
  @objc
  public static func deleteAllKeys(
    resolver: @escaping RCTPromiseResolveBlock,
    rejecter: @escaping RCTPromiseRejectBlock
  ) {
    let handlers = PromiseBridge<NSNull>(resolver: resolver, rejecter: rejecter)
    Task {
      do {
        try await BindingModule.deleteAllKeys()
        handlers.resolve(NSNull())
      } catch {
        handlers.reject(
          GenericError(type: .bindingError, error: BindingErrorCode.keyDeleteError.rawValue, message: error.localizedDescription),
          underlying: error as NSError
        )
      }
    }
  }

  // MARK: - Legacy key migration

  /// Migrates legacy ForgeRock device binding keys into the new SDK storage.
  ///
  /// The native SDK also auto-migrates (without an access group) at first
  /// Journey creation, bind, or sign. Call this before any Journey activity
  /// when the legacy app used a keychain access group.
  ///
  /// - Parameters:
  ///   - options: Migration options (callId, accessGroup, cleanupLegacyData).
  ///   - config: Per-call config (loggerId, userKeyStorageId).
  ///   - resolver: Promise resolver called with a `{ "type": "migrated" | "not-needed" }` payload.
  ///   - rejecter: Promise rejecter called with `BINDING_MIGRATION_ERROR` on failure.
  ///
  /// - Note: iOS emits no migration progress events because the native SDK has
  ///   no progress primitive. Android emits intermediate progress events.
  @objc
  public static func migrateLegacyKeys(
    _ options: NSDictionary,
    config: NSDictionary,
    resolver: @escaping RCTPromiseResolveBlock,
    rejecter: @escaping RCTPromiseRejectBlock
  ) {
    let handlers = PromiseBridge<NSDictionary>(resolver: resolver, rejecter: rejecter)
    let loggerId = parseStringConfig(config, key: "loggerId")
    let userKeyStorageId = parseStringConfig(config, key: "userKeyStorageId")
    let parsed: (callId: String, accessGroup: String, cleanupLegacyData: Bool?)
    do {
      parsed = try parseMigrationOptions(options)
      try validateMigrationConfig(config)
    } catch {
      handlers.reject(GenericError(
        type: .argumentError,
        error: BindingErrorCode.invalidConfig.rawValue,
        message: error.localizedDescription
      ))
      return
    }

    Task {
      let accessGroup = parsed.accessGroup.isEmpty ? nil : parsed.accessGroup
      let cleanup = parsed.cleanupLegacyData ?? true
      do {
        let logger = await resolveLoggerFromCore(loggerId)
        let destinationStorage = (try await resolveMigrationStorageConfig(userKeyStorageId))?.storage
          ?? UserKeyStorageConfig().storage

        let didMigrate = try await LegacyMigrationCoordinator.shared.run {
          guard try legacyMigrationDataExists(accessGroup: accessGroup) else {
            return false
          }
          let didMigrate = try await executeMigration(destination: destinationStorage) { storage in
            try await BindingMigration.migrate(
              accessGroup: accessGroup,
              logger: logger,
              cleanupLegacyData: cleanup,
              storageConfig: UserKeyStorageConfig(storage: storage)
            )
          }
          try verifyMigrationCleanupIfRequested(cleanup) {
            try legacyMigrationDataExists(accessGroup: accessGroup)
          }
          return didMigrate
        }
        handlers.resolve(["type": didMigrate ? "migrated" : "not-needed"])
      } catch let error as MigrationError {
        switch mapMigrationError(error, legacyDataExists: {
          try legacyMigrationDataExists(accessGroup: accessGroup)
        }) {
        case .notNeeded:
          handlers.resolve(["type": "not-needed"])
        case .failure(let code, let message):
          handlers.reject(GenericError(
            type: .bindingError,
            error: code.rawValue,
            message: message
          ), underlying: error as NSError)
        }
      } catch let error as MigrationOptionValidationError {
        handlers.reject(GenericError(
          type: .argumentError,
          error: BindingErrorCode.invalidConfig.rawValue,
          message: error.message
        ))
      } catch {
        handlers.reject(GenericError(
          type: .bindingError,
          error: BindingErrorCode.migrationError.rawValue,
          message: error.localizedDescription
        ), underlying: error as NSError)
      }
    }
  }

  // MARK: - Callback resolvers

  /// Fetches the `DeviceBindingCallback` at `index` from the active journey session.
  private static func resolveDeviceBindingCallback(journeyId: String, index: Int) async -> DeviceBindingCallback? {
    guard let callbacks = await CoreRuntime.resolveJourneyCallbacks(journeyId) else { return nil }
    let matching = callbacks.compactMap { $0 as? DeviceBindingCallback }
    guard index >= 0, index < matching.count else { return nil }
    return matching[index]
  }

  /// Fetches the `DeviceSigningVerifierCallback` at `index` from the active journey session.
  private static func resolveDeviceSigningVerifierCallback(journeyId: String, index: Int) async -> DeviceSigningVerifierCallback? {
    guard let callbacks = await CoreRuntime.resolveJourneyCallbacks(journeyId) else { return nil }
    let matching = callbacks.compactMap { $0 as? DeviceSigningVerifierCallback }
    guard index >= 0, index < matching.count else { return nil }
    return matching[index]
  }

  /// Builds App PIN config for JS collector while preserving callback prompt text as the baseline.
  /// Optional JS `appPin.prompt` values may override callback prompt fields.
  private static func buildBridgeAppPinConfig(
    title: String,
    subtitle: String,
    description: String,
    appPin: ParsedAppPinOptions?
  ) -> AppPinConfig {
    let bridgeConfig = AppPinConfig(pinCollector: BridgePinCollector())
    bridgeConfig.prompt = Prompt(title: title, subtitle: subtitle, description: description)
    if let appPin { configureAppPinConfig(bridgeConfig, appPin: appPin) }
    return bridgeConfig
  }

  /// Parses migration options from the JS payload.
  ///
  /// - Parameter payload: Options dict (`callId`, `accessGroup`, `cleanupLegacyData`).
  /// - Returns: Parsed values; `callId` is accepted for payload symmetry with
  ///   Android progress events but unused on iOS (no native progress primitive).
  /// - Throws: `MigrationOptionValidationError` for a supplied value of the wrong type.
  static func parseMigrationOptions(
    _ payload: NSDictionary
  ) throws -> (callId: String, accessGroup: String, cleanupLegacyData: Bool?) {
    try validateStringMigrationOption(payload, key: "callId")
    try validateStringMigrationOption(payload, key: "accessGroup")
    if let cleanup = payload["cleanupLegacyData"],
       !(cleanup is NSNull), !(cleanup is Bool) {
      throw MigrationOptionValidationError("cleanupLegacyData must be a boolean when supplied.")
    }
    return (
      callId: payload["callId"] as? String ?? "",
      accessGroup: (payload["accessGroup"] as? String ?? "")
        .trimmingCharacters(in: .whitespacesAndNewlines),
      cleanupLegacyData: payload["cleanupLegacyData"] as? Bool
    )
  }

  /// Verifies that an optional migration string has the expected native bridge type.
  /// - Parameters:
  ///   - payload: JS migration options.
  ///   - key: Option name to validate.
  /// - Throws: `MigrationOptionValidationError` for a non-null, non-string value.
  private static func validateStringMigrationOption(_ payload: NSDictionary, key: String) throws {
    if let value = payload[key], !(value is NSNull), !(value is String) {
      throw MigrationOptionValidationError("\(key) must be a string when supplied.")
    }
  }

  /// Validates the resolved per-call migration configuration.
  /// - Parameter config: Registered storage and logger identifiers supplied by the JS facade.
  /// - Throws: `MigrationOptionValidationError` for a non-string storage identifier.
  static func validateMigrationConfig(_ config: NSDictionary) throws {
    try validateStringMigrationOption(config, key: "userKeyStorageId")
  }

  /// Bridge outcome for a native `MigrationError`.
  enum MigrationErrorOutcome {
    /// No migration is needed for this invocation.
    case notNeeded
    /// Migration failed; carries the rejection code and message.
    case failure(code: BindingErrorCode, message: String)
  }

  /// Maps a native `MigrationError` to a bridge outcome.
  ///
  /// - Parameters:
  ///   - error: Native migration error.
  ///   - legacyDataExists: Throwing metadata probe used to verify native `noLegacyDataFound`.
  /// - Returns: Confirmed absence, a prior-attempt outcome, or a migration failure.
  ///
  /// Native `migrate()` currently returns early when its attempted flag is set.
  /// `alreadyMigrated` is mapped defensively in case another SDK version throws it.
  static func mapMigrationError(
    _ error: MigrationError,
    legacyDataExists: () throws -> Bool
  ) -> MigrationErrorOutcome {
    switch error {
    case .noLegacyDataFound:
      do {
        if try legacyDataExists() {
          return .failure(
            code: .migrationError,
            message: "Native migration reported no legacy data, but legacy metadata remains."
          )
        }
        return .notNeeded
      } catch {
        return .failure(code: .migrationError, message: error.localizedDescription)
      }
    case .alreadyMigrated:
      return .notNeeded
    case .failedToReadLegacyKeys(let underlying), .failedToSaveKeys(let underlying):
      // The native SDK wraps some destination write failures as failedToReadLegacyKeys.
      return .failure(code: .migrationError, message: "Device binding migration failed: \(underlying.localizedDescription)")
    case .failedToDeleteLegacyData(let underlying):
      return .failure(code: .migrationError, message: "Failed to delete legacy keychain data: \(underlying.localizedDescription)")
    case .invalidLegacyData(let detail):
      return .failure(code: .migrationError, message: "Invalid legacy binding data: \(detail)")
    }
  }

  /// Resolves the custom `UserKeyStorageConfig` for migration from the
  /// registered storage handle, mirroring bind/sign storage resolution.
  /// - Throws: `MigrationOptionValidationError` when a supplied identifier is not registered.
  static func resolveMigrationStorageConfig(_ userKeyStorageId: String?) async throws -> UserKeyStorageConfig? {
    guard let userKeyStorageId, !userKeyStorageId.isEmpty else { return nil }
    guard let storage = await resolveUserKeyStorageFromCore(userKeyStorageId) else {
      throw MigrationOptionValidationError(
        "No registered user-key storage configuration exists for this handle."
      )
    }
    return userKeyStorageConfig(storage)
  }

#if DEBUG
  public static func _test_buildBridgePrompt(_ payload: NSDictionary) -> NSDictionary {
    let title = (payload["title"] as? String) ?? ""
    let subtitle = (payload["subtitle"] as? String) ?? ""
    let description = (payload["description"] as? String) ?? ""
    let appPin = parseAppPinOptions(payload)
    let config = buildBridgeAppPinConfig(
      title: title,
      subtitle: subtitle,
      description: description,
      appPin: appPin
    )
    return [
      "promptTitle": config.prompt.title,
      "promptSubtitle": config.prompt.subtitle,
      "promptDescription": config.prompt.description,
    ]
  }
#endif
}
