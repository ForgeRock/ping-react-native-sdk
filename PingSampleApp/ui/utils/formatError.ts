/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
import { PingError } from '@ping-identity/rn-types';

export function formatError(error: unknown): string {
  if (error instanceof PingError) {
    const base =
      error.message === error.code
        ? `[${error.code}]`
        : `[${error.code}] ${error.message}`;
    const clientError = (error as { clientError?: unknown }).clientError;
    return typeof clientError === 'string' && clientError.length > 0
      ? `${base} (clientError: ${clientError})`
      : base;
  }
  if (error instanceof Error) {
    return error.message;
  }
  return String(error);
}
