/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingidentity.rnbinding

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.ReadableType
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.pingidentity.android.ContextProvider

import com.pingidentity.device.binding.UserKeysStorage
import com.pingidentity.device.binding.journey.DeviceBindingCallback
import com.pingidentity.device.binding.journey.DeviceSigningVerifierCallback
import com.pingidentity.logger.NONE
import com.pingidentity.logger.Logger
import com.pingidentity.logger.STANDARD
import com.pingidentity.migration.Migration
import com.pingidentity.migration.MigrationProgress
import com.pingidentity.rncore.CoreRuntime
import com.pingidentity.rncore.error.ClientErrorExtras
import com.pingidentity.rncore.error.ErrorType
import com.pingidentity.rncore.utils.launchBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.coroutineContext

private const val MIGRATION_PROGRESS_EVENT = "RNPingBinding_MigrationProgress"

private const val CLIENT_ERROR_MISSING_WARNING =
  "Device binding ceremony failed but the callback recorded no client error"

/**
 * Shared implementation for device binding and signing-verifier operations on Android.
 *
 * Delegates event bridge, option parsing, and error mapping to focused helpers:
 * - [BindingEventBridge] — PIN and user-key event bridge
 * - [BindingOptionParser] — option/config parsing and DeviceBindingConfig application
 * - [BindingErrorMapper] — error code resolution and promise rejection
 */
object RNPingBindingCommon {

  // Dispatchers.Main is required because bind/sign operations need an Activity context
  // (foreground check, biometric prompt) which must be accessed on the UI thread.
  @Volatile
  private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

  // Migration is file/keystore I/O with no Activity requirement. It does not block
  // the startup thread or a bind/sign operation's Main dispatcher while suspended.
  @Volatile
  private var migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  private val migrationLock = ReentrantLock()

  private val migrationObservers = CopyOnWriteArraySet<String>()

  private var migrationTask: Deferred<MigrationOutcome>? = null
  private val cancelledMigrationTasks = mutableSetOf<Deferred<MigrationOutcome>>()
  private var terminalMigrationFailure: Throwable? = null

  private val userKeysStorage: UserKeysStorage by lazy { UserKeysStorage() }

  private var reactContext: WeakReference<ReactApplicationContext>? = null

  @VisibleForTesting
  @JvmSynthetic
  internal var foregroundActivityProvider: () -> Boolean = {
    runCatching { ContextProvider.currentActivity }.getOrNull() != null
  }

  @VisibleForTesting
  @JvmSynthetic
  internal var migrationProvider: ((() -> Unit) -> Migration) = { onMetadataMigrated ->
    LegacyBindingMigration.migration(onMetadataMigrated)
  }

  @VisibleForTesting
  @JvmSynthetic
  internal var migrationEventEmitter: ((String, String, String?, Int?, Int?) -> Unit)? = null

  /** Initialises [ContextProvider] and retains a weak reference to the React context. */
  @JvmStatic
  fun configure(reactContext: ReactApplicationContext) {
    this.reactContext = WeakReference(reactContext)
    startLegacyMigration(reactContext.applicationContext)
  }

  /**
   * Starts the one native migration attempt owned by this bridge.
   *
   * Called by [RNPingBindingMigrationProvider] at app startup, and by [configure] as a
   * fallback. Multiple callers await the same in-flight operation rather than collecting
   * the native migration Flow concurrently.
   *
   * @param context Android application context.
   */
  @JvmStatic
  fun startLegacyMigration(context: Context) {
    val appContext = context.applicationContext
    ContextProvider.init(appContext)
    migrationLock.withLock {
      migrationScope.launch {
        try {
          awaitLegacyMigration(appContext)
        } catch (exception: CancellationException) {
          throw exception
        } catch (exception: Throwable) {
          Logger.STANDARD.e("Legacy device binding migration failed.", exception)
        }
      }
    }
  }

  /**
   * Cancels operations tied to a React instance and prepares scopes for its replacement.
   *
   * Both React Native module entry points call this from their lifecycle invalidation.
   * In-flight callers retain their cancellation semantics instead of being reused by a
   * later React instance.
   */
  @JvmStatic
  internal fun invalidate() {
    migrationLock.withLock {
      migrationTask?.takeUnless { it.isCompleted }?.let { cancelledMigrationTasks.add(it) }
      scope.cancel()
      migrationScope.cancel()
      invalidatePendingBindingRequests()
      scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
      migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
      reactContext?.clear()
      reactContext = null
      migrationTask = null
      terminalMigrationFailure = null
      migrationObservers.clear()
    }
  }

  // ─── PIN bridge (delegated to BindingEventBridge) ────────────────────────

  @VisibleForTesting
  @JvmSynthetic
  internal fun addPinRequestForTest(requestId: String): CompletableDeferred<CharArray?> =
    com.pingidentity.rnbinding.addPinRequestForTest(requestId)

  /** Resolves a pending PIN request with the PIN entered by the user. */
  @JvmStatic
  fun resolvePin(requestId: String, pin: String) =
    com.pingidentity.rnbinding.resolvePin(requestId, pin)

  /** Cancels a pending PIN request, causing the bridge collector to throw. */
  @JvmStatic
  fun cancelPin(requestId: String) =
    com.pingidentity.rnbinding.cancelPin(requestId)

  // ─── User key bridge (delegated to BindingEventBridge) ───────────────────

  @VisibleForTesting
  @JvmSynthetic
  internal fun addUserKeyRequestForTest(requestId: String): CompletableDeferred<String?> =
    com.pingidentity.rnbinding.addUserKeyRequestForTest(requestId)

  /** Resolves a pending user-key selection request with the chosen key id. */
  @JvmStatic
  fun selectUserKey(requestId: String, keyId: String) =
    com.pingidentity.rnbinding.selectUserKey(requestId, keyId)

  /** Cancels a pending user-key selection request. */
  @JvmStatic
  fun cancelUserKey(requestId: String) =
    com.pingidentity.rnbinding.cancelUserKey(requestId)

  // ─── Journey operations ──────────────────────────────────────────────────

  /**
   * Executes the active [DeviceBindingCallback] for [journeyId].
   *
   * Resolves the promise with a `{ type: "success" }` payload on success,
   * or rejects with a [BindingErrorCodes] code on failure.
   */
  @JvmStatic
  fun bindForJourney(journeyId: String, options: ReadableMap, config: ReadableMap, promise: Promise) {
    val callConfig = parseConfig(config)
    val resolvedLogger = resolveLoggerFromCore(callConfig.loggerId)
    if (journeyId.isBlank()) {
      rejectWithError(promise, BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND,
        "Journey id must not be empty for device binding.", ErrorType.ARGUMENT_ERROR)
      return
    }
    if (!foregroundActivityProvider()) {
      rejectWithError(promise, BindingErrorCodes.BINDING_UI_UNAVAILABLE,
        "No foreground activity is available for Journey device binding.")
      return
    }
    scope.launchBridge(promise, BindingErrorCodes.BINDING_BIND_ERROR) {
      awaitLegacyMigration(requireApplicationContext(), allowFailedMigration = true)
      val index = parseCallbackIndex(options)
      val callback = resolveDeviceBindingCallback(journeyId, index)
      if (callback == null) {
        rejectWithError(promise, BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND,
          "No active DeviceBindingCallback found for journey $journeyId at index $index.",
          ErrorType.STATE_ERROR)
        return@launchBridge
      }
      val jsDeviceName = parseStringOption(options, "deviceName")
      val jsSigningAlgorithm = parseStringOption(options, "signingAlgorithm")
      // Do not execute a callback that has already been removed or replaced.
      if (resolveDeviceBindingCallback(journeyId, index) !== callback) {
        rejectWithError(promise, BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND,
          "No active DeviceBindingCallback found for journey $journeyId at index $index.",
          ErrorType.STATE_ERROR)
        return@launchBridge
      }
      // Native success does not clear a client error recorded by an earlier failed attempt.
      callback.clientError = ""
      val result = callback.bind {
        logger = resolvedLogger ?: Logger.NONE
        jsDeviceName?.let { deviceName = it }
        jsSigningAlgorithm?.let { signingAlgorithm = it }
        applyCommonBindingConfig(this, options, callConfig.userKeyStorageId)
        if (callConfig.hasPinCollector) {
          appPinConfig { pinCollector { prompt -> bridgePinCollector(reactContext, prompt) } }
        }
      }
      result.fold(
        onSuccess = { promise.resolve(createJourneyResultPayload("success")) },
        onFailure = { error ->
          // The native bind records the client error on the callback before returning the failure.
          val extras = ClientErrorExtras.extras(callback.clientError) {
            (resolvedLogger ?: Logger.NONE).w(CLIENT_ERROR_MISSING_WARNING, null)
          }
          rejectWithError(promise, resolveBindingErrorCode(error, BindingErrorCodes.BINDING_BIND_ERROR),
            error.localizedMessage ?: "Journey device binding callback execution failed.",
            throwable = error, extras = extras)
        }
      )
    }
  }

  /**
   * Executes the active [DeviceSigningVerifierCallback] for [journeyId].
   *
   * Resolves the promise with a `{ type: "success" }` payload on success,
   * or rejects with a [BindingErrorCodes] code on failure.
   */
  @JvmStatic
  fun signForJourney(journeyId: String, options: ReadableMap, config: ReadableMap, promise: Promise) {
    val callConfig = parseConfig(config)
    val resolvedLogger = resolveLoggerFromCore(callConfig.loggerId)
    if (journeyId.isBlank()) {
      rejectWithError(promise, BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND,
        "Journey id must not be empty for device signing.", ErrorType.ARGUMENT_ERROR)
      return
    }
    if (!foregroundActivityProvider()) {
      rejectWithError(promise, BindingErrorCodes.BINDING_UI_UNAVAILABLE,
        "No foreground activity is available for Journey device signing.")
      return
    }
    scope.launchBridge(promise, BindingErrorCodes.BINDING_SIGN_ERROR) {
      awaitLegacyMigration(requireApplicationContext(), allowFailedMigration = true)
      val index = parseCallbackIndex(options)
      val callback = resolveDeviceSigningVerifierCallback(journeyId, index)
      if (callback == null) {
        rejectWithError(promise, BindingErrorCodes.BINDING_CALLBACK_NOT_FOUND,
          "No active DeviceSigningVerifierCallback found for journey $journeyId at index $index.",
          ErrorType.STATE_ERROR)
        return@launchBridge
      }
      val jsSigningAlgorithm = parseStringOption(options, "signingAlgorithm")
      val jsClaims = parseClaims(options)
      // Native success does not clear a client error recorded by an earlier failed attempt.
      callback.clientError = ""
      callback.sign {
        logger = resolvedLogger ?: Logger.NONE
        jsSigningAlgorithm?.let { signingAlgorithm = it }
        if (jsClaims.isNotEmpty()) { claims { putAll(jsClaims) } }
        applyCommonBindingConfig(this, options, callConfig.userKeyStorageId)
        if (callConfig.hasPinCollector) {
          appPinConfig { pinCollector { prompt -> bridgePinCollector(reactContext, prompt) } }
        }
        if (callConfig.hasUserKeySelector) {
          userKeySelector { keys -> bridgeUserKeySelector(reactContext, keys) }
        }
      }.fold(
        onSuccess = { jws ->
          if (jws.isBlank()) {
            rejectWithError(
              promise,
              BindingErrorCodes.BINDING_SIGN_ERROR,
              "Native signing returned no JWS.",
              throwable = null,
            )
          } else if (!rejectSignClientError(promise, callback.clientError)) {
            promise.resolve(createJourneyResultPayload("success"))
          }
        },
        onFailure = { error ->
          // The native sign records the client error on the callback before returning the failure.
          val extras = ClientErrorExtras.extras(callback.clientError) {
            (resolvedLogger ?: Logger.NONE).w(CLIENT_ERROR_MISSING_WARNING, null)
          }
          rejectWithError(promise, resolveBindingErrorCode(error, BindingErrorCodes.BINDING_SIGN_ERROR),
            error.localizedMessage ?: "Journey device signing callback execution failed.",
            throwable = error, extras = extras)
        }
      )
    }
  }

  // ─── Key management ──────────────────────────────────────────────────────

  /** Returns all registered device binding keys from [UserKeysStorage] as a JS array. */
  @JvmStatic
  fun getAllKeys(promise: Promise) {
    scope.launchBridge(promise, BindingErrorCodes.BINDING_ERROR) {
      awaitLegacyMigration(requireApplicationContext(), allowFailedMigration = true)
      val storage = userKeysStorage
      val result = Arguments.createArray().apply {
        storage.findAll().forEach { key ->
          pushMap(Arguments.createMap().apply {
            putString("id", key.id)
            putString("userId", key.userId)
            putString("username", key.userName)
            putString("authenticationType", key.authType.name)
          })
        }
      }
      promise.resolve(result)
    }
  }

  /** Deletes the key identified by [userId] and [keyId], including its KeyStore material. */
  @JvmStatic
  fun deleteKey(userId: String, keyId: String, promise: Promise) {
    scope.launchBridge(promise, BindingErrorCodes.BINDING_KEY_DELETE_ERROR) {
      awaitLegacyMigration(requireApplicationContext(), allowFailedMigration = true)
      val storage = userKeysStorage
      val deleted = storage.findAll().firstOrNull { it.id == keyId && it.userId == userId }?.let { key ->
        deleteKeyMaterial(key)
        storage.delete(key)
        true
      } ?: false
      if (!deleted) {
        rejectWithError(promise, BindingErrorCodes.BINDING_KEY_DELETE_ERROR,
          "No binding key found.", ErrorType.STATE_ERROR)
        return@launchBridge
      }
      promise.resolve(null)
    }
  }

  /** Deletes all registered device binding keys, including their KeyStore material. */
  @JvmStatic
  fun deleteAllKeys(promise: Promise) {
    scope.launchBridge(promise, BindingErrorCodes.BINDING_KEY_DELETE_ERROR) {
      awaitLegacyMigration(requireApplicationContext(), allowFailedMigration = true)
      val storage = userKeysStorage
      val errors = buildList {
        storage.findAll().forEach { key ->
          runCatching {
            deleteKeyMaterial(key)
            storage.delete(key)
          }.onFailure { add(it.localizedMessage ?: "Failed to delete key.") }
        }
      }
      if (errors.isEmpty()) {
        promise.resolve(null)
      } else {
        rejectWithError(promise, BindingErrorCodes.BINDING_KEY_DELETE_ERROR,
          errors.joinToString("; "))
      }
    }
  }

  // ─── Legacy key migration ────────────────────────────────────────────────

  /**
   * Migrates legacy ForgeRock device binding keys into the new SDK storage.
   *
   * Android migrates automatically at app startup through [RNPingBindingMigrationProvider].
   * Explicit calls share any in-flight attempt. After it completes, a new explicit call
   * starts a new idempotent attempt so it observes the current legacy storage.
   * Failed attempts are retired. Explicit calls can retry. Binding and existing-key operations
   * continue with normal SDK behavior after failure rather than silently retrying migration.
   *
   * Resolves `{ type: "migrated", message? }` only when this attempt inserts expected
   * legacy metadata, or `{ type: "not-needed" }` when no such insertion occurs.
   *
   * @param options JS options map: callId, accessGroup, cleanupLegacyData.
   * @param config Per-call runtime configuration map: loggerId, userKeyStorageId.
   * @param promise React Native promise.
   */
  @JvmStatic
  fun migrateLegacyKeys(options: ReadableMap, config: ReadableMap, promise: Promise) {
    val callConfig = parseConfig(config)
    val callId = parseStringOption(options, "callId") ?: ""

    // The native migration has no access-group, cleanup option, or custom-storage
    // equivalent, so the bridge rejects unsupported options explicitly.
    if (options.hasKey("accessGroup") && !options.isNull("accessGroup") &&
      options.getType("accessGroup") != ReadableType.String
    ) {
      rejectWithError(promise, BindingErrorCodes.BINDING_INVALID_CONFIG,
        "accessGroup must be a string.", ErrorType.ARGUMENT_ERROR)
      return
    }
    if (options.hasKey("cleanupLegacyData") && !options.isNull("cleanupLegacyData") &&
      options.getType("cleanupLegacyData") != ReadableType.Boolean
    ) {
      rejectWithError(promise, BindingErrorCodes.BINDING_INVALID_CONFIG,
        "cleanupLegacyData must be a boolean.", ErrorType.ARGUMENT_ERROR)
      return
    }

    val jsAccessGroup = parseStringOption(options, "accessGroup")
    val jsCleanupLegacyData = parseBooleanOption(options, "cleanupLegacyData")
    if (jsAccessGroup != null) {
      rejectWithError(promise, BindingErrorCodes.BINDING_INVALID_CONFIG,
        "accessGroup is not supported on Android.", ErrorType.ARGUMENT_ERROR)
      return
    }
    if (jsCleanupLegacyData == false) {
      rejectWithError(promise, BindingErrorCodes.BINDING_INVALID_CONFIG,
        "cleanupLegacyData=false is not supported on Android; legacy data is always cleaned up after migration.",
        ErrorType.ARGUMENT_ERROR)
      return
    }
    if (callConfig.userKeyStorageId != null) {
      rejectWithError(promise, BindingErrorCodes.BINDING_INVALID_CONFIG,
        "userKeyStorage is not supported for migration on Android; legacy keys always migrate into the default user key storage.",
        ErrorType.ARGUMENT_ERROR)
      return
    }

    migrationScope.launchBridge(promise, BindingErrorCodes.BINDING_MIGRATION_ERROR) {
      val outcome = awaitLegacyMigration(
        requireApplicationContext(),
        callId.takeIf { it.isNotEmpty() },
        startNewAfterCompletion = true,
      )
      promise.resolve(createMigrationResultPayload(outcome.migrated, outcome.message))
    }
  }

  /**
   * Suspends until the shared startup migration completes.
   *
   * Concurrent callers share one native attempt. Explicit calls request a new attempt
   * after the previous one completes; ordinary operations reuse that result.
   * A retained failure is not restarted implicitly. Existing-key operations and new
   * binding continue with normal SDK behavior after the retained migration failure.
   *
   * @param appContext Android application context.
   * @param callId Explicit caller's progress correlation ID, or null for other callers.
   * @param startNewAfterCompletion Whether this caller requests a fresh native attempt.
   * @param allowFailedMigration Whether an existing-key operation may proceed after failure.
   * @return The metadata insertion result and optional native success message.
   * @throws CancellationException If the caller or shared task is cancelled.
   * @throws Throwable A shared attempt's failure unless failed-migration operation continuation was allowed.
   */
  private suspend fun awaitLegacyMigration(
    appContext: Context,
    callId: String? = null,
    startNewAfterCompletion: Boolean = false,
    allowFailedMigration: Boolean = false,
  ): MigrationOutcome {
    awaitCancelledMigrationCleanup()
    val task = migrationLock.withLock {
      coroutineContext.ensureActive()
      callId?.let(migrationObservers::add)
      if (startNewAfterCompletion && migrationTask?.isCompleted == true) {
        migrationTask = null
      }
      if (!startNewAfterCompletion && migrationTask == null) {
        terminalMigrationFailure?.let { failure ->
          if (allowFailedMigration) return MigrationOutcome(false, null)
          throw failure
        }
      }
      migrationTask ?: migrationScope.async {
        runLegacyMigration(appContext)
      }.also { migrationTask = it }
    }
    return try {
      task.await()
    } catch (exception: CancellationException) {
      // A cancelled waiter must not retire an otherwise active shared migration.
      if (task.isCancelled) retireFailedMigration(task)
      throw exception
    } catch (exception: Throwable) {
      retireFailedMigration(task)
      if (allowFailedMigration) {
        Logger.STANDARD.w(
          "Legacy binding migration failed; continuing with existing current keys.",
          exception,
        )
        MigrationOutcome(false, null)
      } else {
        throw exception
      }
    } finally {
      callId?.let(migrationObservers::remove)
    }
  }

  /** Waits for cancelled migration cleanup before a replacement attempt starts. */
  private suspend fun awaitCancelledMigrationCleanup() {
    val tasks = migrationLock.withLock { cancelledMigrationTasks.toList() }
    tasks.forEach { it.join() }
    migrationLock.withLock { cancelledMigrationTasks.removeAll(tasks.toSet()) }
  }

  /**
   * Retires a failed attempt without clearing a replacement created by another caller.
   * Existing waiters retain their task reference and receive the same failure.
   *
   * @param failedTask The failed native migration task.
   */
  private fun retireFailedMigration(failedTask: Deferred<MigrationOutcome>) {
    migrationLock.withLock {
      if (migrationTask === failedTask) migrationTask = null
    }
  }

  /** Runs one shared migration attempt and reports its exact metadata insertions. */
  private suspend fun runLegacyMigration(appContext: Context): MigrationOutcome {
    var migrated = false
    var message: String? = null
    var finished = false
    return try {
      migrationProvider { migrated = true }.migrate(appContext).collect { progress ->
        when (progress) {
          is MigrationProgress.Started -> emitMigrationProgress("started", null, null, null)

          is MigrationProgress.InProgress -> emitMigrationProgress(
            "in-progress", progress.message, progress.currentStep, progress.totalSteps)

          is MigrationProgress.StepCompleted -> emitMigrationProgress(
            "step-completed", progress.step.description, null, null)

          is MigrationProgress.Success -> {
            message = progress.message
            emitMigrationProgress("success", progress.message, null, null)
            finished = true
          }

          is MigrationProgress.Error -> {
            emitMigrationProgress("error", progress.error.localizedMessage, null, null)
            throw progress.error
          }
        }
      }
      check(finished) { "Native migration completed without a terminal result." }
      migrationLock.withLock { terminalMigrationFailure = null }
      MigrationOutcome(migrated, message)
    } catch (exception: CancellationException) {
      // Invalidation already clears retained failure state for the replacement lifecycle.
      throw exception
    } catch (exception: Throwable) {
      migrationLock.withLock {
        coroutineContext.ensureActive()
        terminalMigrationFailure = exception
      }
      throw exception
    }
  }

  /** Emits progress to each explicit caller waiting on the shared native attempt. */
  private fun emitMigrationProgress(
    status: String,
    message: String?,
    currentStep: Int?,
    totalSteps: Int?,
  ) {
    val emitter = migrationEventEmitter ?: { callId, emittedStatus, emittedMessage, step, total ->
      defaultEmitMigrationProgress(callId, emittedStatus, emittedMessage, step, total)
    }
    migrationObservers.forEach { callId ->
      emitter(callId, status, message, currentStep, totalSteps)
    }
  }

  /** Returns the configured application context or fails the current bridge operation. */
  private fun requireApplicationContext(): Context =
    runCatching { ContextProvider.context }.getOrNull()
      ?: reactContext?.get()?.applicationContext
      ?: throw IllegalStateException("No application context is available for legacy binding migration.")

  /** Emits one native progress payload through the current React context, if still available. */
  private fun defaultEmitMigrationProgress(
    callId: String,
    status: String,
    message: String?,
    currentStep: Int?,
    totalSteps: Int?,
  ) {
    val reactContextInstance = reactContext?.get() ?: return
    val emitter = reactContextInstance
      .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
      ?: return
    val params = Arguments.createMap().apply {
      putString("callId", callId)
      putString("status", status)
      message?.let { putString("message", it) }
      currentStep?.let { putInt("currentStep", it) }
      totalSteps?.let { putInt("totalSteps", it) }
    }
    emitter.emit(MIGRATION_PROGRESS_EVENT, params)
  }

  /** Result shared by startup, explicit migration, and waiting bridge operations. */
  private data class MigrationOutcome(val migrated: Boolean, val message: String?)

  /** Builds the `{ type, message? }` migration result payload. */
  private fun createMigrationResultPayload(migrated: Boolean, message: String?) =
    Arguments.createMap().apply {
      putString("type", if (migrated) "migrated" else "not-needed")
      if (migrated) message?.let { putString("message", it) }
    }

  // ─── Callback resolvers ──────────────────────────────────────────────────

  /** Returns the nth [DeviceBindingCallback] registered under [journeyId], or null when absent. */
  private suspend fun resolveDeviceBindingCallback(journeyId: String, index: Int): DeviceBindingCallback? {
    val callbacks = CoreRuntime.resolveJourneyCallbacks(journeyId) ?: return null
    return callbacks.filterIsInstance<DeviceBindingCallback>().getOrNull(index)
  }

  /** Returns the nth [DeviceSigningVerifierCallback] registered under [journeyId], or null when absent. */
  private suspend fun resolveDeviceSigningVerifierCallback(journeyId: String, index: Int): DeviceSigningVerifierCallback? {
    val callbacks = CoreRuntime.resolveJourneyCallbacks(journeyId) ?: return null
    return callbacks.filterIsInstance<DeviceSigningVerifierCallback>().getOrNull(index)
  }
}
