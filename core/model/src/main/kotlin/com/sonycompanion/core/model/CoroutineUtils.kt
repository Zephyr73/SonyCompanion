package com.sonycompanion.core.model

import kotlin.coroutines.cancellation.CancellationException

/**
 * Executes [block] catching non-cancellation exceptions into [Result], while always
 * rethrowing [CancellationException] to preserve structured coroutine cancellation.
 */
inline fun <R> runCatchingCancellable(block: () -> R): Result<R> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }
}
