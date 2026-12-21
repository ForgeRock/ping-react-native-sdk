/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingidentity.rncore.error

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the rejection extras built from a native ceremony's recorded
 * client error.
 */
class ClientErrorExtrasTest {

    /**
     * Ensures each known client error name is forwarded as the clientError extra
     * without triggering the warning path.
     */
    @Test
    fun extrasContainsClientErrorForEachKnownName() {
        listOf(
            "Abort",
            "Timeout",
            "Unsupported",
            "ClientNotRegistered",
            "NotAllowedError",
            "TimeoutError",
            "NotSupportedError",
            "InvalidStateError",
            "UnknownError",
        ).forEach { name ->
            val warnings = mutableListOf<String>()

            val extras = ClientErrorExtras.extras(name) { warnings.add("warned") }

            assertEquals(mapOf(ClientErrorExtras.EXTRA_CLIENT_ERROR to name), extras)
            assertTrue(warnings.isEmpty())
        }
    }

    /**
     * Ensures unknown names pass through unchanged: the native error sets are
     * open, so the bridge must not drop unrecognized values.
     */
    @Test
    fun extrasPassesThroughUnknownName() {
        val warnings = mutableListOf<String>()

        val extras = ClientErrorExtras.extras("SecurityError") { warnings.add("warned") }

        assertEquals(mapOf(ClientErrorExtras.EXTRA_CLIENT_ERROR to "SecurityError"), extras)
        assertTrue(warnings.isEmpty())
    }

    /**
     * Ensures a null value produces no extras and emits exactly one warning
     * naming the dropped extra.
     */
    @Test
    fun extrasWarnsAndReturnsEmptyWhenNull() {
        val warnings = mutableListOf<String>()

        val extras = ClientErrorExtras.extras(null) { warnings.add("warned") }

        assertTrue(extras.isEmpty())
        assertEquals(1, warnings.size)
    }

    /**
     * Ensures blank values behave like a null one: no extras, one warning.
     */
    @Test
    fun extrasWarnsAndReturnsEmptyWhenBlank() {
        listOf("", "   ").forEach { blank ->
            val warnings = mutableListOf<String>()

            val extras = ClientErrorExtras.extras(blank) { warnings.add("warned") }

            assertTrue(extras.isEmpty())
            assertEquals(1, warnings.size)
        }
    }
}
