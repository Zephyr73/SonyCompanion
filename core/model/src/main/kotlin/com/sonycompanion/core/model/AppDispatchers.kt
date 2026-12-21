package com.sonycompanion.core.model

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Injectable coroutine dispatchers shared across modules so production code runs on standard
 * dispatchers while unit tests can supply deterministic test dispatchers.
 */
class AppDispatchers(
    val io: CoroutineDispatcher,
    val default: CoroutineDispatcher,
    private val mainProvider: () -> CoroutineDispatcher,
) {
    constructor(
        io: CoroutineDispatcher,
        default: CoroutineDispatcher,
        main: CoroutineDispatcher,
    ) : this(io = io, default = default, mainProvider = { main })

    /** Resolved lazily so pure JVM callers that only use [io] or [default] do not fail without a Main looper. */
    val main: CoroutineDispatcher
        get() = mainProvider()

    companion object {
        @Suppress("InjectDispatcher")
        fun default(): AppDispatchers = AppDispatchers(
            io = Dispatchers.IO,
            default = Dispatchers.Default,
            mainProvider = { Dispatchers.Main.immediate },
        )
    }
}
