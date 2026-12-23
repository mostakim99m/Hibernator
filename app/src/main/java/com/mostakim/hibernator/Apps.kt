package com.mostakim.hibernator

import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

enum class Mode { ACCESSIBILITY, SHIZUKU, ROOT }
/** MAYBE: Android does not say, but the app was used lately or nothing is known about it. */
enum class AppState { AWAKE, MAYBE, IDLE, ASLEEP }
enum class Why { FOREGROUND_SERVICE, SERVICE, CACHED, UNKNOWN }

/** Why an app cannot go on the list. */
enum class Blocked { SELF, SHIZUKU, KEYBOARD, LAUNCHER, PHONE, SMS, ADMIN, ACCESSIBILITY, ALARM, SYSTEM, DISABLED }

data class AppItem(
    val pkg: String,
    val label: String,
    val state: AppState,
    val why: Why,
    val lastUsed: Long,
    val system: Boolean = false,
    val blocked: Blocked? = null,
)

class Prefs(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var mode: Mode
        get() = Mode.entries.firstOrNull { it.name == store.getString("mode", null) } ?: Mode.ACCESSIBILITY
        set(value) = store.edit().putString("mode", value.name).apply()

    /** The hibernate list. Only these apps are ever hibernated. Saved as "ticked" since version 1.0. */
    var list: Set<String>
        get() = store.getStringSet("ticked", emptySet())!!.toSet()
        set(value) = store.edit().putStringSet("ticked", value).apply()

    var never: Set<String>
        get() = store.getStringSet("never", emptySet())!!.toSet()
        set(value) = store.edit().putStringSet("never", value).apply()

    var auto: Boolean
        get() = store.getBoolean("auto", false)
        set(value) = store.edit().putBoolean("auto", value).apply()

    /** Apps the skip settings do not apply to. */
    var always: Set<String>
        get() = store.getStringSet("always", emptySet())!!.toSet()
        set(value) = store.edit().putStringSet("always", value).apply()

    /** Installed apps seen last time, to tell which ones are new. Null before the first look. */
    var known: Set<String>?
        get() = store.getStringSet("known", null)?.toSet()
        set(value) = store.edit().putStringSet("known", value).apply()

    var addNew: Boolean
        get() = store.getBoolean("addNew", false)
        set(value) = store.edit().putBoolean("addNew", value).apply()

    /** Groups folded on the Add apps page. */
    var folded: Set<String>
        get() = store.getStringSet("folded", emptySet())!!.toSet()
        set(value) = store.edit().putStringSet("folded", value).apply()

    var showSystem: Boolean
        get() = store.getBoolean("showSystem", false)
        set(value) = store.edit().putBoolean("showSystem", value).apply()

    var overlay: Boolean
        get() = store.getBoolean("overlay", true)
        set(value) = store.edit().putBoolean("overlay", value).apply()

    var skipPlaying: Boolean
        get() = store.getBoolean("skipPlaying", true)
        set(value) = store.edit().putBoolean("skipPlaying", value).apply()

    var skipPaused: Boolean
        get() = store.getBoolean("skipPaused", false)
        set(value) = store.edit().putBoolean("skipPaused", value).apply()

    var skipIdle: Boolean
        get() = store.getBoolean("skipIdle", false)
        set(value) = store.edit().putBoolean("skipIdle", value).apply()

    var pauseOnCharge: Boolean
        get() = store.getBoolean("pauseOnCharge", false)
        set(value) = store.edit().putBoolean("pauseOnCharge", value).apply()

    var sortByLastUsed: Boolean
        get() = store.getBoolean("sortByLastUsed", false)
        set(value) = store.edit().putBoolean("sortByLastUsed", value).apply()
}

/** What a run will stop, and what the skip settings leave alone. */
data class Plan(
    val targets: List<String>,
    val skippedMedia: List<String> = emptyList(),
    val skippedIdle: List<String> = emptyList(),
)

class Apps(context: Context) {
    private val context = context.applicationContext
    private val pm = this.context.packageManager

    fun shell(mode: Mode): Shell? = when (mode) {
        Mode.ACCESSIBILITY -> null
        Mode.SHIZUKU -> ShizukuShell.get(context)
        Mode.ROOT -> RootShell
    }

    /** Apps the user installed, and system apps that can be opened if the user asked for those. */
    suspend fun load(mode: Mode): List<AppItem> = withContext(Dispatchers.IO) {
        val installed = pm.getInstalledApplications(0)
        val prefs = Prefs(context)
        addNewApps(prefs, installed)
        val list = prefs.list
        val launchable = if (prefs.showSystem) launchable() else emptySet()
        val visible = installed.filter { !isSystem(it) || it.packageName in list || it.packageName in launchable }
        val shell = shell(mode)
        val running = running(shell)
        val services = if (running == null) null else
            shell?.exec("dumpsys activity services | grep -E 'ServiceRecord|isForeground=true'")?.let(Parsers::services)
        val used = lastUsed()
        val usageAccess = hasUsageAccess()
        val importance = if (running == null) importances(visible) else emptyMap()
        val open = if (running == null && importance.isEmpty()) foregroundServices() else emptySet()
        val recent = System.currentTimeMillis() - DAY_MS
        val reasons = protectedReasons()
        visible
            .map { info ->
                val stopped = info.flags and ApplicationInfo.FLAG_STOPPED != 0
                val exact = importance[info.packageName]
                val state = when {
                    stopped -> AppState.ASLEEP
                    running != null -> if (info.packageName in running) AppState.AWAKE else AppState.IDLE
                    exact != null -> Importance.state(exact)
                    info.packageName in open -> AppState.AWAKE
                    !usageAccess || (used[info.packageName] ?: 0L) > recent -> AppState.MAYBE
                    else -> AppState.IDLE
                }
                val why = when {
                    exact != null -> Importance.why(exact)
                    info.packageName in open -> Why.FOREGROUND_SERVICE
                    running == null -> Why.UNKNOWN
                    services != null && info.packageName in services.foreground -> Why.FOREGROUND_SERVICE
                    services != null && info.packageName in services.any -> Why.SERVICE
                    else -> Why.CACHED
                }
                AppItem(info.packageName, label(info), state, why, used[info.packageName] ?: 0L,
                    isSystem(info), reasons[info.packageName] ?: if (info.enabled) null else Blocked.DISABLED,
                )
            }
            .also(::remember)
    }

    fun isStopped(pkg: String): Boolean = try {
        pm.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_STOPPED != 0
    } catch (e: PackageManager.NameNotFoundException) {
        true
    }

    private fun label(info: ApplicationInfo): String =
        labels.getOrPut("${info.packageName} ${File(info.sourceDir.orEmpty()).lastModified()}") { info.loadLabel(pm).toString() }

    fun label(pkg: String): String = try {
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun candidates(): List<ApplicationInfo> {
        val list = Prefs(context).list
        return pm.getInstalledApplications(0).filter { !isSystem(it) || it.packageName in list }
    }

    /** What each app is doing, or empty when this phone does not say. */
    private fun importances(all: List<ApplicationInfo> = candidates()): Map<String, Int> {
        if (!hasUsageAccess()) return emptyMap()
        val reader = Importance(context)
        val result = mutableMapOf<String, Int>()
        for (info in all) {
            result[info.packageName] = reader.of(info.uid) ?: return emptyMap()
        }
        return result
    }

    /** Apps with a service or a screen in use, not just kept in memory. Null when unknown. */
    private suspend fun working(shell: Shell?): Set<String>? {
        if (shell != null) {
            return shell.exec("dumpsys activity services | grep -E 'ServiceRecord|isForeground=true'")
                ?.let { Parsers.services(it).any }
        }
        return importances().takeIf { it.isNotEmpty() }?.filterValues { Importance.why(it) != Why.CACHED }?.keys
    }

    private suspend fun running(shell: Shell?): Set<String>? =
        shell?.exec("ps -A -o NAME")?.let(Parsers::runningPackages)?.takeIf { it.isNotEmpty() }

    /** Which apps on the list to stop now, after the skip settings. */
    suspend fun plan(prefs: Prefs): Plan = withContext(Dispatchers.IO) {
        addNewApps(prefs, pm.getInstalledApplications(0))
        val shell = shell(prefs.mode)
        val skip = protectedPackages() + prefs.never
        var targets = prefs.list.filter { it !in skip && Parsers.isPackageName(it) && !isStopped(it) }
        val always = prefs.always
        var idle = emptyList<String>()
        var media = emptyList<String>()
        if (prefs.skipIdle && targets.isNotEmpty()) {
            working(shell)?.let { working ->
                idle = targets.filter { it !in working && it !in always }
                targets = targets - idle.toSet()
            }
        }
        if ((prefs.skipPlaying || prefs.skipPaused) && targets.isNotEmpty()) {
            val states = mediaStates(shell)
            media = targets.filter { pkg ->
                val state = states[pkg] ?: 0
                pkg !in always && ((prefs.skipPlaying && Parsers.isPlaying(state)) || (prefs.skipPaused && Parsers.isPaused(state)))
            }
            targets = targets - media.toSet()
        }
        Plan(targets, media, idle)
    }

    private suspend fun mediaStates(shell: Shell?): Map<String, Int> {
        shell?.exec("dumpsys media_session")?.let { return Parsers.mediaStates(it) }
        return guessMediaStates()
    }

    /**
     * Android names the app that is playing only to notification listeners, which this app avoids being.
     * Playing: sound is on and the app has a foreground service. Paused: a media app
     * whose service still runs, or, where Android does not say what runs, one used in the last hour.
     * Both can include an app too many; that is better than cutting the music.
     */
    private fun guessMediaStates(): Map<String, Int> {
        if (!hasUsageAccess()) return emptyMap()
        val states = mutableMapOf<String, Int>()
        val importance = importances()
        val active = if (importance.isEmpty()) foregroundServices() else
            importance.filterValues { Importance.why(it) == Why.FOREGROUND_SERVICE }.keys
        val hourAgo = System.currentTimeMillis() - 60 * 60 * 1000L
        val recent = usageStats().filterValues { stats ->
            stats.lastTimeUsed > hourAgo ||
                (Build.VERSION.SDK_INT >= 29 && stats.lastTimeForegroundServiceUsed > hourAgo)
        }.keys
        mediaApps().filter { it in active || (importance.isEmpty() && it in recent) }.forEach { states[it] = PAUSED }
        if (context.getSystemService(AudioManager::class.java).isMusicActive) active.forEach { states[it] = PLAYING }
        return states
    }

    /** Apps that declare a media player: a media service, or a receiver for headset buttons. */
    private fun mediaApps(): Set<String> {
        val services = listOf(
            "android.media.browse.MediaBrowserService",
            "androidx.media3.session.MediaLibraryService",
            "androidx.media3.session.MediaSessionService",
        ).flatMap { pm.queryIntentServices(Intent(it), 0) }.map { it.serviceInfo.packageName }
        val receivers = pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0).map { it.activityInfo.packageName }
        return (services + receivers).toSet()
    }

    /** Android no longer tells apps about each install, so compare with what was there last time. */
    @Synchronized
    private fun addNewApps(prefs: Prefs, all: List<ApplicationInfo>) {
        val installed = all
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }.map { it.packageName }.toSet()
        val known = prefs.known
        if (installed == known) return
        if (known != null && prefs.addNew) {
            val fresh = installed - known - protectedPackages() - prefs.never
            if (fresh.isNotEmpty()) prefs.list = prefs.list + fresh
        }
        prefs.known = installed
    }

    fun protectedPackages(): Set<String> = protectedReasons().keys

    /** Apps that would break the phone, or this app, if stopped, each with the reason. */
    private fun protectedReasons(): Map<String, Blocked> {
        val result = mutableMapOf<String, Blocked>()
        fun add(pkg: String?, reason: Blocked) {
            if (!pkg.isNullOrEmpty() && pkg !in result) result[pkg] = reason
        }
        add(context.packageName, Blocked.SELF)
        add("moe.shizuku.privileged.api", Blocked.SHIZUKU)
        context.getSystemService(InputMethodManager::class.java)?.enabledInputMethodList
            ?.forEach { add(it.packageName, Blocked.KEYBOARD) }
        add(handler(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)), Blocked.LAUNCHER)
        add(context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage, Blocked.PHONE)
        add(Telephony.Sms.getDefaultSmsPackage(context), Blocked.SMS)
        context.getSystemService(DevicePolicyManager::class.java)?.activeAdmins?.forEach { add(it.packageName, Blocked.ADMIN) }
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.forEach { if ('/' in it) add(it.substringBefore('/'), Blocked.ACCESSIBILITY) }
        // The page with the Force stop button must stay alive while it is being used.
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        listOf("android", "com.android.settings", "com.android.systemui", "com.google.android.gms", handler(details))
            .forEach { add(it, Blocked.SYSTEM) }
        handler(Intent(AlarmClock.ACTION_SHOW_ALARMS))?.takeIf(::isSystem)?.let { add(it, Blocked.ALARM) }
        return result
    }

    private fun handler(intent: Intent): String? =
        pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

    private fun isSystem(pkg: String): Boolean = try {
        isSystem(pm.getApplicationInfo(pkg, 0))
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun isSystem(info: ApplicationInfo): Boolean = info.flags and ApplicationInfo.FLAG_SYSTEM != 0

    /** Apps with an icon that opens them. */
    private fun launchable(): Set<String> =
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.toSet()

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    /** Foreground services running now, from the usage history. Needs usage access and Android 10. */
    private fun foregroundServices(): Set<String> {
        if (Build.VERSION.SDK_INT < 29 || !hasUsageAccess()) return emptySet()
        val now = System.currentTimeMillis()
        val boot = now - SystemClock.elapsedRealtime()
        val events = context.getSystemService(UsageStatsManager::class.java)
            .queryEvents(maxOf(boot, now - 3 * DAY_MS), now) ?: return emptySet()
        val found = mutableListOf<Parsers.ServiceEvent>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val started = when (event.eventType) {
                UsageEvents.Event.FOREGROUND_SERVICE_START -> true
                UsageEvents.Event.FOREGROUND_SERVICE_STOP -> false
                else -> continue
            }
            found += Parsers.ServiceEvent(event.packageName ?: continue, event.className.orEmpty(), started)
        }
        return Parsers.openServices(found)
    }

    private fun usageStats(): Map<String, UsageStats> {
        if (!hasUsageAccess()) return emptyMap()
        val now = System.currentTimeMillis()
        return context.getSystemService(UsageStatsManager::class.java).queryAndAggregateUsageStats(now - 30 * DAY_MS, now)
    }

    private fun lastUsed(): Map<String, Long> = usageStats().mapValues { it.value.lastTimeUsed }

    // The list from last time is shown at once when the app opens, while the fresh one loads.
    private val seenFile get() = File(context.filesDir, "last_seen.tsv")

    fun lastSeen(): List<AppItem>? = try {
        seenFile.readLines().map { line ->
            val part = line.split('\t')
            AppItem(part[0], part[1], AppState.valueOf(part[2]), Why.valueOf(part[3]), part[4].toLong(),
                part[5].toBoolean(), Blocked.entries.firstOrNull { it.name == part[6] },
            )
        }.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    private fun remember(items: List<AppItem>) {
        try {
            seenFile.writeText(items.joinToString("\n") {
                listOf(it.pkg, it.label.replace(Regex("\\s+"), " "), it.state, it.why, it.lastUsed, it.system, it.blocked).joinToString("\t")
            })
        } catch (e: IOException) {
            // Only means a spinner next time.
        }
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val PAUSED = 2
        const val PLAYING = 3

        /** Names by package and update time: reading one from its APK is the slow part of loading. */
        val labels = ConcurrentHashMap<String, String>()
    }
}
