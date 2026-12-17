/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingtestrunner

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.module.annotations.ReactModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Test-only native module exposing the legacy ForgeRock binding seeder to JS.
 *
 * Enables the Detox E2E tier-2 suite to fabricate a legacy install (real
 * AndroidKeyStore RSA key + legacy encrypted repo entry) on the emulator and
 * exercise the SDKS-5419 migration round-trip without installing a legacy-SDK
 * build. Never ships in a production app.
 */
@ReactModule(name = LegacyBindingSeederModule.NAME)
class LegacyBindingSeederModule(reactContext: ReactApplicationContext) :
  ReactContextBaseJavaModule(reactContext) {

  override fun getName(): String = NAME

  /** Seeds a legacy `NONE`-type binding; resolves with `{ alias, userId, username, kid }`. */
  @ReactMethod
  fun seed(userId: String, username: String, promise: Promise) {
    val result = LegacyBindingSeeder.seed(reactApplicationContext, userId, username)
    promise.resolve(
      com.facebook.react.bridge.Arguments.createMap().apply {
        putString("alias", result.alias)
        putString("userId", result.userId)
        putString("username", result.username)
        putString("kid", result.kid)
      },
    )
  }

  /** Removes the seeded legacy repo entry and keystore key. */
  @ReactMethod
  fun cleanup(userId: String, promise: Promise) {
    LegacyBindingSeeder.cleanup(reactApplicationContext, userId)
    promise.resolve(null)
  }

  /** Resolves true when a legacy repo entry exists for [userId]. */
  @ReactMethod
  fun isSeeded(userId: String, promise: Promise) {
    promise.resolve(LegacyBindingSeeder.isSeeded(reactApplicationContext, userId))
  }

  /** Signs a fixed challenge with the migrated key and verifies it locally. */
  @ReactMethod
  fun signVerify(userId: String, promise: Promise) {
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      try {
        val result = LegacyBindingSeeder.signVerify(userId)
        promise.resolve(
          Arguments.createMap().apply {
            putBoolean("verified", result.verified)
            putString("alias", result.alias)
            putString("migratedKeyId", result.migratedKeyId)
            putString("algorithm", result.algorithm)
          },
        )
      } catch (error: Throwable) {
        promise.reject("SIGN_VERIFY_ERROR", error.message, error)
      }
    }
  }

  companion object {
    const val NAME = "LegacyBindingSeeder"
  }
}
