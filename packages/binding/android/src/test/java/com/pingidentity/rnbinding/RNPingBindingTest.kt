/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingidentity.rnbinding

import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.biometric.BiometricPrompt
import com.facebook.react.bridge.JavaOnlyArray
import com.facebook.react.bridge.JavaOnlyMap
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.WritableArray
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.facebook.soloader.SoLoader
import com.facebook.soloader.nativeloader.NativeLoader
import com.facebook.soloader.nativeloader.SystemDelegate
import com.pingidentity.device.binding.Prompt
import com.pingidentity.device.binding.UserKey
import com.pingidentity.device.binding.UserKeysStorage
import com.pingidentity.device.binding.journey.DeviceBindingCallback
import com.pingidentity.device.binding.journey.DeviceSigningVerifierCallback
import com.pingidentity.rncore.CoreRuntime
import com.pingidentity.device.binding.authenticator.AppPinConfig
import com.pingidentity.device.binding.authenticator.DeviceBindingAuthenticationType
import com.pingidentity.device.binding.authenticator.exception.AbortException
import com.pingidentity.device.binding.authenticator.exception.BiometricAuthenticationException
import com.pingidentity.android.ContextProvider
import com.pingidentity.device.binding.authenticator.exception.DeviceNotRegisteredException
import com.pingidentity.device.binding.authenticator.exception.DeviceNotSupportedException
import com.pingidentity.device.binding.authenticator.exception.InvalidClaimException
import com.pingidentity.device.binding.authenticator.exception.InvalidCredentialException
import com.pingidentity.device.binding.journey.toClientError
import com.pingidentity.device.binding.migration.LegacyEncryptedFileKeyStore
import com.pingidentity.migration.ExecutionContext
import com.pingidentity.migration.Migration
import com.pingidentity.migration.MigrationStep
import com.pingidentity.migration.MigrationProgress
import com.pingidentity.migration.MigrationStepResult
import com.pingidentity.storage.MemoryStorage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * Unit tests for Binding module metadata and bridge behavior.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], shadows = [ShadowBindingArguments::class])
class RNPingBindingTest {

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    RNPingBindingCommon.invalidate()
    CoreRuntime.journeyCallbackResolver = null
    runCatching { SoLoader.init(RuntimeEnvironment.getApplication(), false) }
    runCatching { NativeLoader.init(SystemDelegate()) }
    runCatching { ContextProvider.init(RuntimeEnvironment.getApplication()) }
    RNPingBindingCommon.foregroundActivityProvider = { true }
    val storage = mockk<UserKeysStorage>()
    coEvery { storage.findAll() } returns emptyList()
    injectUserKeysStorage(storage)
  }

  @After
  fun tearDown() {
    RNPingBindingCommon.invalidate()
    CoreRuntime.journeyCallbackResolver = null
    RNPingBindingCommon.foregroundActivityProvider = { true }
    RNPingBindingCommon.migrationProvider = { _ -> LegacyBindingMigration.migration() }
    RNPingBindingCommon.migrationEventEmitter = null
    unmockkConstructor(LegacyEncryptedFileKeyStore::class, AppPinConfig::class)
    Dispatchers.resetMain()
  }

  // MARK: - Error code contracts

  /**
   * Ensures BINDING_ERROR is the correct stable value.
   */
  @Test
  fun errorCodeBindingErrorIsCorrect() {
    assertEquals("BINDING_ERROR", BindingErrorCodes.BINDING_ERROR)
  }

  /**
   * Ensures BINDING_BIND_ERROR is the correct stable value.
   */
  @Test
  fun errorCodeBindErrorIsCorrect() {
    assertEquals("BINDING_BIND_ERROR", BindingErrorCodes.BINDING_BIND_ERROR)
  }

  /**
   * Ensures BINDING_SIGN_ERROR is the correct stable value.
   */
  @Test
  fun errorCodeSignErrorIsCorrect() {
    assertEquals("BINDING_SIGN_ERROR", BindingErrorCodes.BINDING_SIGN_ERROR)
  }

  /**
   * Ensures BINDING_CANCELLED is the correct stable value.
   */
  @Test
  fun errorCodeCancelledIsCorrect() {
    assertEquals("BINDING_CANCELLED", BindingErrorCodes.BINDING_CANCELLED)
  }

  /**
   * Ensures BINDING_UNSUPPORTED_DEVICE is the correct stable value.
   */
  @Test
  fun errorCodeUnsupportedDeviceIsCorrect() {
    assertEquals("BINDING_UNSUPPORTED_DEVICE", BindingErrorCodes.BINDING_UNSUPPORTED_DEVICE)
  }

  /**
   * Ensures BINDING_NOT_REGISTERED is the correct stable value.
   */
  @Test
  fun errorCodeNotRegisteredIsCorrect() {
    assertEquals("BINDING_NOT_REGISTERED", BindingErrorCodes.BINDING_NOT_REGISTERED)
  }

  /**
   * Ensures BINDING_UI_UNAVAILABLE is the correct stable value.
   */
  @Test
  fun errorCodeUiUnavailableIsCorrect() {
    assertEquals("BINDING_UI_UNAVAILABLE", BindingErrorCodes.BINDING_UI_UNAVAILABLE)
  }

  /**
   * Ensures BINDING_CALLBACK_NOT_FOUND is the correct stable value.
   */
  @Test
  fun errorCodeCallbackNotFoundIsCorrect() {
    assertEquals("BINDING_CALLBACK_NOT_FOUND", BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND)
  }

  /**
   * Ensures BINDING_KEY_READ_ERROR is the correct stable value.
   */
  @Test
  fun errorCodeKeyReadErrorIsCorrect() {
    assertEquals("BINDING_KEY_READ_ERROR", BindingErrorCodes.BINDING_KEY_READ_ERROR)
  }

  /**
   * Ensures BINDING_KEY_DELETE_ERROR is the correct stable value.
   */
  @Test
  fun errorCodeKeyDeleteErrorIsCorrect() {
    assertEquals("BINDING_KEY_DELETE_ERROR", BindingErrorCodes.BINDING_KEY_DELETE_ERROR)
  }

  /**
   * Ensures BINDING_KEY_INVALIDATED is the correct stable value.
   */
  @Test
  fun errorCodeKeyInvalidatedIsCorrect() {
    assertEquals("BINDING_KEY_INVALIDATED", BindingErrorCodes.BINDING_KEY_INVALIDATED)
  }

  /**
   * Ensures BINDING_AUTH_FAILED is the correct stable value.
   */
  @Test
  fun errorCodeAuthFailedIsCorrect() {
    assertEquals("BINDING_AUTH_FAILED", BindingErrorCodes.BINDING_AUTH_FAILED)
  }

  /**
   * BiometricAuthenticationException (non-cancellation) maps to BINDING_AUTH_FAILED.
   * KeyPermanentlyInvalidatedException is caught separately before this branch is reached.
   */
  @Test
  fun biometricAuthExceptionMapsToAuthFailed() {
    val error = BiometricAuthenticationException(
      BiometricPrompt.ERROR_HW_UNAVAILABLE,
      "Hardware unavailable"
    )
    assertEquals(
      BindingErrorCodes.BINDING_AUTH_FAILED,
      resolveBindingErrorCode(error, BindingErrorCodes.BINDING_SIGN_ERROR)
    )
  }

  /**
   * BiometricAuthenticationException with user-cancel codes maps to BINDING_CANCELLED.
   */
  @Test
  fun biometricAuthExceptionWithUserCancelMapsToBindingCancelled() {
    listOf(
      BiometricPrompt.ERROR_USER_CANCELED,
      BiometricPrompt.ERROR_NEGATIVE_BUTTON,
      BiometricPrompt.ERROR_CANCELED,
      BiometricPrompt.ERROR_TIMEOUT,
    ).forEach { code ->
      val error = BiometricAuthenticationException(code, "Cancelled")
      assertEquals(
        "Expected BINDING_CANCELLED for errorCode=$code",
        BindingErrorCodes.BINDING_CANCELLED,
        resolveBindingErrorCode(error, BindingErrorCodes.BINDING_SIGN_ERROR)
      )
    }
  }

  /**
   * BiometricAuthenticationException with any other error code (e.g. lockout)
   * maps to BINDING_AUTH_FAILED — the key is intact and the operation can be retried.
   */
  @Test
  fun biometricAuthExceptionWithLockoutCodeMapsToAuthFailed() {
    val error = BiometricAuthenticationException(
      BiometricPrompt.ERROR_LOCKOUT,
      "Too many attempts"
    )
    assertEquals(
      BindingErrorCodes.BINDING_AUTH_FAILED,
      resolveBindingErrorCode(error, BindingErrorCodes.BINDING_SIGN_ERROR)
    )
  }

  // MARK: - Common behavior

  /**
   * Ensures bind rejects when no foreground activity is available.
   */
  @Test
  fun bindForJourneyRejectsWhenActivityUnavailable() {
    RNPingBindingCommon.foregroundActivityProvider = { false }
    val promise = TestPromise()

    RNPingBindingCommon.bindForJourney("journey-123", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    assertEquals(BindingErrorCodes.BINDING_UI_UNAVAILABLE, promise.rejectedCode)
    assertEquals(
      "No foreground activity is available for Journey device binding.",
      promise.rejectedMessage
    )
  }

  /**
   * Ensures sign rejects when no foreground activity is available.
   */
  @Test
  fun signForJourneyRejectsWhenActivityUnavailable() {
    RNPingBindingCommon.foregroundActivityProvider = { false }
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("journey-123", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    assertEquals(BindingErrorCodes.BINDING_UI_UNAVAILABLE, promise.rejectedCode)
    assertEquals(
      "No foreground activity is available for Journey device signing.",
      promise.rejectedMessage
    )
  }

  /**
   * Ensures bind rejects with argument error when journey id is empty.
   */
  @Test
  fun bindForJourneyRejectsWhenJourneyIdEmpty() {
    val promise = TestPromise()

    RNPingBindingCommon.bindForJourney("", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await())
    assertEquals(BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND, promise.rejectedCode)
    assertEquals(
      "Journey id must not be empty for device binding.",
      promise.rejectedMessage
    )
  }

  /**
   * Ensures sign rejects with argument error when journey id is empty.
   */
  @Test
  fun signForJourneyRejectsWhenJourneyIdEmpty() {
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await())
    assertEquals(BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND, promise.rejectedCode)
    assertEquals(
      "Journey id must not be empty for device signing.",
      promise.rejectedMessage
    )
  }

  /**
   * Ensures bind rejects when callback resolution fails.
   */
  @Test
  fun bindForJourneyRejectsWhenCallbackMissing() {
    RNPingBindingCommon.foregroundActivityProvider = { false }
    val promise = TestPromise()
    RNPingBindingCommon.bindForJourney("journey-missing", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    assertEquals(BindingErrorCodes.BINDING_UI_UNAVAILABLE, promise.rejectedCode)
  }

  /**
   * Ensures sign rejects when callback resolution fails.
   */
  @Test
  fun signForJourneyRejectsWhenCallbackMissing() {
    RNPingBindingCommon.foregroundActivityProvider = { false }
    val promise = TestPromise()
    RNPingBindingCommon.signForJourney("journey-missing", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    assertEquals(BindingErrorCodes.BINDING_UI_UNAVAILABLE, promise.rejectedCode)
  }

  /**
   * Ensures a fulfilled native sign result with a client error rejects the JS promise.
   */
  @Test
  fun signClientErrorRejectsFulfilledNativeResult() {
    val promise = TestPromise()

    assertTrue(rejectSignClientError(promise, "Timeout"))

    assertEquals(BindingErrorCodes.BINDING_SIGN_ERROR, promise.rejectedCode)
    assertEquals("Native device signing failed with client error: Timeout", promise.rejectedMessage)
  }

  /**
   * Ensures an empty native client error does not reject successful signing.
   */
  @Test
  fun blankSignClientErrorDoesNotReject() {
    val promise = TestPromise()

    assertFalse(rejectSignClientError(promise, " "))
    assertNull(promise.rejectedCode)
  }

  /** A successful retry must not be rejected by the previous callback's client error. */
  @Test
  fun signForJourney_clearsStaleClientErrorBeforeRetry() {
    val callback = installSignCallback(Result.success("test-jws"), initialClientError = "Abort")
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue("sign should settle", promise.await())
    assertNull(promise.rejectedCode)
    assertEquals("success", (promise.resolvedValue as WritableMap).getString("type"))
    assertEquals("", callback.clientError)
  }

  /** Clearing an old error must not suppress an error reported by the current sign result. */
  @Test
  fun signForJourney_rejectsCurrentClientError() {
    installSignCallback(Result.success("test-jws"), clientErrorAfterSign = "NOT_REGISTERED")
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue("sign should settle", promise.await())
    assertEquals(BindingErrorCodes.BINDING_SIGN_ERROR, promise.rejectedCode)
    assertTrue(promise.rejectedMessage!!.contains("NOT_REGISTERED"))
  }

  /** An empty JWS is not reported as a successful signing result. */
  @Test
  fun signForJourney_rejectsEmptyJwsResult() {
    installSignCallback(Result.success(""))
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue("sign should settle", promise.await())
    assertEquals(BindingErrorCodes.BINDING_SIGN_ERROR, promise.rejectedCode)
    assertTrue(promise.rejectedMessage!!.contains("no JWS"))
  }

  // MARK: - clientError extras

  /**
   * Builds a [TimeoutCancellationException] the way the native signing timeout does.
   */
  private fun timeoutException(): TimeoutCancellationException = runBlocking {
    try {
      withTimeout(1) { delay(10_000) }
      error("withTimeout did not time out")
    } catch (e: TimeoutCancellationException) {
      e
    }
  }

  /**
   * Runs signForJourney against a mocked native callback whose sign fails with [error] and
   * whose recorded client error is [nativeClientError], and returns the settled promise.
   */
  private fun rejectSign(error: Throwable, nativeClientError: String): TestPromise {
    val callback = mockk<DeviceSigningVerifierCallback>(relaxed = true)
    coEvery { callback.sign(any()) } returns Result.failure(error)
    every { callback.clientError } returns nativeClientError
    CoreRuntime.journeyCallbackResolver = { listOf(callback) }
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    return promise
  }

  /**
   * Runs bindForJourney against a mocked native callback whose bind fails with [error] and
   * whose recorded client error is [nativeClientError], and returns the settled promise.
   */
  private fun rejectBind(error: Throwable, nativeClientError: String): TestPromise {
    val callback = mockk<DeviceBindingCallback>(relaxed = true)
    coEvery { callback.bind(any()) } returns Result.failure(error)
    every { callback.clientError } returns nativeClientError
    CoreRuntime.journeyCallbackResolver = { listOf(callback) }
    val promise = TestPromise()

    RNPingBindingCommon.bindForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    return promise
  }

  private fun assertSignRejection(
    error: Throwable,
    nativeClientError: String,
    expectedCode: String
  ) {
    val promise = rejectSign(error, nativeClientError)
    assertEquals(expectedCode, promise.rejectedCode)
    assertEquals(nativeClientError, promise.rejectedUserInfo?.getString("clientError"))
  }

  private fun assertBindRejection(
    error: Throwable,
    nativeClientError: String,
    expectedCode: String
  ) {
    val promise = rejectBind(error, nativeClientError)
    assertEquals(expectedCode, promise.rejectedCode)
    assertEquals(nativeClientError, promise.rejectedUserInfo?.getString("clientError"))
  }

  private fun assertNoClientError(promise: TestPromise) {
    assertFalse(promise.rejectedUserInfo?.hasKey("clientError") == true)
  }

  /**
   * A user-aborted sign carries Abort and keeps the cancelled code.
   */
  @Test
  fun signForJourneyAbortCarriesAbortClientError() {
    assertSignRejection(AbortException(), "Abort", BindingErrorCodes.BINDING_CANCELLED)
  }

  /**
   * A dismissed biometric prompt carries Abort and keeps the cancelled code.
   */
  @Test
  fun signForJourneyBiometricCancelCarriesAbortClientError() {
    assertSignRejection(
      BiometricAuthenticationException(BiometricPrompt.ERROR_USER_CANCELED, "Cancelled"),
      "Abort",
      BindingErrorCodes.BINDING_CANCELLED
    )
  }

  /**
   * A biometric lockout carries Abort while the bridge code stays AUTH_FAILED.
   */
  @Test
  fun signForJourneyBiometricLockoutCarriesAbortClientError() {
    assertSignRejection(
      BiometricAuthenticationException(BiometricPrompt.ERROR_LOCKOUT, "Too many attempts"),
      "Abort",
      BindingErrorCodes.BINDING_AUTH_FAILED
    )
  }

  /**
   * A wrong PIN with no retries left carries Abort while the bridge code stays AUTH_FAILED.
   */
  @Test
  fun signForJourneyInvalidCredentialCarriesAbortClientError() {
    assertSignRejection(
      InvalidCredentialException(),
      "Abort",
      BindingErrorCodes.BINDING_AUTH_FAILED
    )
  }

  /**
   * A missing local key carries ClientNotRegistered and keeps the not-registered code.
   */
  @Test
  fun signForJourneyNotRegisteredCarriesClientNotRegistered() {
    assertSignRejection(
      DeviceNotRegisteredException(),
      "ClientNotRegistered",
      BindingErrorCodes.BINDING_NOT_REGISTERED
    )
  }

  /**
   * A reserved claim name carries Abort while the bridge code stays INVALID_CONFIG.
   */
  @Test
  fun signForJourneyInvalidClaimCarriesAbortClientError() {
    assertSignRejection(
      InvalidClaimException(),
      "Abort",
      BindingErrorCodes.BINDING_INVALID_CONFIG
    )
  }

  /**
   * A native signing timeout carries Timeout while the bridge code falls back to SIGN_ERROR.
   */
  @Test
  fun signForJourneyTimeoutCarriesTimeoutClientError() {
    assertSignRejection(
      timeoutException(),
      "Timeout",
      BindingErrorCodes.BINDING_SIGN_ERROR
    )
  }

  /**
   * An unclassified failure carries Abort while the bridge code stays SIGN_ERROR.
   */
  @Test
  fun signForJourneyUnclassifiedFailureCarriesAbortClientError() {
    assertSignRejection(
      RuntimeException("Key selection cancelled"),
      "Abort",
      BindingErrorCodes.BINDING_SIGN_ERROR
    )
  }

  /**
   * An invalidated key carries Abort while the bridge code stays KEY_INVALIDATED.
   */
  @Test
  fun signForJourneyKeyInvalidatedCarriesAbortClientError() {
    assertSignRejection(
      KeyPermanentlyInvalidatedException("Key permanently invalidated"),
      "Abort",
      BindingErrorCodes.BINDING_KEY_INVALIDATED
    )
  }

  /**
   * A user-aborted bind carries Abort and keeps the cancelled code.
   */
  @Test
  fun bindForJourneyAbortCarriesAbortClientError() {
    assertBindRejection(AbortException(), "Abort", BindingErrorCodes.BINDING_CANCELLED)
  }

  /**
   * An unsupported device carries Unsupported and keeps the unsupported-device code.
   */
  @Test
  fun bindForJourneyUnsupportedDeviceCarriesUnsupportedClientError() {
    assertBindRejection(
      DeviceNotSupportedException(),
      "Unsupported",
      BindingErrorCodes.BINDING_UNSUPPORTED_DEVICE
    )
  }

  /**
   * A missing registration carries ClientNotRegistered and keeps the not-registered code.
   */
  @Test
  fun bindForJourneyNotRegisteredCarriesClientNotRegistered() {
    assertBindRejection(
      DeviceNotRegisteredException(),
      "ClientNotRegistered",
      BindingErrorCodes.BINDING_NOT_REGISTERED
    )
  }

  /**
   * A native bind timeout carries Timeout while the bridge code falls back to BIND_ERROR.
   */
  @Test
  fun bindForJourneyTimeoutCarriesTimeoutClientError() {
    assertBindRejection(
      timeoutException(),
      "Timeout",
      BindingErrorCodes.BINDING_BIND_ERROR
    )
  }

  /**
   * A blank recorded client error is dropped from the rejection and the code is unchanged.
   */
  @Test
  fun signForJourneyOmitsClientErrorWhenNativeValueIsBlank() {
    listOf("", "   ").forEach { blank ->
      val promise = rejectSign(AbortException(), blank)

      assertEquals(BindingErrorCodes.BINDING_CANCELLED, promise.rejectedCode)
      assertNoClientError(promise)
    }
  }

  /**
   * A blank recorded client error is dropped from a bind rejection.
   */
  @Test
  fun bindForJourneyOmitsClientErrorWhenNativeValueIsBlank() {
    val promise = rejectBind(AbortException(), "")

    assertEquals(BindingErrorCodes.BINDING_CANCELLED, promise.rejectedCode)
    assertNoClientError(promise)
  }

  /**
   * Rejections raised before native signing starts carry no clientError.
   */
  @Test
  fun signForJourneyPreSignRejectionsCarryNoClientError() {
    val blankId = TestPromise()
    RNPingBindingCommon.signForJourney("", JavaOnlyMap(), JavaOnlyMap(), blankId)
    assertTrue(blankId.await())
    assertEquals(BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND, blankId.rejectedCode)
    assertNoClientError(blankId)

    RNPingBindingCommon.foregroundActivityProvider = { false }
    val noActivity = TestPromise()
    RNPingBindingCommon.signForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), noActivity)
    assertTrue(noActivity.await(timeoutMs = 5_000))
    assertEquals(BindingErrorCodes.BINDING_UI_UNAVAILABLE, noActivity.rejectedCode)
    assertNoClientError(noActivity)
  }

  /**
   * Rejections raised before native binding starts carry no clientError.
   */
  @Test
  fun bindForJourneyPreBindRejectionsCarryNoClientError() {
    val blankId = TestPromise()
    RNPingBindingCommon.bindForJourney("", JavaOnlyMap(), JavaOnlyMap(), blankId)
    assertTrue(blankId.await())
    assertEquals(BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND, blankId.rejectedCode)
    assertNoClientError(blankId)

    RNPingBindingCommon.foregroundActivityProvider = { false }
    val noActivity = TestPromise()
    RNPingBindingCommon.bindForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), noActivity)
    assertTrue(noActivity.await(timeoutMs = 5_000))
    assertEquals(BindingErrorCodes.BINDING_UI_UNAVAILABLE, noActivity.rejectedCode)
    assertNoClientError(noActivity)
  }

  /**
   * A journey with no matching signing callback rejects with CALLBACK_NOT_FOUND and no clientError.
   */
  @Test
  fun signForJourneyCallbackNotFoundCarriesNoClientError() {
    listOf<(String) -> List<Any>?>({ null }, { emptyList() }).forEach { resolver ->
      CoreRuntime.journeyCallbackResolver = { journeyId -> resolver(journeyId) }
      val promise = TestPromise()

      RNPingBindingCommon.signForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), promise)

      assertTrue(promise.await(timeoutMs = 5_000))
      assertEquals(BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND, promise.rejectedCode)
      assertNoClientError(promise)
    }
  }

  /**
   * A journey with no matching binding callback rejects with CALLBACK_NOT_FOUND and no clientError.
   */
  @Test
  fun bindForJourneyCallbackNotFoundCarriesNoClientError() {
    CoreRuntime.journeyCallbackResolver = { null }
    val promise = TestPromise()

    RNPingBindingCommon.bindForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    assertEquals(BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND, promise.rejectedCode)
    assertNoClientError(promise)
  }

  /**
   * A successful sign resolves without rejecting.
   */
  @Test
  fun signForJourneySuccessResolvesWithoutRejection() {
    val callback = mockk<DeviceSigningVerifierCallback>(relaxed = true)
    coEvery { callback.sign(any()) } returns Result.success("jws")
    CoreRuntime.journeyCallbackResolver = { listOf(callback) }
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    assertNotNull(promise.resolvedValue)
    assertNull(promise.rejectedCode)
  }

  /**
   * A sign retry clears a previously recorded client error before starting the ceremony.
   */
  @Test
  fun signForJourneyClearsClientErrorBeforeSigning() {
    val callback = mockk<DeviceSigningVerifierCallback>(relaxed = true)
    coEvery { callback.sign(any()) } returns Result.success("jws")
    CoreRuntime.journeyCallbackResolver = { listOf(callback) }
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    coVerifyOrder {
      callback.clientError = ""
      callback.sign(any())
    }
  }

  /**
   * A bind retry clears a previously recorded client error before starting the ceremony.
   */
  @Test
  fun bindForJourneyClearsClientErrorBeforeBinding() {
    val callback = mockk<DeviceBindingCallback>(relaxed = true)
    coEvery { callback.bind(any()) } returns Result.success("jws")
    CoreRuntime.journeyCallbackResolver = { listOf(callback) }
    val promise = TestPromise()

    RNPingBindingCommon.bindForJourney("journey-1", JavaOnlyMap(), JavaOnlyMap(), promise)

    assertTrue(promise.await(timeoutMs = 5_000))
    coVerifyOrder {
      callback.clientError = ""
      callback.bind(any())
    }
  }

  /**
   * When the structured reject throws, the fallback preserves the rejection extras.
   */
  @Test
  fun rejectWithErrorFallsBackToPlainRejectWhenStructuredRejectThrows() {
    val promise = mockk<Promise>(relaxed = true)
    val rejectionUserInfo = mutableListOf<WritableMap>()
    var firstReject = true
    every { promise.reject(any(), any(), any(), any()) } answers {
      if (firstReject) {
        firstReject = false
        throw IllegalStateException("registry unavailable")
      }
    }

    rejectWithError(
      promise,
      BindingErrorCodes.BINDING_SIGN_ERROR,
      "sign failed",
      extras = mapOf("clientError" to "Abort")
    )

    verify(exactly = 2) {
      promise.reject(
        BindingErrorCodes.BINDING_SIGN_ERROR,
        "sign failed",
        null as Throwable?,
        capture(rejectionUserInfo)
      )
    }
    assertEquals("Abort", rejectionUserInfo.last().getString("clientError"))
  }

  /**
   * Guards the native client error strings the bridge forwards: if the native SDK renames a
   * value, the documented mapping no longer holds.
   */
  @Test
  fun nativeClientErrorStringsMatchTheDocumentedValues() {
    assertEquals("Abort", toClientError(AbortException()))
    assertEquals("Abort", toClientError(InvalidClaimException()))
    assertEquals("Abort", toClientError(InvalidCredentialException()))
    assertEquals(
      "Abort",
      toClientError(BiometricAuthenticationException(BiometricPrompt.ERROR_LOCKOUT, "Lockout"))
    )
    assertEquals("ClientNotRegistered", toClientError(DeviceNotRegisteredException()))
    assertEquals("Unsupported", toClientError(DeviceNotSupportedException()))
    assertEquals("Timeout", toClientError(timeoutException()))
  }

  // MARK: - PIN collector bridge

  /**
   * resolvePin completes the pending deferred with the supplied PIN characters.
   */
  @Test
  fun resolvePinCompletesDeferredWithPin() = runBlocking {
    val requestId = "test-resolve-001"
    val deferred = RNPingBindingCommon.addPinRequestForTest(requestId)

    RNPingBindingCommon.resolvePin(requestId, "1234")

    assertTrue(deferred.isCompleted)
    assertArrayEquals(charArrayOf('1', '2', '3', '4'), deferred.await())
  }

  /**
   * cancelPin completes the pending deferred with null.
   */
  @Test
  fun cancelPinCompletesDeferredWithNull() = runBlocking {
    val requestId = "test-cancel-001"
    val deferred = RNPingBindingCommon.addPinRequestForTest(requestId)

    RNPingBindingCommon.cancelPin(requestId)

    assertTrue(deferred.isCompleted)
    assertNull(deferred.await())
  }

  /**
   * resolvePin is a no-op when no pending request matches the given id.
   */
  @Test
  fun resolvePinIsNoOpForUnknownRequestId() {
    RNPingBindingCommon.resolvePin("unknown-id", "9999")
    // No exception — test passes
  }

  /**
   * cancelPin is a no-op when no pending request matches the given id.
   */
  @Test
  fun cancelPinIsNoOpForUnknownRequestId() {
    RNPingBindingCommon.cancelPin("unknown-id")
    // No exception — test passes
  }

  /**
   * resolvePin removes the request from the registry, so a second call with the same id is a no-op.
   */
  @Test
  fun resolvePinRemovesRequestFromRegistry() = runBlocking {
    val requestId = "test-resolve-idempotent"
    val deferred = RNPingBindingCommon.addPinRequestForTest(requestId)

    RNPingBindingCommon.resolvePin(requestId, "0000")
    RNPingBindingCommon.resolvePin(requestId, "9999") // should be no-op

    assertArrayEquals(charArrayOf('0', '0', '0', '0'), deferred.await())
  }

  /**
   * cancelPin removes the request from the registry, so a second call with the same id is a no-op.
   */
  @Test
  fun cancelPinRemovesRequestFromRegistry() = runBlocking {
    val requestId = "test-cancel-idempotent"
    val deferred = RNPingBindingCommon.addPinRequestForTest(requestId)

    RNPingBindingCommon.cancelPin(requestId)
    RNPingBindingCommon.cancelPin(requestId) // should be no-op

    assertNull(deferred.await())
  }

  /**
   * bind with hasPinCollector=true still validates preconditions (blank journey id).
   */
  @Test
  fun bindWithHasPinCollectorRejectsBlankJourneyId() {
    val config = JavaOnlyMap().apply { putBoolean("hasPinCollector", true) }
    val promise = TestPromise()

    RNPingBindingCommon.bindForJourney("", JavaOnlyMap(), config, promise)

    assertTrue(promise.await())
    assertEquals(BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND, promise.rejectedCode)
  }

  /**
   * sign with hasPinCollector=true still validates preconditions (blank journey id).
   */
  @Test
  fun signWithHasPinCollectorRejectsBlankJourneyId() {
    val config = JavaOnlyMap().apply { putBoolean("hasPinCollector", true) }
    val promise = TestPromise()

    RNPingBindingCommon.signForJourney("", JavaOnlyMap(), config, promise)

    assertTrue(promise.await())
    assertEquals(BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND, promise.rejectedCode)
  }

  /**
   * parseConfig normalizes logger id and collector flags.
   */
  @Test
  fun parseConfigNormalizesSupportedFields() {
    val config = JavaOnlyMap().apply {
      putString("loggerId", " logger-1 ")
      putBoolean("hasPinCollector", true)
      putBoolean("hasUserKeySelector", true)
      putString("userKeyStorageId", "storage-1")
    }

    val parsed = invokePrivate("parseConfig", config)
    assertEquals("logger-1", readProperty(parsed, "loggerId"))
    assertEquals(true, readProperty(parsed, "hasPinCollector"))
    assertEquals(true, readProperty(parsed, "hasUserKeySelector"))
    assertEquals("storage-1", readProperty(parsed, "userKeyStorageId"))
  }

  /**
   * parseCallbackIndex supports number and string payloads.
   */
  @Test
  fun parseCallbackIndexSupportsNumericAndStringValues() {
    val numeric = JavaOnlyMap().apply { putInt("index", 7) }
    val string = JavaOnlyMap().apply { putString("index", "9") }
    val invalid = JavaOnlyMap().apply { putString("index", "invalid") }

    assertEquals(7, invokePrivate("parseCallbackIndex", numeric))
    assertEquals(9, invokePrivate("parseCallbackIndex", string))
    assertEquals(0, invokePrivate("parseCallbackIndex", invalid))
  }

  /**
   * parseClaims keeps supported primitive claim value types.
   */
  @Test
  fun parseClaimsReturnsPrimitiveValuesOnly() {
    val claims = JavaOnlyMap().apply {
      putString("tenant", "alpha")
      putDouble("score", 9.0)
      putBoolean("trusted", true)
      putMap("ignored", JavaOnlyMap())
    }
    val options = JavaOnlyMap().apply {
      putMap("claims", claims)
    }

    @Suppress("UNCHECKED_CAST")
    val parsed = invokePrivate("parseClaims", options) as Map<String, Any>
    assertEquals("alpha", parsed["tenant"])
    assertEquals(9.0, parsed["score"])
    assertEquals(true, parsed["trusted"])
    assertFalse(parsed.containsKey("ignored"))
  }

  /**
   * parseConfig tolerates missing or invalid option types.
   */
  @Test
  fun parseConfigFallsBackForInvalidTypes() {
    val config = JavaOnlyMap().apply {
      putDouble("loggerId", 3.14)
      putString("hasPinCollector", "true")
      putString("hasUserKeySelector", "true")
      putDouble("userKeyStorageId", 1.0)
    }

    val parsed = invokePrivate("parseConfig", config)
    assertNull(readProperty(parsed, "loggerId"))
    assertEquals(false, readProperty(parsed, "hasPinCollector"))
    assertEquals(false, readProperty(parsed, "hasUserKeySelector"))
    assertNull(readProperty(parsed, "userKeyStorageId"))
  }

  /**
   * parseCacheStrategy maps supported strings and defaults on invalid values.
   */
  @Test
  fun parseCacheStrategyMapsValues() {
    assertNotNull(invokePrivate("parseCacheStrategy", "cache"))
    assertNotNull(invokePrivate("parseCacheStrategy", "cache_on_failure"))
    assertNotNull(invokePrivate("parseCacheStrategy", "no_cache"))
    assertNotNull(invokePrivate("parseCacheStrategy", "invalid"))
  }

  // MARK: - Callback index

  /**
   * parseCallbackIndex reads integer value from options map.
   */
  @Test
  fun parseCallbackIndexReadsIntValue() {
    val options = JavaOnlyMap().apply { putInt("index", 4) }
    assertEquals(4, invokePrivate("parseCallbackIndex", options))
  }

  /**
   * parseCallbackIndex reads parseable string value.
   */
  @Test
  fun parseCallbackIndexReadsStringValue() {
    val options = JavaOnlyMap().apply { putString("index", "9") }
    assertEquals(9, invokePrivate("parseCallbackIndex", options))
  }

  /**
   * parseCallbackIndex defaults to 0 when absent.
   */
  @Test
  fun parseCallbackIndexDefaultsToZeroWhenAbsent() {
    assertEquals(0, invokePrivate("parseCallbackIndex", JavaOnlyMap()))
  }

  /**
   * parseCallbackIndex defaults to 0 for unparseable string.
   */
  @Test
  fun parseCallbackIndexDefaultsToZeroForInvalidString() {
    val options = JavaOnlyMap().apply { putString("index", "bad") }
    assertEquals(0, invokePrivate("parseCallbackIndex", options))
  }

  // MARK: - String option (deviceName)

  /**
   * parseStringOption returns value when present.
   */
  @Test
  fun parseStringOptionReturnsValueWhenPresent() {
    val options = JavaOnlyMap().apply { putString("deviceName", "Pixel 9") }
    assertEquals("Pixel 9", invokePrivate("parseStringOption", options, "deviceName"))
  }

  /**
   * parseStringOption returns null for blank value.
   */
  @Test
  fun parseStringOptionReturnsNullForBlank() {
    val options = JavaOnlyMap().apply { putString("deviceName", "   ") }
    assertNull(invokePrivate("parseStringOption", options, "deviceName"))
  }

  /**
   * parseStringOption returns null when key is absent.
   */
  @Test
  fun parseStringOptionReturnsNullWhenAbsent() {
    assertNull(invokePrivate("parseStringOption", JavaOnlyMap(), "deviceName"))
  }

  // MARK: - appPin options

  /**
   * parseBindingOptionsForTest reads all appPin fields including new keystoreType.
   */
  @Test
  fun parseBindingOptionsReadsAllAppPinFields() {
    val prompt = JavaOnlyMap().apply {
      putString("title", "Enter PIN")
      putString("subtitle", "Verify")
      putString("description", "Use your PIN")
    }
    val appPin = JavaOnlyMap().apply {
      putDouble("maxAttempts", 5.0)
      putString("keystoreType", "PKCS12")
      putMap("prompt", prompt)
    }
    val options = JavaOnlyMap().apply { putMap("appPin", appPin) }

    val parsed = parseBindingOptionsForTest(options)

    assertEquals(5, parsed.appPinMaxAttempts)
    assertEquals("PKCS12", parsed.appPinKeystoreType)
    assertEquals("Enter PIN", parsed.appPinPromptTitle)
    assertEquals("Verify", parsed.appPinPromptSubtitle)
    assertEquals("Use your PIN", parsed.appPinPromptDescription)
  }

  /**
   * parseBindingOptionsForTest returns null appPin fields when appPin absent.
   */
  @Test
  fun parseBindingOptionsReturnsNullAppPinFieldsWhenAbsent() {
    val parsed = parseBindingOptionsForTest(JavaOnlyMap())

    assertNull(parsed.appPinMaxAttempts)
    assertNull(parsed.appPinKeystoreType)
    assertNull(parsed.appPinPromptTitle)
    assertNull(parsed.appPinPromptSubtitle)
    assertNull(parsed.appPinPromptDescription)
  }

  /**
   * parseBindingOptionsForTest handles partial appPin (only maxAttempts).
   */
  @Test
  fun parseBindingOptionsHandlesPartialAppPin() {
    val appPin = JavaOnlyMap().apply { putDouble("maxAttempts", 3.0) }
    val options = JavaOnlyMap().apply { putMap("appPin", appPin) }

    val parsed = parseBindingOptionsForTest(options)

    assertEquals(3, parsed.appPinMaxAttempts)
    assertNull(parsed.appPinKeystoreType)
    assertNull(parsed.appPinPromptTitle)
  }

  // MARK: - biometric.android options

  /**
   * parseBindingOptionsForTest reads strongBoxPreferred from biometric.android.
   */
  @Test
  fun parseBindingOptionsReadsStrongBoxPreferred() {
    val androidBiometric = JavaOnlyMap().apply {
      putBoolean("strongBoxPreferred", true)
    }
    val biometric = JavaOnlyMap().apply { putMap("android", androidBiometric) }
    val options = JavaOnlyMap().apply { putMap("biometric", biometric) }

    val parsed = parseBindingOptionsForTest(options)

    assertEquals(true, parsed.biometricAndroidStrongBoxPreferred)
  }

  /**
   * parseBindingOptionsForTest reads strongBoxPreferred=false explicitly.
   */
  @Test
  fun parseBindingOptionsReadsStrongBoxPreferredFalse() {
    val androidBiometric = JavaOnlyMap().apply { putBoolean("strongBoxPreferred", false) }
    val biometric = JavaOnlyMap().apply { putMap("android", androidBiometric) }
    val options = JavaOnlyMap().apply { putMap("biometric", biometric) }

    val parsed = parseBindingOptionsForTest(options)

    assertEquals(false, parsed.biometricAndroidStrongBoxPreferred)
  }

  /**
   * parseBindingOptionsForTest reads all biometric.android prompt fields.
   */
  @Test
  fun parseBindingOptionsReadsAllBiometricAndroidPromptFields() {
    val prompt = JavaOnlyMap().apply {
      putString("title", "Verify identity")
      putString("subtitle", "Auth required")
      putString("description", "Use biometric")
      putString("negativeButtonText", "Cancel")
    }
    val androidBiometric = JavaOnlyMap().apply { putMap("prompt", prompt) }
    val biometric = JavaOnlyMap().apply { putMap("android", androidBiometric) }
    val options = JavaOnlyMap().apply { putMap("biometric", biometric) }

    val parsed = parseBindingOptionsForTest(options)

    assertEquals("Verify identity", parsed.biometricAndroidPromptTitle)
    assertEquals("Auth required", parsed.biometricAndroidPromptSubtitle)
    assertEquals("Use biometric", parsed.biometricAndroidPromptDescription)
    assertEquals("Cancel", parsed.biometricAndroidPromptNegativeButtonText)
  }

  /**
   * parseBindingOptionsForTest returns null biometric fields when biometric absent.
   */
  @Test
  fun parseBindingOptionsReturnsNullBiometricFieldsWhenAbsent() {
    val parsed = parseBindingOptionsForTest(JavaOnlyMap())

    assertNull(parsed.biometricAndroidStrongBoxPreferred)
    assertNull(parsed.biometricAndroidPromptTitle)
    assertNull(parsed.biometricAndroidPromptSubtitle)
    assertNull(parsed.biometricAndroidPromptDescription)
    assertNull(parsed.biometricAndroidPromptNegativeButtonText)
  }

  /**
   * parseBindingOptionsForTest ignores ios-only biometric keys (no android sub-map).
   */
  @Test
  fun parseBindingOptionsIgnoresIosOnlyBiometricKeys() {
    val ios = JavaOnlyMap().apply {
      putString("keyTag", "bio-key")
    }
    val biometric = JavaOnlyMap().apply { putMap("ios", ios) }
    val options = JavaOnlyMap().apply { putMap("biometric", biometric) }

    val parsed = parseBindingOptionsForTest(options)

    assertNull(parsed.biometricAndroidStrongBoxPreferred)
    assertNull(parsed.biometricAndroidPromptTitle)
  }

  // MARK: - jwt options

  /**
   * parseBindingOptionsForTest reads all jwt epoch fields.
   */
  @Test
  fun parseBindingOptionsReadsAllJwtFields() {
    val jwt = JavaOnlyMap().apply {
      putDouble("issueTimeEpochSeconds", 1000.0)
      putDouble("notBeforeTimeEpochSeconds", 1001.0)
      putDouble("expirationTimeEpochSeconds", 1002.0)
    }
    val options = JavaOnlyMap().apply { putMap("jwt", jwt) }

    val parsed = parseBindingOptionsForTest(options)

    assertEquals(1000L, parsed.jwtIssueTimeEpochSeconds)
    assertEquals(1001L, parsed.jwtNotBeforeTimeEpochSeconds)
    assertEquals(1002L, parsed.jwtExpirationTimeEpochSeconds)
  }

  /**
   * parseBindingOptionsForTest returns null jwt fields when jwt absent.
   */
  @Test
  fun parseBindingOptionsReturnsNullJwtFieldsWhenAbsent() {
    val parsed = parseBindingOptionsForTest(JavaOnlyMap())

    assertNull(parsed.jwtIssueTimeEpochSeconds)
    assertNull(parsed.jwtNotBeforeTimeEpochSeconds)
    assertNull(parsed.jwtExpirationTimeEpochSeconds)
  }

  /**
   * parseBindingOptionsForTest handles null options map gracefully.
   */
  @Test
  fun parseBindingOptionsHandlesNullOptions() {
    val parsed = parseBindingOptionsForTest(null)

    assertNull(parsed.appPinMaxAttempts)
    assertNull(parsed.biometricAndroidStrongBoxPreferred)
    assertNull(parsed.jwtIssueTimeEpochSeconds)
  }

  // MARK: - getAllKeys bridge key contract

  /**
   * getAllKeys serialises "id" from UserKey.id.
   * Catches any rename of the bridge key (e.g. "id" → "keyId").
   */
  @Test
  fun getAllKeys_serializesIdField() {
    val key = UserKey(
      id = "key-id-1",
      userId = "user-1",
      userName = "alice",
      kid = "kid-1",
      authType = DeviceBindingAuthenticationType.NONE,
      createdAt = 0L,
    )
    val storage = mockk<UserKeysStorage>()
    coEvery { storage.findAll() } returns listOf(key)
    injectUserKeysStorage(storage)

    val promise = TestPromise()
    RNPingBindingCommon.getAllKeys(promise)
    promise.await()

    val array = promise.resolvedValue as ReadableArray
    assertEquals(1, array.size())
    assertEquals("key-id-1", array.getMap(0)?.getString("id"))
  }

  /**
   * getAllKeys serialises "userId" from UserKey.userId.
   */
  @Test
  fun getAllKeys_serializesUserIdField() {
    val key = UserKey(
      id = "key-id-2",
      userId = "user-42",
      userName = "bob",
      kid = "kid-2",
      authType = DeviceBindingAuthenticationType.NONE,
      createdAt = 0L,
    )
    val storage = mockk<UserKeysStorage>()
    coEvery { storage.findAll() } returns listOf(key)
    injectUserKeysStorage(storage)

    val promise = TestPromise()
    RNPingBindingCommon.getAllKeys(promise)
    promise.await()

    val array = promise.resolvedValue as ReadableArray
    assertEquals("user-42", array.getMap(0)?.getString("userId"))
  }

  /**
   * getAllKeys serialises bridge key "username" (not "userName").
   * The SDK field is userName but the bridge key is username — a critical naming discrepancy.
   */
  @Test
  fun getAllKeys_serializesUsernameBridgeKey() {
    val key = UserKey(
      id = "key-id-3",
      userId = "user-3",
      userName = "charlie",
      kid = "kid-3",
      authType = DeviceBindingAuthenticationType.NONE,
      createdAt = 0L,
    )
    val storage = mockk<UserKeysStorage>()
    coEvery { storage.findAll() } returns listOf(key)
    injectUserKeysStorage(storage)

    val promise = TestPromise()
    RNPingBindingCommon.getAllKeys(promise)
    promise.await()

    val array = promise.resolvedValue as ReadableArray
    val map = array.getMap(0)!!
    assertEquals("charlie", map.getString("username"))
    // Confirm the old SDK field name is NOT present as a bridge key
    assertFalse("userName must not appear as a bridge key", map.hasKey("userName"))
  }

  /**
   * getAllKeys serialises "authenticationType" as the uppercase enum name from authType.name.
   */
  @Test
  fun getAllKeys_serializesAuthenticationTypeAsUppercaseEnumName() {
    val key = UserKey(
      id = "key-id-4",
      userId = "user-4",
      userName = "dave",
      kid = "kid-4",
      authType = DeviceBindingAuthenticationType.BIOMETRIC_ONLY,
      createdAt = 0L,
    )
    val storage = mockk<UserKeysStorage>()
    coEvery { storage.findAll() } returns listOf(key)
    injectUserKeysStorage(storage)

    val promise = TestPromise()
    RNPingBindingCommon.getAllKeys(promise)
    promise.await()

    val array = promise.resolvedValue as ReadableArray
    assertEquals("BIOMETRIC_ONLY", array.getMap(0)?.getString("authenticationType"))
  }

  /**
   * getAllKeys resolves with an empty array when no keys are stored.
   */
  @Test
  fun getAllKeys_resolvesEmptyArrayWhenNoKeys() {
    val storage = mockk<UserKeysStorage>()
    coEvery { storage.findAll() } returns emptyList()
    injectUserKeysStorage(storage)

    val promise = TestPromise()
    RNPingBindingCommon.getAllKeys(promise)
    promise.await()

    val array = promise.resolvedValue as ReadableArray
    assertEquals(0, array.size())
  }

  // MARK: - Legacy key migration

  /**
   * migrateLegacyKeys rejects accessGroup with BINDING_INVALID_CONFIG (iOS-only option).
   */
  @Test
  fun migrateLegacyKeys_rejectsAccessGroupOnAndroid() {
    var migrationProviderInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      migrationProviderInvocations++
      Migration { step("Check legacy data") { MigrationStepResult.ABORT } }
    }
    val options = JavaOnlyMap().apply { putString("accessGroup", "TEAMID.shared") }
    val promise = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(options, JavaOnlyMap(), promise)

    assertEquals("BINDING_INVALID_CONFIG", promise.rejectedCode)
    assertEquals(0, migrationProviderInvocations)
  }

  /**
   * migrateLegacyKeys rejects a non-string accessGroup before invoking native migration.
   */
  @Test
  fun migrateLegacyKeys_rejectsNonStringAccessGroupBeforeMigration() {
    var migrationProviderInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      migrationProviderInvocations++
      Migration { step("Check legacy data") { MigrationStepResult.ABORT } }
    }
    val options = JavaOnlyMap().apply { putBoolean("accessGroup", false) }
    val promise = TestPromise()

    RNPingBindingCommon.migrateLegacyKeys(options, JavaOnlyMap(), promise)

    assertEquals("BINDING_INVALID_CONFIG", promise.rejectedCode)
    assertEquals("argument_error", promise.rejectedUserInfo?.getString("type"))
    assertEquals(0, migrationProviderInvocations)
  }

  /**
   * migrateLegacyKeys rejects cleanupLegacyData=false with BINDING_INVALID_CONFIG
   * (Android always cleans up legacy data).
   */
  @Test
  fun migrateLegacyKeys_rejectsCleanupLegacyDataFalseOnAndroid() {
    var migrationProviderInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      migrationProviderInvocations++
      Migration { step("Check legacy data") { MigrationStepResult.ABORT } }
    }
    val options = JavaOnlyMap().apply { putBoolean("cleanupLegacyData", false) }
    val promise = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(options, JavaOnlyMap(), promise)

    assertEquals("BINDING_INVALID_CONFIG", promise.rejectedCode)
    assertEquals(0, migrationProviderInvocations)
  }

  /**
   * migrateLegacyKeys rejects a string cleanupLegacyData value before invoking native migration.
   */
  @Test
  fun migrateLegacyKeys_rejectsNonBooleanCleanupLegacyDataBeforeMigration() {
    var migrationProviderInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      migrationProviderInvocations++
      Migration { step("Check legacy data") { MigrationStepResult.ABORT } }
    }
    val options = JavaOnlyMap().apply { putString("cleanupLegacyData", "false") }
    val promise = TestPromise()

    RNPingBindingCommon.migrateLegacyKeys(options, JavaOnlyMap(), promise)

    assertEquals("BINDING_INVALID_CONFIG", promise.rejectedCode)
    assertEquals("argument_error", promise.rejectedUserInfo?.getString("type"))
    assertEquals(0, migrationProviderInvocations)
  }

  /**
   * migrateLegacyKeys rejects userKeyStorageId with BINDING_INVALID_CONFIG
   * (Android always migrates into the default user key storage).
   */
  @Test
  fun migrateLegacyKeys_rejectsUserKeyStorageIdOnAndroid() {
    val config = JavaOnlyMap().apply { putString("userKeyStorageId", "storage-1") }
    val promise = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), config, promise)

    assertEquals("BINDING_INVALID_CONFIG", promise.rejectedCode)
  }

  /**
   * migrateLegacyKeys resolves not-needed when the migration aborts at step 1
   * (no legacy data), emitting the full event sequence.
   */
  @Test
  fun migrateLegacyKeys_resolvesNotNeededWhenStep1Aborts() {
    val events = installMigrationEventRecorder()
    val migration = Migration {
      step("Check legacy data") { MigrationStepResult.ABORT }
    }
    RNPingBindingCommon.migrationProvider = { _ -> migration }

    val promise = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(
      JavaOnlyMap().apply { putString("callId", "call-1") },
      JavaOnlyMap(),
      promise,
    )
    promise.await()

    val result = promise.resolvedValue as WritableMap
    assertEquals("not-needed", result.getString("type"))
    assertFalse(result.hasKey("message"))
    assertEquals(
      listOf("started", "in-progress", "step-completed", "success"),
      events.map { it.getString("status") ?: "" },
    )
  }

  /**
   * A flow that reaches the key step but writes no keys must not report migrated.
   */
  @Test
  fun migrateLegacyKeys_resolvesNotNeededWhenAbortedKeyStepWritesNoKeys() {
    val migration = Migration {
      step("Check legacy data") { MigrationStepResult.CONTINUE }
      step("Migrate user keys") { MigrationStepResult.ABORT }
    }
    RNPingBindingCommon.migrationProvider = { _ -> migration }

    val promise = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(
      JavaOnlyMap().apply { putString("callId", "call-2") },
      JavaOnlyMap(),
      promise,
    )
    assertTrue("migration should settle", promise.await())

    val result = promise.resolvedValue as WritableMap
    assertEquals("not-needed", result.getString("type"))
    assertFalse(result.hasKey("message"))
  }

  /**
   * A verified legacy metadata insertion identifies a successful migration and
   * retains the native success message.
   */
  @Test
  fun migrateLegacyKeys_resolvesMigratedWhenLegacyMetadataIsInserted() {
    RNPingBindingCommon.migrationProvider = { onMetadataMigrated ->
      Migration {
        step("Check legacy data") { MigrationStepResult.CONTINUE }
        step("Migrate user keys") {
          onMetadataMigrated()
          MigrationStepResult.CONTINUE
        }
      }
    }

    val promise = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(
      JavaOnlyMap().apply { putString("callId", "call-new-key") },
      JavaOnlyMap(),
      promise,
    )
    assertTrue("migration should settle", promise.await())

    val result = promise.resolvedValue as WritableMap
    assertEquals("migrated", result.getString("type"))
    assertEquals("Migration completed successfully", result.getString("message"))
  }

  /**
   * A new explicit migration after a completed attempt inspects current legacy
   * storage rather than returning a stale completed result.
   */
  @Test
  fun migrateLegacyKeys_startsFreshAttemptAfterCompletedAttempt() {
    var migrationInvocations = 0
    val storage = mockk<UserKeysStorage>()
    coEvery { storage.findAll() } returnsMany listOf(
      emptyList<UserKey>(),
      emptyList<UserKey>(),
      emptyList<UserKey>(),
      listOf(migrationTestKey()),
    )
    injectUserKeysStorage(storage)
    RNPingBindingCommon.migrationProvider = { _ ->
      migrationInvocations++
      Migration { step("Inspect legacy data") { MigrationStepResult.ABORT } }
    }

    val first = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), first)
    assertTrue("first attempt should settle", first.await())
    assertEquals("not-needed", (first.resolvedValue as WritableMap).getString("type"))

    val second = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), second)
    assertTrue("new explicit attempt should settle", second.await())
    assertEquals("not-needed", (second.resolvedValue as WritableMap).getString("type"))
    assertEquals(2, migrationInvocations)
  }

  /** Native-style de-duplication preserves current users even when other metadata differs. */
  @Test
  fun migration_filtersLegacyRecordsWhenCurrentUserAlreadyExists() {
    val legacyKey = migrationTestKey()
    val currentKeyWithDifferentMetadata = legacyKey.copy(id = "current-id", kid = "current-kid")
    val anotherLegacyKey = legacyKey.copy(id = "another-legacy-id", userId = "another-user-id")

    val filtered = LegacyBindingMigration.keysToMigrate(
      listOf(legacyKey, anotherLegacyKey),
      setOf(currentKeyWithDifferentMetadata.userId),
    )

    assertEquals(listOf(anotherLegacyKey), filtered)
  }

  /** Existing users retain their credential while the skipped legacy file is cleaned up. */
  @Test
  fun appPinMigrationStep_preservesCredentialForExistingCurrentUser() = runBlocking {
    val key = migrationTestAppPinKey()
    val storage = MemoryStorage<ByteArray>().apply { save(byteArrayOf(8, 7, 6)) }
    val destination = spyk(storage)
    mockkConstructor(LegacyEncryptedFileKeyStore::class)
    mockkConstructor(AppPinConfig::class)
    every { anyConstructed<AppPinConfig>().storage() } returns destination
    every { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) } returns Unit
    every { anyConstructed<LegacyEncryptedFileKeyStore>().exist(any()) } returns false

    val result = LegacyBindingMigration.appPinMigrationStep.execute(
      appPinExecutionContext(key, preservedUserIds = setOf(key.userId))
    )

    assertEquals(MigrationStepResult.CONTINUE, result)
    assertArrayEquals(byteArrayOf(8, 7, 6), destination.get())
    coVerify(exactly = 0) { destination.save(any()) }
    verify(exactly = 0) { anyConstructed<LegacyEncryptedFileKeyStore>().getInputStream(any()) }
    verify(exactly = 1) { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) }
  }

  /** The full flow uses raw App PIN keys even when current-user metadata is filtered. */
  @Test
  fun migration_preservesCurrentAppPinAndRequestsLegacyFileCleanup() = runBlocking {
    val legacyKey = migrationTestAppPinKey()
    val currentKey = legacyKey.copy(id = "current-id", kid = "current-kid")
    val destination = spyk(MemoryStorage<ByteArray>().apply { save(byteArrayOf(8, 7, 6)) })
    var metadataMigrated = false
    val legacyReadStep = MigrationStep("Read synthetic legacy metadata") {
      state["keys"] = listOf(legacyKey)
      MigrationStepResult.CONTINUE
    }
    mockkConstructor(UserKeysStorage::class)
    mockkConstructor(LegacyEncryptedFileKeyStore::class, AppPinConfig::class)
    try {
      coEvery { anyConstructed<UserKeysStorage>().findAll() } returns listOf(currentKey)
      coEvery { anyConstructed<UserKeysStorage>().saveAll(any()) } returns Unit
      every { anyConstructed<AppPinConfig>().storage() } returns destination
      every { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) } returns Unit
      every { anyConstructed<LegacyEncryptedFileKeyStore>().exist(any()) } returns false

      val progress = LegacyBindingMigration.migration(
        onMetadataMigrated = { metadataMigrated = true },
        legacyReadStep = legacyReadStep,
      ).migrate(RuntimeEnvironment.getApplication()).toList()

      assertTrue(progress.any { it is MigrationProgress.Success })
      assertFalse(metadataMigrated)
      assertArrayEquals(byteArrayOf(8, 7, 6), destination.get())
      coVerify(exactly = 1) { anyConstructed<UserKeysStorage>().saveAll(emptyList()) }
      coVerify(exactly = 0) { destination.save(any()) }
      verify(exactly = 0) {
        anyConstructed<LegacyEncryptedFileKeyStore>().getInputStream(any())
      }
      verify(exactly = 1) { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) }
    } finally {
      unmockkConstructor(UserKeysStorage::class)
    }
  }

  /** A retained non-PIN user does not require an unrelated legacy PIN credential. */
  @Test
  fun migration_preservesNonPinCurrentUserWithoutPinCredential() = runBlocking {
    val legacyPinKey = migrationTestAppPinKey()
    val currentNoneKey = legacyPinKey.copy(
      id = "current-none-id",
      authType = DeviceBindingAuthenticationType.NONE,
    )
    val incomingKey = migrationTestKey().copy(
      id = "other-legacy-id",
      userId = "other-legacy-user-id",
    )
    val currentKeys = listOf(currentNoneKey)
    val savedKeys = mutableListOf<UserKey>()
    var metadataMigrated = false
    val legacyReadStep = MigrationStep("Read synthetic legacy metadata") {
      state["keys"] = listOf(legacyPinKey, incomingKey)
      MigrationStepResult.CONTINUE
    }
    mockkConstructor(UserKeysStorage::class)
    mockkConstructor(LegacyEncryptedFileKeyStore::class, AppPinConfig::class)
    try {
      coEvery { anyConstructed<UserKeysStorage>().findAll() } returnsMany listOf(
        currentKeys,
        currentKeys,
        currentKeys + incomingKey,
      )
      coEvery { anyConstructed<UserKeysStorage>().saveAll(any()) } answers {
        savedKeys += firstArg<List<UserKey>>()
      }
      every { anyConstructed<AppPinConfig>().storage() } returns MemoryStorage()
      every { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) } returns Unit
      every { anyConstructed<LegacyEncryptedFileKeyStore>().exist(any()) } returns false

      val progress = LegacyBindingMigration.migration(
        onMetadataMigrated = { metadataMigrated = true },
        legacyReadStep = legacyReadStep,
      ).migrate(RuntimeEnvironment.getApplication()).toList()

      assertTrue(progress.any { it is MigrationProgress.Success })
      assertTrue(metadataMigrated)
      assertEquals(listOf(incomingKey), savedKeys)
      verify(exactly = 1) { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) }
      verify(exactly = 0) {
        anyConstructed<LegacyEncryptedFileKeyStore>().getInputStream(any())
      }
    } finally {
      unmockkConstructor(UserKeysStorage::class)
    }
  }

  /** A retained legacy App PIN file rejects the step rather than confirming cleanup. */
  @Test
  fun appPinMigrationStep_rejectsRetainedLegacyFileAfterCleanup() = runBlocking {
    val key = migrationTestAppPinKey()
    val destination = MemoryStorage<ByteArray>().apply { save(byteArrayOf(8, 7, 6)) }
    mockkConstructor(LegacyEncryptedFileKeyStore::class)
    mockkConstructor(AppPinConfig::class)
    every { anyConstructed<AppPinConfig>().storage() } returns destination
    every { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) } returns Unit
    every { anyConstructed<LegacyEncryptedFileKeyStore>().exist(any()) } returns true

    val result = runCatching {
      LegacyBindingMigration.appPinMigrationStep.execute(
        appPinExecutionContext(key, preservedUserIds = setOf(key.userId))
      )
    }

    assertTrue(result.exceptionOrNull() is IllegalStateException)
    assertArrayEquals(byteArrayOf(8, 7, 6), destination.get())
    verify(exactly = 0) { anyConstructed<LegacyEncryptedFileKeyStore>().getInputStream(any()) }
  }

  /** A missing App PIN file fails before the following metadata step can run. */
  @Test
  fun appPinMigrationStep_missingLegacyFileRejectsBeforeMetadataStep() = runBlocking {
    var metadataStepExecuted = false
    val migration = Migration {
      step("Load legacy keys") {
        state["keys"] = listOf(migrationTestAppPinKey())
        MigrationStepResult.CONTINUE
      }
      step(LegacyBindingMigration.appPinMigrationStep)
      step("Migrate metadata") {
        metadataStepExecuted = true
        MigrationStepResult.CONTINUE
      }
    }

    val progress = migration.migrate(RuntimeEnvironment.getApplication()).toList()

    assertTrue(progress.any { it is MigrationProgress.Error })
    assertFalse(progress.any { it is MigrationProgress.Success })
    assertFalse(metadataStepExecuted)
  }

  /** App PIN bytes are saved to the same destination encoding used by the native SDK. */
  @Test
  fun appPinMigrationStep_savesLegacyCredentialBeforeMetadataCleanup() = runBlocking {
    val bytes = byteArrayOf(1, 2, 3, 4)
    val destination = MemoryStorage<ByteArray>()
    mockkConstructor(LegacyEncryptedFileKeyStore::class)
    mockkConstructor(AppPinConfig::class)
    every { anyConstructed<LegacyEncryptedFileKeyStore>().exist(any()) } returnsMany listOf(
      true,
      false,
    )
    every { anyConstructed<LegacyEncryptedFileKeyStore>().getInputStream(any()) } answers {
      ByteArrayInputStream(bytes)
    }
    every { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) } answers { Unit }
    every { anyConstructed<AppPinConfig>().storage() } returns destination

    val result = LegacyBindingMigration.appPinMigrationStep.execute(
      appPinExecutionContext(migrationTestAppPinKey())
    )

    assertEquals(MigrationStepResult.CONTINUE, result)
    assertArrayEquals(bytes, destination.get())
  }

  /** A retry can use a credential written before the metadata step failed. */
  @Test
  fun appPinMigrationStep_allowsRetryUsingAlreadyMigratedCredential() = runBlocking {
    val bytes = byteArrayOf(4, 3, 2, 1)
    val destination = MemoryStorage<ByteArray>()
    destination.save(bytes)
    mockkConstructor(LegacyEncryptedFileKeyStore::class)
    mockkConstructor(AppPinConfig::class)
    every { anyConstructed<LegacyEncryptedFileKeyStore>().exist(any()) } returns false
    every { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) } answers { Unit }
    every { anyConstructed<AppPinConfig>().storage() } returns destination

    val result = LegacyBindingMigration.appPinMigrationStep.execute(
      appPinExecutionContext(migrationTestAppPinKey())
    )

    assertEquals(MigrationStepResult.CONTINUE, result)
    assertArrayEquals(bytes, destination.get())
  }

  /** A different current credential is neither overwritten nor treated as migrated data. */
  @Test
  fun appPinMigrationStep_rejectsDifferentCurrentCredentialWithoutDeletion() = runBlocking {
    val storage = MemoryStorage<ByteArray>().apply { save(byteArrayOf(8, 7, 6)) }
    val destination = spyk(storage)
    mockkConstructor(LegacyEncryptedFileKeyStore::class)
    mockkConstructor(AppPinConfig::class)
    every { anyConstructed<LegacyEncryptedFileKeyStore>().exist(any()) } returns true
    every { anyConstructed<LegacyEncryptedFileKeyStore>().getInputStream(any()) } answers {
      ByteArrayInputStream(byteArrayOf(1, 2, 3))
    }
    every { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) } returns Unit
    every { anyConstructed<AppPinConfig>().storage() } returns destination

    val result = runCatching {
      LegacyBindingMigration.appPinMigrationStep.execute(
        appPinExecutionContext(migrationTestAppPinKey())
      )
    }

    assertTrue(result.exceptionOrNull() is IllegalStateException)
    assertArrayEquals(byteArrayOf(8, 7, 6), destination.get())
    coVerify(exactly = 0) { destination.save(any()) }
    verify(exactly = 0) { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) }
  }

  /** Matching destination and legacy bytes support retry without another destination write. */
  @Test
  fun appPinMigrationStep_reusesMatchingCredentialWhenLegacyFileStillExists() = runBlocking {
    val bytes = byteArrayOf(8, 7, 6)
    val storage = MemoryStorage<ByteArray>().apply { save(bytes) }
    val destination = spyk(storage)
    mockkConstructor(LegacyEncryptedFileKeyStore::class)
    mockkConstructor(AppPinConfig::class)
    every { anyConstructed<LegacyEncryptedFileKeyStore>().exist(any()) } returnsMany listOf(
      true,
      false,
    )
    every { anyConstructed<LegacyEncryptedFileKeyStore>().getInputStream(any()) } answers {
      ByteArrayInputStream(bytes)
    }
    every { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) } returns Unit
    every { anyConstructed<AppPinConfig>().storage() } returns destination

    val result = LegacyBindingMigration.appPinMigrationStep.execute(
      appPinExecutionContext(migrationTestAppPinKey())
    )

    assertEquals(MigrationStepResult.CONTINUE, result)
    coVerify(exactly = 0) { destination.save(any()) }
    verify(exactly = 1) { anyConstructed<LegacyEncryptedFileKeyStore>().delete(any()) }
  }

  /**
   * Startup and explicit bridge operations share one native migration, and
   * bind/sign cannot proceed while that attempt is paused.
   */
  @Test
  fun bindAndSign_waitForSharedStartupMigration() {
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    var migrationInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      migrationInvocations++
      Migration {
        step("Paused migration") {
          started.complete(Unit)
          release.await()
          MigrationStepResult.ABORT
        }
      }
    }
    RNPingBindingCommon.startLegacyMigration(RuntimeEnvironment.getApplication())
    runBlocking { withTimeout(2_000) { started.await() } }

    val bindPromise = TestPromise()
    val signPromise = TestPromise()
    RNPingBindingCommon.bindForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), bindPromise)
    RNPingBindingCommon.signForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), signPromise)
    assertFalse("bind must await migration", bindPromise.await(100))
    assertFalse("sign must await migration", signPromise.await(100))

    release.complete(Unit)
    assertTrue("bind should continue after migration", bindPromise.await())
    assertTrue("sign should continue after migration", signPromise.await())
    assertEquals("BINDING_CALLBACK_NOT_FOUND", bindPromise.rejectedCode)
    assertEquals("BINDING_CALLBACK_NOT_FOUND", signPromise.rejectedCode)
    assertEquals(1, migrationInvocations)
  }

  /**
   * A failed shared migration can be retried explicitly. Binding and signing continue
   * with current SDK behavior after the shared failure.
   */
  @Test
  fun migrateLegacyKeys_retriesAfterSharedMigrationFailure() {
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    var migrationInvocations = 0
    val storage = mockk<UserKeysStorage>()
    coEvery { storage.findAll() } returns listOf(migrationTestKey())
    injectUserKeysStorage(storage)
    RNPingBindingCommon.migrationProvider = { _ ->
      migrationInvocations++
      Migration {
        step("Paused failing migration") {
          started.complete(Unit)
          release.await()
          throw IllegalStateException("temporary storage failure")
        }
      }
    }
    RNPingBindingCommon.startLegacyMigration(RuntimeEnvironment.getApplication())
    runBlocking { withTimeout(2_000) { started.await() } }

    val firstMigration = TestPromise()
    val firstBind = TestPromise()
    val firstSign = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), firstMigration)
    RNPingBindingCommon.bindForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), firstBind)
    RNPingBindingCommon.signForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), firstSign)
    assertFalse("first migration must remain paused", firstMigration.await(100))
    release.complete(Unit)
    assertTrue(firstMigration.await())
    assertTrue(firstBind.await())
    assertTrue(firstSign.await())
    assertEquals("BINDING_MIGRATION_ERROR", firstMigration.rejectedCode)
    assertTrue(firstMigration.rejectedThrowable?.message?.contains("temporary storage failure") == true)
    assertEquals("BINDING_CALLBACK_NOT_FOUND", firstBind.rejectedCode)
    assertEquals("BINDING_CALLBACK_NOT_FOUND", firstSign.rejectedCode)
    assertEquals(1, migrationInvocations)

    RNPingBindingCommon.migrationProvider = { onMetadataMigrated ->
      migrationInvocations++
      Migration {
        step("Successful retry") {
          onMetadataMigrated()
          MigrationStepResult.CONTINUE
        }
      }
    }
    val retry = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), retry)
    assertTrue("retry should settle", retry.await())
    assertEquals("migrated", (retry.resolvedValue as WritableMap).getString("type"))
    assertEquals(2, migrationInvocations)

    val bind = TestPromise()
    val sign = TestPromise()
    val keys = TestPromise()
    RNPingBindingCommon.bindForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), bind)
    RNPingBindingCommon.signForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), sign)
    RNPingBindingCommon.getAllKeys(keys)
    assertTrue(bind.await())
    assertTrue(sign.await())
    assertTrue(keys.await())
    assertEquals("BINDING_CALLBACK_NOT_FOUND", bind.rejectedCode)
    assertEquals("BINDING_CALLBACK_NOT_FOUND", sign.rejectedCode)
    assertEquals(1, (keys.resolvedValue as ReadableArray).size())
    assertEquals("successful outcome must stay cached", 2, migrationInvocations)
  }

  /** Binding and existing-key operations recover without restarting a failed migration. */
  @Test
  fun failedMigration_allowsCurrentKeyOperationsAndBinding() {
    var migrationInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      migrationInvocations++
      Migration {
        step("Unreadable legacy data") {
          throw IllegalStateException("legacy storage unavailable")
        }
      }
    }
    val failedMigration = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), failedMigration)
    assertTrue(failedMigration.await())
    assertEquals("BINDING_MIGRATION_ERROR", failedMigration.rejectedCode)

    val keys = TestPromise()
    val sign = TestPromise()
    val delete = TestPromise()
    val bind = TestPromise()
    RNPingBindingCommon.getAllKeys(keys)
    RNPingBindingCommon.signForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), sign)
    RNPingBindingCommon.deleteAllKeys(delete)
    RNPingBindingCommon.bindForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), bind)
    assertTrue(keys.await())
    assertTrue(sign.await())
    assertTrue(delete.await())
    assertTrue(bind.await())
    assertEquals(0, (keys.resolvedValue as ReadableArray).size())
    assertEquals("BINDING_CALLBACK_NOT_FOUND", sign.rejectedCode)
    assertEquals("BINDING_CALLBACK_NOT_FOUND", bind.rejectedCode)
    assertNull(delete.rejectedCode)
    assertEquals(1, migrationInvocations)

    RNPingBindingCommon.migrationProvider = { _ ->
      migrationInvocations++
      Migration { step("Explicit retry") { MigrationStepResult.ABORT } }
    }
    val retry = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), retry)
    assertTrue(retry.await())
    assertEquals("not-needed", (retry.resolvedValue as WritableMap).getString("type"))
    assertEquals(2, migrationInvocations)
  }

  /** Invalidation cannot let a replacement attempt overlap the cancelled attempt's cleanup. */
  @Test
  fun invalidatedMigration_finishesCleanupBeforeReplacementCanExecute() {
    val started = CompletableDeferred<Unit>()
    val cleanupStarted = CompletableDeferred<Unit>()
    val cleanupRelease = CompletableDeferred<Unit>()
    val replacementStarted = CompletableDeferred<Unit>()
    var migrationInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      if (++migrationInvocations == 1) {
        Migration {
          step("Cancellable migration") {
            started.complete(Unit)
            try {
              awaitCancellation()
            } finally {
              withContext(NonCancellable) {
                cleanupStarted.complete(Unit)
                cleanupRelease.await()
              }
            }
          }
        }
      } else {
        Migration {
          step("Replacement migration") {
            replacementStarted.complete(Unit)
            MigrationStepResult.ABORT
          }
        }
      }
    }
    RNPingBindingCommon.startLegacyMigration(RuntimeEnvironment.getApplication())
    runBlocking { withTimeout(2_000) { started.await() } }
    RNPingBindingCommon.invalidate()

    val replacement = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), replacement)
    runBlocking { withTimeout(2_000) { cleanupStarted.await() } }
    assertFalse(
      "old migration must finish cleanup before replacement starts",
      replacement.await(100),
    )
    assertFalse(replacementStarted.isCompleted)

    cleanupRelease.complete(Unit)
    assertTrue("replacement should settle", replacement.await())
    assertTrue(replacementStarted.isCompleted)
    assertEquals("not-needed", (replacement.resolvedValue as WritableMap).getString("type"))
  }

  /** A cancelled old lifecycle must not leave a terminal error for a later fresh binding. */
  @Test
  fun invalidatedMigration_doesNotRetainCancellationForFreshBinding() {
    val started = CompletableDeferred<Unit>()
    val cleanupRelease = CompletableDeferred<Unit>()
    var migrationInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      if (++migrationInvocations == 1) {
        Migration {
          step("Cancellable migration") {
            started.complete(Unit)
            try {
              awaitCancellation()
            } finally {
              withContext(NonCancellable) { cleanupRelease.await() }
            }
          }
        }
      } else {
        Migration { step("No legacy data") { MigrationStepResult.ABORT } }
      }
    }
    RNPingBindingCommon.startLegacyMigration(RuntimeEnvironment.getApplication())
    runBlocking { withTimeout(2_000) { started.await() } }
    val cancelledTask = requireNotNull(
      readProperty(RNPingBindingCommon, "migrationTask")
    ) as Deferred<*>
    RNPingBindingCommon.invalidate()
    cleanupRelease.complete(Unit)
    runBlocking { withTimeout(2_000) { cancelledTask.join() } }

    val bind = TestPromise()
    RNPingBindingCommon.bindForJourney("journey", JavaOnlyMap(), JavaOnlyMap(), bind)

    assertTrue("fresh binding must not inherit cancelled migration", bind.await())
    assertEquals("BINDING_CALLBACK_NOT_FOUND", bind.rejectedCode)
    assertEquals(2, migrationInvocations)
  }

  /** Default-storage binding cannot overlap a bridge-owned native migration write. */
  @Test
  fun bindForJourney_waitsForDefaultStorageMigration() =
    verifyBindingWaitsForMigration(JavaOnlyMap())

  /** Starts paused migration and checks that the configured bind waits for it. */
  private fun verifyBindingWaitsForMigration(config: JavaOnlyMap) {
    val migrationPaused = CompletableDeferred<Unit>()
    val releaseMigration = CompletableDeferred<Unit>()
    var migrationInvocations = 0
    var bindInvocations = 0
    RNPingBindingCommon.migrationProvider = { _ ->
      if (++migrationInvocations == 1) {
        Migration { step("Initial migration check") { MigrationStepResult.ABORT } }
      } else {
        Migration {
          step("Paused default storage migration") {
            migrationPaused.complete(Unit)
            releaseMigration.await()
            MigrationStepResult.ABORT
          }
        }
      }
    }
    val firstMigration = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), firstMigration)
    assertTrue(firstMigration.await())
    assertNull(firstMigration.rejectedCode)
    val callback = mockk<DeviceBindingCallback>(relaxed = true)
    coEvery { callback.bind(any()) } coAnswers {
      bindInvocations++
      Result.failure(IllegalStateException("Expected bridge test termination"))
    }
    CoreRuntime.journeyCallbackResolver = { listOf(callback) }
    val secondMigration = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(JavaOnlyMap(), JavaOnlyMap(), secondMigration)
    runBlocking { withTimeout(2_000) { migrationPaused.await() } }
    val bind = TestPromise()

    RNPingBindingCommon.bindForJourney("journey", JavaOnlyMap(), config, bind)

    assertFalse("binding must await migration storage access", bind.await(100))
    assertEquals(0, bindInvocations)
    releaseMigration.complete(Unit)
    assertTrue(secondMigration.await())
    assertTrue(bind.await())
    assertEquals(BindingErrorCodes.BINDING_BIND_ERROR, bind.rejectedCode)
    assertEquals(1, bindInvocations)
  }

  /** A late old-lifecycle cleanup error must not replace the new lifecycle's failure state. */
  @Test
  fun invalidatedMigration_doesNotRetainLateCleanupFailure() {
    val started = CompletableDeferred<Unit>()
    val cleanupRelease = CompletableDeferred<Unit>()
    RNPingBindingCommon.migrationProvider = { _ ->
      Migration {
        step("Failing invalidated cleanup") {
          started.complete(Unit)
          try {
            awaitCancellation()
          } finally {
            withContext(NonCancellable) {
              cleanupRelease.await()
              throw IllegalStateException("Late invalidated cleanup failure")
            }
          }
        }
      }
    }
    RNPingBindingCommon.startLegacyMigration(RuntimeEnvironment.getApplication())
    runBlocking { withTimeout(2_000) { started.await() } }
    val oldTask = requireNotNull(
      readProperty(RNPingBindingCommon, "migrationTask")
    ) as Deferred<*>

    RNPingBindingCommon.invalidate()
    cleanupRelease.complete(Unit)
    runBlocking { withTimeout(2_000) { oldTask.join() } }

    assertNull(readProperty(RNPingBindingCommon, "terminalMigrationFailure"))
  }

  /** Invalidation cancels both input maps and prevents previous IDs from being resolved later. */
  @Test
  fun invalidate_cancelsAndClearsPendingInputRequests() {
    val pinRequest = RNPingBindingCommon.addPinRequestForTest("stale-pin-request")
    val userKeyRequest = RNPingBindingCommon.addUserKeyRequestForTest("stale-user-key-request")

    RNPingBindingCommon.invalidate()

    assertTrue(pinRequest.isCancelled)
    assertTrue(userKeyRequest.isCancelled)
    assertTrue(pendingPinRequests.isEmpty())
    assertTrue(pendingUserKeyRequests.isEmpty())

    RNPingBindingCommon.resolvePin("stale-pin-request", "")
    RNPingBindingCommon.selectUserKey("stale-user-key-request", "test-key")
    assertTrue(pendingPinRequests.isEmpty())
    assertTrue(pendingUserKeyRequests.isEmpty())
  }

  /**
   * Module invalidation cancels native migration and permits subsequent bridge
   * operations to run in fresh scopes.
   */
  @Test
  fun bridgeInvalidation_cancelsMigrationAndRecreatesScopes() {
    val started = CompletableDeferred<Unit>()
    val cancelled = CompletableDeferred<Unit>()
    RNPingBindingCommon.migrationProvider = { _ ->
      Migration {
        step("Paused migration") {
          started.complete(Unit)
          try {
            awaitCancellation()
          } finally {
            cancelled.complete(Unit)
          }
        }
      }
    }
    RNPingBindingCommon.startLegacyMigration(RuntimeEnvironment.getApplication())
    runBlocking { withTimeout(2_000) { started.await() } }
    RNPingBindingCommon.invalidate()
    runBlocking { withTimeout(2_000) { cancelled.await() } }

    RNPingBindingCommon.migrationProvider = { _ ->
      Migration { step("Replacement migration") { MigrationStepResult.ABORT } }
    }
    val promise = TestPromise()
    RNPingBindingCommon.getAllKeys(promise)
    assertTrue("replacement scope must accept work", promise.await())
    assertEquals(0, (promise.resolvedValue as ReadableArray).size())
  }

  /**
   * migrateLegacyKeys rejects with BINDING_MIGRATION_ERROR when a step throws,
   * and emits an error progress event carrying the callId.
   */
  @Test
  fun migrateLegacyKeys_rejectsWithMigrationErrorWhenStepThrows() {
    val events = installMigrationEventRecorder()
    val migration = Migration {
      step("Failing step") { throw IllegalStateException("boom") }
    }
    RNPingBindingCommon.migrationProvider = { _ -> migration }

    val promise = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(
      JavaOnlyMap().apply { putString("callId", "call-3") },
      JavaOnlyMap(),
      promise,
    )
    promise.await()

    assertEquals("BINDING_MIGRATION_ERROR", promise.rejectedCode)
    assertTrue(promise.rejectedMessage!!.contains("boom"))
    assertTrue(
      "error event must be emitted with callId",
      events.any {
        it.getString("callId") == "call-3" && it.getString("status") == "error"
      },
    )
  }

  /**
   * Migration progress events carry the JS callId on every emitted event.
   */
  @Test
  fun migrateLegacyKeys_eventsCarryCallId() {
    val events = installMigrationEventRecorder()
    val migration = Migration {
      step("Check legacy data") { MigrationStepResult.ABORT }
    }
    RNPingBindingCommon.migrationProvider = { _ -> migration }

    val promise = TestPromise()
    RNPingBindingCommon.migrateLegacyKeys(
      JavaOnlyMap().apply { putString("callId", "call-x") },
      JavaOnlyMap(),
      promise,
    )
    promise.await()

    assertTrue(events.isNotEmpty())
    assertTrue(events.all { it.getString("callId") == "call-x" })
  }

  /**
   * Installs a migration event recorder capturing emitted events in order.
   * The React context is unavailable in Robolectric tests, so events are
   * captured through the emitter seam.
   */
  private fun installMigrationEventRecorder(): MutableList<WritableMap> {
    val events = mutableListOf<WritableMap>()
    RNPingBindingCommon.migrationEventEmitter =
      { callId, status, message, currentStep, totalSteps ->
        events.add(JavaOnlyMap().apply {
          putString("callId", callId)
          putString("status", status)
          message?.let { putString("message", it) }
          currentStep?.let { putInt("currentStep", it) }
          totalSteps?.let { putInt("totalSteps", it) }
        })
      }
    return events
  }

  /** Creates native migration state containing one synthetic App PIN metadata fixture. */
  private fun appPinExecutionContext(
    key: UserKey,
    preservedUserIds: Set<String> = emptySet(),
  ) = ExecutionContext(
    RuntimeEnvironment.getApplication(),
    state = mutableMapOf(
      "keys" to listOf(key),
      LegacyBindingMigration.PRESERVED_USER_IDS_STATE to preservedUserIds,
    ),
  )

  /** Returns metadata for a test-only App PIN migration scenario, not a real registration. */
  private fun migrationTestAppPinKey() = UserKey(
    id = "app-pin-migration-test-id",
    userId = "app-pin-migration-test-user-id",
    userName = "App PIN Migration Test",
    kid = "app-pin-migration-test-kid",
    authType = DeviceBindingAuthenticationType.APPLICATION_PIN,
    createdAt = 0L,
  )

  /** Returns deterministic metadata for a newly observed destination key. */
  private fun migrationTestKey() = UserKey(
    id = "migration-test-id",
    userId = "migration-test-user-id",
    userName = "migration-test-user",
    kid = "migration-test-kid",
    authType = DeviceBindingAuthenticationType.NONE,
    createdAt = 0L,
  )

  /** Installs a native signing result without invoking biometric or server authentication. */
  private fun installSignCallback(
    result: Result<String>,
    initialClientError: String = "",
    clientErrorAfterSign: String? = null,
  ): DeviceSigningVerifierCallback {
    val callback = mockk<DeviceSigningVerifierCallback>()
    var clientError = initialClientError
    every { callback.clientError } answers { clientError }
    every { callback.clientError = any() } answers { clientError = firstArg() }
    coEvery { callback.sign(any()) } answers {
      clientErrorAfterSign?.let { clientError = it }
      result
    }
    CoreRuntime.journeyCallbackResolver = { listOf(callback) }
    return callback
  }

  private fun injectUserKeysStorage(storage: UserKeysStorage) {
    val delegateField = RNPingBindingCommon::class.java.getDeclaredField("userKeysStorage\$delegate")
    delegateField.isAccessible = true
    val delegate = delegateField.get(RNPingBindingCommon)
    // SynchronizedLazyImpl stores its computed value in the _value field.
    // Setting it directly bypasses the lock and forces the lazy to return our mock.
    val valueField = delegate.javaClass.getDeclaredField("_value")
    valueField.isAccessible = true
    valueField.set(delegate, storage)
  }

  private fun invokePrivate(name: String, vararg args: Any?): Any? {
    val candidates = listOf(
      RNPingBindingCommon::class.java,
      Class.forName("com.pingidentity.rnbinding.BindingOptionParserKt"),
      Class.forName("com.pingidentity.rnbinding.BindingErrorMapperKt"),
    )
    for (clazz in candidates) {
      val method = clazz.declaredMethods.firstOrNull { m ->
        m.name == name && m.parameterTypes.size == args.size
      } ?: continue
      method.isAccessible = true
      return method.invoke(null, *args)
    }
    throw NoSuchMethodException("Method $name not found in binding classes")
  }

  private fun readProperty(instance: Any?, propertyName: String): Any? {
    require(instance != null)
    val field = instance::class.java.getDeclaredField(propertyName)
    field.isAccessible = true
    return field.get(instance)
  }

  /**
   * Promise test helper used to capture asynchronous resolve/reject callbacks.
   */
  private class TestPromise : Promise {
    private val latch = CountDownLatch(1)

    var resolvedValue: Any? = null
      private set
    var rejectedCode: String? = null
      private set
    var rejectedMessage: String? = null
      private set
    var rejectedThrowable: Throwable? = null
      private set
    var rejectedUserInfo: WritableMap? = null
      private set

    fun await(timeoutMs: Long = 2_000): Boolean {
      return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    override fun resolve(value: Any?) {
      resolvedValue = value
      latch.countDown()
    }

    override fun reject(code: String, message: String?) {
      rejectedCode = code
      rejectedMessage = message
      latch.countDown()
    }

    override fun reject(code: String, throwable: Throwable?) {
      rejectedCode = code
      rejectedThrowable = throwable
      latch.countDown()
    }

    override fun reject(code: String, message: String?, throwable: Throwable?) {
      rejectedCode = code
      rejectedMessage = message
      rejectedThrowable = throwable
      latch.countDown()
    }

    override fun reject(throwable: Throwable) {
      rejectedThrowable = throwable
      latch.countDown()
    }

    override fun reject(throwable: Throwable, userInfo: WritableMap) {
      rejectedThrowable = throwable
      rejectedUserInfo = userInfo
      latch.countDown()
    }

    override fun reject(code: String, userInfo: WritableMap) {
      rejectedCode = code
      rejectedUserInfo = userInfo
      latch.countDown()
    }

    override fun reject(code: String, throwable: Throwable?, userInfo: WritableMap) {
      rejectedCode = code
      rejectedThrowable = throwable
      rejectedUserInfo = userInfo
      latch.countDown()
    }

    override fun reject(code: String, message: String?, userInfo: WritableMap) {
      rejectedCode = code
      rejectedMessage = message
      rejectedUserInfo = userInfo
      latch.countDown()
    }

    override fun reject(
      code: String?,
      message: String?,
      throwable: Throwable?,
      userInfo: WritableMap?
    ) {
      rejectedCode = code
      rejectedMessage = message
      rejectedThrowable = throwable
      rejectedUserInfo = userInfo
      latch.countDown()
    }

    @Suppress("DEPRECATION")
    override fun reject(message: String) {
      rejectedMessage = message
      latch.countDown()
    }
  }
}

@Implements(className = "com.facebook.react.bridge.Arguments")
object ShadowBindingArguments {
  @Implementation
  @JvmStatic
  fun createMap(): WritableMap = JavaOnlyMap()

  @Implementation
  @JvmStatic
  fun createArray(): WritableArray = JavaOnlyArray()
}
