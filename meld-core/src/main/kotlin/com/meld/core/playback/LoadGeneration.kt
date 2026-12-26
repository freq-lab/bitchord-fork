package com.meld.core.playback

import java.util.concurrent.atomic.AtomicLong

@JvmInline
value class LoadGeneration(val value: Long)

class LoadGenerationCounter(initial: Long = 0L) {
    private val value = AtomicLong(initial)

    fun next(): LoadGeneration = LoadGeneration(value.incrementAndGet())
    fun current(): LoadGeneration = LoadGeneration(value.get())
}
