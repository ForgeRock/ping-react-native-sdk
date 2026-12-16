/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

package com.pingidentity.rnjourney

import com.pingidentity.journey.options
import com.pingidentity.rncore.CoreRuntime
import com.pingidentity.orchestrate.Workflow
import com.pingidentity.rncore.oidc.OidcClientConfigHandle
import com.pingidentity.rncore.oidc.OidcOpenIdConfig
import com.pingidentity.rncore.registry.NativeHandle
import com.pingidentity.rncore.registry.Registry
import com.pingidentity.rncore.storage.StorageConfigHandleContract
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class JourneyClientFactoryTest {

  @After
  fun tearDown() {
    CoreRuntime.oidcClientRegistry.removeAll()
  }

  @Test
  fun build_allowsJourneyOnlyConfigurationWithoutOidc() {
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null }

    val payload = JourneyClientPayload(
      serverUrl = "https://example.com/am",
      timeout = null,
      customHeaders = emptyMap(),
      realm = "alpha",
      cookie = "iPlanetDirectoryPro",
      oidc = null,
      sessionStorageId = null,
      loggerId = null
    )

    val workflow = factory.build(payload)
    assertNotNull(workflow)
  }

  @Test
  fun build_appendsCustomHeadersAndKeepsJourneyDefaults() {
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null }

    val payload = JourneyClientPayload(
      serverUrl = "https://example.com/am",
      timeout = null,
      customHeaders = mapOf("x-test-user" to "tester-1"),
      realm = "alpha",
      cookie = "iPlanetDirectoryPro",
      oidc = null,
      sessionStorageId = null,
      loggerId = null
    )

    val headerNames = registeredCustomHeaders(factory.build(payload)).map { it.first.lowercase() }

    assertTrue(headerNames.contains("x-test-user"))
    assertTrue(headerNames.contains("accept-api-version"))
    assertTrue(headerNames.contains("accept-language"))
  }

  @Test
  fun build_keepsOnlyJourneyDefaultHeadersWhenNoHeadersProvided() {
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null }

    val payload = JourneyClientPayload(
      serverUrl = "https://example.com/am",
      timeout = null,
      customHeaders = emptyMap(),
      realm = "alpha",
      cookie = "iPlanetDirectoryPro",
      oidc = null,
      sessionStorageId = null,
      loggerId = null
    )

    val headerNames = registeredCustomHeaders(factory.build(payload)).map { it.first.lowercase() }

    assertTrue(headerNames.contains("accept-api-version"))
    assertTrue(!headerNames.contains("x-test-user"))
  }

  @Suppress("UNCHECKED_CAST")
  private fun registeredCustomHeaders(workflow: Workflow): List<Pair<String, String>> =
    workflow.config.modules
      .map { it.config }
      .filter { it.javaClass.simpleName == "CustomHeaderConfig" }
      .flatMap { config ->
        val field = config.javaClass.getDeclaredField("headers").apply { isAccessible = true }
        field.get(config) as List<Pair<String, String>>
      }

  @Test
  fun resolveOidcConfigFromHandle_copiesPar() {
    val handleId = CoreRuntime.oidcClientRegistry.register(TestOidcHandle(par = true))

    val method = JourneyClientFactory::class.java.getDeclaredMethod(
      "resolveOidcConfigFromHandle",
      String::class.java
    )
    method.isAccessible = true
    val resolved = method.invoke(
      JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null },
      handleId
    )
    val par = resolved.javaClass.getDeclaredField("par").apply {
      isAccessible = true
    }.get(resolved)

    assertTrue(par == true)
  }

  @Test
  fun resolveOidcConfigFromHandle_copiesPushedAuthorizationRequestEndpoint() {
    val handleId = CoreRuntime.oidcClientRegistry.register(
      TestOidcHandle(
        openId = OidcOpenIdConfig(
          authorizationEndpoint = "https://example.com/am/oauth2/authorize",
          tokenEndpoint = "https://example.com/am/oauth2/token",
          userinfoEndpoint = "https://example.com/am/oauth2/userinfo",
          endSessionEndpoint = null,
          pingEndIdpSessionEndpoint = null,
          revocationEndpoint = null,
          pushedAuthorizationRequestEndpoint = "https://example.com/am/oauth2/par"
        )
      )
    )

    val method = JourneyClientFactory::class.java.getDeclaredMethod(
      "resolveOidcConfigFromHandle",
      String::class.java
    )
    method.isAccessible = true
    val resolved = method.invoke(
      JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null },
      handleId
    )
    val resolvedOpenId = resolved.javaClass.getDeclaredField("openId").apply {
      isAccessible = true
    }.get(resolved) as OidcOpenIdConfig

    assertEquals("https://example.com/am/oauth2/par", resolvedOpenId.pushedAuthorizationRequestEndpoint)
  }

  @Test
  fun build_withParEnabled_succeeds() {
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null }

    val workflow = factory.build(
      basePayload(sessionStorageId = null, oidcStorageId = null, par = true)
    )

    assertNotNull(workflow)
  }

  @Test
  fun build_resolvesSessionAndOidcStorageFromCoreRegistries() {
    val sessionRegistry = RecordingRegistry().apply {
      addHandle("session-storage-1", TestStorageHandle(fileName = "session-file"))
    }
    val oidcRegistry = RecordingRegistry().apply {
      addHandle("oidc-storage-1", TestStorageHandle(fileName = "oidc-file"))
    }
    val factory = JourneyClientFactory(sessionRegistry, oidcRegistry) { null }

    factory.build(basePayload(sessionStorageId = "session-storage-1", oidcStorageId = "oidc-storage-1"))

    assertEquals("session-storage-1", sessionRegistry.lastResolvedId)
    assertEquals("oidc-storage-1", oidcRegistry.lastResolvedId)
  }

  @Test
  fun build_appliesLoggerIdToResolver() {
    val resolvedLoggerIds = mutableListOf<String?>()
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) {
      resolvedLoggerIds.add(it)
      null
    }

    factory.build(basePayload(sessionStorageId = null, oidcStorageId = null, loggerId = "logger-1"))

    assertEquals(listOf("logger-1"), resolvedLoggerIds)
  }

  @Test
  fun build_composesWithPartialOpenIdOverrideAndDiscoveryEndpointPresent() {
    // A partial openId override (only revocationEndpoint set) combined with
    // a configured discoveryEndpoint must compose successfully -- it is
    // registered as an override applied on top of discovery, not a
    // replacement for it, so leaving the other endpoints unset must not
    // throw or otherwise fail composition.
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null }
    val payload = basePayload(sessionStorageId = null, oidcStorageId = null).let {
      it.copy(
        oidc = it.oidc?.copy(
          openId = JourneyOpenIdPayload(
            authorizationEndpoint = null,
            tokenEndpoint = null,
            userinfoEndpoint = null,
            endSessionEndpoint = null,
            pingEndIdpSessionEndpoint = null,
            revocationEndpoint = "https://example.com/oauth2/revoke",
            pushedAuthorizationRequestEndpoint = null,
            deviceAuthorizationEndpoint = null
          )
        )
      )
    }

    val workflow = factory.build(payload)

    assertNotNull(workflow)
  }

  @Test
  fun build_appliesOpenIdDirectlyWhenNoDiscoveryEndpoint() {
    // With no discoveryEndpoint configured, openId is the only endpoint
    // source, so it must be applied directly (openId-only manual
    // configuration), mirroring the oidc package's two-branch behavior.
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null }
    val payload = basePayload(sessionStorageId = null, oidcStorageId = null).let {
      it.copy(
        oidc = it.oidc?.copy(
          discoveryEndpoint = null,
          openId = JourneyOpenIdPayload(
            authorizationEndpoint = "https://example.com/oauth2/authorize",
            tokenEndpoint = "https://example.com/oauth2/token",
            userinfoEndpoint = null,
            endSessionEndpoint = null,
            pingEndIdpSessionEndpoint = null,
            revocationEndpoint = null,
            pushedAuthorizationRequestEndpoint = null,
            deviceAuthorizationEndpoint = null
          )
        )
      )
    }

    val workflow = factory.build(payload)

    assertNotNull(workflow)

    // Native clone() reads the lateinit discoveryEndpoint; an unset value made the
    // web flow throw UninitializedPropertyAccessException once the browser returned.
    // The factory must leave the config with an initialized (blank) endpoint.
    val oidcConfig = workflow.oidcModuleConfig()
    assertEquals("", oidcConfig.discoveryEndpoint)
    assertEquals("https://example.com/oauth2/token", oidcConfig.openId.tokenEndpoint)
  }

  /**
   * Extracts the OIDC module config from the built workflow.
   *
   * Mirrors the native lookup (WorkflowConfig.modules -> Oidc module registry ->
   * config) so tests can assert on the exact `OidcClientConfig` the SDK will use.
   *
   * Brittle: reflects into the native registry's private `module`/`config` fields,
   * so a native-internal rename fails here with an opaque reflection error.
   */
  private fun Workflow.oidcModuleConfig(): com.pingidentity.oidc.OidcClientConfig {
    val modules = options.modules

    val oidcRegistry = modules.first { registry ->
      val module = registry?.javaClass
        ?.getDeclaredField("module")
        ?.apply { isAccessible = true }
        ?.get(registry)
      module == com.pingidentity.journey.module.Oidc
    }
    val moduleConfig = oidcRegistry!!.javaClass
      .getDeclaredField("config")
      .apply { isAccessible = true }
      .get(oidcRegistry)
    return moduleConfig as com.pingidentity.oidc.OidcClientConfig
  }

  @Test(expected = IllegalArgumentException::class)
  fun build_throwsWhenSessionStorageIdIsUnknown() {
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null }

    factory.build(basePayload(sessionStorageId = "missing-session", oidcStorageId = null))
  }

  @Test(expected = IllegalArgumentException::class)
  fun build_throwsWhenOidcStorageIdIsUnknown() {
    val factory = JourneyClientFactory(RecordingRegistry(), RecordingRegistry()) { null }

    factory.build(basePayload(sessionStorageId = null, oidcStorageId = "missing-oidc"))
  }

  private fun basePayload(
    sessionStorageId: String?,
    oidcStorageId: String?,
    loggerId: String? = null,
    par: Boolean? = null
  ): JourneyClientPayload {
    return JourneyClientPayload(
      serverUrl = "https://example.com/am",
      timeout = null,
      customHeaders = emptyMap(),
      realm = "alpha",
      cookie = "iPlanetDirectoryPro",
      oidc = JourneyOidcPayload(
        clientId = "client-id",
        discoveryEndpoint = "https://example.com/am/oauth2/alpha/.well-known/openid-configuration",
        redirectUri = "com.example.app://callback",
        scopes = listOf("openid"),
        par = par,
        openId = null,
        acrValues = null,
        signOutRedirectUri = null,
        state = null,
        nonce = null,
        uiLocales = null,
        refreshThreshold = null,
        loginHint = null,
        display = null,
        prompt = null,
        additionalParameters = emptyMap(),
        storageId = oidcStorageId,
        clientHandleId = null
      ),
      sessionStorageId = sessionStorageId,
      loggerId = loggerId
    )
  }

  private class RecordingRegistry : Registry {
    private val handles = mutableMapOf<String, NativeHandle>()
    var lastResolvedId: String? = null

    fun addHandle(id: String, handle: NativeHandle) {
      handles[id] = handle
    }

    override fun register(instance: NativeHandle): String {
      val id = "id-${handles.size + 1}"
      handles[id] = instance
      return id
    }

    override fun resolve(id: String): NativeHandle? {
      lastResolvedId = id
      return handles[id]
    }

    override fun remove(id: String) {
      handles.remove(id)
    }

    override fun removeAll() {
      handles.clear()
    }
  }

  private data class TestStorageHandle(
    override val keyAlias: String? = null,
    override val fileName: String? = null,
    override val strongBoxPreferred: Boolean? = null,
    override val cacheStrategy: String? = null
  ) : StorageConfigHandleContract

  private data class TestOidcHandle(
    override val clientId: String = "client-id",
    override val discoveryEndpoint: String? = "https://example.com/.well-known/openid-configuration",
    override val redirectUri: String = "com.example.app://callback",
    override val scopes: List<String> = listOf("openid"),
    override val openId: OidcOpenIdConfig? = null,
    override val par: Boolean? = null,
    override val acrValues: String? = null,
    override val signOutRedirectUri: String? = null,
    override val state: String? = null,
    override val nonce: String? = null,
    override val uiLocales: String? = null,
    override val refreshThreshold: Long? = null,
    override val loginHint: String? = null,
    override val display: String? = null,
    override val prompt: String? = null,
    override val additionalParameters: Map<String, String> = emptyMap()
  ) : OidcClientConfigHandle, NativeHandle
}
