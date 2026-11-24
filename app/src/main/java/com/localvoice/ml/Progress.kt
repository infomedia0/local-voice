package com.localvoice.ml

import com.localvoice.status.Activity
import com.localvoice.status.AppStatus
import kotlinx.coroutines.flow.*

enum class StageState { PENDING, RUNNING, DONE, ERROR }

/** fraction == null while running means indeterminate. */
data class Stage(val label: String, val state: StageState = StageState.PENDING, val fraction: Float? = null, val detail: String = "")

data class ProgressUi(val visible: Boolean = false, val title: String = "Progress", val stages: List<Stage> = emptyList()) {
    val hasError get() = stages.any { it.state == StageState.ERROR }
    /** Done when nothing is running and either everything completed or a stage failed. */
    val finished get() = stages.isNotEmpty() && stages.none { it.state == StageState.RUNNING } &&
        (hasError || stages.none { it.state == StageState.PENDING })
}

/** Process-wide progress for the test-file pipeline; shown in a modal by the UI. */
object Progress {
    private val _ui = MutableStateFlow(ProgressUi())
    val ui: StateFlow<ProgressUi> = _ui

    fun start(title: String, vararg labels: String) { _ui.value = ProgressUi(true, title, labels.map { Stage(it) }); mirror() }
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
        u.copy(stages = u.stages.mapIndexed { j, s -> if (j == i) s.copy(state = st, fraction = f, detail = d) else s })
    }.also { mirror() }

    /** Mirror the running stage into the always-visible status bar. */
    private fun mirror() {
        val u = _ui.value
        val cur = u.stages.firstOrNull { it.state == StageState.RUNNING }
        if (u.finished || cur == null) AppStatus.remove("file")
        else AppStatus.put("file", Activity("Test file", "${cur.label.substringAfter(". ")} · ${cur.detail}", cur.fraction, true))
    }
}
