package com.worklyindia.aivoice

import java.util.concurrent.atomic.AtomicBoolean

/** Thread-safe one-shot signal shared by speech, playback and wake-word workers. */
internal object JarvisInterruptionSignal {
    private val requested = AtomicBoolean(false)

    fun request() {
        requested.set(true)
    }

    fun isRequested(): Boolean = requested.get()

    fun consume(): Boolean = requested.getAndSet(false)

    fun clear() {
        requested.set(false)
    }
}
