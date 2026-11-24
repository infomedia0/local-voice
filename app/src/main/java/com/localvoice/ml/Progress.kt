package com.localvoice.ml

import com.localvoice.status.Activity
import com.localvoice.status.AppStatus
import kotlinx.coroutines.flow.*

enum class StageState { PENDING, RUNNING, DONE, ERROR }

/** fraction == null while running means indeterminate. */
data class Stage(
    val label: String, val state: StageState = StageState.PENDING, val fraction: Float? = null,
    val detail: String = "", val startedMs: Long = 0L,
)

data class ProgressUi(
    val visible: Boolean = false, val title: String = "Progress", val stages: List<Stage> = emptyList(),
    /** Recording row this job writes to, so the list can show its live state. */
    val clipId: Long? = null, val startedMs: Long = 0L,
) {
    val hasError get() = stages.any { it.state == StageState.ERROR }
    /** Done when nothing is running and either everything completed or a stage failed. */
    val finished get() = stages.isNotEmpty() && stages.none { it.state == StageState.RUNNING } &&
        (hasError || stages.none { it.state == StageState.PENDING })
    val running get() = stages.isNotEmpty() && !finished
    val currentIndex get() = stages.indexOfFirst { it.state == StageState.RUNNING }
    /** Whole-job progress: completed stages plus the running stage's fraction. */
    val overall: Float get() = if (stages.isEmpty()) 0f else
        (stages.count { it.state == StageState.DONE } + (stages.firstOrNull { it.state == StageState.RUNNING }?.fraction ?: 0f)) / stages.size
}

/** Process-wide progress for the test-file pipeline; shown in a modal and in the bottom task panel. */
object Progress {
    private val _ui = MutableStateFlow(ProgressUi())
    val ui: StateFlow<ProgressUi> = _ui

    fun start(title: String, vararg labels: String) {
        _ui.value = ProgressUi(true, title, labels.map { Stage(it) }, startedMs = System.currentTimeMillis()); mirror()
    }
    /** Drop the job entirely (e.g. cancelled: its recording was deleted). */
    fun clear() { _ui.value = ProgressUi(); AppStatus.remove("file") }
    fun setClip(id: Long) = _ui.update { it.copy(clipId = id) }
    fun show() { _ui.update { it.copy(visible = true) } }
    fun dismiss() { _ui.update { it.copy(visible = false) } }

    fun running(i: Int, fraction: Float? = null, detail: String = "") = set(i, StageState.RUNNING, fraction, detail)
    fun done(i: Int, detail: String = "") = set(i, StageState.DONE, 1f, detail)
    fun skipped(i: Int, detail: String) = set(i, StageState.DONE, 1f, detail)
    /** Marks the running stage as failed and everything after it stays pending. */
    fun fail(message: String) = _ui.update { u ->
        val idx = u.stages.indexOfFirst { it.state == StageState.RUNNING }.takeIf { it >= 0 }
            ?: u.stages.indexOfFirst { it.state == StageState.PENDING }.coerceAtLeast(0)
        u.copy(stages = u.stages.mapIndexed { j, s -> if (j == idx) s.copy(state = StageState.ERROR, detail = message) else s })
    }.also { mirror() }

    private fun set(i: Int, st: StageState, f: Float?, d: String) = _ui.update { u ->
        u.copy(stages = u.stages.mapIndexed { j, s ->
            if (j != i) s else s.copy(state = st, fraction = f, detail = d,
                startedMs = if (s.startedMs == 0L && st == StageState.RUNNING) System.currentTimeMillis() else s.startedMs)
        })
    }.also { mirror() }

    /** Mirror the job into the always-visible task panel. */
    private fun mirror() {
        val u = _ui.value
        val i = u.currentIndex
        if (u.finished || i < 0) { AppStatus.remove("file"); return }
        val cur = u.stages[i]
        AppStatus.put("file", Activity(
            title = u.title.substringAfter(" · "), task = "Device Media Upload",
            step = cur.label.substringAfter(". "), stepIndex = i + 1, stepCount = u.stages.size,
            detail = cur.detail, progress = cur.fraction, overall = u.overall,
            stepStartedMs = cur.startedMs, jobStartedMs = u.startedMs,
        ))
    }
}
