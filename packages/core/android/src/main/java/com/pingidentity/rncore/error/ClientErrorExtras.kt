/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

package com.pingidentity.rncore.error

/**
 * Builds the JS-facing `clientError` extras carried by a failed native ceremony
 * rejection.
 *
 * Native SDK ceremonies (device bind/sign, FIDO) record a client error name on
 * their callback or collector when they fail. The bridge forwards that name to
 * JS as the `clientError` key of the rejection userInfo so apps can branch on
 * the client-side outcome without changing the existing rejection codes.
 * Rejections raised before the native ceremony starts carry no extras.
 */
object ClientErrorExtras {
    /**
     * Key under which the client error name is placed in the rejection userInfo.
     */
    const val EXTRA_CLIENT_ERROR = "clientError"

    /**
     * Builds the rejection extras from the client error recorded by the native SDK.
     *
     * @param clientError Client error name recorded for the failed ceremony (for example
     *   a WebAuthn DOMException name or a server-parity value such as `Abort`), or null
     *   when the ceremony failed without recording one.
     * @param warn Invoked when the failure carries no client error, so the dropped extra
     *   is never silent. Callers supply their own package-specific diagnostic message.
     * @return A single-entry map with [EXTRA_CLIENT_ERROR] when `clientError` is non-blank,
     *   otherwise an empty map.
     */
    fun extras(clientError: String?, warn: () -> Unit): Map<String, String> {
        if (clientError.isNullOrBlank()) {
            warn()
            return emptyMap()
        }
        return mapOf(EXTRA_CLIENT_ERROR to clientError)
    }
}
