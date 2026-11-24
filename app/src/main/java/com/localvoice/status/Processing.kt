package com.localvoice.status

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*

/** Thrown at a safe point when the user cancels processing of a recording (which then deletes it). */
class ProcessingCancelled(val clipId: Long) : RuntimeException("Processing cancelled by user")

/**
 * User control of processing (Whisper + Gemma) per recording:
 *  - pause/resume: work waits at the next safe point (between chunks / Gemma steps); live audio keeps recording;
 *  - cancel (offered while paused): work stops at the next safe point and the recording is deleted by its owner.
 */
object Processing {
    private val _paused = MutableStateFlow<Set<Long>>(emptySet())
    val paused: StateFlow<Set<Long>> = _paused
    private val _cancelled = MutableStateFlow<Set<Long>>(emptySet())
    val cancelled: StateFlow<Set<Long>> = _cancelled

    fun isPaused(clipId: Long) = clipId in _paused.value
    fun isCancelled(clipId: Long?) = clipId != null && clipId in _cancelled.value
    fun toggle(clipId: Long) = _paused.update { if (clipId in it) it - clipId else it + clipId }
    fun resume(clipId: Long) = _paused.update { it - clipId }

    /** Cancel: also un-pauses so any waiting worker wakes up and exits. */
    fun cancel(clipId: Long) { _cancelled.update { it + clipId }; _paused.update { it - clipId } }
    fun clear(clipId: Long) { _cancelled.update { it - clipId }; _paused.update { it - clipId } }

    fun throwIfCancelled(clipId: Long?) { if (clipId != null && isCancelled(clipId)) throw ProcessingCancelled(clipId) }

    /** Blocking wait for threads outside coroutines (file import, Gemma). [onPaused] runs once when the wait starts. */
    fun awaitBlocking(clipId: Long?, onPaused: () -> Unit = {}) {
        throwIfCancelled(clipId)
        if (clipId == null || !isPaused(clipId)) return
        onPaused()
        while (isPaused(clipId)) Thread.sleep(250)
        throwIfCancelled(clipId)
    }

    suspend fun await(clipId: Long, onPaused: () -> Unit = {}) {
        throwIfCancelled(clipId)
        if (!isPaused(clipId)) return
        onPaused()
        while (isPaused(clipId)) delay(250)
        throwIfCancelled(clipId)
    }
}
