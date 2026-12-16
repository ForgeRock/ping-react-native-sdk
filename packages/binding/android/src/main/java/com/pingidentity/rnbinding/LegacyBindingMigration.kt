/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingidentity.rnbinding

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


  /**
   * Transfers App PIN data without replacing a different existing credential.
   * File failures are raised before the native metadata step can delete the legacy repository.
   * A matching existing credential supports retry after an earlier interrupted attempt.
   *
   * @return CONTINUE only after every App PIN user's credential is available in current storage.
   * @throws Exception when a credential conflicts, cannot be read, or cannot be saved and verified.
   */
  internal val appPinMigrationStep = MigrationStep(
    description = APP_PIN_STEP_DESCRIPTION,
  ) {
    val keys: List<UserKey> = getValue("keys") ?: emptyList()
    val appPinKeys = keys.filter {
      it.authType == DeviceBindingAuthenticationType.APPLICATION_PIN
    }
    appPinKeys.forEach { key ->
      val keyAlias = CryptoKey(key.userId).keyAlias
      val legacyStore = LegacyEncryptedFileKeyStore(keyAlias)
      val destination = AppPinConfig().apply {
        storage { fileName = "$fileName.$keyAlias" }
      }.storage()
      val destinationBytes = destination.get()

      if (destinationBytes?.isNotEmpty() == true && legacyStore.exist(context)) {
        val legacyBytes = legacyStore.getInputStream(context).use { it.readBytes() }
        check(destinationBytes.contentEquals(legacyBytes)) {
          "App PIN credential migration would replace a different current credential for user ${key.userId}."
        }
      } else if (legacyStore.exist(context)) {
        val bytes = legacyStore.getInputStream(context).use { it.readBytes() }
        check(bytes.isNotEmpty()) { "App PIN credential is empty for user ${key.userId}." }
        destination.save(bytes)
        val savedBytes = destination.get()
        check(savedBytes.contentEquals(bytes)) {
          "App PIN credential migration failed for user ${key.userId}."
        }
      } else {
        check(destinationBytes?.isNotEmpty() == true) {
          "App PIN credential is missing for user ${key.userId}."
        }
      }
      legacyStore.delete(context)
    }
    MigrationStepResult.CONTINUE
  }

  /** Reads legacy keys and rejects a conflicting current registration before any file writes. */
  private val inspectLegacyKeysStep = MigrationStep(step1.description) {
    val result = step1.execute(this)
    if (result == MigrationStepResult.CONTINUE) {
      val legacyKeys: List<UserKey> = getValue("keys") ?: emptyList()
      val currentKeys = UserKeysStorage().findAll()
      legacyKeys.forEach { legacyKey ->
        val currentKey = currentKeys.firstOrNull { it.userId == legacyKey.userId }
        check(currentKey == null || currentKey == legacyKey) {
          "Legacy binding conflicts with current registration for user ${legacyKey.userId}; data was left unchanged."
        }
      }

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
   * @return Configured native migration.
   */
  fun migration(onMetadataMigrated: () -> Unit = {}): Migration = Migration {
    logger = BindingMigration.logger
    step(inspectLegacyKeysStep)
    step(appPinMigrationStep)
    step(metadataMigrationStep(onMetadataMigrated))
  }
}
