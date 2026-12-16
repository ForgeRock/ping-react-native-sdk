/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

/** @type {Detox.DetoxConfig} */
module.exports = {
  artifacts: {
    rootDir: 'artifacts',
    plugins: {
      screenshot: 'failing',
      video: 'failing',
    },
  },
  behavior: {
    cleanup: {
      shutdownDevice: false,
    },
  },
  testRunner: {
    args: {
      config: 'e2e/jest.config.js',
    },
    retries: process.env.CI ? 4 : 0,
    // Without this, Detox CLI's own retry keeps the original --testPathPattern
    // alongside the failed-file paths it appends, so every retry re-matches and
    // reruns the whole batch instead of just the suites that failed.
    noRetryArgs: ['shard', 'testPathPattern'],
    jest: {
      setupTimeout: 300000,
      retries: process.env.CI ? 4 : 0,
    },
  },
  apps: {
    'ios.release': {
      type: 'ios.app',
      binaryPath:
        'ios/build/Build/Products/Release-iphonesimulator/PingTestRunner.app',
      build:
        'xcodebuild -workspace ios/PingTestRunner.xcworkspace -scheme PingTestRunner -configuration Release -sdk iphonesimulator -derivedDataPath ios/build',
    },
    'android.release': {
      type: 'android.apk',
      binaryPath: 'android/app/build/outputs/apk/release/app-release.apk',
      testBinaryPath:
        'android/app/build/outputs/apk/androidTest/release/app-release-androidTest.apk',
      build:
        'cd android && ./gradlew assembleRelease assembleAndroidTest -DtestBuildType=release',
    },
    // BrowserStack cloud app — IDs are resolved after uploading binaries to BrowserStack.
    'android.cloud': {
      type: 'android.cloud',
      app: process.env.BROWSERSTACK_APP_URL,
      appClient: process.env.BROWSERSTACK_TEST_URL,
    },
  },
  devices: {
    simulator: {
      type: 'ios.simulator',
      // Pin a fixed simulator (DETOX_DEVICE_ID) when testing persisted local
      // migration data; otherwise use an available iPhone 16.
      device: process.env.DETOX_DEVICE_ID
        ? { id: process.env.DETOX_DEVICE_ID }
        : { type: 'iPhone 16' },
    },
    emulator: {
      type: 'android.emulator',
      device: {
        avdName: process.env.DETOX_AVD_NAME ?? 'Pixel_10',
      },
    },
    // BrowserStack real device — override via env vars to target a different device.
    browserstack: {
      type: 'android.cloud',
      device: {
        name: process.env.BROWSERSTACK_DEVICE ?? 'Google Pixel 9 Pro',
        osVersion: process.env.BROWSERSTACK_OS_VERSION ?? '15.0',
      },
    },
  },
  configurations: {
    'ios.sim': {
      device: 'simulator',
      app: 'ios.release',
    },
    'android.emu': {
      device: 'emulator',
      app: 'android.release',
    },
    // BrowserStack real-device configuration.
    'android.bs': {
      device: 'browserstack',
      app: 'android.cloud',
      artifacts: {
        plugins: {
          deviceLogs: {
            enabled: true,
          },
        },
      },
      // cloudAuthentication and session must live inside the configuration
      // entry — the BrowserStack detox fork reads localConfig, not the
      // top-level config, for these cloud-specific properties.
      cloudAuthentication: {
        username: process.env.BROWSERSTACK_USERNAME,
        accessKey: process.env.BROWSERSTACK_ACCESS_KEY,
      },
      session: {
        server: 'wss://detox.browserstack.com/init',
        name: process.env.BROWSERSTACK_SESSION_NAME,
        build: process.env.BROWSERSTACK_BUILD_ID,
        project: process.env.BROWSERSTACK_PROJECT_NAME,
        local: false,
        // Cold-session launchApp on BrowserStack needs extra time for device-side
        // instrumentation to initialise before the first call succeeds.
        commandTimeout: 120,
      },
    },
  },
};
