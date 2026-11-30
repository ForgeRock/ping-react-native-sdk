/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
import Foundation

/// Builds the JS-facing `clientError` payload carried by a failed device bind or sign rejection.
///
/// The native `DeviceBindingCallback` and `DeviceSigningVerifierCallback` record the client
/// error the server routes on (`Abort`, `Timeout`, `Unsupported` or `ClientNotRegistered`)
/// when a ceremony fails, and return the same value on the `DeviceBindingStatus` failure.
/// The bridge forwards that value to JS as the `clientError` key of the rejection userInfo so
/// apps can read it without changing the existing rejection codes. Rejections raised before
/// the native ceremony starts carry no extras.
///
/// - Note: Stateless and pure.
enum BindingClientErrorMapper {

  /// Key under which the client error is placed in the rejection userInfo.
  static let extraKey = "clientError"

  /// Builds the rejection extras from the client error recorded by the native SDK.
  ///
  /// - Parameters:
  ///   - clientError: Client error recorded for the failed ceremony, or `nil` when none is
  ///     available.
  ///   - warn: Called with a diagnostic message when the failure carries no client error, so
  ///     the dropped extra is never silent.
  /// - Returns: A single-entry dictionary with `extraKey` when `clientError` is non-blank,
  ///   otherwise `nil`.
  static func extras(clientError: String?, warn: (String) -> Void) -> [String: String]? {
    guard let clientError, !clientError.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
      warn("Device binding ceremony failed but the native SDK recorded no client error")
      return nil
    }
    return [extraKey: clientError]
  }

  /// Merges the rejection extras into the underlying native error's userInfo.
  ///
  /// `PromiseBridge.reject` forwards the underlying NSError to JS in preference to the
  /// `GenericError` payload, so the extras must ride inside its userInfo to reach the
  /// rejection's userInfo map. The original domain and code are preserved unchanged.
  ///
  /// - Parameters:
  ///   - error: Native error returned by the ceremony.
  ///   - extras: Rejection extras to merge; `nil` or empty leaves the error unchanged.
  /// - Returns: An `NSError` with the original domain and code and the extras merged into its
  ///   userInfo.
  static func underlying(_ error: Error, extras: [String: String]?) -> NSError {
    let nsError = error as NSError
    guard let extras, !extras.isEmpty else {
      return nsError
    }
    var userInfo = nsError.userInfo
    extras.forEach { userInfo[$0.key] = $0.value }
    return NSError(domain: nsError.domain, code: nsError.code, userInfo: userInfo)
  }
}
