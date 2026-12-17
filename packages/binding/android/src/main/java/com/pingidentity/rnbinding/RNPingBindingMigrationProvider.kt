/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingidentity.rnbinding

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri

/**
 * Starts legacy binding migration at app startup, so bridge operations can await the attempt.
 *
 * This provider has no data surface and is not exported. It replaces the native SDK's
 * unmanaged startup initializer, whose asynchronous operation cannot be awaited.
 */
class RNPingBindingMigrationProvider : ContentProvider() {

    /**
     * Initiates migration without blocking the startup thread.
     *
     * @return True after the asynchronous migration has been scheduled.
     */
    override fun onCreate(): Boolean {
        context?.let(RNPingBindingCommon::startLegacyMigration)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0
}
