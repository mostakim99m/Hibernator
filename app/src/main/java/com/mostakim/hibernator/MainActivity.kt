package com.mostakim.hibernator

import android.app.Application
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val source = Apps(app)
    private var loading: Job? = null

    var apps by mutableStateOf(source.lastSeen())
        private set
    var mode by mutableStateOf(prefs.mode)
        private set
    var ready by mutableStateOf(Hibernator.ready(app, prefs.mode))
        private set
    var usageAccess by mutableStateOf(source.hasUsageAccess())
        private set
    var list by mutableStateOf(prefs.list)
        private set
    var never by mutableStateOf(prefs.never)
        private set
    var always by mutableStateOf(prefs.always)
        private set
    var auto by mutableStateOf(prefs.auto)
        private set
    var pauseOnCharge by mutableStateOf(prefs.pauseOnCharge)
        private set
    var folded by mutableStateOf(prefs.folded)
        private set
    var showSystem by mutableStateOf(prefs.showSystem)
        private set
    var overlay by mutableStateOf(prefs.overlay)
        private set
    var addNew by mutableStateOf(prefs.addNew)
        private set
    var skipPlaying by mutableStateOf(prefs.skipPlaying)
        private set
    var skipPaused by mutableStateOf(prefs.skipPaused)
        private set
    var skipIdle by mutableStateOf(prefs.skipIdle)
        private set
    var sortByLastUsed by mutableStateOf(prefs.sortByLastUsed)
        private set

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }
    private val binderListener = Shizuku.OnBinderReceivedListener { refresh() }

    init {
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListener(binderListener)
    }

    override fun onCleared() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderListener)
    }

    fun refresh() {
        loading?.cancel()
        loading = viewModelScope.launch {
            ready = if (mode == Mode.ROOT) RootShell.available() else Hibernator.ready(getApplication(), mode)
            usageAccess = source.hasUsageAccess()
            apps = source.load(mode)
            list = prefs.list // Loading may have added new apps.
        }
    }

    fun toggle(pkg: String) {
        // Adding an app to the list takes it off the never list.
        if (pkg in never) {
            never = never - pkg
            prefs.never = never
        }
        updateList(if (pkg in list) list - pkg else list + pkg)
    }

    /** Many at once. Apps on the never list stay there. */
    fun setListed(packages: List<String>, on: Boolean) =
        updateList(if (on) list + (packages - never) else list - packages.toSet())

    private fun updateList(value: Set<String>) {
        list = value
        prefs.list = value
    }

    fun toggleAlways(pkg: String) {
        always = if (pkg in always) always - pkg else always + pkg
        prefs.always = always
    }

    fun toggleNever(pkg: String) {
        never = if (pkg in never) never - pkg else never + pkg
        prefs.never = never
        if (pkg in never) updateList(list - pkg)
    }

    fun chooseMode(value: Mode) {
        mode = value
        prefs.mode = value
        if (value == Mode.SHIZUKU && ShizukuShell.running() && !ShizukuShell.ready()) requestShizuku()
        AutoHibernateService.sync(getApplication())
        refresh()
    }

    fun requestShizuku() {
        try {
            Shizuku.requestPermission(1)
        } catch (e: Exception) {
            // Shizuku stopped in between; the setup card stays on screen.
        }
    }

    fun chooseAuto(on: Boolean) {
        auto = on
        prefs.auto = on
        AutoHibernateService.sync(getApplication())
    }

    fun choosePause(on: Boolean) {
        pauseOnCharge = on
        prefs.pauseOnCharge = on
    }

    fun toggleFold(group: String) {
        folded = if (group in folded) folded - group else folded + group
        prefs.folded = folded
    }

    fun chooseShowSystem(on: Boolean) {
        showSystem = on
        prefs.showSystem = on
        refresh()
    }

    fun chooseOverlay(on: Boolean) {
        overlay = on
        prefs.overlay = on
    }

    fun chooseAddNew(on: Boolean) {
        addNew = on
        prefs.addNew = on
    }

    fun chooseSkipPlaying(on: Boolean) {
        skipPlaying = on
        prefs.skipPlaying = on
    }

    fun chooseSkipPaused(on: Boolean) {
        skipPaused = on
        prefs.skipPaused = on
    }

    fun chooseSkipIdle(on: Boolean) {
        skipIdle = on
        prefs.skipIdle = on
    }

    fun toggleSort() {
        sortByLastUsed = !sortByLastUsed
        prefs.sortByLastUsed = sortByLastUsed
    }

    /** The whole list, or one app. */
    fun hibernate(only: String? = null) {
        Hibernator.start(getApplication(), backToApp = true, only = only)
    }
}

class MainActivity : AppCompatActivity() {
    private var model: MainViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // English only, so numbers and times match the words on a phone set to another language.
        if (AppCompatDelegate.getApplicationLocales().toLanguageTags() != "en") {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"))
        }
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(transparent), SystemBarStyle.dark(transparent))
        setContent {
            val vm: MainViewModel = viewModel()
            model = vm
            var screen by rememberSaveable { mutableStateOf("home") }
            val progress by Hibernator.progress.collectAsStateWithLifecycle()
            val outcome by Hibernator.outcome.collectAsStateWithLifecycle()

            LaunchedEffect(outcome) {
                outcome?.let {
                    val text = Hibernator.describe(this@MainActivity, it)
                    Toast.makeText(this@MainActivity, text, Toast.LENGTH_LONG).show()
                    Hibernator.clearOutcome()
                }
                vm.refresh()
            }

            BackHandler(enabled = screen != "home") { screen = if (screen == "never") "settings" else "home" }

            HibernatorTheme {
                when (screen) {
                    "settings" -> SettingsScreen(vm, onBack = { screen = "home" }, onNever = { screen = "never" })
                    "add" -> AddScreen(vm, onBack = { screen = "home" })
                    "never" -> NeverScreen(vm, onBack = { screen = "settings" })
                    else -> HomeScreen(vm, progress, onSettings = { screen = "settings" }, onAdd = { screen = "add" })
                }
                FirstRunAbout()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model?.refresh()
    }
}
