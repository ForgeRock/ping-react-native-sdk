/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import type {
  LoggerInstance,
  OidcStorageHandle,
  OidcCoreConfig,
  OidcOpenIdConfiguration,
  SessionStorageHandle,
} from '@ping-identity/rn-types';
import type { JourneyCallbackType } from './node.types';

/**
 * Journey configuration and callback-submit payload type contracts.
 */

/**
 * Optional OpenID endpoint override for Journey OIDC composition.
 */
export type JourneyOidcOpenIdConfiguration = OidcOpenIdConfiguration;

/**
 * Journey OIDC module configuration.
 *
 * @remarks
 * Extends the shared OIDC core shape with Journey-supported RN handles.
 */
export type JourneyOidcModuleConfig = OidcCoreConfig & {
  /**
   * Optional OIDC token storage handle created by the storage module.
   */
  storage?: OidcStorageHandle;
  /**
   * Optional JavaScript logger instance.
   *
   * @remarks
   * Must be created by `@ping-identity/rn-logger` (`logger(...)`).
   */
  logger?: LoggerInstance;
};

/**
 * Optional Journey module integrations.
 */
export type JourneyModules = {
  /**
   * Session module configuration.
   */
  session?: {
    /**
     * Session storage handle created by the storage module.
     *
     * @remarks
     * Applied natively on both Android and iOS.
     */
    storage?: SessionStorageHandle;
  };
  /**
   * OIDC module composition.
   */
  oidc?: JourneyOidcModuleConfig;
};

/**
 * Journey client configuration.
 */
export type JourneyConfig = {
  /**
   * Base AM/Ping server URL.
   */
  serverUrl: string;
  /**
   * Optional Journey realm.
   */
  realm?: string;
  /**
   * Optional Journey cookie name override.
   */
  cookie?: string;
  /**
   * Optional network timeout in milliseconds.
   */
  timeout?: number;
  /**
   * Optional custom HTTP headers attached to Journey requests.
   *
   * @remarks
   * Headers are applied to the Journey start and continue (authenticate
   * endpoint) requests on both platforms through the native SDK's custom
   * header module, in addition to the SDK's default Journey headers. They do
   * not apply to standalone OIDC client requests or to the browser-based
   * authorize request.
   *
   * Headers are static per client: they are validated and read once when
   * `createJourneyClient` is called and cannot be changed afterwards. To send
   * different values, create a new client.
   *
   * Validation throws an `argument_error` for: a non-plain-object value, a name
   * that is not a valid HTTP token, a non-string value, control characters in a
   * value (U+0000 to U+001F except horizontal tab, and U+007F), names that differ only by case, and SDK-managed names
   * (`Accept-API-Version`, `Accept-Language`, `Content-Type`,
   * `X-Requested-With`, `X-Requested-Platform`, and the session cookie name
   * from `cookie`, `iPlanetDirectoryPro` by default). The managed names are rejected
   * because the native SDKs resolve a collision differently (Android appends a
   * second header, iOS replaces the existing one).
   *
   * Only printable ASCII values are encoded identically on both platforms.
   * Android writes values UTF-8 encoded. iOS writes them as ISO-8859-1, so
   * characters up to U+00FF (for example `é`) are sent as different bytes, and
   * a value containing a character above U+00FF is cut off at that character.
   *
   * The SDK does not limit header size. Servers and proxies enforce their own
   * limits and reject oversized headers, so keep values small.
   *
   * Do not put secrets or credentials (access tokens, passwords, API keys) in
   * these headers. Values are held in JS and native memory for the lifetime of
   * the client and are sent on every Journey request.
   */
  customHeaders?: Record<string, string>;
  /**
   * Optional Journey logger used by the native workflow.
   *
   * @remarks
   * Must be created by `@ping-identity/rn-logger` (`logger(...)`).
   */
  logger?: LoggerInstance;
  /**
   * Optional Journey module integrations.
   */
  modules?: JourneyModules;
};

/**
 * Optional flags when starting a Journey.
 */
export type JourneyStartOptions = {
  /**
   * Force authentication even if an SSO session exists.
   */
  forceAuth?: boolean;
  /**
   * Ignore existing session state and start a fresh flow.
   */
  noSession?: boolean;
  /**
   * The RFC 8628 `verification_uri_complete` URL from a device authorization
   * response. Set this when the current device is acting as the approving
   * device: the Journey flow extracts the `user_code` from this URL and
   * approves the requesting device after successful authentication.
   *
   * @remarks Supported on both platforms; the native SDK forwards the URL to
   * the authorization server after the Journey succeeds.
   */
  verificationUri?: string;
};

/**
 * Optional flags when starting a Journey from a backchannel (transactional)
 * redirect URI.
 *
 * @remarks
 * `verificationUri` is deliberately absent: the native backchannel entry
 * points (SDKS-5156 iOS / SDKS-5157 Android) support only `forceAuth` and
 * `noSession`. Both flags default to `false`, matching native behavior.
 */
export type JourneyBackchannelOptions = Pick<
  JourneyStartOptions,
  'forceAuth' | 'noSession'
>;

/**
 * Callback input value submitted to `next()`.
 */
export type JourneyCallbackInputValue =
  | string
  | number
  | boolean
  | null
  | Record<string, unknown>
  | Array<unknown>;

/**
 * Callback mutation entry submitted to `next()`.
 */
export type JourneyCallbackInput = {
  /** Callback type to mutate. */
  type: JourneyCallbackType;
  /** Callback value to apply. */
  value?: JourneyCallbackInputValue;
  /**
   * Optional zero-based index when multiple callbacks share the same `type`.
   */
  index?: number;
};

/**
 * Payload for advancing a Journey node.
 */
export type JourneyNextInput = {
  /**
   * Callback mutations to apply before calling native `next()`.
   */
  callbacks?: JourneyCallbackInput[];
};
