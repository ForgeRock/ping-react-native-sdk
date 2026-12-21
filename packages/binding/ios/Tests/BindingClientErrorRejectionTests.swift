/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import XCTest
import PingBinding
import RNPingCore
@testable import RNPingBinding

@MainActor
final class BindingClientErrorRejectionTests: XCTestCase {

  // MARK: - extras

  func testExtrasForwardsNonBlankClientError() {
    var warnings: [String] = []

    let extras = ClientErrorExtras.extras(clientError: "Timeout") { warnings.append("warned") }

    XCTAssertEqual(extras, ["clientError": "Timeout"])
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

  // MARK: - makeRejection

  func testEachDeviceBindingStatusYieldsItsClientErrorAndKeepsTheBridgeCode() {
    let cases: [(DeviceBindingStatus, String, BindingErrorCode)] = [
      (.timeout, "Timeout", .cancelled),
      (.abort, "Abort", .cancelled),
      (.unsupported(errorMessage: nil), "Unsupported", .unsupportedDevice),
      (.unsupported(errorMessage: "No biometrics enrolled"), "Unsupported", .unsupportedDevice),
      (.clientNotRegistered, "ClientNotRegistered", .notRegistered),
      (.unAuthorize, "Abort", .authFailed),
      (.invalidCustomClaims, "Abort", .authFailed),
    ]

    for (status, clientError, code) in cases {
      var warnings: [String] = []

      let rejection = RNPingBindingCommon.makeRejection(for: status, defaultCode: .signError) {
        warnings.append($0)
      }

      XCTAssertEqual(rejection.error.error, code.rawValue, "code for \(status)")
      XCTAssertEqual(rejection.error.extras, ["clientError": clientError], "extras for \(status)")
      XCTAssertEqual(rejection.underlying.userInfo["clientError"] as? String, clientError)
      XCTAssertEqual(rejection.underlying.domain, (status as NSError).domain)
      XCTAssertEqual(rejection.underlying.code, (status as NSError).code)
      XCTAssertTrue(warnings.isEmpty, "unexpected warning for \(status)")
    }
  }

  func testBindFailureUsesTheBindErrorFallbackCodeWithTheClientError() {
    let rejection = RNPingBindingCommon.makeRejection(
      for: DeviceBindingStatus.timeout,
      defaultCode: .bindError
    ) { _ in }

    XCTAssertEqual(rejection.error.extras, ["clientError": "Timeout"])
    XCTAssertEqual(rejection.error.type, .bindingError)
  }

  func testNonDeviceBindingStatusErrorCarriesNoClientErrorAndWarns() {
    let original = NSError(domain: "test.domain", code: 7, userInfo: ["foo": "bar"])
    var warnings: [String] = []

    let rejection = RNPingBindingCommon.makeRejection(for: original, defaultCode: .signError) {
      warnings.append($0)
    }

    XCTAssertNil(rejection.error.extras)
    XCTAssertEqual(rejection.error.error, BindingErrorCode.signError.rawValue)
    XCTAssertEqual(warnings.count, 1)
    XCTAssertEqual(rejection.underlying.domain, "test.domain")
    XCTAssertEqual(rejection.underlying.code, 7)
    XCTAssertEqual(rejection.underlying.userInfo["foo"] as? String, "bar")
    XCTAssertNil(rejection.underlying.userInfo["clientError"])
  }

  func testClientErrorFromReadsOnlyDeviceBindingStatus() {
    XCTAssertEqual(RNPingBindingCommon.clientError(from: DeviceBindingStatus.abort), "Abort")
    XCTAssertNil(RNPingBindingCommon.clientError(from: NSError(domain: "x", code: 1)))
    XCTAssertNil(RNPingBindingCommon.clientError(from: DeviceBindingError.timeout))
  }

  // MARK: - Pre-native rejections

  func testSignForJourneyPreNativeRejectionsCarryNoClientError() async {
    for journeyId in ["", "journey-missing"] {
      let error = await signRejection(journeyId: journeyId)

      XCTAssertNotNil(error, "Expected a rejection for journey id '\(journeyId)'")
      XCTAssertNotNil(error?.userInfo["error"])
      XCTAssertNil(error?.userInfo["clientError"])
    }
  }

  func testBindForJourneyPreNativeRejectionsCarryNoClientError() async {
    for journeyId in ["", "journey-missing"] {
      let error = await bindRejection(journeyId: journeyId)

      XCTAssertNotNil(error, "Expected a rejection for journey id '\(journeyId)'")
      XCTAssertNotNil(error?.userInfo["error"])
      XCTAssertNil(error?.userInfo["clientError"])
    }
  }

  // MARK: - Helpers

  @MainActor
  private func signRejection(journeyId: String) async -> NSError? {
    await withCheckedContinuation { continuation in
      RNPingBindingCommon.signForJourney(journeyId, options: [:], config: [:]) { _ in
        continuation.resume(returning: nil)
      } rejecter: { _, _, error in
        continuation.resume(returning: error as NSError?)
      }
    }
  }

  @MainActor
  private func bindRejection(journeyId: String) async -> NSError? {
    await withCheckedContinuation { continuation in
      RNPingBindingCommon.bindForJourney(journeyId, options: [:], config: [:]) { _ in
        continuation.resume(returning: nil)
      } rejecter: { _, _, error in
        continuation.resume(returning: error as NSError?)
      }
    }
  }
}
