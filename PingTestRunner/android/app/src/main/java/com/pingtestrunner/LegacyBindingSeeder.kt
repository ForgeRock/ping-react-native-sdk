/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */
package com.pingtestrunner

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.pingidentity.device.binding.UserKeysStorage
import com.pingidentity.device.binding.migration.LegacyEncryptedSharedPreferences
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.KeyStore
import java.security.Signature
import java.util.UUID
import org.json.JSONObject

/**
 * Seeds this app with device binding data in the exact format the legacy
 * ForgeRock Android SDK (FRDeviceBinding 4.8.x) leaves on a device, so the
 * migration round-trip can be tested locally without installing a legacy-SDK
 * build.
 *
 * Reproduces (verified against legacy sources):
 * - AndroidKeyStore RSA-2048 key under alias `Base64URL-no-pad(SHA-256(userId))`
 *   (legacy CryptoKey.getKeyAlias derivation).
 * - Encrypted SharedPreferences file `org.forgerock.v1.DEVICE_REPO` (master key
 *   alias = same string; legacy EncryptedSharedPreferences scheme) with one
 *   JSON entry keyed by the alias:
 *   `{id, userId, username, kid, authType, createdAt}`.
 *
 * Only `NONE` authentication type is seeded — biometric/PIN variants require a
 * real biometric/PIN unlock path to sign and are not automatable end-to-end.
 *
 * Not for production use.
 */
object LegacyBindingSeeder {

  private const val KEY_SIZE = 2048
  private const val HASH_ALGORITHM = "SHA-256"

  /** Result payload surfaced to JS through the seeder bridge. */
  data class SeedResult(
    val alias: String,
    val userId: String,
    val username: String,
    val kid: String,
  )

  /**
   * Seeds a legacy `NONE`-type binding for [userId] with [username].
   *
   * Generates the RSA key pair in AndroidKeyStore under the legacy alias and
   * writes the legacy encrypted repo entry. Idempotent: any existing legacy
   * entry for [userId] is replaced; the key pair is regenerated only when
   * absent (so a previously seeded key that has already migrated — and been
   * re-migrated after a repo wipe — still signs).
   */
  fun seed(context: Context, userId: String, username: String): SeedResult {
    val alias = keyAliasFor(userId)
    val kid = "seed-${UUID.randomUUID()}"

    generateKeyIfAbsent(alias)

    val prefs = LegacyEncryptedSharedPreferences.getInstance(
      context, ORG_FORGEROCK_V_1_DEVICE_REPO, ORG_FORGEROCK_V_1_DEVICE_REPO,
    )
    val json = JSONObject().apply {
      put("id", alias)
      put("userId", userId)
      put("username", username)
      put("kid", kid)
      put("authType", "NONE")
      put("createdAt", System.currentTimeMillis())
    }
    prefs.edit().putString(alias, json.toString()).apply()

    return SeedResult(alias, userId, username, kid)
  }

  /** Removes the legacy repo entry and the AndroidKeyStore key for [userId]. */
  fun cleanup(context: Context, userId: String) {
    val alias = keyAliasFor(userId)
    runCatching {
      context.deleteSharedPreferences(ORG_FORGEROCK_V_1_DEVICE_REPO)
    }
    runCatching {
      val keyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
      if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }
  }

  /** True when a legacy repo entry exists for [userId]. */
  fun isSeeded(context: Context, userId: String): Boolean {
    val alias = keyAliasFor(userId)
    val prefs = LegacyEncryptedSharedPreferences.getInstance(
      context, ORG_FORGEROCK_V_1_DEVICE_REPO, ORG_FORGEROCK_V_1_DEVICE_REPO,
    )
    return prefs.contains(alias)
  }

  /** Result of the local sign-verify round-trip. */
  data class SignVerifyResult(
    val verified: Boolean,
    val alias: String,
    val migratedKeyId: String,
    val algorithm: String,
  )

  /**
   * Signs a fixed challenge with the migrated key material and verifies the
   * signature against the migrated key's public half, proving locally that a
   * legacy-created key still signs under the NEW SDK after migration.
   *
   * Looks the migrated key up in the NEW [UserKeysStorage] first, so the check
   * fails pre-migration (metadata absent). Uses the tag/id the new SDK stored
   * (copied from the legacy entry) to load the AndroidKeyStore key, and signs
   * with RSASSA-PKCS1-SHA512 — the same primitive both SDKs use for the RS512
   * JWS signing path.
   */
  suspend fun signVerify(userId: String): SignVerifyResult {
    val migrated = UserKeysStorage().findByUserId(userId)
      ?: throw IllegalStateException("No migrated UserKey for $userId in new UserKeysStorage")
    val alias = migrated.id
    val keyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
    val privateKey = keyStore.getKey(alias, null)
      ?: throw IllegalStateException("AndroidKeyStore key not found at alias $alias")
    val publicKey = keyStore.getCertificate(alias)?.publicKey
      ?: throw IllegalStateException("No certificate/public key at alias $alias")

    val challenge = "migration-e2e-challenge".toByteArray(Charsets.UTF_8)
    val signatureBytes = Signature.getInstance("SHA512withRSA").run {
      initSign(privateKey as java.security.PrivateKey)
      update(challenge)
      sign()
    }
    val verified = Signature.getInstance("SHA512withRSA").run {
      initVerify(publicKey)
      update(challenge)
      verify(signatureBytes)
    }
    return SignVerifyResult(verified, alias, migrated.id, "RSASSA-PKCS1-SHA512")
  }

  /**
   * Legacy alias derivation: Base64URL without padding or wrap over
   * SHA-256(UTF-8(userId)) — identical to legacy `CryptoKey.getKeyAlias` and to
   * the new SDK's `CryptoKey.keyAlias`, which is why migrated keys sign.
   */
  private fun keyAliasFor(userId: String): String {
    val digest = MessageDigest.getInstance(HASH_ALGORITHM)
    val hash = digest.digest(userId.toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(hash, Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)
  }

  /** Generates an RSA-2048 signing/decrypting key at [alias] when not present. */
  private fun generateKeyIfAbsent(alias: String) {
    val keyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
    if (keyStore.containsAlias(alias)) return
    val generator = KeyPairGenerator.getInstance(
      KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore",
    )
    val spec = KeyGenParameterSpec.Builder(
      alias,
      KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setDigests(
        KeyProperties.DIGEST_SHA512,
        KeyProperties.DIGEST_SHA384,
        KeyProperties.DIGEST_SHA256,
      )
      .setKeySize(KEY_SIZE)
      .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
      .setBlockModes(KeyProperties.BLOCK_MODE_ECB)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
      .build()
    generator.initialize(spec)
    generator.generateKeyPair()
  }
}

/** Legacy repo file name constant (re-exported to keep the seeder self-contained). */
private const val ORG_FORGEROCK_V_1_DEVICE_REPO = "org.forgerock.v1.DEVICE_REPO"
