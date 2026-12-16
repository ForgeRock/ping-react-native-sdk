/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import AppTrackingTransparency
import UIKit
import UserNotifications
import React
import React_RCTAppDelegate
import ReactAppDependencyProvider

class SceneDelegate: UIResponder, UIWindowSceneDelegate {

  var window: UIWindow?
  var reactNativeDelegate: ReactNativeDelegate?
  var reactNativeFactory: RCTReactNativeFactory?
  private var trackingAuthorizationTask: Task<Void, Never>?

  func scene(
    _ scene: UIScene,
    willConnectTo session: UISceneSession,
    options connectionOptions: UIScene.ConnectionOptions
  ) {
    guard let windowScene = scene as? UIWindowScene else { return }

    // Cold-start push payload arrives through scene connection options under
    // the UIScene lifecycle, not through didFinishLaunching launchOptions.
    if let userInfo = connectionOptions.notificationResponse?.notification.request.content
      .userInfo {
      AppDelegate.enqueueColdStartPush(userInfo)
    }

    let delegate = ReactNativeDelegate()
    let factory = RCTReactNativeFactory(delegate: delegate)
    delegate.dependencyProvider = RCTAppDependencyProvider()

    reactNativeDelegate = delegate
    reactNativeFactory = factory

    window = UIWindow(windowScene: windowScene)

    // Keep UIApplicationDelegate.window in sync for modules that message it
    // (RCTDeviceInfo dimension broadcast, RCTLogBoxView).
    (UIApplication.shared.delegate as? AppDelegate)?.window = window

    factory.startReactNative(
      withModuleName: "PingSampleApp",
      in: window,
      launchOptions: nil
    )
  }

  /// Starts the ATT authorization flow whenever the scene becomes active.
  ///
  /// The Facebook SDK only uses classic sign-in (OAuth2) when the user has
  /// granted App Tracking Transparency permission, so the sample app must ask
  /// for it. Without that permission Facebook falls back to Limited Login
  /// instead of classic sign-in. The matching usage description is declared in
  /// Info.plist (`NSUserTrackingUsageDescription`).
  ///
  /// - Parameter scene: Application scene entering the active state.
  func sceneDidBecomeActive(_ scene: UIScene) {
    requestTrackingAuthorizationIfNeeded()
  }

  /// Cancels a pending ATT request so it is never issued while the app is inactive.
  ///
  /// - Parameter scene: Application scene leaving the active state.
  func sceneWillResignActive(_ scene: UIScene) {
    trackingAuthorizationTask?.cancel()
    trackingAuthorizationTask = nil
  }

  /// Requests ATT once the notification permission prompt has been answered.
  ///
  /// iOS suppresses the ATT prompt while another permission request is
  /// outstanding, so the request is skipped while notification authorization
  /// is undetermined. Answering that prompt deactivates and reactivates the
  /// scene, which re-enters this method. iOS also silently drops an ATT request
  /// issued in the same run-loop pass as activation, so the request waits briefly
  /// and is abandoned if the scene resigns active in the meantime.
  private func requestTrackingAuthorizationIfNeeded() {
    guard
      trackingAuthorizationTask == nil,
      ATTrackingManager.trackingAuthorizationStatus == .notDetermined
    else { return }
    trackingAuthorizationTask = Task { @MainActor [weak self] in
      defer { self?.trackingAuthorizationTask = nil }
      let settings = await UNUserNotificationCenter.current().notificationSettings()
      guard settings.authorizationStatus != .notDetermined else { return }
      try? await Task.sleep(for: .seconds(1))
      guard
        !Task.isCancelled,
        UIApplication.shared.applicationState == .active
      else { return }
      await ATTrackingManager.requestTrackingAuthorization()
    }
  }

  func scene(_ scene: UIScene, openURLContexts URLContexts: Set<UIOpenURLContext>) {
    for urlContext in URLContexts {
      let opts = urlContext.options
      var options: [UIApplication.OpenURLOptionsKey: Any] = [:]
      if let sourceApplication = opts.sourceApplication {
        options[.sourceApplication] = sourceApplication
      }
      if let annotation = opts.annotation {
        options[.annotation] = annotation
      }
      _ = AppDelegate.handleOpenURL(url: urlContext.url, options: options)
    }
  }
}
