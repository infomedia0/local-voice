package com.localvoice.status

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import com.localvoice.data.ModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File

enum class RecStage { RECORDING, FINALIZING, SUMMARIZING, DONE, FAILED }

/** The live recording session, if any. */
data class Rec(
    val clipId: Long, val name: String, val startMs: Long, val endMs: Long? = null,
    val stage: RecStage = RecStage.RECORDING, val level: Float = 0f, val nextChunkFrac: Float = 0f,
    val chunksSent: Int = 0, val chunksDone: Int = 0, val whisperBusy: Boolean = false,
    val summaryProgress: Float? = null, val message: String = "",
)

/** One task in the bottom panel: what is running, which step, and how far along. */
data class Activity(
    /** What it is working on, e.g. a recording or file name. */
    val title: String,
    val detail: String = "",
    /** Progress of the current step; null = unknown (see [expectedMs]). */
    val progress: Float? = null,
    val busy: Boolean = true,
    val model: String = "",
    /** Kind of task, e.g. "Test file", "Live transcription", "Summary". */
    val task: String = "",
    val step: String = "", val stepIndex: Int = 0, val stepCount: Int = 0,
    /** Whole-task progress when the task has several steps. */
    val overall: Float? = null,
    val stepStartedMs: Long = 0L, val jobStartedMs: Long = 0L,
    /** Expected step duration (e.g. last chunk's time) used to estimate progress when [progress] is null. */
    val expectedMs: Long = 0L,
)

data class Sys(
    val cpuPct: Float = 0f, val cores: Int = 0, val appMemMb: Int = 0, val availMemMb: Int = 0, val totalMemMb: Int = 0,
    val batteryPct: Int = 0, val charging: Boolean = false, val batteryTempC: Float = 0f,
    /** PowerManager thermal status (0 = none … 6 = shutdown). This is what Android throttles on. */
    val thermalStatus: Int = 0,
    /** PowerManager thermal headroom: 0 = cool, 1.0 = severe throttling expected; null if unsupported. */
    val headroom: Float? = null,
    /** Hottest readable CPU thermal zone, if the system lets apps read it. */
    val cpuTempC: Float? = null,
) {
    val thermal: String get() = thermalName(thermalStatus)
    /** 0 cool · 1 warm · 2 hot (throttling) · 3 critical — the worst of status, headroom and temperatures. */
    val heat: Int get() = maxOf(
        when (thermalStatus) { 0 -> 0; 1 -> 1; 2 -> 2; else -> 3 },
        headroom?.let { when { it >= 1f -> 3; it >= 0.85f -> 2; it >= 0.6f -> 1; else -> 0 } } ?: 0,
        when { batteryTempC >= 45f -> 3; batteryTempC >= 41f -> 2; batteryTempC >= 37f -> 1; else -> 0 },
        cpuTempC?.let { when { it >= 85f -> 3; it >= 70f -> 2; it >= 55f -> 1; else -> 0 } } ?: 0,
    )
}

fun thermalName(s: Int) = when (s) {
    PowerManager.THERMAL_STATUS_NONE -> "Normal"; PowerManager.THERMAL_STATUS_LIGHT -> "Light"
    PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"; PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
    PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"; PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
    PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"; else -> "Unknown"
}

data class StatusState(
    val rec: Rec? = null,
    val activities: Map<String, Activity> = emptyMap(),
    val sys: Sys = Sys(),
    val whisperModel: String = "", val gemmaModel: String = "",
    val whisperLoaded: Int = 0, val gemmaBackend: String = "",
)

/** Process-wide live status, written by the service/pipelines and rendered by the bottom status bar. */
object AppStatus {
    private val _s = MutableStateFlow(StatusState())
    val state: StateFlow<StatusState> = _s.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun rec(f: (Rec?) -> Rec?) = _s.update { it.copy(rec = f(it.rec)) }
    fun put(key: String, a: Activity) = _s.update { it.copy(activities = it.activities + (key to a)) }
    fun remove(key: String) = _s.update { it.copy(activities = it.activities - key) }
    fun whisperRef(delta: Int) = _s.update { it.copy(whisperLoaded = (it.whisperLoaded + delta).coerceAtLeast(0)) }
    fun gemmaBackend(b: String) = _s.update { it.copy(gemmaBackend = b) }

    /** Clear the finished session line after a short delay so the user sees the "Saved" state. */
    fun clearRecLater(clipId: Long, delayMs: Long) = scope.launch {
        delay(delayMs); rec { r -> if (r?.clipId == clipId && r.stage in setOf(RecStage.DONE, RecStage.FAILED)) null else r }
    }

    /** Samples CPU / memory / battery / thermal every 2 s while the UI is showing. */
    suspend fun sampleLoop(ctx: Context) = withContext(Dispatchers.Default) {
        val am = ctx.getSystemService(ActivityManager::class.java)
        val pm = ctx.getSystemService(PowerManager::class.java)
        val tck = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L).toDouble()
        val cores = Runtime.getRuntime().availableProcessors()
        var lastTicks = -1L; var lastWall = 0L
        while (isActive) {
            val ticks = cpuTicks()
            val wall = System.nanoTime()
            val cpu = if (lastTicks >= 0 && ticks >= 0)
                (((ticks - lastTicks) / tck) / ((wall - lastWall) / 1e9) / cores * 100).toFloat().coerceIn(0f, 100f) else 0f
            lastTicks = ticks; lastWall = wall
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val dmi = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            val bat = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
            val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
            val sys = Sys(
                cpuPct = cpu, cores = cores, appMemMb = dmi.totalPss / 1024,
                availMemMb = (mi.availMem / 1_048_576).toInt(), totalMemMb = (mi.totalMem / 1_048_576).toInt(),
                batteryPct = level * 100 / scale,
                charging = (bat?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
                batteryTempC = (bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f,
                thermalStatus = pm.currentThermalStatus,
                headroom = if (android.os.Build.VERSION.SDK_INT >= 30)
                    pm.getThermalHeadroom(10).takeIf { !it.isNaN() } else null,
                cpuTempC = cpuTemp(),
            )
            _s.update { it.copy(sys = sys, whisperModel = ModelStore.whisperName(ctx), gemmaModel = ModelStore.gemmaName(ctx)) }
            delay(2000)
        }
    }

    /** utime + stime of this process, from /proc/self/stat (fields 14 and 15). */
    private fun cpuTicks(): Long = runCatching {
        val s = File("/proc/self/stat").readText()
        val f = s.substring(s.lastIndexOf(')') + 2).split(' ')
        f[11].toLong() + f[12].toLong()
    }.getOrDefault(-1L)

    /** Max CPU zone temperature from /sys/class/thermal (readable on some devices only; null otherwise). */
    private fun cpuTemp(): Float? = runCatching {
        File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty().mapNotNull { z ->
            val type = runCatching { File(z, "type").readText().trim().lowercase() }.getOrNull() ?: return@mapNotNull null
            if (!(type.startsWith("cpu") || type.contains("cpuss"))) return@mapNotNull null
            val raw = runCatching { File(z, "temp").readText().trim().toFloat() }.getOrNull() ?: return@mapNotNull null
            (if (raw > 1000) raw / 1000f else raw).takeIf { it in 5f..130f }
        }.maxOrNull()
    }.getOrNull()
}
