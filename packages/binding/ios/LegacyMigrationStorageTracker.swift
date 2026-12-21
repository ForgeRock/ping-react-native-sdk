/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import Foundation
import PingBinding
import PingStorage

/// An invalid migration option or an unresolved migration configuration handle.
struct MigrationOptionValidationError: LocalizedError, Sendable {
  let message: String

  var errorDescription: String? { message }

  /// Creates a validation error with a JS-facing message.
  /// - Parameter message: Description of the invalid migration configuration.
  init(_ message: String) {
    self.message = message
  }
}

/// A failure reading legacy keychain metadata that must not be treated as absence.
struct LegacyKeychainReadError: LocalizedError, Sendable {
  let status: OSStatus

  var errorDescription: String? {
    "Unable to check legacy binding data in the Keychain (OSStatus \(status))."
  }
}

/// Requested migration cleanup did not remove all legacy binding metadata.
struct LegacyMigrationCleanupError: LocalizedError, Sendable {
  var errorDescription: String? {
    "Legacy binding data remains after requested migration cleanup."
  }
}

/// Delegates all persistence to the native destination and records successful writes.
/// Native migration can return successfully without accessing storage when its
/// run-once marker is consumed. A completed write is therefore the bridge's
/// evidence that this migration invocation moved keys into new storage.
actor LegacyMigrationStorageTracker: Storage {
  private let destination: any Storage<[UserKey]>
  private(set) var didWrite = false

  /// Creates a tracking storage delegate.
  /// - Parameter destination: Configured native user-key storage destination.
  init(destination: any Storage<[UserKey]>) {
    self.destination = destination
  }

  /// Saves user keys to the destination and records a successful save.
  /// - Parameter item: Complete user-key collection to persist.
  func save(item: [UserKey]) async throws {
    try await destination.save(item: item)
    didWrite = true
  }

  /// Retrieves user keys without altering migration state or data.
  /// - Returns: Stored user keys, or nil when no data exists.
  func get() async throws -> [UserKey]? {
    try await destination.get()
  }

  /// Deletes stored user keys only when the native storage implementation requests it.
  func delete() async throws {
    try await destination.delete()
  }
}

/// Helpers for accurate migration outcomes and preserving Keychain query errors.
extension RNPingBindingCommon {
  /// Checks legacy metadata using the native SDK's service and access-group shape.
  /// Unlike `isMigrationNeeded`, this preserves errors that may hide existing data.
  /// - Parameter accessGroup: Optional legacy keychain access group.
  /// - Returns: True when legacy metadata exists, false only when it is not found.
  /// - Throws: `LegacyKeychainReadError` for all other Keychain failures.
  static func legacyMigrationDataExists(accessGroup: String?) throws -> Bool {
    var query: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      // TODO-PARITY (SDKS-5820): Replace this copied private service identifier with the
      // supported native migration inspection contract when it becomes available.
      kSecAttrService as String: "com.forgerock.ios.devicebinding.keychainservice",
      kSecMatchLimit as String: kSecMatchLimitOne,
      kSecReturnData as String: false,
    ]
    if let accessGroup {
      query[kSecAttrAccessGroup as String] = accessGroup
    }
    return try parseLegacyKeychainReadStatus(SecItemCopyMatching(query as CFDictionary, nil))
  }

  /// Maps the legacy Keychain read status without collapsing errors into false.
  /// - Parameter status: Result returned by `SecItemCopyMatching`.
  /// - Returns: True for a found item, false only for `errSecItemNotFound`.
  /// - Throws: `LegacyKeychainReadError` for any other status.
  static func parseLegacyKeychainReadStatus(_ status: OSStatus) throws -> Bool {
    switch status {
    case errSecSuccess:
      return true
    case errSecItemNotFound:
      return false
    default:
      throw LegacyKeychainReadError(status: status)
    }
  }

  /// Runs native migration against storage that records a successful write.
  /// - Parameters:
  ///   - destination: Storage configured for new-format user keys.
  ///   - migrate: Native migration invocation using the tracking storage.
  /// - Returns: True only when native migration successfully saved key data.
  /// - Throws: The destination read, migration, or destination-storage failure.
  static func executeMigration(
    destination: any Storage<[UserKey]>,
    migrate: @Sendable (any Storage<[UserKey]>) async throws -> Void
  ) async throws -> Bool {
    // Native findAll() suppresses decoding and decryption failures as an empty list.
    _ = try await destination.get()
    let tracker = LegacyMigrationStorageTracker(destination: destination)
    try await migrate(tracker)
    return await tracker.didWrite
  }

  /// Verifies legacy metadata was removed when cleanup was requested.
  /// - Parameters:
  ///   - requested: Whether the caller requested legacy metadata cleanup.
  ///   - legacyDataExists: Query returning whether legacy metadata remains.
  /// - Throws: `LegacyMigrationCleanupError` if metadata remains, or a Keychain query error.
  static func verifyMigrationCleanupIfRequested(
    _ requested: Bool,
    legacyDataExists: () throws -> Bool
  ) throws {
    guard requested, try legacyDataExists() else { return }
    throw LegacyMigrationCleanupError()
  }
}
