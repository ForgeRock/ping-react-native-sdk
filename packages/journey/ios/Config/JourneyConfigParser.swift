
/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import Foundation
import RNPingCore

/// Parses JS configuration maps into strongly-typed Journey payloads.
enum JourneyConfigParser {
  /// Parses and validates Journey configuration.
  ///
  /// - Parameter config: Bridge payload.
  /// - Returns: Parsed Journey client payload.
  /// - Throws: `JourneyBridgeError.argument` when required fields are missing or invalid.
  static func parse(_ config: NSDictionary) throws -> JourneyClientPayload {
    let serverUrl: String
    do {
      serverUrl = try ReadableMapUtils.requireString(config, key: "serverUrl")
    } catch {
      throw JourneyBridgeError.argument("Missing required parameter: serverUrl")
    }

    let realm = readOptionalString(config["realm"])
    let cookie = readOptionalString(config["cookie"])
    let customHeaders = ReadableMapUtils.readStringMap(config["customHeaders"] as? NSDictionary)
    let timeout = parseTimeout(config["timeout"])
    let clientId = readOptionalString(config["clientId"])
    let discoveryEndpoint = readOptionalString(config["discoveryEndpoint"])
    let redirectUri = readOptionalString(config["redirectUri"])
    let scopes = ReadableMapUtils.readStringArray(config["scopes"] as? NSArray)
    let par = try ReadableMapUtils.readBoolean(config, key: "par")
    let openId = parseOpenId(config["openId"])
    let acrValues = readOptionalString(config["acrValues"])
    let signOutRedirectUri = readOptionalString(config["signOutRedirectUri"])
    let state = readOptionalString(config["state"])
    let nonce = readOptionalString(config["nonce"])
    let uiLocales = readOptionalString(config["uiLocales"])
    let refreshThreshold = parseRefreshThreshold(config["refreshThreshold"])
    let loginHint = readOptionalString(config["loginHint"])
    let display = readOptionalString(config["display"])
    let prompt = readOptionalString(config["prompt"])
    let additionalParameters = ReadableMapUtils.readStringMap(
      config["additionalParameters"] as? NSDictionary
    )
    let sessionStorageId = readOptionalString(config["sessionStorageId"])
    let oidcStorageId = readOptionalString(config["oidcStorageId"])
    let loggerId = readOptionalString(config["loggerId"])
    let oidcClientId = readOptionalString(config["oidcClientId"])

    let hasOidcClientHandle = !(oidcClientId?.isEmpty ?? true)
    let hasAnyOidcField =
      !(clientId?.isEmpty ?? true) ||
      !(discoveryEndpoint?.isEmpty ?? true) ||
      !(redirectUri?.isEmpty ?? true) ||
      openId != nil ||
      !(acrValues?.isEmpty ?? true) ||
      !(signOutRedirectUri?.isEmpty ?? true) ||
      !(state?.isEmpty ?? true) ||
      !(nonce?.isEmpty ?? true) ||
      !(uiLocales?.isEmpty ?? true) ||
      refreshThreshold != nil ||
      !(loginHint?.isEmpty ?? true) ||
      !(display?.isEmpty ?? true) ||
      !(prompt?.isEmpty ?? true) ||
      !additionalParameters.isEmpty ||
      !(oidcStorageId?.isEmpty ?? true)

    if !hasOidcClientHandle &&
      hasAnyOidcField &&
      (
        (clientId?.isEmpty ?? true) ||
        (redirectUri?.isEmpty ?? true) ||
        ((discoveryEndpoint?.isEmpty ?? true) && openId == nil)
      ) {
      throw JourneyBridgeError.argument(
        "clientId, redirectUri, and either discoveryEndpoint or openId must all be provided when OIDC is configured"
      )
    }

    let oidcPayload: JourneyOidcPayload? = (hasOidcClientHandle || hasAnyOidcField) ? JourneyOidcPayload(
      clientId: clientId,
      discoveryEndpoint: discoveryEndpoint,
      redirectUri: redirectUri,
      scopes: scopes,
      par: par,
      openId: openId,
      acrValues: acrValues,
      signOutRedirectUri: signOutRedirectUri,
      state: state,
      nonce: nonce,
      uiLocales: uiLocales,
      refreshThreshold: refreshThreshold,
      loginHint: loginHint,
      display: display,
      prompt: prompt,
      additionalParameters: additionalParameters,
      storageId: oidcStorageId,
      clientHandleId: oidcClientId
    ) : nil

    return JourneyClientPayload(
      serverUrl: serverUrl,
      timeout: timeout,
      customHeaders: customHeaders,
      realm: realm,
      cookie: cookie,
      oidc: oidcPayload,
      sessionStorageId: sessionStorageId,
      loggerId: loggerId
    )
  }

  /// Parses optional OpenID endpoint override payload.
  ///
  /// Every field is an independently-optional override applied on top of
  /// discovery, so a payload supplying only one endpoint (for example
  /// `deviceAuthorizationEndpoint` for a provider whose discovery document
  /// omits it) must not be rejected just because the others are absent.
  ///
  /// - Parameter value: Journey `openId` payload from JS.
  /// - Returns: Parsed OpenID payload, or `nil` when omitted.
  private static func parseOpenId(_ value: Any?) -> JourneyOpenIdPayload? {
    guard let map = value as? NSDictionary else {
      return nil
    }

    return JourneyOpenIdPayload(
      authorizationEndpoint: readOptionalString(map["authorizationEndpoint"]),
      tokenEndpoint: readOptionalString(map["tokenEndpoint"]),
      userinfoEndpoint: readOptionalString(map["userinfoEndpoint"]),
      endSessionEndpoint: readOptionalString(map["endSessionEndpoint"]),
      pingEndIdpSessionEndpoint: readOptionalString(map["pingEndIdpSessionEndpoint"]),
      revocationEndpoint: readOptionalString(map["revocationEndpoint"]),
      pushedAuthorizationRequestEndpoint: readOptionalString(map["pushedAuthorizationRequestEndpoint"]),
      deviceAuthorizationEndpoint: readOptionalString(map["deviceAuthorizationEndpoint"])
    )
  }

  /// Parses optional refresh threshold from JS payload.
  ///
  /// - Parameter value: Raw refresh threshold value.
  /// - Returns: Normalized refresh threshold, or `nil` when omitted.
  private static func parseRefreshThreshold(_ value: Any?) -> Int64? {
    if let number = value as? NSNumber {
      return number.int64Value
    }
    if let string = value as? String, let parsed = Int64(string.trimmingCharacters(in: .whitespacesAndNewlines)) {
      return parsed
    }
    return nil
  }

  /// Parses optional timeout in milliseconds from JS payload.
  ///
  /// - Parameter value: Raw timeout value.
  /// - Returns: Normalized timeout in milliseconds, or `nil` when omitted.
  private static func parseTimeout(_ value: Any?) -> Int64? {
    if let number = value as? NSNumber {
      return number.int64Value
    }
    if let string = value as? String, let parsed = Int64(string.trimmingCharacters(in: .whitespacesAndNewlines)) {
      return parsed
    }
    return nil
  }

  /// Reads an optional string and trims whitespace/newlines.
  ///
  /// - Parameter value: Raw map value.
  /// - Returns: Trimmed string or `nil`.
  private static func readOptionalString(_ value: Any?) -> String? {
    guard let stringValue = value as? String else {
      return nil
    }
    let trimmed = stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
    return trimmed.isEmpty ? nil : trimmed
  }
}
