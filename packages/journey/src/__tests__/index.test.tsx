/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

type NativeJourneyModuleMock = {
  configureJourney: jest.Mock;
  start: jest.Mock;
  startBackchannel: jest.Mock;
  next: jest.Mock;
  resume: jest.Mock;
  getSession: jest.Mock;
  refresh: jest.Mock;
  revoke: jest.Mock;
  userinfo: jest.Mock;
  ssoToken: jest.Mock;
  logout: jest.Mock;
  dispose: jest.Mock;
};

const createNativeMock = (
  overrides: Partial<NativeJourneyModuleMock> = {},
): NativeJourneyModuleMock => {
  return {
    configureJourney: jest.fn(async () => 'journey-id-1'),
    start: jest.fn(async () => ({
      id: 'n1',
      type: 'ContinueNode',
      callbacks: [],
    })),
    startBackchannel: jest.fn(async () => ({
      id: 'n4',
      type: 'ContinueNode',
      callbacks: [],
    })),
    next: jest.fn(async () => ({
      id: 'n2',
      type: 'ContinueNode',
      callbacks: [],
    })),
    resume: jest.fn(async () => ({
      id: 'n3',
      type: 'ContinueNode',
      callbacks: [],
    })),
    getSession: jest.fn(async () => ({ accessToken: 'token' })),
    refresh: jest.fn(async () => ({ accessToken: 'refreshed-token' })),
    revoke: jest.fn(async () => true),
    userinfo: jest.fn(async () => ({ sub: 'user-1' })),
    ssoToken: jest.fn(async () => ({
      value: 'sso',
      successUrl: '/enduser',
      realm: '/alpha',
    })),
    logout: jest.fn(async () => true),
    dispose: jest.fn(async () => undefined),
    ...overrides,
  };
};

const loadModule = async (nativeModule: NativeJourneyModuleMock) => {
  jest.resetModules();
  jest.doMock('../NativeRNPingJourney', () => ({
    __esModule: true,
    default: nativeModule,
  }));

  // eslint-disable-next-line @typescript-eslint/no-require-imports
  return require('../index');
};

describe('Journey JS API', () => {
  it('throws when serverUrl is missing', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    expect(() =>
      createJourneyClient({
        serverUrl: '',
      }),
    ).toThrow(
      '[@ping-identity/rn-journey] Missing configuration. Provide a non-empty serverUrl.',
    );
  });

  it('passes storage and logger ids to configureJourney', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      logger: {
        nativeHandle: { id: 'logger-id' },
        changeLevel: jest.fn(),
        debug: jest.fn(),
        info: jest.fn(),
        warn: jest.fn(),
        error: jest.fn(),
      },
      modules: {
        session: {
          storage: {
            id: 'session-storage-id',
            kind: 'session',
            // eslint-disable-next-line @typescript-eslint/no-explicit-any
          } as any,
        },
      },
    });

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        sessionStorageId: 'session-storage-id',
        loggerId: 'logger-id',
      }),
    );
  });

  it('does not use modules.oidc.logger for journey logger id resolution', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const oidcLogger = {
      nativeHandle: { id: 'oidc-js-logger-id' },
      changeLevel: jest.fn(),
      debug: jest.fn(),
      info: jest.fn(),
      warn: jest.fn(),
      error: jest.fn(),
    };

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      modules: {
        oidc: {
          clientId: 'rn-client',
          discoveryEndpoint:
            'https://example.com/am/oauth2/.well-known/openid-configuration',
          redirectUri: 'com.example.app://oauth2redirect',
          scopes: ['openid'],
          logger: oidcLogger,
        },
      },
    });

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        loggerId: undefined,
      }),
    );
  });

  it('uses top-level logger nativeHandle as loggerId', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const topLevelLogger = {
      nativeHandle: { id: 'top-level-logger-id' },
      changeLevel: jest.fn(),
      debug: jest.fn(),
      info: jest.fn(),
      warn: jest.fn(),
      error: jest.fn(),
    };

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      logger: topLevelLogger,
      modules: {
        oidc: {
          clientId: 'rn-client',
          discoveryEndpoint:
            'https://example.com/am/oauth2/.well-known/openid-configuration',
          redirectUri: 'com.example.app://oauth2redirect',
          scopes: ['openid'],
        },
      },
    });

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        loggerId: 'top-level-logger-id',
      }),
    );
  });

  it('does not pass loggerId when logger is omitted', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
    });

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        loggerId: undefined,
      }),
    );
  });

  it('passes timeout to configureJourney when provided', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      timeout: 30000,
    });

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        timeout: 30000,
      }),
    );
  });

  it('passes customHeaders to configureJourney when provided', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      customHeaders: { 'x-test-user': 'tester-1' },
    });

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        customHeaders: { 'x-test-user': 'tester-1' },
      }),
    );
  });

  it('snapshots customHeaders at creation so later mutations do not reach the bridge', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const headers: Record<string, string> = { 'x-test-user': 'tester-1' };
    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      customHeaders: headers,
    });

    headers['bad name'] = 'v';

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        customHeaders: { 'x-test-user': 'tester-1' },
      }),
    );
  });

  it('allows a horizontal tab in a customHeaders value', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      customHeaders: { 'x-a': 'one\ttwo' },
    });

    await client.init();

    const payload = native.configureJourney.mock.calls[0][0];
    expect(payload.customHeaders).toEqual({ 'x-a': 'one\ttwo' });
  });

  it.each([
    ['non-object', 'x-a: b'],
    ['array', ['x-a']],
    ['null', null],
    ['Map', new Map([['x-trace-id', 'abc']])],
    ['Date', new Date()],
    ['class instance', new (class Headers {})()],
    ['invalid token name', { 'bad name': 'v' }],
    ['empty name', { '': 'v' }],
    ['non-string value', { 'x-a': 1 }],
    ['CR/LF in value', { 'x-a': 'v\r\nInjected: 1' }],
    ['control char in value', { 'x-a': 'v\u0000' }],
    ['case-insensitive duplicate', { 'X-Test': 'a', 'x-test': 'b' }],
    ['protected Accept-Language', { 'Accept-Language': 'fr' }],
    ['protected Accept-API-Version', { 'accept-api-version': '1.0' }],
    ['protected Content-Type', { 'Content-Type': 'text/plain' }],
    ['protected X-Requested-With', { 'X-Requested-With': 'x' }],
    ['protected X-Requested-Platform', { 'x-requested-platform': 'x' }],
    ['default session cookie name', { iPlanetDirectoryPro: 'token' }],
    ['default session cookie name, other case', { ipLANETdirectorypro: 'x' }],
  ])('rejects invalid customHeaders: %s', async (_label, headers) => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    expect(() =>
      createJourneyClient({
        serverUrl: 'https://example.com',
        customHeaders: headers as never,
      }),
    ).toThrow(/Invalid customHeaders/);
    expect(native.configureJourney).not.toHaveBeenCalled();
  });

  it('rejects a customHeaders name equal to the configured session cookie name', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    expect(() =>
      createJourneyClient({
        serverUrl: 'https://example.com',
        cookie: 'AppSessionCookie',
        customHeaders: { appsessioncookie: 'token' },
      }),
    ).toThrow(/session cookie/);
    expect(native.configureJourney).not.toHaveBeenCalled();
  });

  it('allows the default cookie name as a custom header when cookie is overridden', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      cookie: 'AppSessionCookie',
      customHeaders: { iPlanetDirectoryPro: 'value' },
    });

    await client.init();

    const payload = native.configureJourney.mock.calls[0][0];
    expect(payload.customHeaders).toEqual({ iPlanetDirectoryPro: 'value' });
  });

  it('omits customHeaders from configureJourney when not provided', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
    });

    await client.init();

    const payload = native.configureJourney.mock.calls[0][0];
    expect(payload.customHeaders).toBeUndefined();
  });

  it('passes advanced nested OIDC config to configureJourney', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      modules: {
        oidc: {
          clientId: 'rn-client',
          redirectUri: 'com.example.app://oauth2redirect',
          openId: {
            authorizationEndpoint: 'https://example.com/am/oauth2/authorize',
            tokenEndpoint: 'https://example.com/am/oauth2/token',
            userinfoEndpoint: 'https://example.com/am/oauth2/userinfo',
            pushedAuthorizationRequestEndpoint:
              'https://example.com/am/oauth2/par',
          },
          scopes: ['openid', 'profile'],
          par: true,
          acrValues: 'loa-2',
          signOutRedirectUri: 'com.example.app://signed-out',
          state: 'state-123',
          nonce: 'nonce-123',
          uiLocales: 'en fr',
          refreshThreshold: 30,
          loginHint: 'demo-user',
          display: 'page',
          prompt: 'login',
          additionalParameters: {
            audience: 'urn:example:api',
          },
        },
      },
    });

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        clientId: 'rn-client',
        redirectUri: 'com.example.app://oauth2redirect',
        openId: {
          authorizationEndpoint: 'https://example.com/am/oauth2/authorize',
          tokenEndpoint: 'https://example.com/am/oauth2/token',
          userinfoEndpoint: 'https://example.com/am/oauth2/userinfo',
          pushedAuthorizationRequestEndpoint:
            'https://example.com/am/oauth2/par',
        },
        scopes: ['openid', 'profile'],
        par: true,
        acrValues: 'loa-2',
        signOutRedirectUri: 'com.example.app://signed-out',
        state: 'state-123',
        nonce: 'nonce-123',
        uiLocales: 'en fr',
        refreshThreshold: 30,
        loginHint: 'demo-user',
        display: 'page',
        prompt: 'login',
        additionalParameters: {
          audience: 'urn:example:api',
        },
      }),
    );
  });

  it('omits par when it is not provided in OIDC config', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      modules: {
        oidc: {
          clientId: 'rn-client',
          discoveryEndpoint:
            'https://example.com/am/oauth2/.well-known/openid-configuration',
          redirectUri: 'com.example.app://oauth2redirect',
          scopes: ['openid'],
        },
      },
    });

    await client.init();

    const payload = native.configureJourney.mock.calls[0][0];
    expect(Object.prototype.hasOwnProperty.call(payload, 'par')).toBe(false);
  });

  it('passes oidc storage id from nested OIDC config', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    const client = createJourneyClient({
      serverUrl: 'https://example.com',
      modules: {
        oidc: {
          clientId: 'rn-client',
          discoveryEndpoint:
            'https://example.com/am/oauth2/.well-known/openid-configuration',
          redirectUri: 'com.example.app://oauth2redirect',
          scopes: ['openid'],
          storage: {
            id: 'oidc-storage-id',
            kind: 'oidc',
            // eslint-disable-next-line @typescript-eslint/no-explicit-any
          } as any,
        },
      },
    });

    await client.init();

    expect(native.configureJourney).toHaveBeenCalledWith(
      expect.objectContaining({
        oidcStorageId: 'oidc-storage-id',
      }),
    );
  });

  it('throws when modules.session.storage is not a valid session handle', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    expect(() =>
      createJourneyClient({
        serverUrl: 'https://example.com',
        modules: {
          session: {
            storage: {
              id: 'session-storage-id',
              // eslint-disable-next-line @typescript-eslint/no-explicit-any
            } as any,
          },
        },
      }),
    ).toThrow(
      '[@ping-identity/rn-journey] Invalid modules.session.storage handle. ' +
        'Use configureSessionStorage(...) from @ping-identity/rn-storage.',
    );
  });

  it('throws when modules.oidc.storage is not a valid oidc handle', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);

    expect(() =>
      createJourneyClient({
        serverUrl: 'https://example.com',
        modules: {
          oidc: {
            clientId: 'rn-client',
            discoveryEndpoint:
              'https://example.com/am/oauth2/.well-known/openid-configuration',
            redirectUri: 'com.example.app://oauth2redirect',
            scopes: ['openid'],
            storage: {
              id: 'oidc-storage-id',
              kind: 'session',
              // eslint-disable-next-line @typescript-eslint/no-explicit-any
            } as any,
          },
        },
      }),
    ).toThrow(
      '[@ping-identity/rn-journey] Invalid modules.oidc.storage handle. ' +
        'Use configureOidcStorage(...) from @ping-identity/rn-storage.',
    );
  });

  it('configures only once and reuses native id', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const idA = await client.init();
    const idB = await client.getId();

    expect(idA).toBe('journey-id-1');
    expect(idB).toBe('journey-id-1');
    expect(native.configureJourney).toHaveBeenCalledTimes(1);
  });

  it('passes start options and journey name to native start', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    await client.start('Login', { forceAuth: true, noSession: true });

    expect(native.start).toHaveBeenCalledWith('journey-id-1', 'Login', {
      forceAuth: true,
      noSession: true,
    });
  });

  it('normalizes omitted start options to an empty object', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    await client.start('Login');

    expect(native.start).toHaveBeenCalledWith('journey-id-1', 'Login', {});
  });

  it('throws argument error when start journey name is empty', async () => {
    const { createJourneyClient } = await loadModule(createNativeMock());
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const err = await client.start('   ').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(Error);
    expect((err as Error).name).toBe('JourneyError');
    expect((err as { code: string }).code).toBe('JOURNEY_START_ERROR');
    expect((err as { type: string }).type).toBe('argument_error');
  });

  it('calls native next with placeholder node id and input payload', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    await client.start('Login');
    await client.next({
      callbacks: [{ type: 'NameCallback', value: 'user' }],
    });

    expect(native.next).toHaveBeenCalledWith('journey-id-1', '', {
      callbacks: [{ type: 'NameCallback', value: 'user' }],
    });
  });

  it('throws argument error when resume uri is empty', async () => {
    const { createJourneyClient } = await loadModule(createNativeMock());
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const err = await client.resume('   ').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(Error);
    expect((err as Error).name).toBe('JourneyError');
    expect((err as { code: string }).code).toBe('JOURNEY_RESUME_ERROR');
    expect((err as { type: string }).type).toBe('argument_error');
  });

  it('delegates startBackchannel to native with journey id, uri, and options', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const node = await client.startBackchannel(
      'https://tenant.example.com/am/UI/Login?authIndexType=transaction&authIndexValue=abc-123',
      { noSession: true },
    );

    expect(node).toEqual({ id: 'n4', type: 'ContinueNode', callbacks: [] });
    expect(native.startBackchannel).toHaveBeenCalledWith(
      'journey-id-1',
      'https://tenant.example.com/am/UI/Login?authIndexType=transaction&authIndexValue=abc-123',
      { noSession: true },
    );
  });

  it('passes empty options to native startBackchannel when omitted', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    await client.startBackchannel(
      'https://tenant.example.com/am/UI/Login?authIndexType=transaction&authIndexValue=abc-123',
    );

    expect(native.startBackchannel).toHaveBeenCalledWith(
      'journey-id-1',
      'https://tenant.example.com/am/UI/Login?authIndexType=transaction&authIndexValue=abc-123',
      {},
    );
  });

  it('surfaces native validation failures as resolved FailureNode payloads', async () => {
    const native = createNativeMock({
      startBackchannel: jest.fn(async () => ({
        type: 'FailureNode',
        message: 'Backchannel URI host does not match configured serverUrl',
        cause: 'Backchannel URI host does not match configured serverUrl',
      })),
    });
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const node = await client.startBackchannel(
      'https://evil.example.com/am/UI/Login?authIndexType=transaction&authIndexValue=abc-123',
    );

    expect(node.type).toBe('FailureNode');
    expect((node as { message: string }).message).toContain(
      'host does not match',
    );
  });

  it('maps native startBackchannel rejections to JourneyError', async () => {
    const native = createNativeMock({
      startBackchannel: jest.fn(async () => {
        throw new Error('native boom');
      }),
    });
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const err = await client
      .startBackchannel(
        'https://tenant.example.com/am/UI/Login?authIndexType=transaction&authIndexValue=abc-123',
      )
      .catch((e: unknown) => e);

    expect(err).toBeInstanceOf(Error);
    expect((err as Error).name).toBe('JourneyError');
  });

  it('throws argument error when backchannel uri is empty', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const err = await client.startBackchannel('   ').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(Error);
    expect((err as Error).name).toBe('JourneyError');
    expect((err as { code: string }).code).toBe('JOURNEY_START_ERROR');
    expect((err as { type: string }).type).toBe('argument_error');
    expect(native.startBackchannel).not.toHaveBeenCalled();
  });

  it('forwards user, refresh, revoke, userinfo, ssoToken, and logout calls to native', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const session = await client.user();
    const refreshedSession = await client.refresh();
    const didRevoke = await client.revoke();
    const userInfo = await client.userinfo();
    const ssoToken = await client.ssoToken();
    const didLogout = await client.logoutUser();

    expect(session).toEqual({ accessToken: 'token' });
    expect(refreshedSession).toEqual({ accessToken: 'refreshed-token' });
    expect(didRevoke).toBe(true);
    expect(userInfo).toEqual({ sub: 'user-1' });
    expect(ssoToken).toEqual({
      value: 'sso',
      successUrl: '/enduser',
      realm: '/alpha',
    });
    expect(didLogout).toBe(true);
    expect(native.getSession).toHaveBeenCalledWith('journey-id-1');
    expect(native.refresh).toHaveBeenCalledWith('journey-id-1');
    expect(native.revoke).toHaveBeenCalledWith('journey-id-1');
    expect(native.userinfo).toHaveBeenCalledWith('journey-id-1');
    expect(native.ssoToken).toHaveBeenCalledWith('journey-id-1');
    expect(native.logout).toHaveBeenCalledWith('journey-id-1');
  });

  it('disposes native journey instance and clears cached id', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    await client.init();
    await client.dispose();
    await client.init();

    expect(native.dispose).toHaveBeenCalledWith('journey-id-1');
    expect(native.configureJourney).toHaveBeenCalledTimes(2);
  });

  it('skips native dispose when client was never initialized', async () => {
    const native = createNativeMock();
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    await client.dispose();

    expect(native.dispose).not.toHaveBeenCalled();
    expect(native.configureJourney).not.toHaveBeenCalled();
  });

  it('propagates native rejections for session operations', async () => {
    const nativeError = {
      type: 'state_error',
      error: 'JOURNEY_STATE_ERROR',
      message: 'native failure',
    };
    const native = createNativeMock({
      getSession: jest.fn(async () => {
        throw nativeError;
      }),
      refresh: jest.fn(async () => {
        throw nativeError;
      }),
      revoke: jest.fn(async () => {
        throw nativeError;
      }),
      userinfo: jest.fn(async () => {
        throw nativeError;
      }),
      ssoToken: jest.fn(async () => {
        throw nativeError;
      }),
      logout: jest.fn(async () => {
        throw nativeError;
      }),
    });
    const { createJourneyClient } = await loadModule(native);
    const client = createJourneyClient({ serverUrl: 'https://example.com' });

    const assertPingError = (err: unknown) => {
      expect(err).toBeInstanceOf(Error);
      expect((err as Error).name).toBe('JourneyError');
      expect((err as { code: string }).code).toBe('JOURNEY_STATE_ERROR');
      expect((err as Error).message).toBe('native failure');
    };

    assertPingError(await client.user().catch((e: unknown) => e));
    assertPingError(await client.refresh().catch((e: unknown) => e));
    assertPingError(await client.revoke().catch((e: unknown) => e));
    assertPingError(await client.userinfo().catch((e: unknown) => e));
    assertPingError(await client.ssoToken().catch((e: unknown) => e));
    assertPingError(await client.logoutUser().catch((e: unknown) => e));
  });
});
