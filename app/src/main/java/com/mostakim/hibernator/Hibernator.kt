package com.mostakim.hibernator

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class Progress(val done: Int, val total: Int)
data class Outcome(val stopped: Int, val failed: Int, val plan: Plan, val cancelled: Boolean)

/** The one place that stops apps. Lives as long as the process, so closing a screen does not cut a run short. */
object Hibernator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress

    private val _outcome = MutableStateFlow<Outcome?>(null)
    val outcome: StateFlow<Outcome?> = _outcome

    fun clearOutcome() {
        _outcome.value = null
    }

    /** Set when the service is switched on but Android did not connect it in time. */
    private var unresponsive = false

    /** Allowed to stop apps. The accessibility service may still be connecting: see [awaitReady]. */
    fun ready(context: Context, mode: Mode): Boolean = when (mode) {
        Mode.ACCESSIBILITY -> StopAccessibilityService.instance != null ||
            (!unresponsive && StopAccessibilityService.switchedOn(context))
        Mode.SHIZUKU -> ShizukuShell.ready()
        Mode.ROOT -> true
    }

    /**
     * After the app was cleared from recents its process starts anew, and Android connects the
     * accessibility service, or Shizuku, only a moment later. Waits for that.
     */
    suspend fun awaitReady(context: Context, mode: Mode): Boolean {
        fun connected() = when (mode) {
            Mode.ACCESSIBILITY -> StopAccessibilityService.instance != null
            Mode.SHIZUKU -> ShizukuShell.ready()
            Mode.ROOT -> true
        }
        if (!connected() && (mode != Mode.ACCESSIBILITY || StopAccessibilityService.switchedOn(context))) {
            withTimeoutOrNull(if (mode == Mode.ACCESSIBILITY) 6_000 else 2_500) {
                while (!connected()) delay(50)
            }
        }
        return connected().also { if (mode == Mode.ACCESSIBILITY) unresponsive = !it }
    }

    /**
     * Stops the apps on the hibernate list, or just [only]. False when a run is already going.
     * The result goes to [onDone], and to [outcome] when the app's own screen is waiting for it.
     */
    fun start(
        context: Context,
        backToApp: Boolean,
        only: String? = null,
        onDone: (Outcome) -> Unit = {},
    ): Boolean {
        if (_progress.value != null) return false
        val app = context.applicationContext
        val apps = Apps(app)
        val prefs = Prefs(app)
        val shell = apps.shell(prefs.mode)
        _progress.value = Progress(0, 0)
        scope.launch {
            var plan = Plan(emptyList())
            var cancelled = false
            try {
                awaitReady(app, prefs.mode)
                plan = if (only != null) Plan(listOf(only)) else apps.plan(prefs)
                val packages = plan.targets
                if (packages.isNotEmpty()) {
                    _progress.value = Progress(0, packages.size)
                    if (shell != null) stopWithShell(shell, packages) else {
                        cancelled = StopAccessibilityService.instance?.stopAll(packages, backToApp) { done ->
                            _progress.value = Progress(done, packages.size)
                        } ?: false
                    }
                }
            } finally {
                // Ask Android what really stopped, instead of trusting the taps.
                val stopped = plan.targets.count(apps::isStopped)
                val outcome = Outcome(stopped, plan.targets.size - stopped, plan, cancelled)
                if (backToApp) _outcome.value = outcome
                _progress.value = null
                onDone(outcome)
            }
        }
        return true
    }

    /** Several at once: each command spends most of its time starting up. */
    private suspend fun stopWithShell(shell: Shell, packages: List<String>) {
        var done = 0
        packages.filter(Parsers::isPackageName).chunked(6).forEach { group ->
            shell.exec(group.joinToString(" ") { "am force-stop --user current $it &" } + " wait")
            done += group.size
            _progress.value = Progress(done, packages.size)
        }
    }

    /** The outcome in the user's words. */
    fun describe(from: Context, outcome: Outcome): String {
        val context = from.inEnglish()
        val lines = mutableListOf<String>()
        if (outcome.stopped > 0) {
            lines += context.resources.getQuantityString(R.plurals.hibernated_n, outcome.stopped, outcome.stopped)
        }
        if (outcome.failed > 0) lines += context.getString(
            if (outcome.cancelled) R.string.not_done_n else R.string.failed_n, outcome.failed,
        )
        val apps = Apps(from)
        fun names(packages: List<String>): String {
            val shown = packages.take(3).joinToString(", ") { apps.label(it) }
            return if (packages.size > 3) "$shown +${packages.size - 3}" else shown
        }
        outcome.plan.skippedMedia.takeIf { it.isNotEmpty() }
            ?.let { lines += context.getString(R.string.skipped_media, names(it)) }
        outcome.plan.skippedIdle.takeIf { it.isNotEmpty() }
            ?.let { lines += context.getString(R.string.skipped_idle, names(it)) }
        return if (lines.isEmpty()) context.getString(R.string.all_asleep) else lines.joinToString("\n")
    }
}
