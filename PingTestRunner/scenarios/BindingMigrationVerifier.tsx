/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

/** Server-side signing verification after a completed legacy key migration. */
import React, { useState } from 'react';
import { Button, Text, TextInput, View } from 'react-native';
import { createBindingClient } from '@ping-identity/rn-binding';
import { createJourneyClient } from '@ping-identity/rn-journey';

type FlowCallback = {
  type: string;
  choices?: string[];
  message?: string;
};

type BindingMigrationVerifierProps = {
  username?: string;
  migrationCompleted: boolean;
  journeyName?: string;
};

/**
 * Drives the real device-verifier journey using a key migrated from the
 * legacy ForgeRock SDK. The Journey client is created only when invoked,
 * after migration, so this cannot preempt explicit access-group setup.
 */
export default function BindingMigrationVerifier({
  username: initialUsername,
  migrationCompleted,
  journeyName = 'device-verifier',
}: BindingMigrationVerifierProps): React.JSX.Element {
  const [username, setUsername] = useState(initialUsername ?? '');
  const [result, setResult] = useState('not-run');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [stage, setStage] = useState('idle');

  const updateStage = (value: string) => {
    setStage(value);
    console.log(`[binding-migration-verifier] ${value}`);
  };

  const verifyOnServer = async () => {
    setBusy(true);
    setError('');
    setResult('not-run');
    updateStage('creating-clients');
    try {
      if (!username.trim()) {
        throw new Error('Provide the username used for the legacy native bind');
      }
      const journeyClient = createJourneyClient({
        serverUrl: 'https://openam-sdks.forgeblocks.com/am',
        realm: 'alpha',
        cookie: '5421aeddf91aa20',
        timeout: 30000,
        modules: {
          oidc: {
            clientId: 'sdkPublicClient',
            openId: {
              authorizationEndpoint:
                'https://openam-sdks.forgeblocks.com:443/am/oauth2/alpha/authorize',
              tokenEndpoint:
                'https://openam-sdks.forgeblocks.com:443/am/oauth2/alpha/access_token',
              userinfoEndpoint:
                'https://openam-sdks.forgeblocks.com:443/am/oauth2/alpha/userinfo',
              endSessionEndpoint:
                'https://openam-sdks.forgeblocks.com:443/am/oauth2/alpha/connect/endSession',
              revocationEndpoint:
                'https://openam-sdks.forgeblocks.com:443/am/oauth2/alpha/token/revoke',
            },
            redirectUri: 'org.forgerock.demo://oauth2redirect',
            scopes: ['openid', 'profile', 'email'],
          },
        },
      });
      const binding = createBindingClient();
      let node = await journeyClient.start(journeyName);
      updateStage('journey-started');

      for (let step = 0; step < 12; step += 1) {
        if (node.type !== 'ContinueNode') {
          throw new Error(`Unexpected terminal journey node: ${node.type}`);
        }
        const callbacks = node.callbacks as readonly FlowCallback[];
        updateStage(
          `received-callbacks: ${callbacks.map((callback) => callback.type).join(',')}`,
        );
        if (
          callbacks.some(
            (callback) => callback.type === 'DeviceSigningVerifierCallback',
          )
        ) {
          updateStage('signing-natively');
          await binding.signForJourney(journeyClient, { index: 0 });
          updateStage('native-signing-complete');
          node = await journeyClient.next({});
          updateStage('server-response-received');
          const errorNode = node as unknown as {
            message?: string;
            errorMessage?: string;
            error?: string;
          };
          const outcome =
            node.type === 'ContinueNode'
              ? (node.callbacks as readonly FlowCallback[]).find(
                  (callback) => callback.type === 'TextOutputCallback',
                )?.message
              : node.type === 'ErrorNode'
                ? (errorNode.message ??
                  errorNode.errorMessage ??
                  errorNode.error ??
                  node.type)
                : node.type;
          setResult(outcome ?? node.type ?? '');
          return;
        }
        const choice = callbacks.find(
          (callback) => callback.type === 'ChoiceCallback',
        );
        // Never select a bind branch during this post-migration check.
        const signingChoice = choice?.choices?.indexOf('default');
        if (signingChoice !== undefined && signingChoice >= 0) {
          node = await journeyClient.next({
            callbacks: [{ type: 'ChoiceCallback', value: signingChoice }],
          });
          continue;
        }
        const usernameChoice = choice?.choices?.indexOf('collectusername');
        if (usernameChoice !== undefined && usernameChoice >= 0) {
          node = await journeyClient.next({
            callbacks: [{ type: 'ChoiceCallback', value: usernameChoice }],
          });
        } else if (
          callbacks.some((callback) => callback.type === 'NameCallback')
        ) {
          updateStage('submitting-username');
          node = await journeyClient.next({
            callbacks: [{ type: 'NameCallback', value: username.trim() }],
          });
          updateStage('username-submitted');
        } else {
          throw new Error('Did not reach DeviceSigningVerifierCallback');
        }
      }
      throw new Error(
        'No DeviceSigningVerifierCallback returned by the journey',
      );
    } catch (caught) {
      updateStage('error');
      setError(caught instanceof Error ? caught.message : String(caught));
    } finally {
      setBusy(false);
    }
  };

  return (
    <View style={{ gap: 10 }}>
      <TextInput
        testID="migration-live-username"
        value={username}
        onChangeText={setUsername}
        autoCapitalize="none"
        autoCorrect={false}
        placeholder="Legacy bind username"
        style={{ borderWidth: 1, padding: 8 }}
      />
      <Button
        testID="migration-live-sign-btn"
        title="Verify Migrated Key On Server"
        onPress={verifyOnServer}
        disabled={!migrationCompleted || busy}
      />
      <Text testID="migration-live-sign-stage">{stage}</Text>
      <Text testID="migration-live-sign-result">{result}</Text>
      <Text testID="migration-live-sign-error">{error}</Text>
    </View>
  );
}
