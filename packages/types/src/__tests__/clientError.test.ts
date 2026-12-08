/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
import { PingError } from '../index';

describe('PingError.clientErrorFrom', () => {
  it('reads a non-blank clientError from the userInfo map', () => {
    expect(
      PingError.clientErrorFrom({ userInfo: { clientError: 'Abort' } }),
    ).toBe('Abort');
    expect(
      PingError.clientErrorFrom({ userInfo: { clientError: 'Timeout' } }),
    ).toBe('Timeout');
    expect(
      PingError.clientErrorFrom({
        userInfo: { clientError: 'ClientNotRegistered' },
      }),
    ).toBe('ClientNotRegistered');
  });

  it('passes unknown names through', () => {
    expect(
      PingError.clientErrorFrom({ userInfo: { clientError: 'SecurityError' } }),
    ).toBe('SecurityError');
  });

  it('returns undefined for both native rejection shapes without the key', () => {
    // Android shape: extras live in userInfo.
    expect(PingError.clientErrorFrom({ userInfo: {} })).toBeUndefined();
    // iOS shape: userInfo is empty; the code is top-level.
    expect(
      PingError.clientErrorFrom({ code: 'BINDING_SIGN_ERROR' }),
    ).toBeUndefined();
  });

  it('returns undefined for missing, non-object, or non-string userInfo', () => {
    expect(PingError.clientErrorFrom({})).toBeUndefined();
    expect(PingError.clientErrorFrom({ userInfo: null })).toBeUndefined();
    expect(
      PingError.clientErrorFrom({ userInfo: 'clientError' }),
    ).toBeUndefined();
    expect(PingError.clientErrorFrom(undefined)).toBeUndefined();
    expect(PingError.clientErrorFrom(null)).toBeUndefined();
    expect(
      PingError.clientErrorFrom({ userInfo: { clientError: 42 } }),
    ).toBeUndefined();
  });

  it('returns undefined for blank strings', () => {
    expect(
      PingError.clientErrorFrom({ userInfo: { clientError: '' } }),
    ).toBeUndefined();
    expect(
      PingError.clientErrorFrom({ userInfo: { clientError: '   ' } }),
    ).toBeUndefined();
    expect(
      PingError.clientErrorFrom({ userInfo: { clientError: '\n\t' } }),
    ).toBeUndefined();
  });

  it('reads from a real native rejection object', () => {
    const androidRejection = {
      code: 'BINDING_SIGN_ERROR',
      message: 'Signing failed',
      userInfo: {
        error: 'BINDING_SIGN_ERROR',
        type: 'binding_error',
        clientError: 'Abort',
      },
    };
    const error = PingError.from(androidRejection);
    expect(PingError.clientErrorFrom(androidRejection)).toBe('Abort');
    expect(error.code).toBe('BINDING_SIGN_ERROR');
  });
});
