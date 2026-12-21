# @ping-identity/rn-journey

## 1.2.0

### Minor Changes

- [#74](https://github.com/ForgeRock/ping-react-native-sdk/pull/74) [`922e43c`](https://github.com/ForgeRock/ping-react-native-sdk/commit/922e43c4bdd1f31fe27b62e65e1c5af25f9485ce) Thanks [@pingidentity-gaurav](https://github.com/pingidentity-gaurav)! - feat(rn-journey): Add AM/AIC transactional backchannel authentication via `client.startBackchannel(redirectUri)` and the `useJourney` `startBackchannel` action (SDKS-5380).

- [#92](https://github.com/ForgeRock/ping-react-native-sdk/pull/92) [`d063fe6`](https://github.com/ForgeRock/ping-react-native-sdk/commit/d063fe6925eb91da615227b67fe9b106b1b733c0) Thanks [@tsdamas](https://github.com/tsdamas)! - feat(rn-journey): add `customHeaders` config option for custom HTTP headers on Journey requests (SDKS-5625)

  `createJourneyClient({ customHeaders })` attaches custom HTTP headers to Journey start and continue requests. Headers are added through the native SDK's custom header module on both platforms, alongside the SDK's default Journey headers. Values must be static per client configuration; create a new client for per-login values.

- [#81](https://github.com/ForgeRock/ping-react-native-sdk/pull/81) [`ae248af`](https://github.com/ForgeRock/ping-react-native-sdk/commit/ae248af4793ff46f69253b8af2795aea1dc7f6a6) Thanks [@tsdamas](https://github.com/tsdamas)! - feat(rn-protect): collectProtectForJourney, initializeProtectForJourney and startProtectForJourney for PingOne Protect Journey callbacks (SDKS-5391).

  `startProtectForJourney` registers the Protect Journey callbacks without initializing Protect. Call it once at startup, before the first Journey `start()`.

  `buildNextInput` in `@ping-identity/rn-journey` now skips PingOne Protect managed hidden-value fields (ids containing `pingone_risk_evaluation_signals` or `clientError`) so the native-written risk signal is not overwritten with stale defaults (SDKS-5391).

- [#79](https://github.com/ForgeRock/ping-react-native-sdk/pull/79) [`0925da4`](https://github.com/ForgeRock/ping-react-native-sdk/commit/0925da4fb8d054cd3fe0374df0f7c4aec21416cf) Thanks [@pingidentity-gaurav](https://github.com/pingidentity-gaurav)! - feat(rn-recaptcha): add `@ping-identity/rn-recaptcha` package with native reCAPTCHA Enterprise verification for Journey flows (SDKS-5390). `createRecaptchaClient().verifyForJourney(journey, options?)` completes the active `ReCaptchaEnterpriseCallback` using `com.pingidentity.sdks:recaptcha-enterprise` (Android) and `PingReCaptchaEnterprise` (iOS), reading the site key from the callback payload and resolving a `{ type: 'success' | 'failure' }` union. Also adds `JourneyReCaptchaEnterpriseField` to `@ping-identity/rn-journey` with an informational `siteKey` field

- - #### Added
    - New `@ping-identity/rn-recaptcha` module for reCAPTCHA Enterprise verification in Journey flows, via `createRecaptchaClient().verifyForJourney`, plus `JourneyReCaptchaEnterpriseField` with an informational `siteKey` in `@ping-identity/rn-journey`
    - PingOne Protect Journey callbacks in `@ping-identity/rn-protect`: `startProtectForJourney`, `initializeProtectForJourney` and `collectProtectForJourney`
    - Journey transactional backchannel authentication through `client.startBackchannel(redirectUri, options?)` and the `useJourney` `startBackchannel` action
    - `customHeaders` option on `createJourneyClient` for static custom HTTP headers on Journey start and continue requests, on both platforms
    - Device binding migration from the legacy ForgeRock SDKs via `migrateLegacyKeys(options?)` in `@ping-identity/rn-binding`: Android migrates existing keys automatically at app startup, with an explicit call available for progress or outcome reporting. On iOS, call `migrateLegacyKeys` before creating a Journey client or binding or signing, and pass the legacy keychain access group when required. Existing registrations keep working with no user re-bind
    - `BindingError.clientError` on failed device bind and sign ceremonies in `@ping-identity/rn-binding`, with guidance on submitting it to the server
    - `PingError.clientErrorFrom` in `@ping-identity/rn-types`, which shares native `userInfo.clientError` extraction across binding and FIDO errors
    - DaVinci FIDO2 client-side error handling through `FidoError.clientError` on ceremony rejections
    - FIDO ceremony customization options for `register`, `authenticate` and the Journey and DaVinci methods, including `preferImmediatelyAvailableCredentials` (iOS authentication and Android registration), Android `credentialManager` and `playServices` overrides, and a per-call `android.useFido2ApiClient`
    - DaVinci `IMAGE` display-only collector
    - DaVinci `METADATA` collector for SDK Integrator connector pause/resume with non-array JSON object results, the `buildMetadataResult` and `buildMetadataError` helpers, `METADATA_RESULT_REQUIRED` and `METADATA_RESULT_MALFORMED` submit blocks, and `hasMetadata` in `computeFormMeta`
    - Native-only custom `IdpHandler` registry in `@ping-identity/rn-external-idp` for social providers beyond `apple`, `siwa`, `google` and `facebook`
    - Opt-in `includeModelName` option in `@ping-identity/rn-device-profile` that populates iOS `platform.modelName` when a readable model name is available
  - #### Changed
    - Native Ping SDK dependencies updated from 2.1.0 to 2.2.0 on Android and iOS
    - Incompatibility: `android.useFido2Client` in `@ping-identity/rn-fido` is renamed `android.useFido2ApiClient`. It now applies to `authenticate`, `authenticateForJourney` and `authenticateForDaVinci`; registration is unaffected. The client-level flag remains supported but is deprecated, as is the `FidoClientConfig` type
    - The Android external-idp dependency in `@ping-identity/rn-external-idp` moves from `implementation` to `api` scope
    - Android apps using `@ping-identity/rn-binding` must exclude `/META-INF/LICENSE.md` in `packaging.resources`, because `bcpkix` 1.85 bundles duplicate license files. This removes Bouncy Castle’s license notices from the APK, so apps that must ship third-party notices should include them separately, such as in app assets or through a license-report plugin.
    - Documented the Android build requirements: JDK 21, Kotlin 2.2 or later, JVM 21 target, and `react.internal.disableJavaVersionAlignment=true` where the React Native Gradle plugin would otherwise force JVM 17
    - Documented that Android browser redirect flows require the `appRedirectUriScheme` manifest placeholder for both debug and release builds to avoid manifest merge failures
  - #### Fixed
    - `saveCredential` in `@ping-identity/rn-oath` no longer fails on every call on Android with native SDK 2.2
    - `openId`-only OIDC configs now work on both platforms in `@ping-identity/rn-oidc` and `@ping-identity/rn-journey`
    - A dismissed browser on iOS now resolves with `{ type: 'cancel' }` instead of rejecting in `@ping-identity/rn-oidc`
    - The iOS classic-bridge build of `@ping-identity/rn-oidc` now includes the event emitter gate, so old-architecture apps link
    - iOS Journey and DaVinci errors that wrap `OidcError.unknown` now include the cause's description in the message instead of emitting a non-serializable `code`
    - Android Journey `ErrorNode` payloads now include the HTTP status, matching iOS
    - Android DaVinci `QR_CODE` payloads now emit the native `key` and `raw` values and no longer special-case `QR_CODE` in `unsupportedFields`; iOS QR content preserves the complete data URI
    - Android DaVinci `ErrorNode` payloads now include the HTTP status, matching iOS
    - iOS DaVinci FIDO2 collector payloads now emit `trigger`, matching Android
    - Journey `buildNextInput` no longer overwrites PingOne Protect hidden risk-signal fields with stale defaults
    - Android binding now clears a previously recorded `clientError` before each bind or sign attempt, so an earlier failure does not leak into a later ceremony
    - `signForJourney` now rejects reserved JWT custom claim names before native signing with `BINDING_INVALID_CONFIG` and no `clientError`
    - Android device signing now rejects blank JWS results and callback-recorded signing failures instead of resolving successfully
    - iOS Journey `start` and `startBackchannel` calls now work when `options` is omitted
  - #### Known issues
    - DaVinci passkey registration on iOS with PingFido 2.2.0 uses an incorrect user ID, causing subsequent PingOne passkey sign-in to fail with `ASSERTION.CHECK_FAILED`

### Patch Changes

- [#89](https://github.com/ForgeRock/ping-react-native-sdk/pull/89) [`2ab858f`](https://github.com/ForgeRock/ping-react-native-sdk/commit/2ab858f660b319b5f686ade425be875f88ef1a8f) Thanks [@tsdamas](https://github.com/tsdamas)! - docs: document Android JVM 21 and Kotlin 2.2 build requirements

  Adds an "Android build requirements" section to the repository README and a
  short note to each native package README covering JDK 21, Kotlin 2.2 or later,
  the JVM 21 target, and the React Native Gradle plugin settings needed while it
  aligns Android modules to JVM 17. The `rn-fido` README also notes that DaVinci
  passkey registration on iOS is affected by an unreleased PingFido user ID fix.

- [#86](https://github.com/ForgeRock/ping-react-native-sdk/pull/86) [`be7bd2a`](https://github.com/ForgeRock/ping-react-native-sdk/commit/be7bd2a1e253a03fbc3f7a35b385273dde0bd28d) Thanks [@pingidentity-gaurav](https://github.com/pingidentity-gaurav)! - fix(rn-journey): emit the HTTP `status` on Android ErrorNode payloads (SDKS-5389)

  Matches iOS; `JourneyNode` exposes `status?: number`.

- [#86](https://github.com/ForgeRock/ping-react-native-sdk/pull/86) [`be7bd2a`](https://github.com/ForgeRock/ping-react-native-sdk/commit/be7bd2a1e253a03fbc3f7a35b385273dde0bd28d) Thanks [@pingidentity-gaurav](https://github.com/pingidentity-gaurav)! - fix(rn-journey): make `openId`-only OIDC configs work on both platforms (SDKS-5389)

  Accepted on iOS; on Android the bridge initializes `discoveryEndpoint` to blank
  so the native SDK 2.2.0 `clone()` does not throw.

  On iOS, `OidcError.unknown`'s cause error is now folded into the rejection
  message instead of being emitted as a non-serializable `code`.

- [#95](https://github.com/ForgeRock/ping-react-native-sdk/pull/95) [`3565cbb`](https://github.com/ForgeRock/ping-react-native-sdk/commit/3565cbb17c5e84a0ca38aef751f24302bb4d333b) Thanks [@pingidentity-gaurav](https://github.com/pingidentity-gaurav)! - feat(rn-binding): migrate legacy ForgeRock device binding keys (SDKS-5419)

  Adds `migrateLegacyKeys(options?)` with `migrated` and `not-needed` results so users
  can retain legacy bindings without re-binding. Android migrates at startup with
  progress events; iOS supports configurable keychain access groups.

  Also fixes Android signing-error propagation and iOS Journey starts with omitted options.

- Updated dependencies [[`b08c28c`](https://github.com/ForgeRock/ping-react-native-sdk/commit/b08c28c0c3704b390b21a04f9f772340d137ea72), [`2ab858f`](https://github.com/ForgeRock/ping-react-native-sdk/commit/2ab858f660b319b5f686ade425be875f88ef1a8f), [`b08c28c`](https://github.com/ForgeRock/ping-react-native-sdk/commit/b08c28c0c3704b390b21a04f9f772340d137ea72)]:
  - @ping-identity/rn-core@1.2.0
  - @ping-identity/rn-types@1.2.0

## 1.1.0

### Minor Changes

- #### Added
  - New `@ping-identity/rn-protect` module for PingOne Protect fraud prevention, including behavioral data collection and Protect signals in DaVinci flows
  - First public release of the `@ping-identity/rn-davinci` module for DaVinci orchestration with form rendering and submission
  - DaVinci `BooleanCollector` and `ReadOnlyTextCollector` support, plus auto-submit for collectors flagged auto-capable by the flow
  - DaVinci polling and QRCode collectors so flows can wait on out-of-band status and display QR codes
  - DaVinci external IdP (social login) collector support
  - DaVinci support for: phone extension fields (`extension`, `showExtension`, `extensionLabel`) on the phone number collector, `richContent` on the label collector, server-provided validation rules on the password collector, structured password-policy validation errors (`INVALID_LENGTH`, `UNIQUE_CHARACTER`, `MAX_REPEAT`, `MIN_CHARACTERS`) with native constraint values, and a `validate` method for on-demand collector validation
  - Device authorization grant flow in `@ping-identity/rn-oidc` for devices with limited input, via `createOidcDeviceClient` and `useDeviceAuthGrant`
  - Pushed Authorization Request (PAR) support in `@ping-identity/rn-oidc` through the `par` client config option
  - `FidoRegistrationCollector` and `FidoAuthenticationCollector` passkey collectors for DaVinci flows in `@ping-identity/rn-fido`
  - `useJourneyForm` hook with typed, normalized form fields for simpler Journey callback handling in `@ping-identity/rn-journey`
  - Journey `ContinueNode` UI metadata exposure: page header, description, submit button text, and page footer
  - Improved Expo compatibility with config plugin ownership
  - OATH typed errors carry violated policy details, so callers can react without parsing message strings

  #### Fixed
  - `SOCIAL_LOGIN_BUTTON` no longer reported in unsupported fields when an IdP collector is present in `@ping-identity/rn-davinci`

### Patch Changes

- Updated dependencies []:
  - @ping-identity/rn-core@1.1.0
  - @ping-identity/rn-types@1.1.0

## 1.0.0

### Major Changes

- Initial stable release of the Ping Identity React Native SDK.

### Patch Changes

- Updated dependencies
  - @ping-identity/rn-core@1.0.0
  - @ping-identity/rn-types@1.0.0

## 1.0.0-beta.3

### Patch Changes

- fix(core): add RNPingCorePackage for Android autolinking

- Updated dependencies []:
  - @ping-identity/rn-types@1.0.0-beta.3
  - @ping-identity/rn-core@1.0.0-beta.3

## 1.0.0-beta.2

### Patch Changes

- fix(core): add codegenConfig to trigger Android autolinking

- Updated dependencies []:
  - @ping-identity/rn-types@1.0.0-beta.2
  - @ping-identity/rn-core@1.0.0-beta.2

## 1.0.0-beta.1

### Patch Changes

- fix: move rn-core to peerDependencies and fix workspace:\* refs in published packages

- Updated dependencies []:
  - @ping-identity/rn-types@1.0.0-beta.1
  - @ping-identity/rn-core@1.0.0-beta.1

## 1.0.0-beta.0

### Major Changes

- [`b8341ef`](https://github.com/ForgeRock/ping-react-native-sdk/commit/b8341ef2025aced0ae984529a6643a1de873fd44) Thanks [@pingidentity-gaurav](https://github.com/pingidentity-gaurav)! - Initial 1.0.0 beta release

### Patch Changes

- Updated dependencies [[`b8341ef`](https://github.com/ForgeRock/ping-react-native-sdk/commit/b8341ef2025aced0ae984529a6643a1de873fd44)]:
  - @ping-identity/rn-core@1.0.0-beta.0
  - @ping-identity/rn-types@1.0.0-beta.0
