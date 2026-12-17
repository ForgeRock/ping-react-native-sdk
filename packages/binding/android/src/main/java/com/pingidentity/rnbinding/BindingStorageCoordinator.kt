/*
 * Copyright (c) 2026 Ping Identity Corporation. All rights reserved.
 *
 * This software may be modified and distributed under the terms
 * of the MIT license. See the LICENSE file for details.
 */

package com.pingidentity.rnbinding

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Carries the root binding job through its native user-input callbacks. */
private class BindingInputOwner(val job: Job) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<BindingInputOwner>
}

/**
 * Coordinates bridge-owned binding writes and user-input waits.
 *
 * Custom storage handles can resolve to the same storage as migration, so all
 * bridge-owned binds use this boundary. Independent native SDK callers still need
 * their own coordination. Waiting for Android user input does not unlock a native
 * operation that may have already read binding metadata.
 */
internal object BindingStorageCoordinator {
    private val writeMutex = Mutex()
    private val coordinationLock = ReentrantLock()
    private val waitingWrites = mutableMapOf<Job, CompletableDeferred<Unit>>()
    private var pinCollectionOwner: Job? = null

    /** Conflicting storage mutation while its binding operation awaits a PIN. */
    internal class InputPendingException : IllegalStateException(
        "Binding storage cannot change while the PIN collector is pending. Resolve the PIN before retrying."
    )

    /**
     * Runs a complete native binding operation under the shared write boundary.
     *
     * @param block Native bind operation, including any user-input callbacks.
     * @return The native operation's result.
     * @throws Exception from the native operation or a conflicting bridge operation.
     */
    suspend fun <T> withBindingOperation(block: suspend () -> T): T {
        val owner = checkNotNull(coroutineContext[Job]) {
            "Binding requires a coroutine job to own its write."
        }
        return withWriteLock {
            withContext(BindingInputOwner(owner)) { block() }
        }
    }

    /**
     * Runs one bridge-owned storage mutation without overlapping binding or migration.
     *
     * A caller waiting for this write cannot block a binding that later needs a PIN.
     * Such a caller rejects instead of remaining queued behind its own UI callback.
     *
     * @param block Storage mutation to run exclusively.
     * @return The completed mutation's result.
     * @throws InputPendingException if binding is awaiting a PIN.
     * @throws Exception from the storage mutation.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun <T> withWriteLock(block: suspend () -> T): T {
        val job = checkNotNull(coroutineContext[Job]) {
            "Binding storage writes require a coroutine job."
        }
        val signaled = coordinationLock.withLock {
            coroutineContext.ensureActive()
            if (pinCollectionOwner != null) throw InputPendingException()
            CompletableDeferred<Unit>().also { waitingWrites[job] = it }
        }
        var ownsWriteLock = false
        try {
            select<Unit> {
                writeMutex.onLock { ownsWriteLock = true }
                signaled.onAwait { throw InputPendingException() }
            }
            val mayWrite = coordinationLock.withLock {
                waitingWrites.remove(job)
                pinCollectionOwner == null
            }
            coroutineContext.ensureActive()
            if (!mayWrite) throw InputPendingException()
            return block()
        } finally {
            coordinationLock.withLock { waitingWrites.remove(job) }
            if (ownsWriteLock) writeMutex.unlock()
        }
    }

    /**
     * Marks the protected binding operation as waiting for its PIN collector.
     * Existing waiters are signalled to reject without cancelling their jobs.
     *
     * @return The owning binding job, or null when there is no protected binding context.
     */
    suspend fun beginPinCollection(): Job? {
        val owner = coroutineContext[BindingInputOwner]?.job ?: return null
        coordinationLock.withLock {
            owner.ensureActive()
            pinCollectionOwner = owner
            waitingWrites.values.forEach { it.complete(Unit) }
        }
        return owner
    }

    /**
     * Clears only the PIN wait owned by the supplied binding job.
     * A previous React lifecycle cannot clear a replacement lifecycle's owner.
     *
     * @param owner Binding job returned by [beginPinCollection], or null for an uncoordinated collector.
     */
    fun endPinCollection(owner: Job?) {
        coordinationLock.withLock {
            if (pinCollectionOwner === owner) pinCollectionOwner = null
        }
    }

    /** Clears React-lifecycle coordination without releasing an active native storage write. */
    fun reset() {
        coordinationLock.withLock {
            pinCollectionOwner = null
            waitingWrites.clear()
        }
    }
}
