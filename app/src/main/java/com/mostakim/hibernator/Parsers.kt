package com.mostakim.hibernator

/** Reads the text that `ps` and `dumpsys` print. No Android classes, so it is unit tested. */
object Parsers {
    private val packageName = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val serviceRecord = Regex("ServiceRecord\\{\\S+ u\\d+ ([^/\\s]+)/")

    private val playbackState = Regex("^state=PlaybackState \\{state=(?:\\w+\\()?(\\d+)")

    /** Checked before any name is put in a shell command. */
    fun isPackageName(name: String): Boolean = packageName.matches(name)

    /** `ps -A -o NAME`: one process a line, `package` or `package:part`. */
    fun runningPackages(ps: String): Set<String> = ps.lineSequence()
        .map { it.trim().substringBefore(':') }
        .filter(::isPackageName)
        .toSet()

    /** `dumpsys media_session`: package to playback state, for active sessions only. */
    fun mediaStates(dump: String): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        var pkg: String? = null
        var active = false
        dump.lineSequence().map { it.trim() }.forEach { line ->
            if (line.startsWith("package=")) {
                pkg = line.removePrefix("package=").substringBefore(' ')
                active = false
            } else if (line.startsWith("active=")) {
                active = line.startsWith("active=true")
            } else if (active) {
                val state = playbackState.find(line)?.groupValues?.get(1)?.toInt()
                val owner = pkg
                // An app can hold several sessions; a playing one wins.
                if (state != null && owner != null && !isPlaying(result[owner] ?: 0)) result[owner] = state
            }
        }
        return result
    }

    /** Playing, fast forward, rewind, buffering, connecting or skipping. */
    fun isPlaying(state: Int): Boolean = state in 3..6 || state in 8..11

    fun isPaused(state: Int): Boolean = state == 2

    class ServiceEvent(val pkg: String, val service: String, val started: Boolean)

    /** Packages with a foreground service that started and has not stopped, from events in time order. */
    fun openServices(events: List<ServiceEvent>): Set<String> {
        val open = mutableSetOf<Pair<String, String>>()
        events.forEach { if (it.started) open += it.pkg to it.service else open -= it.pkg to it.service }
        return open.map { it.first }.toSet()
    }

    data class Services(val any: Set<String>, val foreground: Set<String>)

    /** `dumpsys activity services`: each record's line, followed by its details. */
    fun services(dump: String): Services {
        val any = mutableSetOf<String>()
        val foreground = mutableSetOf<String>()
        var current: String? = null
        dump.lineSequence().forEach { line ->
            if (line.trimStart().startsWith("* ServiceRecord")) {
                current = serviceRecord.find(line)?.groupValues?.get(1)?.also { any += it }
            } else if ("isForeground=true" in line) {
                current?.let { foreground += it }
            }
        }
        return Services(any, foreground)
    }
}
