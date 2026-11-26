package com.example.domain.card

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe idempotency + debounce guard preventing accidental double-submission
 * during card batch generation, MikroTik injection, or export.
 */
class CardSubmissionGuard(
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val inFlight = AtomicBoolean(false)
    private val lastSubmittedAtMs = AtomicLong(0L)

    /**
     * Attempts to acquire an exclusive execution lock.
     * Returns `false` if another submission is already in flight OR if called within [debounceMs]
     * of the previous accepted submission.
     */
    fun tryAcquire(): Boolean {
        val now = clock()
        val previous = lastSubmittedAtMs.get()
        if (previous > 0L && (now - previous) in 0 until debounceMs) {
            return false
        }
        if (!inFlight.compareAndSet(false, true)) {
            return false
        }
        lastSubmittedAtMs.set(now)
        return true
    }

    /**
     * Releases the in-flight execution lock while preserving the short debounce timestamp
     * so rapid follow-up taps cannot re-trigger immediately.
     */
    fun release() {
        inFlight.set(false)
    }

    /**
     * Explicitly resets both the in-flight lock and debounce timer when the user starts a fresh batch.
     */
    fun resetForNewBatch() {
        inFlight.set(false)
        lastSubmittedAtMs.set(0L)
    }

    fun isInFlight(): Boolean = inFlight.get()

    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 800L
    }
}
