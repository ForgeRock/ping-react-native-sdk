/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import XCTest
import PingLogger
import PingOidc
import PingOrchestrate
@testable import RNPingCore
@testable import RNPingJourney

final class JourneyClientFactoryTests: XCTestCase {

  override func tearDown() {
    super.tearDown()
    Task {
      await CoreRuntime.oidcClientRegistry.removeAll()
      await CoreRuntime.loggerRegistry.removeAll()
      await CoreRuntime.sessionStorageConfigRegistry.removeAll()
      await CoreRuntime.oidcStorageConfigRegistry.removeAll()
    }
  }

  func testBuildResolvesOidcFromCoreHandle() async throws {
    let oidcClientId = await CoreRuntime.oidcClientRegistry.register(
      OidcHandleStub(
        clientId: "client-id",
        discoveryEndpoint: "https://example.com/am/oauth2/.well-known/openid-configuration",
        redirectUri: "com.example.app://oauth2redirect",
        scopes: ["openid", "profile"],
        par: true
      )
    )
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: "alpha",
      cookie: "iPlanetDirectoryPro",
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: oidcClientId
    )

    let journey = try await JourneyClientFactory().build(payload)
    let oidcModule = journey.config.modules
      .compactMap { $0.config as? OidcClientConfig }
      .first

    XCTAssertEqual(oidcModule?.par, true)
  }

  func testBuildWithDirectOidcParEnabledSucceeds() async throws {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: "client-id",
      discoveryEndpoint: "https://example.com/am/oauth2/.well-known/openid-configuration",
      redirectUri: "com.example.app://oauth2redirect",
      scopes: ["openid"],
      par: true,
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    let oidcModule = journey.config.modules
      .compactMap { $0.config as? OidcClientConfig }
      .first

    XCTAssertEqual(oidcModule?.par, true)
  }

  func testBuildAppliesOpenIdOverrideWithParEndpoint() async throws {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: "client-id",
      discoveryEndpoint: "https://example.com/am/oauth2/.well-known/openid-configuration",
      redirectUri: "com.example.app://oauth2redirect",
      scopes: ["openid"],
      par: true,
      openId: JourneyOpenIdPayload(
        authorizationEndpoint: "https://example.com/oauth2/authorize",
        tokenEndpoint: "https://example.com/oauth2/token",
        userinfoEndpoint: "https://example.com/oauth2/userinfo",
        endSessionEndpoint: nil,
        pingEndIdpSessionEndpoint: nil,
        revocationEndpoint: nil,
        pushedAuthorizationRequestEndpoint: "https://example.com/oauth2/par",
        deviceAuthorizationEndpoint: nil
      ),
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    let oidcModule = journey.config.modules
      .compactMap { $0.config as? OidcClientConfig }
      .first

    XCTAssertEqual(oidcModule?.par, true)
    var discovered = OpenIdConfiguration(
      authorizationEndpoint: "",
      tokenEndpoint: "",
      userinfoEndpoint: "",
      endSessionEndpoint: "",
      revocationEndpoint: ""
    )
    oidcModule?.openIdOverride?(&discovered)
    XCTAssertEqual(discovered.pushedAuthorizationRequestEndpoint, "https://example.com/oauth2/par")
  }

  func testBuildComposesWithPartialOpenIdOverrideFromCoreHandle() async throws {
    // A partial openId override (only revocationEndpoint set) exposed by an
    // OIDC handle must compose successfully -- it is registered as an
    // override applied on top of discovery, not a replacement for it, so
    // leaving the other endpoints unset must not throw or otherwise fail
    // composition.
    let oidcClientId = await CoreRuntime.oidcClientRegistry.register(
      OidcHandleStub(
        clientId: "client-id",
        discoveryEndpoint: "https://example.com/am/oauth2/.well-known/openid-configuration",
        redirectUri: "com.example.app://oauth2redirect",
        scopes: ["openid", "profile"],
        openId: OidcOpenIdConfig(
          authorizationEndpoint: nil,
          tokenEndpoint: nil,
          userinfoEndpoint: nil,
          endSessionEndpoint: nil,
          pingEndIdpSessionEndpoint: nil,
          revocationEndpoint: "https://example.com/oauth2/revoke"
        )
      )
    )
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: "alpha",
      cookie: "iPlanetDirectoryPro",
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: oidcClientId
    )

    let journey = try await JourneyClientFactory().build(payload)

    XCTAssertNotNil(journey)
  }

  func testBuildAppliesOpenIdDirectlyWithoutDiscoveryEndpoint() async throws {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: "client-id",
      discoveryEndpoint: nil,
      redirectUri: "com.example.app://oauth2redirect",
      scopes: ["openid"],
      openId: JourneyOpenIdPayload(
        authorizationEndpoint: "https://example.com/oauth2/authorize",
        tokenEndpoint: "https://example.com/oauth2/token",
        userinfoEndpoint: nil,
        endSessionEndpoint: nil,
        pingEndIdpSessionEndpoint: nil,
        revocationEndpoint: nil,
        pushedAuthorizationRequestEndpoint: "https://example.com/oauth2/par",
        deviceAuthorizationEndpoint: nil
      ),
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    let oidcModule = journey.config.modules
      .compactMap { $0.config as? OidcClientConfig }
      .first

    XCTAssertEqual(oidcModule?.openId?.authorizationEndpoint, "https://example.com/oauth2/authorize")
    XCTAssertEqual(oidcModule?.openId?.tokenEndpoint, "https://example.com/oauth2/token")
    XCTAssertEqual(oidcModule?.openId?.userinfoEndpoint, "")
    XCTAssertEqual(oidcModule?.openId?.pushedAuthorizationRequestEndpoint, "https://example.com/oauth2/par")
    XCTAssertNil(oidcModule?.openIdOverride)
  }

  func testBuildComposesWithOpenIdOnlyCoreHandle() async throws {
    let oidcClientId = await CoreRuntime.oidcClientRegistry.register(
      OidcHandleStub(
        clientId: "client-id",
        discoveryEndpoint: nil,
        redirectUri: "com.example.app://oauth2redirect",
        scopes: ["openid"],
        openId: OidcOpenIdConfig(
          authorizationEndpoint: "https://example.com/oauth2/authorize",
          tokenEndpoint: "https://example.com/oauth2/token",
          userinfoEndpoint: "https://example.com/oauth2/userinfo",
          endSessionEndpoint: "https://example.com/oauth2/logout",
          pingEndIdpSessionEndpoint: nil,
          revocationEndpoint: "https://example.com/oauth2/revoke"
        )
      )
    )
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: "alpha",
      cookie: "iPlanetDirectoryPro",
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: oidcClientId
    )

    let journey = try await JourneyClientFactory().build(payload)
    let oidcModule = journey.config.modules
      .compactMap { $0.config as? OidcClientConfig }
      .first

    XCTAssertEqual(oidcModule?.openId?.tokenEndpoint, "https://example.com/oauth2/token")
    XCTAssertEqual(oidcModule?.openId?.endSessionEndpoint, "https://example.com/oauth2/logout")
  }

  func testBuildAllowsJourneyOnlyConfigurationWithoutOidc() async throws {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: "alpha",
      cookie: "iPlanetDirectoryPro",
      oidc: nil,
      sessionStorageId: nil,
      loggerId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    XCTAssertNotNil(journey)
  }

  func testBuildAppendsCustomHeaderModuleAlongsideJourneyDefault() async throws {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: ["x-test-user": "tester-1"],
      realm: "alpha",
      cookie: "iPlanetDirectoryPro",
      oidc: nil,
      sessionStorageId: nil,
      loggerId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    let customHeaderModules = journey.config.modules.filter { $0.config is CustomHeaderConfig }
    XCTAssertEqual(customHeaderModules.count, 2)
  }

  func testBuildKeepsOnlyJourneyDefaultCustomHeaderWithoutHeaders() async throws {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: "alpha",
      cookie: "iPlanetDirectoryPro",
      oidc: nil,
      sessionStorageId: nil,
      loggerId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    let customHeaderModules = journey.config.modules.filter { $0.config is CustomHeaderConfig }
    XCTAssertEqual(customHeaderModules.count, 1)
  }

  func testBuildRejectsMissingOidcHandle() async {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: "missing-handle"
    )

    do {
      _ = try await JourneyClientFactory().build(payload)
      XCTFail("Expected missing OIDC handle error")
    } catch let error as JourneyBridgeError {
      guard case .argument = error else {
        return XCTFail("Expected argument error, got \(error)")
      }
    } catch {
      XCTFail("Expected JourneyBridgeError, got \(error)")
    }
  }

  func testBuildAcceptsSessionStorageId() async throws {
    let sessionStorageId = await CoreRuntime.sessionStorageConfigRegistry.register(
      StorageHandleStub(
        cacheable: true,
        account: "com.example.session",
        encryptor: true
      )
    )

    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: sessionStorageId,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    XCTAssertNotNil(journey)
  }

  func testBuildSessionStorageWithNilAccountUsesDefault() async throws {
    let sessionStorageId = await CoreRuntime.sessionStorageConfigRegistry.register(
      StorageHandleStub(cacheable: nil, account: nil, encryptor: nil)
    )

    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil, customHeaders: [:], realm: nil, cookie: nil, clientId: nil,
      discoveryEndpoint: nil, redirectUri: nil, scopes: [],
      openId: nil, acrValues: nil, signOutRedirectUri: nil,
      state: nil, nonce: nil, uiLocales: nil, refreshThreshold: nil,
      loginHint: nil, display: nil, prompt: nil,
      additionalParameters: [:],
      sessionStorageId: sessionStorageId,
      oidcStorageId: nil, loggerId: nil, oidcClientId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    XCTAssertNotNil(journey, "build should succeed when account is nil — default 'com.pingidentity.rnjourney.storage' is used")
  }

  func testBuildOidcStorageWithNilAccountUsesDefault() async throws {
    let oidcStorageId = await CoreRuntime.oidcStorageConfigRegistry.register(
      StorageHandleStub(cacheable: nil, account: nil, encryptor: nil)
    )

    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil, customHeaders: [:], realm: nil, cookie: nil, clientId: nil,
      discoveryEndpoint: nil, redirectUri: nil, scopes: [],
      openId: nil, acrValues: nil, signOutRedirectUri: nil,
      state: nil, nonce: nil, uiLocales: nil, refreshThreshold: nil,
      loginHint: nil, display: nil, prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: oidcStorageId, loggerId: nil, oidcClientId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    XCTAssertNotNil(journey, "build should succeed when account is nil — default 'com.pingidentity.rnjourney.storage' is used")
  }

  func testBuildRejectsUnknownSessionStorageId() async {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: "missing-session-storage",
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: nil
    )

    do {
      _ = try await JourneyClientFactory().build(payload)
      XCTFail("Expected missing session storage handle error")
    } catch let error as JourneyBridgeError {
      guard case .argument = error else {
        return XCTFail("Expected argument error, got \(error)")
      }
    } catch {
      XCTFail("Expected JourneyBridgeError, got \(error)")
    }
  }

  func testBuildRejectsUnknownOidcStorageId() async {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: "rn-client",
      discoveryEndpoint: "https://example.com/am/oauth2/.well-known/openid-configuration",
      redirectUri: "com.example.app://oauth2redirect",
      scopes: ["openid"],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: "missing-oidc-storage",
      loggerId: nil,
      oidcClientId: nil
    )

    do {
      _ = try await JourneyClientFactory().build(payload)
      XCTFail("Expected missing OIDC storage handle error")
    } catch let error as JourneyBridgeError {
      guard case .argument = error else {
        return XCTFail("Expected argument error, got \(error)")
      }
    } catch {
      XCTFail("Expected JourneyBridgeError, got \(error)")
    }
  }

  func testBuildAcceptsLoggerIdResolvedFromCoreRegistry() async throws {
    let loggerId = await CoreRuntime.loggerRegistry.register(
      TestLoggerHandle(loggerLevel: "WARN")
    )
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: loggerId,
      oidcClientId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    XCTAssertNotNil(journey)
  }

  func testBuildIgnoresUnknownLoggerId() async throws {
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: nil,
      cookie: nil,
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: "missing-logger-handle",
      oidcClientId: nil
    )

    let journey = try await JourneyClientFactory().build(payload)
    XCTAssertNotNil(journey)
  }

  func testBuildRejectsOidcHandleWithoutDiscoveryEndpointOrOpenId() async {
    let oidcClientId = await CoreRuntime.oidcClientRegistry.register(
      OidcHandleStub(
        clientId: "client-id",
        discoveryEndpoint: nil,
        redirectUri: "com.example.app://oauth2redirect",
        scopes: ["openid"]
      )
    )
    let payload = JourneyClientPayload(
      serverUrl: "https://example.com/am",
      timeout: nil,
      customHeaders: [:],
      realm: "alpha",
      cookie: "iPlanetDirectoryPro",
      clientId: nil,
      discoveryEndpoint: nil,
      redirectUri: nil,
      scopes: [],
      openId: nil,
      acrValues: nil,
      signOutRedirectUri: nil,
      state: nil,
      nonce: nil,
      uiLocales: nil,
      refreshThreshold: nil,
      loginHint: nil,
      display: nil,
      prompt: nil,
      additionalParameters: [:],
      sessionStorageId: nil,
      oidcStorageId: nil,
      loggerId: nil,
      oidcClientId: oidcClientId
    )

    do {
      _ = try await JourneyClientFactory().build(payload)
      XCTFail("Expected invalid OIDC handle error")
    } catch let error as JourneyBridgeError {
      guard case .argument = error else {
        return XCTFail("Expected argument error, got \(error)")
      }
    } catch {
      XCTFail("Expected JourneyBridgeError, got \(error)")
    }
  }
}

private final class TestLoggerHandle: LoggerHandleContract, @unchecked Sendable {
  let loggerLevel: String
  let nativeLogger: Any?

  init(loggerLevel: String) {
    self.loggerLevel = loggerLevel
    self.nativeLogger = LogManager.none
  }
}

private final class StorageHandleStub: StorageConfigHandleContract {
  let cacheable: Bool?
  let account: String?
  let encryptor: Bool?

  init(cacheable: Bool? = nil, account: String? = nil, encryptor: Bool? = nil) {
    self.cacheable = cacheable
    self.account = account
    self.encryptor = encryptor
  }
}

private final class OidcHandleStub: OidcClientConfigHandle {
  let clientId: String
  let discoveryEndpoint: String?
  let redirectUri: String
  let scopes: [String]
  let par: Bool?
  let openId: OidcOpenIdConfig?
  let acrValues: String?
  let signOutRedirectUri: String?
  let state: String?
  let nonce: String?
  let uiLocales: String?
  let refreshThreshold: Int64?
  let loginHint: String?
  let display: String?
  let prompt: String?
  let additionalParameters: [String: String]

  init(
    clientId: String,
    discoveryEndpoint: String?,
    redirectUri: String,
    scopes: [String],
    par: Bool? = nil,
    openId: OidcOpenIdConfig? = nil,
    acrValues: String? = nil,
    signOutRedirectUri: String? = nil,
    state: String? = nil,
    nonce: String? = nil,
    uiLocales: String? = nil,
    refreshThreshold: Int64? = nil,
    loginHint: String? = nil,
    display: String? = nil,
    prompt: String? = nil,
    additionalParameters: [String: String] = [:]
  ) {
    self.clientId = clientId
    self.discoveryEndpoint = discoveryEndpoint
    self.redirectUri = redirectUri
    self.scopes = scopes
    self.par = par
    self.openId = openId
    self.acrValues = acrValues
    self.signOutRedirectUri = signOutRedirectUri
    self.state = state
    self.nonce = nonce
    self.uiLocales = uiLocales
    self.refreshThreshold = refreshThreshold
    self.loginHint = loginHint
    self.display = display
    self.prompt = prompt
    self.additionalParameters = additionalParameters
  }
}
