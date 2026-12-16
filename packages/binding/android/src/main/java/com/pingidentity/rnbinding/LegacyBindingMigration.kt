/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingidentity.rnbinding

import com.pingidentity.device.binding.CryptoKey
import com.pingidentity.device.binding.UserKey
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
   * Transfers App PIN data using the native legacy file and current encrypted-storage formats.
   * A read or write failure is raised to the migration Flow before the native metadata step can
   * delete the legacy repository. Existing migrated data permits a previously interrupted
   * attempt to continue after the original encrypted file has already been removed.
   *
   * @return CONTINUE only after every App PIN user's credential is available in current storage.
   * @throws Exception when a legacy file cannot be read, current storage cannot be written, or
   * the saved bytes do not match the legacy credential.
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

      if (legacyStore.exist(context)) {
        val bytes = legacyStore.getInputStream(context).use { it.readBytes() }
        destination.save(bytes)
        val savedBytes = destination.get()
        check(savedBytes.contentEquals(bytes)) {
          "App PIN credential migration failed for user ${key.userId}."
        }
      } else {
        check(destination.get()?.isNotEmpty() == true) {
          "App PIN credential is missing for user ${key.userId}."
        }
      }
      legacyStore.delete(context)
    }
    MigrationStepResult.CONTINUE
  }

  /** Native migration steps with App PIN data transferred before user-key metadata cleanup. */
  val migration: Migration = Migration {
    logger = BindingMigration.logger
    step(step1)
    step(appPinMigrationStep)
    step(step2)
  }
}
