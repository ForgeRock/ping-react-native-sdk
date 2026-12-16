/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import XCTest

final class BindingMigrationUITests: BaseTestCase {
    // Offline CI uses legacy-format fixtures and local cryptographic verification only.
    // Genuine registrations, protected keys, and access groups require the live device check below.
    func testMigrationWithoutLegacyDataIsNotNeeded() throws {
        launchOfflineMigrationScenario()
        XCTAssertTrue(waitForText("migration-seed-state", where: { $0 == "not-seeded" }))

        waitForElementWithTestID("migration-run-btn").tapWhenReady()
        let result = try waitForMigrationResult(ofType: "not-needed")
        XCTAssertEqual(result.count, 1)
    }

    func testSeededLegacyKeyMigratesSignsAndIsIdempotentAfterRestart() throws {
        launchOfflineMigrationScenario()
        XCTAssertTrue(waitForText("migration-seed-state", where: { $0 == "not-seeded" }))

        waitForElementWithTestID("migration-seed-btn").tapWhenReady()
        XCTAssertTrue(
            waitForText("migration-seed-state", where: { $0 == "seeded" }),
            "Seeding failed: \(scenarioError())"
        )

        waitForElementWithTestID("migration-run-btn").tapWhenReady()
        _ = try waitForMigrationResult(ofType: "migrated")

        waitForElementWithTestID("migration-keys-btn").tapWhenReady()
        XCTAssertTrue(waitForText("migration-keys-count", where: { (Int($0) ?? 0) >= 1 }))
        let selectedKey = try waitForJSONObject("migration-selected-key", where: {
            $0["userId"] as? String == "migration-e2e-user"
        })
        XCTAssertEqual(selectedKey["username"] as? String, "Migration E2E User")
        XCTAssertEqual(selectedKey["authenticationType"] as? String, "NONE")

        waitForElementWithTestID("migration-sign-btn").tapWhenReady()
        let signingResult = try waitForJSONObject("migration-sign-result", where: {
            $0["verified"] as? Bool == true
        })
        XCTAssertEqual(signingResult["verified"] as? Bool, true)
        XCTAssertEqual(signingResult["algorithm"] as? String, "ES256 (ECDSA/X9.62-SHA256)")

        // Restart without uninstalling so keychain material is retained and the
        // in-memory native migration attempt is reset.
        app.terminate()
        launchOfflineMigrationScenario()
        waitForElementWithTestID("migration-run-btn").tapWhenReady()
        _ = try waitForMigrationResult(ofType: "not-needed")

        waitForElementWithTestID("migration-keys-btn").tapWhenReady()
        XCTAssertTrue(waitForText("migration-keys-count", where: { (Int($0) ?? 0) >= 1 }))
        _ = try waitForJSONObject("migration-selected-key", where: {
            $0["userId"] as? String == "migration-e2e-user"
        })
    }

    func testMigratedLegacyKeySignsNativelyAndOnServer() throws {
        guard let suppliedUsername = ProcessInfo.processInfo.environment["MIGRATION_LIVE_USERNAME"] else {
            throw XCTSkip("A preserved legacy binding username is required for this check")
        }
        let username = suppliedUsername.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !username.isEmpty else {
            throw XCTSkip("A preserved legacy binding username is required for this check")
        }

        let processEnvironment = ProcessInfo.processInfo.environment
        let accessGroup = processEnvironment["MIGRATION_ACCESS_GROUP"] ?? ""
        let authenticationType = processEnvironment["MIGRATION_AUTHENTICATION_TYPE"] ?? "NONE"
        guard ["NONE", "BIOMETRIC_ONLY", "APPLICATION_PIN"].contains(authenticationType) else {
            XCTFail("Unsupported migration test authenticator: \(authenticationType)")
            return
        }
        if authenticationType == "APPLICATION_PIN" {
            guard processEnvironment["MIGRATION_APP_PIN"]?.isEmpty == false else {
                throw XCTSkip("A locally supplied App PIN is required for this check")
            }
        }
        let extras: [String: String] = [
            "PING_MIGRATION_USERNAME": username,
            "PING_MIGRATION_ACCESS_GROUP": accessGroup,
            "PING_MIGRATION_AUTHENTICATION_TYPE": authenticationType,
            "PING_MIGRATION_JOURNEY": processEnvironment["MIGRATION_JOURNEY"] ??
                (authenticationType == "NONE" ? "device-verifier" : "rn-device-verifier"),
        ]
        launchApp(scenario: "binding-migration", extras: extras)
        dismissNotificationPrompt()
        assertAppReady()
        XCTAssertEqual(textContentOfElement(withTestID: "migration-seed-state"), "not-seeded")

        waitForElementWithTestID("migration-run-btn").tapWhenReady()
        XCTAssertTrue(waitForElementWithTestID("migration-result").waitForExistence(timeout: netTimeout))
        let migrationResult = textContentOfElement(withTestID: "migration-result")
        XCTAssertTrue(
            migrationResult.contains("\"type\":\"migrated\"") ||
                migrationResult.contains("\"type\":\"not-needed\""),
            "Unexpected migration result: \(migrationResult)"
        )

        waitForElementWithTestID("migration-keys-btn").tapWhenReady()
        XCTAssertGreaterThanOrEqual(
            Int(textContentOfElement(withTestID: "migration-keys-count")) ?? 0,
            accessGroup.isEmpty ? 1 : 2
        )

        let selectedKey = try XCTUnwrap(
            (try JSONSerialization.jsonObject(with: Data(textContentOfElement(withTestID: "migration-selected-key").utf8)) as? [String: Any]),
            "The migration test must expose the matching key for inspection"
        )
        XCTAssertEqual(selectedKey["username"] as? String, username)
        XCTAssertEqual(selectedKey["authenticationType"] as? String, authenticationType)

        // App PIN uses LAContext applicationPassword credentials supplied by the
        // SDK, so its server signing check also exercises decryption and signing.
        if authenticationType == "NONE" {
            waitForElementWithTestID("migration-sign-btn").tapWhenReady()
            waitForElementWithTestID("migration-sign-result", timeout: 60)
            let signingJSON = try XCTUnwrap(
                JSONSerialization.jsonObject(with: Data(textContentOfElement(withTestID: "migration-sign-result").utf8)) as? [String: Any]
            )
            XCTAssertEqual(signingJSON["verified"] as? Bool, true)
        }

        waitForElementWithTestID("migration-live-sign-btn").tapWhenReady()
        selectMigratedKeyIfNeeded(
            username: username,
            userId: selectedKey["userId"] as? String ?? ""
        )
        if authenticationType == "APPLICATION_PIN" {
            submitAppPin()
        }
        waitForLiveSignCompletion(timeout: 90)
        XCTAssertEqual(textContentOfElement(withTestID: "migration-live-sign-result"), "Success")
        XCTAssertEqual(textContentOfElement(withTestID: "migration-live-sign-error"), "")
    }

    private func launchOfflineMigrationScenario() {
        launchApp(scenario: "binding-migration")
        dismissNotificationPrompt()
        assertAppReady()
    }

    private func waitForMigrationResult(ofType type: String) throws -> [String: Any] {
        try waitForJSONObject("migration-result", where: { $0["type"] as? String == type })
    }

    private func waitForJSONObject(
        _ testID: String,
        timeout: TimeInterval = 30,
        where predicate: ([String: Any]) -> Bool
    ) throws -> [String: Any] {
        var lastText = ""
        guard waitForText(testID, timeout: timeout, where: {
            lastText = $0
            if let data = $0.data(using: .utf8),
               let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               predicate(object) {
                return true
            }
            return false
        }) else {
            XCTFail("Timed out waiting for \(testID). Last content: \(lastText). Scenario error: \(scenarioError())")
            return [:]
        }
        return try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(lastText.utf8)) as? [String: Any]
        )
    }

    private func waitForText(
        _ testID: String,
        timeout: TimeInterval = 30,
        where predicate: (String) -> Bool
    ) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        repeat {
            let element = elementWithTestID(testID)
            if element.exists {
                let text = element.label.isEmpty ? (element.value as? String ?? "") : element.label
                if predicate(text) { return true }
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.25))
        } while Date() < deadline
        return false
    }

    private func scenarioError() -> String {
        let element = elementWithTestID("migration-error")
        guard element.exists else { return "" }
        return element.label.isEmpty ? (element.value as? String ?? "") : element.label
    }

    private func selectMigratedKeyIfNeeded(username: String, userId: String) {
        let usernameButton = app.sheets.buttons[username]
        if usernameButton.waitForExistence(timeout: 3) {
            usernameButton.tap()
            return
        }
        let userIdButton = app.sheets.buttons["User: \(userId)"]
        if userIdButton.waitForExistence(timeout: 3) {
            userIdButton.tap()
        }
    }

    private func waitForLiveSignCompletion(timeout: TimeInterval) {
        let deadline = Date().addingTimeInterval(timeout)
        repeat {
            let result = textContentOfElement(withTestID: "migration-live-sign-result")
            let error = textContentOfElement(withTestID: "migration-live-sign-error")
            if result != "not-run" || !error.isEmpty {
                return
            }
            // Text element existence does not mean native authentication and the
            // subsequent server verification have completed.
            RunLoop.current.run(until: Date().addingTimeInterval(0.25))
        } while Date() < deadline
    }

    private func submitAppPin() {
        let pinField = app.secureTextFields.firstMatch
        XCTAssertTrue(pinField.waitForExistence(timeout: netTimeout), "Expected the native secure App PIN field")
        pinField.tap()
        pinField.typeText(ProcessInfo.processInfo.environment["MIGRATION_APP_PIN"] ?? "")
        let submitButton = app.buttons["Ok"]
        XCTAssertTrue(submitButton.waitForExistence(timeout: 5), "Expected the native App PIN submit button")
        submitButton.tap()
    }

    private func dismissNotificationPrompt() {
        for candidate in [app, XCUIApplication(bundleIdentifier: "com.apple.springboard")] {
            guard let application = candidate else { continue }
            let denyButton = application.alerts.buttons["Don't Allow"]
            if denyButton.waitForExistence(timeout: 2) {
                denyButton.tap()
                return
            }
        }
    }
}
