package com.mostakim.hibernator

import androidx.compose.ui.text.style.TextAlign
import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Ground = Color(0xFF101A16)
private val Raised = Color(0xFF1B2822)
private val Line = Color(0xFF2B3A33)
private val Ink = Color(0xFFEEF5EF)
private val Muted = Color(0xFFA3B5A9)
private val Mint = Color(0xFFA9E5B4)

@Composable
fun HibernatorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Mint, onPrimary = Ground, background = Ground, onBackground = Ink,
            surface = Ground, onSurface = Ink, onSurfaceVariant = Muted, outline = Muted,
            surfaceContainerHighest = Raised,
        ),
    ) { Surface(Modifier.fillMaxSize(), color = Ground, contentColor = Ink, content = content) }
}

// ---------- Home ----------

@Composable
fun HomeScreen(vm: MainViewModel, progress: Progress?, onSettings: () -> Unit, onAdd: () -> Unit) {
    var chosen by remember { mutableStateOf<AppItem?>(null) }
    val apps = vm.apps
    val listed = remember(apps, vm.list, vm.never, vm.sortByLastUsed) {
        apps.orEmpty().filter { it.pkg in vm.list && it.pkg !in vm.never && it.blocked == null }.let { list ->
            if (vm.sortByLastUsed) list.sortedByDescending { it.lastUsed } else list.sortedBy { it.label.lowercase() }
        }
    }
    val awake = listed.filter { it.state == AppState.AWAKE }
    val maybe = listed.filter { it.state == AppState.MAYBE }
    val idle = listed.filter { it.state == AppState.IDLE }
    val asleep = listed.filter { it.state == AppState.ASLEEP }
    val count = (awake + maybe + idle).count { !vm.skipIdle || it.pkg in vm.always || (it.state != AppState.IDLE && it.why != Why.CACHED) }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    (awake.size + maybe.size).let { pluralStringResource(R.plurals.awake_n, it, it) },
                    fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    stringResource(if (vm.guessing) R.string.awake_estimate else R.string.awake_sub),
                    fontSize = 14.sp, lineHeight = 20.sp, color = Muted,
                )
            }
            IconAction(R.drawable.ic_add, R.string.add_title, onAdd)
            IconAction(R.drawable.ic_settings, R.string.settings, onSettings)
        }

        if (apps == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
                if (!vm.ready) item(key = "setup") { SetupCard(vm) }
                else if (vm.needsUsage) item(key = "usage") { UsageCard() }
                if (listed.isEmpty()) item(key = "empty") {
                    Column(Modifier.padding(vertical = 32.dp), Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(R.string.list_empty), fontSize = 16.sp, lineHeight = 24.sp)
                        Button(onAdd) { Text(stringResource(R.string.add_title), fontWeight = FontWeight.Bold) }
                    }
                } else item(key = "sort") {
                    TextButton({ vm.toggleSort() }, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(if (vm.sortByLastUsed) R.string.sort_used else R.string.sort_name))
                    }
                }
                if (awake.isNotEmpty()) {
                    item(key = "awake") { SectionTitle(stringResource(R.string.awake_title, awake.size)) }
                    items(awake, key = { it.pkg }) { AppRow(it) { chosen = it } }
                }
                if (maybe.isNotEmpty()) {
                    item(key = "maybe") { SectionTitle(stringResource(R.string.maybe_title, maybe.size)) }
                    items(maybe, key = { it.pkg }) { AppRow(it) { chosen = it } }
                }
                if (idle.isNotEmpty()) {
                    item(key = "idle") { SectionTitle(stringResource(vm.idleTitle, idle.size)) }
                    items(idle, key = { it.pkg }) { AppRow(it) { chosen = it } }
                }
                if (asleep.isNotEmpty()) {
                    item(key = "asleep") { SectionTitle(stringResource(R.string.asleep_title, asleep.size)) }
                    items(asleep, key = { it.pkg }) { AsleepRow(it) { chosen = it } }
                }
            }
        }

        HorizontalDivider(color = Line)
        val text = when {
            progress != null && progress.total == 0 -> stringResource(R.string.checking)
            progress != null -> stringResource(R.string.working, progress.done, progress.total)
            count > 0 -> pluralStringResource(R.plurals.hibernate_n, count, count)
            listed.isEmpty() -> stringResource(R.string.add_first)
            else -> stringResource(R.string.all_asleep)
        }
        Button(
            onClick = { vm.hibernate() },
            enabled = progress == null && count > 0 && vm.ready,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(
                disabledContainerColor = Color(0xFF26342D), disabledContentColor = Color(0xFFB9C8BE),
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp).heightIn(min = 58.dp),
        ) {
            Icon(painterResource(R.drawable.ic_moon), null, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        }
    }

    chosen?.let { app -> AppMenu(vm, app, canStop = progress == null && vm.ready) { chosen = null } }
}

/** Shown once, the first time the app opens: what it is, its version and who made it. */
@Composable
fun FirstRunAbout() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("about", android.content.Context.MODE_PRIVATE) }
    var show by remember { mutableStateOf(!prefs.getBoolean("shown", false)) }
    if (!show) return
    val close = { prefs.edit().putBoolean("shown", true).apply(); show = false }
    val icon = remember {
        context.packageManager.getApplicationIcon(context.packageName).toBitmap(192, 192).asImageBitmap()
    }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    AlertDialog(
        onDismissRequest = close,
        containerColor = Raised,
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.foundation.Image(icon, null, Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)))
                Text(stringResource(R.string.app_name), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Ink, modifier = Modifier.padding(top = 14.dp))
                Text(stringResource(R.string.version, version), fontSize = 14.sp, color = Muted, modifier = Modifier.padding(top = 2.dp))
                Text(
                    stringResource(R.string.about_text), fontSize = 15.sp, color = Ink, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 16.dp),
                )
                Text(stringResource(R.string.developed_by), fontSize = 13.sp, color = Muted, modifier = Modifier.padding(top = 16.dp))
            }
        },
        confirmButton = { TextButton(close) { Text(stringResource(R.string.about_start), fontWeight = FontWeight.Bold) } },
    )
}

/** What can be done with one app on the list. */
@Composable
private fun AppMenu(vm: MainViewModel, app: AppItem, canStop: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Raised,
        title = { Text(app.label, fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                if (app.state != AppState.ASLEEP && canStop) MenuRow(R.string.hibernate_one) { onClose(); vm.hibernate(app.pkg) }
                MenuRow(R.string.open_app) { onClose(); context.launch(app.pkg) }
                MenuRow(if (app.pkg in vm.always) R.string.use_skip else R.string.ignore_skip) { onClose(); vm.toggleAlways(app.pkg) }
                MenuRow(R.string.remove_from_list) { onClose(); vm.toggle(app.pkg) }
                MenuRow(R.string.move_to_never) { onClose(); vm.toggleNever(app.pkg) }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun MenuRow(text: Int, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick), Alignment.CenterStart) {
        Text(stringResource(text), fontSize = 16.sp, color = Ink)
    }
}

// ---------- Add apps ----------

@Composable
fun AddScreen(vm: MainViewModel, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    // Unticked apps come first in each group. Uses the ticks from when the page opened,
    // so a row does not jump away from under the finger when it is ticked.
    val tickedBefore = remember { vm.list }
    val found = remember(vm.apps, query) {
        vm.apps.orEmpty().filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }
            .sortedWith(compareBy({ it.pkg in tickedBefore }, { it.label.lowercase() }))
    }
    // A search looks inside folded groups too.
    fun isOpen(group: String) = query.isNotBlank() || group !in vm.folded
    // "Add all" covers only the first group; system apps are ticked one by one.
    val apps = found.filter { it.blocked == null && !it.system }
    val system = found.filter { it.blocked == null && it.system }
    val blocked = found.filter { it.blocked != null }
    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        TopBar(R.string.add_title, onBack)
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(stringResource(R.string.search)) },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        Text(
            stringResource(R.string.add_note, vm.list.size),
            Modifier.padding(horizontal = 24.dp, vertical = 10.dp), Muted, 14.sp, lineHeight = 20.sp,
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 24.dp)) {
            if (vm.needsUsage) item(key = "usage") { UsageCard() }
            if (apps.isNotEmpty()) item(key = "all") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(if (query.isBlank()) R.string.all_apps else R.string.found_apps, apps.size),
                        Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    )
                    AddAllButton(vm, apps)
                }
            }
            listOf(
                AppState.AWAKE to R.string.awake_title, AppState.MAYBE to R.string.maybe_title,
                AppState.IDLE to vm.idleTitle, AppState.ASLEEP to R.string.asleep_title,
            ).forEach { (state, title) ->
                val group = apps.filter { it.state == state }
                if (group.isNotEmpty()) {
                    item(key = state.name) { FoldTitle(vm, state.name, stringResource(title, group.size), isOpen(state.name)) { AddAllButton(vm, group) } }
                    if (isOpen(state.name)) items(group, key = { it.pkg }) { app -> TickRow(app, app.pkg in vm.list) { vm.toggle(app.pkg) } }
                }
            }
            if (system.isNotEmpty()) {
                item(key = "system") {
                    FoldTitle(vm, "system", stringResource(R.string.system_title, system.size), isOpen("system"))
                    if (isOpen("system")) Text(stringResource(R.string.system_note), Modifier.padding(bottom = 6.dp), Muted, 13.sp, lineHeight = 18.sp)
                }
                if (isOpen("system")) items(system, key = { it.pkg }) { app -> TickRow(app, app.pkg in vm.list) { vm.toggle(app.pkg) } }
            }
            if (blocked.isNotEmpty()) {
                item(key = "blocked") { FoldTitle(vm, "blocked", stringResource(R.string.blocked_title, blocked.size), isOpen("blocked")) }
                if (isOpen("blocked")) items(blocked, key = { it.pkg }) { BlockedRow(it) }
            }
            if (found.isEmpty()) item(key = "empty") {
                Text(stringResource(R.string.nothing_here), Modifier.padding(vertical = 24.dp), color = Muted)
            }
        }
    }
}

@Composable
private fun SetupCard(vm: MainViewModel) {
    val context = LocalContext.current
    val shizukuRunning = ShizukuShell.running()
    val body = when (vm.mode) {
        Mode.ACCESSIBILITY -> R.string.setup_accessibility
        Mode.SHIZUKU -> if (shizukuRunning) R.string.setup_shizuku_allow else R.string.setup_shizuku_start
        Mode.ROOT -> R.string.setup_root
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(20.dp)).background(Raised).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.setup_title), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(body), fontSize = 15.sp, lineHeight = 22.sp)
        if (vm.mode == Mode.ACCESSIBILITY && Build.VERSION.SDK_INT >= 33) {
            Text(stringResource(R.string.setup_restricted), fontSize = 14.sp, lineHeight = 20.sp, color = Muted)
        }
        Button(onClick = {
            when (vm.mode) {
                Mode.ACCESSIBILITY -> context.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Mode.SHIZUKU -> if (shizukuRunning) vm.requestShizuku() else context.openShizuku()
                Mode.ROOT -> vm.refresh()
            }
        }) {
            Text(
                stringResource(
                    when (vm.mode) {
                        Mode.ACCESSIBILITY -> R.string.open_accessibility
                        Mode.SHIZUKU -> if (shizukuRunning) R.string.allow else R.string.open_shizuku
                        Mode.ROOT -> R.string.try_again
                    }
                )
            )
        }
        if (vm.mode == Mode.ACCESSIBILITY && Build.VERSION.SDK_INT >= 33) {
            TextButton({
                context.open(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                )
            }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.open_app_info)) }
        }
    }
}

private val MainViewModel.needsUsage get() = mode == Mode.ACCESSIBILITY && !usageAccess

/** True when Android did not say what is running, so the groups come from last use. */
private val MainViewModel.guessing get() = apps.orEmpty().any { it.why == Why.UNKNOWN }

private val MainViewModel.idleTitle
    get() = if (guessing) R.string.idle_guess_title else R.string.idle_title

@Composable
private fun UsageCard() {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(20.dp)).background(Raised).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.usage_card), fontSize = 15.sp, lineHeight = 22.sp)
        Button({ context.open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text(stringResource(R.string.usage_open)) }
    }
}

/** Adds every app shown, or takes them off once all are on the list. */
@Composable
private fun AddAllButton(vm: MainViewModel, apps: List<AppItem>) {
    val packages = apps.map { it.pkg }.filter { it !in vm.never }
    if (packages.isEmpty()) return
    val allOn = packages.all { it in vm.list }
    TextButton({ vm.setListed(packages, !allOn) }) {
        Text(stringResource(if (allOn) R.string.remove_all else R.string.add_all), fontWeight = FontWeight.Bold)
    }
}

/** A group's title that folds and unfolds it. */
@Composable
private fun FoldTitle(vm: MainViewModel, group: String, text: String, open: Boolean, action: @Composable () -> Unit = {}) {
    val state = stringResource(if (open) R.string.unfolded else R.string.folded)
    Column {
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = Line)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 52.dp)
                    .clickable(role = Role.Button) { vm.toggleFold(group) }
                    .semantics { stateDescription = state },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_fold), null, Modifier.size(24.dp).rotate(if (open) 0f else -90f), Muted)
                Spacer(Modifier.width(8.dp))
                Text(text, color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            action()
        }
    }
}

@Composable
private fun SectionTitle(text: String, action: @Composable () -> Unit = {}) {
    Column {
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = Line)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text, Modifier.weight(1f).padding(top = 14.dp, bottom = 8.dp),
                color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
            action()
        }
    }
}

@Composable
private fun TickRow(app: AppItem, ticked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .toggleable(ticked, role = Role.Checkbox, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.pkg)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(app.detail(), fontSize = 13.sp, lineHeight = 18.sp, color = Muted)
        }
        Checkbox(ticked, onCheckedChange = null, colors = CheckboxDefaults.colors(checkmarkColor = Ground))
    }
}

/** An app that cannot be added, with the reason. */
@Composable
private fun BlockedRow(app: AppItem) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app.pkg, Modifier.alpha(0.55f))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, fontSize = 16.sp, color = Color(0xFFC5D3CA), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val reason = when (app.blocked) {
                Blocked.SELF -> R.string.blocked_self
                Blocked.SHIZUKU -> R.string.blocked_shizuku
                Blocked.KEYBOARD -> R.string.blocked_keyboard
                Blocked.LAUNCHER -> R.string.blocked_launcher
                Blocked.PHONE -> R.string.blocked_phone
                Blocked.SMS -> R.string.blocked_sms
                Blocked.ADMIN -> R.string.blocked_admin
                Blocked.ACCESSIBILITY -> R.string.blocked_accessibility
                Blocked.ALARM -> R.string.blocked_alarm
                Blocked.DISABLED -> R.string.blocked_disabled
                Blocked.SYSTEM, null -> R.string.blocked_system
            }
            Text(stringResource(reason), fontSize = 13.sp, lineHeight = 18.sp, color = Muted)
        }
    }
}

@Composable
private fun AppRow(app: AppItem, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.pkg)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(app.detail(), fontSize = 13.sp, lineHeight = 18.sp, color = Muted)
        }
    }
}

@Composable
private fun AsleepRow(app: AppItem, onClick: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.pkg, Modifier.alpha(0.55f))
        Spacer(Modifier.width(14.dp))
        Text(app.label, Modifier.weight(1f), Color(0xFFC5D3CA), 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton({ context.launch(app.pkg) }) { Text(stringResource(R.string.wake), fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun AppItem.detail(): String {
    val used = if (lastUsed > 0) stringResource(
        R.string.last_used,
        DateUtils.getRelativeTimeSpanString(lastUsed, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
    ) else null
    return when {
        state == AppState.ASLEEP -> used ?: stringResource(R.string.why_asleep)
        state == AppState.IDLE -> used ?: stringResource(R.string.why_idle)
        why == Why.FOREGROUND_SERVICE -> stringResource(R.string.why_foreground)
        why == Why.SERVICE -> stringResource(R.string.why_service)
        why == Why.CACHED -> stringResource(R.string.why_cached)
        else -> used ?: stringResource(R.string.why_unknown)
    }
}

/** Icons already drawn, so scrolling back does not load them again. */
private val icons = LruCache<String, ImageBitmap>(300)

@Composable
private fun AppIcon(pkg: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(icons[pkg], pkg) {
        value = icons[pkg] ?: withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(pkg).toBitmap(126, 126).asImageBitmap().also { icons.put(pkg, it) }
            } catch (e: Exception) {
                null
            }
        }
    }
    val shape = modifier.size(42.dp).clip(RoundedCornerShape(12.dp))
    val bitmap = icon
    if (bitmap != null) Image(bitmap, null, shape) else Box(shape.background(Raised))
}

@Composable
private fun IconAction(@DrawableRes icon: Int, label: Int, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(48.dp)) { Icon(painterResource(icon), stringResource(label), tint = Ink) }
}

// ---------- Settings ----------

@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit, onNever: () -> Unit) {
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val privileged = vm.mode != Mode.ACCESSIBILITY

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        TopBar(R.string.settings, onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            Heading(R.string.mode_title)
            ModeRow(vm, Mode.ACCESSIBILITY, R.string.mode_accessibility, R.string.mode_accessibility_desc)
            ModeRow(vm, Mode.SHIZUKU, R.string.mode_shizuku, R.string.mode_shizuku_desc)
            ModeRow(vm, Mode.ROOT, R.string.mode_root, R.string.mode_root_desc)

            if (!privileged) {
                SwitchRow(R.string.overlay_title, R.string.overlay_desc, vm.overlay, true, vm::chooseOverlay)
            }

            Heading(R.string.auto_title)
            SwitchRow(R.string.auto_title, if (privileged) R.string.auto_desc else R.string.auto_needs, vm.auto && privileged, privileged) {
                if (it && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                vm.chooseAuto(it)
            }
            SwitchRow(R.string.pause_title, R.string.pause_desc, vm.pauseOnCharge, privileged && vm.auto, vm::choosePause)

            Heading(R.string.list_title)
            SwitchRow(R.string.add_new_title, R.string.add_new_desc, vm.addNew, true, vm::chooseAddNew)
            SwitchRow(R.string.show_system_title, R.string.show_system_desc, vm.showSystem, true, vm::chooseShowSystem)

            Heading(R.string.skip_title)
            SwitchRow(R.string.skip_playing_title, R.string.skip_playing_desc, vm.skipPlaying, true, vm::chooseSkipPlaying)
            SwitchRow(R.string.skip_paused_title, if (privileged) R.string.skip_paused_desc else R.string.skip_paused_guess, vm.skipPaused, true, vm::chooseSkipPaused)
            if (!privileged && (vm.skipPlaying || vm.skipPaused) && !vm.usageAccess) {
                LinkRow(stringResource(R.string.usage_needed_title), stringResource(R.string.usage_needed)) {
                    context.open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
            }
            SwitchRow(
                R.string.skip_idle_title, if (vm.guessing) R.string.skip_idle_needs else R.string.skip_idle_desc,
                vm.skipIdle && !vm.guessing, !vm.guessing, vm::chooseSkipIdle,
            )

            Heading(R.string.more_title)
            LinkRow(stringResource(R.string.never_title), stringResource(R.string.never_desc, vm.never.size), onNever)
            LinkRow(
                stringResource(R.string.usage_title),
                stringResource(if (vm.usageAccess) R.string.usage_on else R.string.usage_off),
            ) { context.open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            LinkRow(stringResource(R.string.shortcut_title), stringResource(R.string.shortcut_desc)) { context.pinShortcut() }

            val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
            Column(
                Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.app_name) + " " + version, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.developed_by), fontSize = 13.sp, color = Muted, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable
fun NeverScreen(vm: MainViewModel, onBack: () -> Unit) {
    val apps = remember(vm.apps) { vm.apps.orEmpty().filter { it.blocked == null }.sortedBy { it.label.lowercase() } }
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        TopBar(R.string.never_title, onBack)
        LazyColumn(contentPadding = PaddingValues(horizontal = 24.dp)) {
            item(key = "note") {
                Text(stringResource(R.string.never_note), Modifier.padding(bottom = 8.dp), Muted, 14.sp, lineHeight = 20.sp)
            }
            items(apps, key = { it.pkg }) { app ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp)
                        .toggleable(app.pkg in vm.never, role = Role.Checkbox) { vm.toggleNever(app.pkg) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(app.pkg)
                    Spacer(Modifier.width(14.dp))
                    Text(app.label, Modifier.weight(1f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Checkbox(app.pkg in vm.never, onCheckedChange = null)
                }
            }
        }
    }
}

@Composable
private fun TopBar(title: Int, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_back, R.string.back, onBack)
        Text(stringResource(title), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun Heading(text: Int) {
    Text(stringResource(text), Modifier.padding(top = 20.dp, bottom = 4.dp), Mint, 14.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun RowText(title: String, body: String?, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 10.dp)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (body != null) Text(body, fontSize = 14.sp, lineHeight = 20.sp, color = Muted)
    }
}

@Composable
private fun ModeRow(vm: MainViewModel, mode: Mode, title: Int, body: Int) =
    ChoiceRow(stringResource(title), stringResource(body), vm.mode == mode) { vm.chooseMode(mode) }

@Composable
private fun ChoiceRow(title: String, body: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, body, Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        RadioButton(selected, onClick = null)
    }
}

@Composable
private fun SwitchRow(title: Int, body: Int, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.6f)
            .toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(stringResource(title), stringResource(body), Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Switch(on, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun LinkRow(title: String, body: String, onClick: () -> Unit) =
    RowText(title, body, Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick))

// ---------- Helpers ----------

private fun Context.say(text: Int) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

private fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (e: Exception) {
        say(R.string.cannot_open)
    }
}

private fun Context.launch(pkg: String) {
    val intent = packageManager.getLaunchIntentForPackage(pkg)
    if (intent != null) open(intent) else say(R.string.cannot_open)
}

private fun Context.openShizuku() {
    val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
    open(launch ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/")))
}

private fun Context.pinShortcut() {
    val info = ShortcutInfoCompat.Builder(this, "hibernate_pinned")
        .setShortLabel(getString(R.string.tile_label))
        .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
        .setIntent(Intent(this, HibernateNowActivity::class.java).setAction(Intent.ACTION_VIEW))
        .build()
    if (!ShortcutManagerCompat.requestPinShortcut(this, info, null)) say(R.string.shortcut_unsupported)
}
