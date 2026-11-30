/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

package com.pingidentity.rnbinding

/**
 * Builds the JS-facing extras carried by a failed device bind or sign rejection.
 *
 * The native `DeviceBindingCallback` and `DeviceSigningVerifierCallback` record the
 * client error the server routes on (`Abort`, `Timeout`, `Unsupported` or
 * `ClientNotRegistered`) in their `clientError` property when a ceremony fails. The bridge
 * forwards that value to JS as the `clientError` key of the rejection userInfo so apps can
 * read it without changing the existing rejection codes. Rejections raised before the native
 * ceremony starts carry no extras.
 */
internal object BindingClientErrorMapper {

    /**
     * Key under which the client error is placed in the rejection userInfo.
     */
    const val EXTRA_CLIENT_ERROR = "clientError"

    /**
     * Builds the rejection extras from the callback's recorded client error.
     *
     * @param clientError Value of the native callback's `clientError` property after a failed
     *   ceremony, or null when none is available.
     * @param warn Called with a diagnostic message when the failure carries no client error,
     *   so the dropped extra is never silent.
     * @return A single-entry map with [EXTRA_CLIENT_ERROR] when `clientError` is non-blank,
     *   otherwise an empty map.
     */
    fun extras(clientError: String?, warn: (String) -> Unit): Map<String, String> {
        if (clientError.isNullOrBlank()) {
            warn("Device binding ceremony failed but the callback recorded no client error")
            return emptyMap()
        }
        return mapOf(EXTRA_CLIENT_ERROR to clientError)
    }
}
