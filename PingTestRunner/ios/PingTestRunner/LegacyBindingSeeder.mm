/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

#import <React/RCTBridgeModule.h>

#import <CommonCrypto/CommonCrypto.h>
#import <Security/Security.h>

/**
 * Test-only native module that seeds this app with device binding data in the
 * exact format the legacy ForgeRock iOS SDK (FRDeviceBinding 4.8.x) leaves on
 * a device, so the migration round-trip can be tested locally without
 * installing a legacy-SDK build.
 *
 * Reproduces (verified against legacy sources, FRDeviceBinding 4.8.2):
 * - EC-256 P-256 private key under kSecAttrApplicationTag =
 *   base64(SHA256(userId)) (legacy CryptoKey.getKeyAlias), plain EC on
 *   simulator (the legacy SDK skips Secure Enclave there too), no ACL for
 *   authType NONE.
 * - Keychain GenericPassword metadata, service
 *   "com.forgerock.ios.devicebinding.keychainservice", account = the alias,
 *   accessible after-first-unlock, value = plain UTF-8 JSON:
 *   {id, userId, userName, kid, authType, createdAt} (Double epoch seconds).
 *
 * Only "NONE" authentication type is seeded - biometric/PIN variants need a
 * real unlock path to sign and are not automatable end-to-end.
 *
 * Not for production use.
 */
@interface LegacyBindingSeeder : NSObject <RCTBridgeModule>
@end

@implementation LegacyBindingSeeder

RCT_EXPORT_MODULE()

+ (BOOL)requiresMainQueueSetup
{
  return NO;
}

#pragma mark - JS API

RCT_EXPORT_METHOD(seed:(NSString *)userId
                  username:(NSString *)username
                  resolve:(RCTPromiseResolveBlock)resolve
                  reject:(RCTPromiseRejectBlock)reject)
{
  NSString *alias = LegacyBindingSeederKeyAlias(userId);
  if (alias == nil) {
    reject(@"SEED_ERROR", @"Failed to derive legacy key alias", nil);
    return;
  }

  NSError *keyError = nil;
  if (!LegacyBindingSeederGenerateKeyIfAbsent(alias, &keyError)) {
    reject(@"SEED_ERROR", keyError.localizedDescription ?: @"Failed to generate legacy key", keyError);
    return;
  }

  NSString *kid = [NSString stringWithFormat:@"seed-%@", [NSUUID UUID].UUIDString];

  // Legacy JSON key is "userName" (capital N); createdAt is Double epoch seconds.
  NSDictionary *payload = @{
    @"id" : alias,
    @"userId" : userId,
    @"userName" : username,
    @"kid" : kid,
    @"authType" : @"NONE",
    @"createdAt" : @([NSDate date].timeIntervalSince1970),
  };
  NSError *jsonError = nil;
  NSData *data = [NSJSONSerialization dataWithJSONObject:payload options:NSJSONWritingSortedKeys error:&jsonError];
  if (data == nil) {
    reject(@"SEED_ERROR", jsonError.localizedDescription ?: @"Failed to encode legacy metadata", jsonError);
    return;
  }

  NSDictionary *addQuery = @{
    (__bridge id)kSecClass : (__bridge id)kSecClassGenericPassword,
    (__bridge id)kSecAttrService : LegacyBindingSeederService(),
    (__bridge id)kSecAttrAccount : alias,
    (__bridge id)kSecAttrAccessible : (__bridge id)kSecAttrAccessibleAfterFirstUnlock,
    (__bridge id)kSecValueData : data,
  };
  OSStatus status = SecItemAdd((__bridge CFDictionaryRef)addQuery, NULL);
  if (status != errSecSuccess && status != errSecDuplicateItem) {
    reject(@"SEED_ERROR", [NSString stringWithFormat:@"Failed to store legacy metadata (status %d)", (int)status], nil);
    return;
  }

  resolve(@{ @"alias" : alias, @"userId" : userId, @"username" : username, @"kid" : kid });
}

RCT_EXPORT_METHOD(cleanup:(NSString *)userId
                  resolve:(RCTPromiseResolveBlock)resolve
                  reject:(RCTPromiseRejectBlock)reject)
{
  NSString *alias = LegacyBindingSeederKeyAlias(userId);
  if (alias == nil) {
    resolve(nil);
    return;
  }
  NSDictionary *metadataQuery = @{
    (__bridge id)kSecClass : (__bridge id)kSecClassGenericPassword,
    (__bridge id)kSecAttrService : LegacyBindingSeederService(),
    (__bridge id)kSecAttrAccount : alias,
  };
  SecItemDelete((__bridge CFDictionaryRef)metadataQuery);

  NSDictionary *keyQuery = @{
    (__bridge id)kSecClass : (__bridge id)kSecClassKey,
    (__bridge id)kSecAttrApplicationTag : alias,
    (__bridge id)kSecAttrKeyType : (__bridge id)kSecAttrKeyTypeECSECPrimeRandom,
  };
  SecItemDelete((__bridge CFDictionaryRef)keyQuery);

  resolve(nil);
}

RCT_EXPORT_METHOD(isSeeded:(NSString *)userId
                  resolve:(RCTPromiseResolveBlock)resolve
                  reject:(RCTPromiseRejectBlock)reject)
{
  NSString *alias = LegacyBindingSeederKeyAlias(userId);
  if (alias == nil) {
    resolve(@NO);
    return;
  }
  NSDictionary *query = @{
    (__bridge id)kSecClass : (__bridge id)kSecClassGenericPassword,
    (__bridge id)kSecAttrService : LegacyBindingSeederService(),
    (__bridge id)kSecAttrAccount : alias,
    (__bridge id)kSecMatchLimit : (__bridge id)kSecMatchLimitOne,
  };
  resolve(@(SecItemCopyMatching((__bridge CFDictionaryRef)query, NULL) == errSecSuccess));
}

/// Signs a fixed challenge with the migrated key material at the legacy/new
/// SHA-256(userId) tag and verifies it against the key's public half.
/// Proves locally that a legacy-created EC key still signs after migration:
/// migration copies only GenericPassword metadata, leaving this kSecClassKey
/// item untouched under the same kSecAttrApplicationTag the new SDK signs by.
RCT_EXPORT_METHOD(signVerify:(NSString *)userId
                  resolve:(RCTPromiseResolveBlock)resolve
                  reject:(RCTPromiseRejectBlock)reject)
{
  NSString *alias = LegacyBindingSeederKeyAlias(userId);
  if (alias == nil) {
    reject(@"SIGN_VERIFY_ERROR", @"Failed to derive legacy key alias", nil);
    return;
  }

  NSDictionary *query = @{
    (__bridge id)kSecClass : (__bridge id)kSecClassKey,
    (__bridge id)kSecAttrApplicationTag : alias,
    (__bridge id)kSecAttrKeyType : (__bridge id)kSecAttrKeyTypeECSECPrimeRandom,
    (__bridge id)kSecReturnRef : @YES,
  };
  CFTypeRef item = NULL;
  OSStatus status = SecItemCopyMatching((__bridge CFDictionaryRef)query, &item);
  if (status != errSecSuccess || item == NULL) {
    reject(@"SIGN_VERIFY_ERROR", [NSString stringWithFormat:@"Legacy private key not found (status %d)", (int)status], nil);
    return;
  }
  SecKeyRef privateKey = (SecKeyRef)item;

  SecKeyRef publicKey = SecKeyCopyPublicKey(privateKey);
  if (publicKey == NULL) {
    CFRelease(item);
    reject(@"SIGN_VERIFY_ERROR", @"Unable to extract public key from migrated key", nil);
    return;
  }

  NSData *challenge = [@"migration-e2e-challenge" dataUsingEncoding:NSUTF8StringEncoding];
  CFErrorRef signError = NULL;
  NSData *signature = (__bridge_transfer NSData *)SecKeyCreateSignature(
    privateKey,
    kSecKeyAlgorithmECDSASignatureMessageX962SHA256,
    (__bridge CFDataRef)challenge,
    &signError
  );
  CFRelease(item);
  if (signature == nil) {
    NSError *error = (__bridge_transfer NSError *)signError;
    CFRelease(publicKey);
    reject(@"SIGN_VERIFY_ERROR", error.localizedDescription ?: @"SecKeyCreateSignature failed", error);
    return;
  }

  CFErrorRef verifyError = NULL;
  BOOL verified = SecKeyVerifySignature(
    publicKey,
    kSecKeyAlgorithmECDSASignatureMessageX962SHA256,
    (__bridge CFDataRef)challenge,
    (__bridge CFDataRef)signature,
    &verifyError
  );
  CFRelease(publicKey);

  if (verifyError != NULL) {
    NSError *error = (__bridge_transfer NSError *)verifyError;
    reject(@"SIGN_VERIFY_ERROR", error.localizedDescription ?: @"SecKeyVerifySignature failed", error);
    return;
  }

  resolve(@{
    @"verified" : @(verified),
    @"alias" : alias,
    @"algorithm" : @"ES256 (ECDSA/X9.62-SHA256)",
  });
}

#pragma mark - Internals

static NSString *LegacyBindingSeederService(void)
{
  return @"com.forgerock.ios.devicebinding.keychainservice";
}

/// Legacy derivation: base64(SHA-256(UTF-8(userId))) - identical to the new
/// SDK's sign-time tag lookup, which is why migrated keys sign.
static NSString *LegacyBindingSeederKeyAlias(NSString *userId)
{
  NSData *data = [userId dataUsingEncoding:NSUTF8StringEncoding];
  if (data == nil) {
    return nil;
  }
  unsigned char digest[CC_SHA256_DIGEST_LENGTH];
  CC_SHA256(data.bytes, (CC_LONG)data.length, digest);
  return [[NSData dataWithBytes:digest length:CC_SHA256_DIGEST_LENGTH] base64EncodedStringWithOptions:0];
}

/// Generates a plain EC-256 signing key at alias when not present
/// (simulator-safe; matches the legacy SDK's non-Secure-Enclave path).
static BOOL LegacyBindingSeederGenerateKeyIfAbsent(NSString *alias, NSError **error)
{
  NSDictionary *query = @{
    (__bridge id)kSecClass : (__bridge id)kSecClassKey,
    (__bridge id)kSecAttrApplicationTag : alias,
    (__bridge id)kSecAttrKeyType : (__bridge id)kSecAttrKeyTypeECSECPrimeRandom,
    (__bridge id)kSecMatchLimit : (__bridge id)kSecMatchLimitOne,
  };
  if (SecItemCopyMatching((__bridge CFDictionaryRef)query, NULL) == errSecSuccess) {
    return YES;
  }

  NSDictionary *attributes = @{
    (__bridge id)kSecAttrKeyType : (__bridge id)kSecAttrKeyTypeECSECPrimeRandom,
    (__bridge id)kSecAttrKeySizeInBits : @256,
    (__bridge id)kSecPrivateKeyAttrs : @{
      (__bridge id)kSecAttrIsPermanent : @YES,
      (__bridge id)kSecAttrApplicationTag : alias,
    },
  };
  CFErrorRef cfError = NULL;
  SecKeyRef key = SecKeyCreateRandomKey((__bridge CFDictionaryRef)attributes, &cfError);
  if (key != NULL) {
    CFRelease(key);
    return YES;
  }
  if (error != NULL) {
    *error = (__bridge_transfer NSError *)cfError;
  } else if (cfError != NULL) {
    CFRelease(cfError);
  }
  return NO;
}

@end
