package com.mostakim.hibernator

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens each app's info page and presses "Force stop", then the confirm button.
 * It looks at the screen only while a run the user started is going.
 */
class StopAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    /** Says that the screen changed, so a run can look again at once instead of waiting. */
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private val wordsBySource = mutableMapOf<String, Set<String>>()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        changed.trySend(Unit)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    private var stopRequested = false

    /** True when the user pressed Stop before the end. */
    suspend fun stopAll(packages: List<String>, backToApp: Boolean, onProgress: (Int) -> Unit): Boolean {
        val apps = Apps(this)
        val power = getSystemService(PowerManager::class.java)
        var missesInARow = 0
        stopRequested = false
        wordsBySource.clear()
        val overlay = if (Prefs(this).overlay) ProgressOverlay(this, packages.size) { stopRequested = true } else null
        try {
            overlay?.show()
            listen(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            // An app that fails goes to the end of the queue and gets one more try after the others
            // (some apps, Facebook for one, often fail once and stop fine on the next try).
            val queue = ArrayDeque(packages.map { it to false })   // package, already retried
            var done = 0
            while (queue.isNotEmpty()) {
                if (stopRequested || !power.isInteractive || instance !== this) break
                val (pkg, retried) = queue.removeFirst()
                overlay?.working(done, pkg, apps.label(pkg))
                val stopped = apps.isStopped(pkg) || stopOne(pkg, apps)
                missesInARow = if (stopped) 0 else missesInARow + 1
                // The person has moved on, or this phone's page is not understood.
                if (missesInARow >= 3) break
                if (!stopped && !retried) {
                    queue.addLast(pkg to true)
                    continue
                }
                done++
                onProgress(done)
                overlay?.done(done)
            }
            listen(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            if (backToApp) {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            } else {
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
            overlay?.finish(packages.count(apps::isStopped))
        } finally {
            overlay?.remove()
        }
        return stopRequested
    }

    /** Detailed screen events are asked for only during a run, to save battery. */
    private fun listen(events: Int) {
        val info = serviceInfo ?: return
        info.eventTypes = events
        info.notificationTimeout = 0
        serviceInfo = info
    }

    private suspend fun stopOne(pkg: String, apps: Apps): Boolean {
        val label = apps.label(pkg)
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
        )

        // 1. Wait for the app's info page: a system page that shows this app's name. The first page
        // of a run can take several seconds, because Android has to start the Settings app first
        // (and newer Settings pass through a few screens). That wait must not use up the time for
        // the button below, or the first app fails while the others work.
        poll(12_000) {
            val root = rootInActiveWindow ?: return@poll null
            val owner = root.packageName?.toString() ?: return@poll null
            if (isSystemApp(owner) && withText(root, label).isNotEmpty()) true else null
        } ?: return apps.isStopped(pkg)

        // 2. Force stop, only on that page.
        var greySince = 0L
        var grey = false
        val settingsPackage = poll(5_000, giveUp = { grey }) {
            val root = rootInActiveWindow ?: return@poll null
            val owner = root.packageName?.toString() ?: return@poll null
            if (!isSystemApp(owner)) return@poll null
            if (withText(root, label).isEmpty()) return@poll null
            val button = findForceStop(root, owner) ?: return@poll null
            if (!button.isEnabled) {
                // Greyed out for a while: Android will not let this app be stopped.
                val now = SystemClock.elapsedRealtime()
                if (greySince == 0L) greySince = now
                grey = now - greySince > 800
                return@poll null
            }
            if (press(button)) owner else null
        } ?: return apps.isStopped(pkg)

        // 3. The confirm dialog, which must belong to the same page.
        poll(3_000) {
            if (apps.isStopped(pkg)) return@poll true
            val root = rootInActiveWindow ?: return@poll null
            if (root.packageName?.toString() != settingsPackage) return@poll null
            val confirm = root.findAccessibilityNodeInfosByViewId("android:id/button1")?.firstOrNull { it.isEnabled }
                ?: okButton(root)
                ?: return@poll null
            if (press(confirm)) true else null
        }

        // 4. Android marks the app as stopped a moment later.
        return poll(1_500) { if (apps.isStopped(pkg)) true else null } == true
    }

    private suspend fun <T : Any> poll(timeoutMs: Long, giveUp: () -> Boolean = { false }, check: () -> T?): T? {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            check()?.let { return it }
            if (giveUp() || stopRequested) return null
            // Look again as soon as the screen changes, and at least every 50 ms.
            withTimeoutOrNull(50) { changed.receive() }
            delay(10)
        }
        return null
    }

    private fun findForceStop(root: AccessibilityNodeInfo, owner: String): AccessibilityNodeInfo? {
        root.findAccessibilityNodeInfosByViewId("$owner:id/force_stop_button")?.firstOrNull()?.let { return it }
        val words = wordsBySource.getOrPut(owner) { forceStopWords(owner) }
        words.forEach { word ->
            withText(root, word).firstOrNull { node ->
                (node.text ?: node.contentDescription)?.toString()?.trim().equals(word, ignoreCase = true)
            }?.let { return it }
        }
        return null
    }

    /**
     * Nodes whose text or description contains [text]. Android's own search finds nothing on pages
     * built with Jetpack Compose (App info on Pixel and stock Android 14+), so the page is then
     * walked node by node.
     */
    private fun withText(root: AccessibilityNodeInfo, text: String): List<AccessibilityNodeInfo> {
        root.findAccessibilityNodeInfosByText(text)?.takeIf { it.isNotEmpty() }?.let { return it }
        val found = mutableListOf<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < 3000) {
            val node = queue.removeFirst()
            seen++
            val shown = (node.text ?: node.contentDescription)?.toString()
            if (shown != null && shown.contains(text, ignoreCase = true)) found += node
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return found
    }

    /** The confirm button of a dialog without Android's usual button id (Compose dialogs). */
    private fun okButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val ok = android.content.res.Resources.getSystem().getString(android.R.string.ok)
        return withText(root, ok).firstOrNull { node ->
            (node.text ?: node.contentDescription)?.toString()?.trim().equals(ok, ignoreCase = true) && node.isEnabled
        }
    }

    /** The button's words in the phone's own language, read from its Settings app. */
    private fun forceStopWords(owner: String): Set<String> {
        val words = linkedSetOf<String>()
        for (source in linkedSetOf(owner, "com.android.settings")) {
            try {
                val resources = packageManager.getResourcesForApplication(source)
                for (name in listOf("force_stop", "common_force_stop", "app_manager_force_stop", "finish_application")) {
                    val id = resources.getIdentifier(name, "string", source)
                    if (id != 0) words += resources.getString(id).trim()
                }
            } catch (e: Exception) {
                // This Settings app cannot be read; the English words below remain.
            }
        }
        words += "Force stop"
        words += "Force close"
        return words
    }

    private fun press(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        repeat(4) {
            val here = current ?: return false
            if (here.isClickable) return here.isEnabled && here.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            current = here.parent
        }
        return false
    }

    private fun isSystemApp(pkg: String): Boolean = try {
        packageManager.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
    } catch (e: Exception) {
        false
    }

    companion object {
        @Volatile
        var instance: StopAccessibilityService? = null
            private set

        /** The user's switch in Accessibility settings, whether or not the service has connected yet. */
        fun switchedOn(context: Context): Boolean {
            val self = ComponentName(context, StopAccessibilityService::class.java)
            return Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.split(':')?.any { ComponentName.unflattenFromString(it) == self } == true
        }
    }
}
