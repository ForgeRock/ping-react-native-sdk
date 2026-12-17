/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

import Foundation

/// Serializes legacy migration operations, including their legacy-data checks.
/// Calls are represented by independent tasks, so the native migration actor's
/// separate attempted-state check and update cannot be used as a mutual-exclusion primitive.
actor LegacyMigrationCoordinator {
  static let shared = LegacyMigrationCoordinator()

  private var running = false
  private var nextWaiterID = 0
  private var waiters: [(id: Int, continuation: CheckedContinuation<Void, Error>)] = []

  /// Runs one migration operation exclusively.
  /// - Parameter operation: Complete legacy-data check and migration operation.
  /// - Returns: True only when the operation actually wrote new key metadata.
  /// - Throws: The migration failure, or cancellation while waiting or migrating.
  func run(_ operation: @Sendable () async throws -> Bool) async throws -> Bool {
    try await acquire()
    do {
      try Task.checkCancellation()
      let result = try await operation()
      release()
      return result
    } catch {
      release()
      throw error
    }
  }

  /// Acquires exclusive access without making cancelled waiters strand later migrations.
  /// - Throws: `CancellationError` when the caller was already cancelled or is cancelled while queued.
  private func acquire() async throws {
    try Task.checkCancellation()
    if !running {
      running = true
      return
    }

    nextWaiterID += 1
    let waiterID = nextWaiterID
    try await withTaskCancellationHandler {
      try await withCheckedThrowingContinuation { continuation in
        waiters.append((waiterID, continuation))
      }
    } onCancel: {
      Task { await self.cancelWaiter(id: waiterID) }
    }
  }

  /// Hands access to exactly one waiter, or marks the queue idle.
  private func release() {
    if waiters.isEmpty {
      running = false
    } else {
      waiters.removeFirst().continuation.resume()
    }
  }

  /// Cancels a queued continuation if its caller has not already received access.
  /// - Parameter id: Identity of the waiter whose caller was cancelled.
  private func cancelWaiter(id: Int) {
    guard let index = waiters.firstIndex(where: { $0.id == id }) else { return }
    waiters.remove(at: index).continuation.resume(throwing: CancellationError())
  }
}
