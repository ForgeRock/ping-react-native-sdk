[![Ping Identity](https://www.pingidentity.com/content/dam/picr/nav/Ping-Logo-2.svg)](https://github.com/ForgeRock/ping-react-native-sdk)

# Ping Identity React Native Journey

This module exposes native-backed Journey clients for Android and iOS.

## Integrating the SDK into your project

> **Note:** This module requires that the `@ping-identity/rn-core` module is already set up and installed.

```bash
# Install & setup the core module
yarn add @ping-identity/rn-core
# Install the rn-journey module
yarn add @ping-identity/rn-journey
# If you are developing your app using iOS, run this command
cd ios && pod install
```

Optional integration packages:

```bash
yarn add @ping-identity/rn-storage
yarn add @ping-identity/rn-logger
```

### Android build requirements

> **Note:** Building this package on Android requires JDK 21 and Kotlin 2.2 or later. The Ping
> Android SDK artifacts are compiled to Java 21 bytecode, so modules that compile against them must
> also use a JVM target of 21. The React Native Gradle plugin aligns Android modules to JVM 17, so
> set `react.internal.disableJavaVersionAlignment=true` in your app's `android/gradle.properties` to
> let the JVM 21 target apply. If third-party Kotlin modules in your app fail with a JVM target
> mismatch after setting it, you can optionally set `kotlin.jvm.target.validation.mode=warning` in
> the same file.

See the [Android build requirements](https://github.com/ForgeRock/ping-react-native-sdk#android-build-requirements) section in the repository README for optional settings and framework support.

### Android redirect URI scheme

The Ping browser module (`com.pingidentity.sdks:browser`) is not part of rn-journey's dependency graph on its own (only `androidx.browser`, the Custom Tabs library, is transitive). It reaches an app via `@ping-identity/rn-oidc` or `@ping-identity/rn-external-idp`, which declare it `compileOnly`, so include one of those packages when your flow redirects through a browser. The browser module declares a redirect activity whose scheme comes from the `appRedirectUriScheme` manifest placeholder. The placeholder default in the native SDK's own debug variant never reaches consuming apps (the published AAR is the release flavor and leaves the placeholder unresolved), so your app must define the placeholder for both debug and release builds, or the manifest merge fails. Defining the placeholder is safe regardless:

```groovy
android {
  defaultConfig {
    // For redirect URI "com.example.app://callback", configure:
    manifestPlaceholders["appRedirectUriScheme"] = "com.example.app"
  }
}
```

## How to Use the SDK

### Step 1: Create a minimal client

Use this baseline configuration first.

```ts
import { createJourneyClient } from '@ping-identity/rn-journey';

const client = createJourneyClient({
  serverUrl: 'https://example.com/am',
  realm: 'alpha',
  cookie: 'iPlanetDirectoryPro',
  timeout: 30000,
});
```

### Step 1.5: Add custom HTTP headers (optional)

Pass `customHeaders` to send extra HTTP headers on every Journey request. Names must be valid
HTTP tokens, values must be strings without control characters (horizontal tab is allowed), names are matched
case-insensitively (duplicates are rejected), and SDK-managed names (`Accept-API-Version`,
`Accept-Language`, `Content-Type`, `X-Requested-With`, `X-Requested-Platform`, and the session
cookie name, `iPlanetDirectoryPro` unless you set `cookie`) are rejected because the native SDKs
set them themselves. This validation runs in `createJourneyClient`; the
native module is internal API and forwards header names as given, so do not call it directly.

```ts
const client = createJourneyClient({
  serverUrl: 'https://example.com/am',
  realm: 'alpha',
  customHeaders: { 'x-trace-id': 'trace-123' },
});
```

The SDK does not limit header size. Servers and proxies enforce their own limits and reject
oversized headers, so keep values small.

> **Warning:** Do not put secrets or credentials (access tokens, passwords, API keys) in these
> headers. Values are held in JS and native memory for the lifetime of the client and are sent
> on every Journey request.

### Step 2: Add OIDC module (with optional storage)

Add `modules.oidc` when your Journey flow needs OIDC token/session operations (for example
`user()`, `refresh()`, `userinfo()`, and `revoke()`).

Storage inside `modules.oidc.storage` and `modules.session.storage` is optional. Configure it only
if you need native-backed persistence; otherwise omit storage values.

Set `modules.oidc.par` to `true` to enable the Pushed Authorization Request flow. The native
SDK reads the PAR endpoint from the provider's OIDC discovery document. To override it, set
`modules.oidc.openId.pushedAuthorizationRequestEndpoint`.

> **Warning:** If the provider's discovery document does not advertise a PAR endpoint and no
> override is set, the native SDK sends the authorization request to an empty URL instead of
> failing fast. Confirm PAR support in your provider's discovery document, or set
> `pushedAuthorizationRequestEndpoint` explicitly, before enabling `par: true`.

```ts
import { createJourneyClient } from '@ping-identity/rn-journey';
import {
  CacheStrategy,
  configureOidcStorage,
  configureSessionStorage,
} from '@ping-identity/rn-storage';

const sessionStorage = configureSessionStorage({
  android: {
    fileName: 'journey-session',
    keyAlias: 'journey-session',
    strongBoxPreferred: true,
    cacheStrategy: 'cache_on_failure',
  },
  ios: {
    account: 'com.example.app.session',
    encryptor: true,
    cacheable: false,
  },
});

const oidcStorage = configureOidcStorage({
  android: {
    fileName: 'journey-oidc',
    keyAlias: 'journey-oidc',
    strongBoxPreferred: true,
    cacheStrategy: CacheStrategy.CACHE_ON_FAILURE,
  },
  ios: {
    account: 'com.example.app.oidc',
    encryptor: true,
    cacheable: false,
  },
});

const client = createJourneyClient({
  serverUrl: 'https://example.com/am',
  realm: 'alpha',
  cookie: 'iPlanetDirectoryPro',
  timeout: 30000,
  modules: {
    oidc: {
      clientId: 'rn-client',
      discoveryEndpoint:
        'https://example.com/am/oauth2/alpha/.well-known/openid-configuration',
      redirectUri: 'com.example.app://callback',
      scopes: ['openid', 'profile', 'email'],
      par: true,
      storage: oidcStorage,
    },
    session: {
      storage: sessionStorage,
    },
  },
});
```

Pass optional integrations through `config.modules`. The JS API is `createJourneyClient(config)`.
When provided, storage handles in `modules.session.storage` and `modules.oidc.storage` must come
from `configureSessionStorage(...)` / `configureOidcStorage(...)`.

### Step 3: Add logging integration (optional)

If you install the logger package, pass a JS logger instance created via
`@ping-identity/rn-logger`.
If the logger package is not installed/configured, do not pass logger values in Journey config.

```ts
import { createJourneyClient } from '@ping-identity/rn-journey';
import { logger } from '@ping-identity/rn-logger';

const jsLogger = logger({ level: 'debug' });

const client = createJourneyClient({
  serverUrl: 'https://example.com/am',
  logger: jsLogger,
  modules: {
    oidc: {
      clientId: 'rn-client',
      discoveryEndpoint:
        'https://example.com/am/oauth2/alpha/.well-known/openid-configuration',
      redirectUri: 'com.example.app://callback',
      scopes: ['openid'],
    },
  },
});
```

### Drive the Journey imperatively

```ts
const firstNode = await client.start('Login');
const nextNode = await client.next({
  callbacks: [
    { type: 'NameCallback', value: 'demo-user' },
    { type: 'PasswordCallback', value: 'demo-password' },
  ],
});
const resumedNode = await client.resume('com.example.app://callback?code=123');
const session = await client.user();
const refreshedSession = await client.refresh();
const userInfo = await client.userinfo();
const ssoToken = await client.ssoToken();
await client.revoke();
await client.logoutUser();
await client.dispose();
```

`useJourney` does not auto-advance nodes. Progression policy is app-controlled via explicit `next(...)` calls.

Start options are supported when initiating a journey:

```ts
const node = await client.start('Login', {
  forceAuth: true,
  noSession: true,
});
```

Handle node states explicitly in your UI flow:

```ts
const node = await client.start('Login');

switch (node.type) {
  case 'ContinueNode':
    await client.next({
      callbacks: [{ type: 'NameCallback', value: 'demo-user' }],
    });
    break;
  case 'ErrorNode':
    console.log(node.message);
    break;
  case 'FailureNode':
    console.log(node.cause ?? node.message);
    break;
  case 'SuccessNode':
    console.log('Authenticated');
    break;
}
```

### Approving a device authorization grant

When this device is acting as the approving device in an RFC 8628 device
authorization grant, pass the `verification_uri_complete` URL from the device
authorization response as the `verificationUri` start option of the
[`useJourney` hook](#use-the-react-hook). After the Journey flow authenticates
the user, the native SDK extracts the `user_code` from that URL and approves
the requesting device.

### Backchannel (transactional) authentication

When your app is the approving device in an AM/AIC **transactional
authorization** flow, your backend calls
`/authenticate/backchannel/initialize` (requires the
`back_channel_authentication` scope) and delivers the returned `redirectUri`
to the app through its own channel (push notification payload, QR code, deep
link). Pass that URI to the `useJourney` `startBackchannel` action to drive
the Journey flow; the SDK extracts `authIndexType`/`authIndexValue` from it
and drives the standard authenticate flow to a node. The URI is treated as
data and is never opened in a browser.

```tsx
function StepUpApprovalScreen({
  payload,
}: {
  payload: { redirectUri: string };
}) {
  const [node, { startBackchannel, next, loading, error }] = useJourney(client);

  useEffect(() => {
    // The gateway delivered the transaction URI (push payload, QR code, deep link).
    startBackchannel(payload.redirectUri).catch(showAlert);
  }, [payload.redirectUri]);

  if (loading) return <Spinner />;
  if (error) return <Text>{error.message}</Text>;
  if (node?.type === 'ContinueNode') {
    // render callbacks exactly like any other journey (step-up, OTP, ...)
    return <CallbackRenderer node={node} onSubmit={(v) => next(v)} />;
  }
  if (node?.type === 'ErrorNode') return <Text>{node.message}</Text>;
  return node?.type === 'SuccessNode' ? <Text>Approved</Text> : null;
}
```

Optional flags mirror `start`: `{ forceAuth: true }` forces re-authentication
and `{ noSession: true }` completes without creating an AM session (both
default to `false`):

```ts
await startBackchannel(payload.redirectUri, { noSession: true });
```

Validation failures never make a network call and resolve with a `FailureNode`
payload: empty/malformed URI, `authIndexType`/`authIndexValue` missing or
whitespace-only, or a URI host that does not match the configured `serverUrl`
host (case-insensitive). Only a blank URI throws
(`argument_error`/`JOURNEY_START_ERROR`). Expired, completed, or unknown
transactions surface as `ErrorNode` payloads carrying AM's message, and
network failures as `FailureNode` — the same node outcomes `start()` and
`resume()` produce, so existing callback rendering and error UI work
unchanged.

The `startBackchannel` action shares node state with the rest of the hook
stack (`JourneyProvider`, `useJourneyForm`), so backchannel nodes render and
progress through `next()` exactly like `start`/`resume` flows without changes.

> Note: polling `/authenticate/backchannel/info` for transaction status is a
> server-side concern; the SDK terminates at the returned node.

### Post Authentication Operations

After a Journey login succeeds, use the following operations to inspect and manage the active user session:

```ts
const userSession = await client.user();
const ssoToken = await client.ssoToken();

if (userSession) {
  const refreshedSession = await client.refresh();
  const userInfo = await client.userinfo();
  await client.revoke();
}

await client.logoutUser();
```

- `user()` returns token/session payload (`accessToken`, optional `refreshToken`, `expiresIn`, optional `userInfo`).
- `ssoToken()` returns Journey SSO session payload (`value`, `successUrl`, `realm`) when available.
- `refresh()` refreshes token payload for the active user.
- `userinfo()` fetches user claims for the active user.
- `revoke()` revokes access/refresh tokens for the active user.
- `logoutUser()` signs out and clears the active Journey user session.

### Use the React hook

```ts
import { useJourney } from '@ping-identity/rn-journey';

const [node, actions] = useJourney(client);

await actions.start('Login');

if (node?.type === 'ContinueNode') {
  await actions.next({
    callbacks: [{ type: 'NameCallback', value: 'demo-user' }],
  });
}
```

Start options are supported when initiating a journey:

```ts
const node = await actions.start('Login', {
  forceAuth: true,
  noSession: true,
});
```

To approve an RFC 8628 device authorization grant, pass the `verificationUri`
start option (see [Approving a device authorization grant](#approving-a-device-authorization-grant)):

```ts
await actions.start('Login', {
  verificationUri: 'https://example.com/device?user_code=WDJB-MJHT',
});
```

After the Journey flow authenticates the user, the native SDK extracts the
`user_code` from that URL and approves the requesting device automatically;
no extra submit step is required in the app.

### Share Journey state across multiple screens (optional)

```tsx
import { JourneyProvider, useJourney } from '@ping-identity/rn-journey';

function App(): React.ReactElement {
  return (
    <JourneyProvider client={client}>
      <AuthNavigator />
    </JourneyProvider>
  );
}

function LoginScreen(): React.ReactElement {
  const [node, actions] = useJourney();
  return <></>;
}
```

### Render callbacks with `useJourneyForm`

```ts
import { callbackType } from '@ping-identity/rn-types';
import { useJourney, useJourneyForm } from '@ping-identity/rn-journey';

const [node, actions] = useJourney(client);
const form = useJourneyForm(node);

const usernameField = form.getFieldByType(callbackType.NameCallback);
const passwordField = form.getFieldByType(callbackType.PasswordCallback);

form.setValueByType(callbackType.NameCallback, 'demo-user');
form.setValueByType(callbackType.PasswordCallback, 'demo-password');

if (form.canSubmit) {
  await actions.next(form.input);
}
```

`useJourneyForm` is headless. It manages normalized fields and submit planning, but does not render UI and does not auto-run callbacks.

Each normalized field includes `executionMode` and `requiresUserInput`.

| `executionMode`        | Meaning                                                           | `requiresUserInput` default |
| ---------------------- | ----------------------------------------------------------------- | --------------------------- |
| `manual`               | Callback value is submitted from form/planned input.              | `true`                      |
| `auto_capable`         | Callback can be executed by app auto-progress policy.             | `false`                     |
| `integration_required` | Callback family needs extra native/app integration before submit. | `false`                     |
| `output_only`          | Display/system callback, no input value expected.                 | `false`                     |
| `unsupported`          | Callback is not currently handled by helper submit logic.         | `false`                     |

`requiresUserInput` exceptions:

| Callback Type         | `executionMode` | `requiresUserInput` | Reason                                                                                   |
| --------------------- | --------------- | ------------------- | ---------------------------------------------------------------------------------------- |
| `HiddenValueCallback` | `manual`        | `false`             | Hidden payload should pass through submit planning without forcing a visible input step. |

> TODO(test-runner app)(TODO-SEPARATE-TICKET): add Journey integration and E2E tests (including `SuspendedTextOutputCallback` deep link/email resume flow) once the test-runner app is set up.

### Core callback support

The following AM core callbacks are supported on Android and iOS:

| Callback Type                     | Description                                                  | Input Handling |
| --------------------------------- | ------------------------------------------------------------ | -------------- |
| `BooleanAttributeInputCallback`   | Collects true or false input.                                | Manual input   |
| `ChoiceCallback`                  | Collects a single selection from available choices.          | Manual input   |
| `ConfirmationCallback`            | Collects one selected option from a list.                    | Manual input   |
| `ConsentMappingCallback`          | Prompts the user to consent to sharing profile data.         | Manual input   |
| `HiddenValueCallback`             | Carries non-visual form values.                              | Manual input   |
| `KbaCreateCallback`               | Collects knowledge-based question and answer values.         | Manual input   |
| `MetadataCallback`                | Injects key-value metadata into the flow.                    | Output-only    |
| `NameCallback`                    | Collects a username.                                         | Manual input   |
| `NumberAttributeInputCallback`    | Collects a numeric value.                                    | Manual input   |
| `PasswordCallback`                | Collects a password or OTP value.                            | Manual input   |
| `PollingWaitCallback`             | Instructs the client to wait and resubmit later.             | Output-only    |
| `StringAttributeInputCallback`    | Collects string attribute values.                            | Manual input   |
| `SuspendedTextOutputCallback`     | Pauses flow and resumes through external callback/deep link. | Output-only    |
| `TermsAndConditionsCallback`      | Collects acceptance of configured terms and conditions.      | Manual input   |
| `TextInputCallback`               | Collects arbitrary text input.                               | Manual input   |
| `TextOutputCallback`              | Provides display-only message content.                       | Output-only    |
| `ValidatedCreatePasswordCallback` | Collects password input with policy validation.              | Manual input   |
| `ValidatedCreateUsernameCallback` | Collects username input with policy validation.              | Manual input   |

Integration-dependent families (for example, device profile, FIDO, PingOne Protect, redirect/IdP, and ReCaptcha callbacks) are surfaced in node payloads and require client-side integration before submission (`executionMode: 'integration_required'`).

For FIDO callbacks, run explicit Journey-scoped APIs from `@ping-identity/rn-fido` (`registerForJourney(...)` / `authenticateForJourney(...)`) and then call `next(...)`.

For PingOne Protect callbacks, run explicit Journey-scoped APIs from `@ping-identity/rn-protect` (`initializeProtectForJourney(...)` / `collectProtectForJourney(...)`) and then call `next(...)`. See [Use with Journey](../protect/README.md#use-with-journey) in the rn-protect README for the full flow.

Device profile callbacks require `@ping-identity/rn-device-profile` (`collectDeviceProfileForJourney(...)`) before calling `next(...)`. Install it on both platforms: native Journey SDK 2.2.0 does not depend on the device-profile module on iOS, and on Android the device-profile dependency runs the other way (device-profile depends on journey-plugin), so it is never pulled in transitively by rn-journey. See the rn-device-profile README for the Journey usage.

### Native parity contract

Journey integration-callback handling (FIDO, PingOne Protect) is standardized across Android and iOS with the following native contract:

| Area                         | Standardized behavior                                                                                                                 |
| ---------------------------- | ------------------------------------------------------------------------------------------------------------------------------------- |
| Callback type resolution     | Runtime native callback class is authoritative; raw callback JSON `type` is fallback only.                                            |
| Callback execution ownership | FIDO callback execution is owned by `@ping-identity/rn-fido` Journey-scoped APIs, not `next(...)` callback mutations.                 |
| Protect execution ownership  | Protect callback execution is owned by `@ping-identity/rn-protect` Journey-scoped APIs, not `next(...)` callback mutations.           |
| Hidden callback ownership    | Journey/native callback execution remains the source of truth for callback state; helper layer does not force custom override values. |

## Error handling

All promise rejections throw a `JourneyError` instance, which extends `PingError extends Error`.
Use `instanceof` to narrow the error type:

```ts
import { JourneyError } from '@ping-identity/rn-journey';

try {
  await client.start('Login');
} catch (err) {
  if (err instanceof JourneyError) {
    console.log(err.code, err.type, err.message);
  }
}
```

Stable Journey error codes:

- `JOURNEY_CONFIG_ERROR`
- `JOURNEY_INIT_ERROR`
- `JOURNEY_START_ERROR`
- `JOURNEY_NEXT_ERROR`
- `JOURNEY_RESUME_ERROR`
- `JOURNEY_USER_ERROR`
- `JOURNEY_LOGOUT_ERROR`
- `JOURNEY_DISPOSE_ERROR`
- `JOURNEY_STATE_ERROR`
- `JOURNEY_CALLBACK_APPLY_ERROR`
- `JOURNEY_UNSUPPORTED_CALLBACK_ERROR`
- `JOURNEY_MISSING_INTEGRATION_ERROR`

## License

This project is licensed under the MIT License - see the [LICENSE](./LICENSE) file for details
