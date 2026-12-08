/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import AuthenticationServices
import XCTest
import RNPingCore
@testable import RNPingFido

/// Regression tests for the native FIDO rejection userInfo carried by the
/// shared client-error extras.
final class FidoClientErrorExtrasTests: XCTestCase {

  /// Ensures the production input shape keeps its authorization identity:
  /// DaVinci rejections carry the bridged ASAuthorizationError's domain and
  /// code, with the extras riding inside its userInfo.
  func testUnderlyingPreservesAuthorizationErrorIdentity() {
    let canceled = ASAuthorizationError(.canceled)

    let merged = ClientErrorExtras.underlying(
      canceled,
      extras: [ClientErrorExtras.extraKey: "NotAllowedError"]
    )

    XCTAssertEqual(merged.domain, ASAuthorizationError.errorDomain)
    XCTAssertEqual(merged.code, ASAuthorizationError.canceled.rawValue)
    XCTAssertEqual(merged.userInfo[ClientErrorExtras.extraKey] as? String, "NotAllowedError")
  }
}
