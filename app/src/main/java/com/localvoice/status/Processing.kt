package com.localvoice.status

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*

/**
 * User pause/resume of processing (Whisper + Gemma) per recording. Recording audio itself never pauses;
 * work waits at the next safe point (between 30 s chunks / between Gemma steps) and then continues.
 */
object Processing {
    private val _paused = MutableStateFlow<Set<Long>>(emptySet())
    val paused: StateFlow<Set<Long>> = _paused

    fun isPaused(clipId: Long) = clipId in _paused.value
    fun toggle(clipId: Long) = _paused.update { if (clipId in it) it - clipId else it + clipId }
    fun resume(clipId: Long) = _paused.update { it - clipId }

    /** Blocking wait for threads outside coroutines (file import, Gemma). [onPaused] runs once when the wait starts. */
    fun awaitBlocking(clipId: Long?, onPaused: () -> Unit = {}) {
        if (clipId == null || !isPaused(clipId)) return
        onPaused()
        while (isPaused(clipId)) Thread.sleep(250)
    }

    suspend fun await(clipId: Long, onPaused: () -> Unit = {}) {
        if (!isPaused(clipId)) return
        onPaused()
        while (isPaused(clipId)) delay(250)
    }
}
