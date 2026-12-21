/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
import { PingError } from '@ping-identity/rn-types';
import { BindingError } from '../types';

describe('BindingError.from', () => {
  it('reads clientError from the native rejection userInfo', () => {
    const err = BindingError.from({
      error: 'BINDING_SIGN_ERROR',
      type: 'binding_error',
      message: 'm',
      userInfo: { clientError: 'Timeout' },
    });

    expect(err).toBeInstanceOf(BindingError);
    expect(err).toBeInstanceOf(PingError);
    expect(err.name).toBe('BindingError');
    expect(err.code).toBe('BINDING_SIGN_ERROR');
    expect(err.type).toBe('binding_error');
    expect(err.message).toBe('m');
    expect(err.clientError).toBe('Timeout');
  });

  it.each(['Abort', 'Timeout', 'Unsupported', 'ClientNotRegistered'])(
    'exposes the known client error name %s',
    (clientError) => {
      const err = BindingError.from({
        error: 'BINDING_SIGN_ERROR',
        type: 'binding_error',
        message: 'sign failed',
        userInfo: { clientError },
      });

      expect(err.clientError).toBe(clientError);
    },
  );

  it('passes through unknown client error names unchanged', () => {
    const err = BindingError.from({
      error: 'BINDING_SIGN_ERROR',
      type: 'binding_error',
      message: 'm',
      userInfo: { clientError: 'SomethingNew' },
    });

    expect(err.clientError).toBe('SomethingNew');
  });

  it('reads clientError from the Android rejection shape', () => {
    const err = BindingError.from({
      userInfo: {
        error: 'BINDING_CANCELLED',
        type: 'binding_error',
        message: 'cancelled',
        clientError: 'Abort',
      },
    });

    expect(err.code).toBe('BINDING_CANCELLED');
    expect(err.type).toBe('binding_error');
    expect(err.message).toBe('cancelled');
    expect(err.clientError).toBe('Abort');
  });

  it('reads clientError from the iOS rejection shape', () => {
    const err = BindingError.from({
      code: 'BINDING_AUTH_FAILED',
      message: 'auth failed',
      userInfo: { clientError: 'Abort' },
    });

    expect(err.code).toBe('BINDING_AUTH_FAILED');
    expect(err.message).toBe('auth failed');
    expect(err.clientError).toBe('Abort');
  });

  it.each([
    [
      'no userInfo',
      { error: 'BINDING_SIGN_ERROR', type: 'binding_error', message: 'm' },
    ],
    [
      'null userInfo',
      {
        error: 'BINDING_SIGN_ERROR',
        type: 'binding_error',
        message: 'm',
        userInfo: null,
      },
    ],
    [
      'userInfo without a clientError key',
      {
        error: 'BINDING_SIGN_ERROR',
        type: 'binding_error',
        message: 'm',
        userInfo: { error: 'BINDING_SIGN_ERROR' },
      },
    ],
    [
      'a non-string clientError',
      {
        error: 'BINDING_SIGN_ERROR',
        type: 'binding_error',
        message: 'm',
        userInfo: { clientError: 42 },
      },
    ],
    [
      'an empty clientError',
      {
        error: 'BINDING_SIGN_ERROR',
        type: 'binding_error',
        message: 'm',
        userInfo: { clientError: '' },
      },
    ],
    [
      'a whitespace-only clientError',
      {
        error: 'BINDING_SIGN_ERROR',
        type: 'binding_error',
        message: 'm',
        userInfo: { clientError: '   ' },
      },
    ],
  ])(
    'leaves clientError undefined for a rejection carrying %s',
    (_label, nativeError) => {
      const err = BindingError.from(nativeError);

      expect(err.clientError).toBeUndefined();
      expect('clientError' in err).toBe(false);
    },
  );

  it('returns the same instance when the value is already a BindingError', () => {
    const existing = new BindingError(
      'm',
      'BINDING_SIGN_ERROR',
      'binding_error',
      undefined,
      'Abort',
    );

    expect(BindingError.from(existing)).toBe(existing);
  });

  it('wraps a non-binding PingError and leaves clientError undefined', () => {
    const err = BindingError.from(new PingError('m', 'SOME_CODE', 'some_type'));

    expect(err).toBeInstanceOf(BindingError);
    expect(err.code).toBe('SOME_CODE');
    expect(err.type).toBe('some_type');
    expect(err.clientError).toBeUndefined();
  });

  it('preserves status from the native rejection', () => {
    const err = BindingError.from({
      error: 'BINDING_SIGN_ERROR',
      type: 'binding_error',
      message: 'm',
      status: 401,
      userInfo: { clientError: 'Abort' },
    });

    expect(err.status).toBe(401);
    expect(err.clientError).toBe('Abort');
  });

  it('preserves the stack of a thrown Error', () => {
    const raw = new Error('boom');
    raw.stack = 'Error: boom\n    at native';

    const err = BindingError.from(raw);

    expect(err.stack).toBe('Error: boom\n    at native');
    expect(err.clientError).toBeUndefined();
  });

  it('normalizes unknown values without a clientError', () => {
    expect(BindingError.from('plain string').clientError).toBeUndefined();
    expect(BindingError.from(undefined).clientError).toBeUndefined();
  });
});

describe('BindingError constructor', () => {
  it('does not define clientError when it is not supplied', () => {
    const err = new BindingError('m', 'BINDING_ERROR', 'binding_error', 500);

    expect(err.clientError).toBeUndefined();
    expect('clientError' in err).toBe(false);
    expect(Object.keys(err)).not.toContain('clientError');
    expect(err.status).toBe(500);
  });

  it('keeps instanceof checks working', () => {
    const err = new BindingError(
      'm',
      'BINDING_SIGN_ERROR',
      'binding_error',
      undefined,
      'Timeout',
    );

    expect(err).toBeInstanceOf(BindingError);
    expect(err).toBeInstanceOf(PingError);
    expect(err).toBeInstanceOf(Error);
    expect(err.name).toBe('BindingError');
    expect(err.clientError).toBe('Timeout');
  });
});
