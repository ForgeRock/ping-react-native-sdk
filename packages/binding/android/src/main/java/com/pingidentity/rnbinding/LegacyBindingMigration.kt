/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingidentity.rnbinding

import android.content.Context
import com.pingidentity.device.binding.CryptoKey
import com.pingidentity.device.binding.UserKey
import com.pingidentity.device.binding.UserKeysStorage
import com.pingidentity.device.binding.authenticator.AppPinConfig
import com.pingidentity.device.binding.authenticator.DeviceBindingAuthenticationType
import com.pingidentity.device.binding.migration.BindingMigration
import com.pingidentity.device.binding.migration.LegacyEncryptedFileKeyStore
import com.pingidentity.device.binding.migration.step1
import com.pingidentity.device.binding.migration.step2
import com.pingidentity.migration.Migration
import com.pingidentity.migration.MigrationStep
import com.pingidentity.migration.MigrationStepResult

/** Legacy binding migration with App PIN failures propagated before metadata cleanup. */
internal object LegacyBindingMigration {
  private const val APP_PIN_STEP_DESCRIPTION =
    "Migrate App PIN keystore file to new encrypted keystore file"
  internal const val PRESERVED_USER_IDS_STATE = "rnBinding.preservedUserIds"
  private const val CURRENT_AUTH_TYPES_STATE = "rnBinding.currentAuthTypes"
  private const val APP_PIN_KEYS_STATE = "rnBinding.appPinKeys"

  /**
   * Selects records not already represented in current storage, matching native saveAll.
   *
   * @param legacyKeys Legacy records read by the native migration step.
   * @param currentUserIds User IDs already present in current storage.
   * @return Legacy records whose user IDs are absent from current storage.
   */
  internal fun keysToMigrate(
    legacyKeys: List<UserKey>,
    currentUserIds: Set<String>,
  ): List<UserKey> = legacyKeys.filter { it.userId !in currentUserIds }


  /**
   * Transfers App PIN data without replacing a different existing credential.
   * Read and save failures are raised before the native metadata step deletes the legacy repository.
   * A matching existing credential supports retry after an earlier interrupted attempt.
   *
   * @return CONTINUE only after every App PIN user's credential is available in current storage.
   * @throws Exception when a credential conflicts, cannot be read, or cannot be saved and verified.
   */
  internal val appPinMigrationStep = MigrationStep(
    description = APP_PIN_STEP_DESCRIPTION,
  ) {
    // App PIN cleanup covers even raw legacy records skipped by current-user filtering.
    // The standalone step also accepts its native-compatible "keys" input.
    val appPinKeys = (getValue<List<UserKey>>(APP_PIN_KEYS_STATE)
      ?: getValue("keys") ?: emptyList()).filter {
      it.authType == DeviceBindingAuthenticationType.APPLICATION_PIN
    }
    val preservedUserIds: Set<String> = getValue(PRESERVED_USER_IDS_STATE) ?: emptySet()
    val currentAuthTypes: Map<String, DeviceBindingAuthenticationType> =
      getValue(CURRENT_AUTH_TYPES_STATE) ?: emptyMap()
    appPinKeys.forEach { key ->
      val keyAlias = CryptoKey(key.userId).keyAlias
      val legacyStore = LegacyEncryptedFileKeyStore(keyAlias)
      val currentAuthType = currentAuthTypes[key.userId] ?: key.authType
      if (key.userId in preservedUserIds &&
        currentAuthType != DeviceBindingAuthenticationType.APPLICATION_PIN
      ) {
        deleteLegacyAppPinFile(context, legacyStore)
        return@forEach
      }
      val destination = AppPinConfig().apply {
        storage { fileName = "$fileName.$keyAlias" }
      }.storage()
      val destinationBytes = destination.get()

      if (key.userId in preservedUserIds && destinationBytes?.isNotEmpty() == true) {
        deleteLegacyAppPinFile(context, legacyStore)
        return@forEach
      }

      if (destinationBytes?.isNotEmpty() == true && legacyStore.exist(context)) {
        val legacyBytes = legacyStore.getInputStream(context).use { it.readBytes() }
        check(destinationBytes.contentEquals(legacyBytes)) {
          "App PIN credential migration would replace a different current credential."
        }
      } else if (legacyStore.exist(context)) {
        val bytes = legacyStore.getInputStream(context).use { it.readBytes() }
        check(bytes.isNotEmpty()) { "App PIN credential is empty." }
        destination.save(bytes)
        val savedBytes = destination.get()
        check(savedBytes.contentEquals(bytes)) {
          "App PIN credential migration failed."
        }
      } else {
        check(destinationBytes?.isNotEmpty() == true) {
          "App PIN credential is missing."
        }
      }
      deleteLegacyAppPinFile(context, legacyStore)
    }
    MigrationStepResult.CONTINUE
  }

  /** Requests legacy file deletion and preserves metadata when the file remains. */
  private fun deleteLegacyAppPinFile(
    context: Context,
    legacyStore: LegacyEncryptedFileKeyStore,
  ) {
    legacyStore.delete(context)
    check(!legacyStore.exist(context)) { "Legacy App PIN credential file could not be deleted." }
  }

  /**
   * Records current user IDs and selects only absent users for native saveAll.
   *
   * @param legacyReadStep Native legacy reader, injectable for deterministic tests.
   * @return A migration step preserving raw legacy records for App PIN handling.
   */
  private fun filterExistingRegistrationsStep(legacyReadStep: MigrationStep) =
    MigrationStep(legacyReadStep.description) {
      val result = legacyReadStep.execute(this)
      if (result == MigrationStepResult.CONTINUE) {
        val legacyKeys: List<UserKey> = getValue("keys") ?: emptyList()
        val currentKeys = UserKeysStorage().findAll()
        val currentUserIds = currentKeys.map { it.userId }.toSet()
        state[PRESERVED_USER_IDS_STATE] = currentUserIds
        state[CURRENT_AUTH_TYPES_STATE] = currentKeys.associate { it.userId to it.authType }
        state[APP_PIN_KEYS_STATE] = legacyKeys
        state["keys"] = keysToMigrate(legacyKeys, currentUserIds)
      }
      result
    }

  /** Reports only exact legacy records inserted by this migration's metadata step. */
  private fun metadataMigrationStep(onMetadataMigrated: () -> Unit): MigrationStep =
    MigrationStep(step2.description) {
      val legacyKeys: List<UserKey> = getValue("keys") ?: emptyList()
      val storage = UserKeysStorage()
      val previousUserIds = storage.findAll().map { it.userId }.toSet()
      val result = step2.execute(this)
      if (result == MigrationStepResult.CONTINUE) {
        val currentKeys = storage.findAll()
        val inserted = legacyKeys.any { legacyKey ->
          legacyKey.userId !in previousUserIds && currentKeys.any { it == legacyKey }
        }
        if (inserted) onMetadataMigrated()
      }
      result
    }

  /**
   * Creates a migration with App PIN protection and per-attempt metadata-write tracking.
   *
   * @param onMetadataMigrated Callback invoked when an expected legacy record is inserted.
   * @param legacyReadStep Native legacy reader, injectable for deterministic tests.
   * @return Configured native migration.
   */
  fun migration(
    onMetadataMigrated: () -> Unit = {},
    legacyReadStep: MigrationStep = step1,
  ): Migration = Migration {
    logger = BindingMigration.logger
    step(filterExistingRegistrationsStep(legacyReadStep))
    step(appPinMigrationStep)
    step(metadataMigrationStep(onMetadataMigrated))
  }
}
