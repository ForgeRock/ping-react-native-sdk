/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import XCTest
@testable import RNPingCore

final class ClientErrorExtrasTests: XCTestCase {

  // MARK: - extras

  func testExtrasForwardsKnownClientErrorNames() {
    for name in ["Abort", "Timeout", "Unsupported", "ClientNotRegistered", "NotAllowedError"] {
      var warnings: [String] = []

      let extras = ClientErrorExtras.extras(clientError: name) { warnings.append("warned") }

      XCTAssertEqual(extras, ["clientError": name])
      XCTAssertTrue(warnings.isEmpty)
    }
  }

  func testExtrasPassesUnknownNamesThrough() {
    var warnings: [String] = []

    let extras = ClientErrorExtras.extras(clientError: "SecurityError") { warnings.append("warned") }

    XCTAssertEqual(extras, ["clientError": "SecurityError"])
    XCTAssertTrue(warnings.isEmpty)
  }

  func testExtrasDropsMissingClientErrorAndWarnsOnce() {
    for missing in [nil, "", "   ", "\n\t"] as [String?] {
      var warnings: [String] = []

      let extras = ClientErrorExtras.extras(clientError: missing) { warnings.append("warned") }

      XCTAssertNil(extras, "Expected no extras for \(String(describing: missing))")
      XCTAssertEqual(warnings.count, 1)
    }
  }

  // MARK: - underlying

  func testUnderlyingMergesExtrasAndPreservesDomainCodeAndUserInfo() {
    let original = NSError(domain: "native.domain", code: 42, userInfo: ["existing": "value"])

    let merged = ClientErrorExtras.underlying(original, extras: ["clientError": "Abort"])

    XCTAssertEqual(merged.domain, "native.domain")
    XCTAssertEqual(merged.code, 42)
    XCTAssertEqual(merged.userInfo["existing"] as? String, "value")
    XCTAssertEqual(merged.userInfo["clientError"] as? String, "Abort")
  }

  func testUnderlyingLeavesErrorUnchangedWithoutExtras() {
    let original = NSError(domain: "native.domain", code: 42, userInfo: ["existing": "value"])

    for extras in [nil, [:]] as [[String: String]?] {
      let result = ClientErrorExtras.underlying(original, extras: extras)

      XCTAssertEqual(result.domain, "native.domain")
      XCTAssertEqual(result.code, 42)
      XCTAssertEqual(result.userInfo["existing"] as? String, "value")
      XCTAssertNil(result.userInfo["clientError"])
    }
  }
}
