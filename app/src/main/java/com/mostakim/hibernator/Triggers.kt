package com.mostakim.hibernator

import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Hibernates the list and closes at once. */
class HibernateNowActivity : Activity() {
    private val scope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        val app = applicationContext
        if (prefs.list.isEmpty() && !prefs.addNew) {
            openApp()
            return
        }
        // Stays, invisible, until the service is connected: this keeps the new process alive meanwhile.
        scope.launch {
            if (Hibernator.awaitReady(app, prefs.mode)) {
                Hibernator.start(app, backToApp = false) { outcome ->
                    Toast.makeText(app, Hibernator.describe(app, outcome), Toast.LENGTH_SHORT).show()
                }
                finish()
            } else {
                if (prefs.mode == Mode.ACCESSIBILITY && StopAccessibilityService.switchedOn(app)) {
                    Toast.makeText(app, R.string.service_stuck, Toast.LENGTH_LONG).show()
                }
                openApp()
            }
        }
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

class HibernateTileService : TileService() {
    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::open) else open()
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        val intent = Intent(this, HibernateNowActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            startActivityAndCollapse(intent)
        }
    }
}

/** Waits for the screen to stay off for five minutes. Needs Shizuku or root. */
class AutoHibernateService : Service() {
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> alarms().setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + DELAY_MS, alarmIntent()
                )
                Intent.ACTION_SCREEN_ON -> alarms().cancel(alarmIntent())
                ACTION_RUN -> hibernate()
            }
        }
    }

    private fun alarms() = getSystemService(AlarmManager::class.java)

    private fun alarmIntent() = PendingIntent.getBroadcast(
        this, 1, Intent(ACTION_RUN).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE
    )

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(ACTION_RUN)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, 1, notification(), type)
        val prefs = Prefs(this)
        if (!prefs.auto || prefs.mode == Mode.ACCESSIBILITY) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun hibernate() {
        val prefs = Prefs(this)
        if (getSystemService(PowerManager::class.java).isInteractive || !Hibernator.ready(this, prefs.mode)) return
        if (prefs.pauseOnCharge && getSystemService(BatteryManager::class.java).isCharging) return
        // Keeps the CPU on for the few seconds a run takes, one minute at most.
        val wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hibernator:auto")
        wake.acquire(60_000)
        val release: (Outcome) -> Unit = { if (wake.isHeld) wake.release() }
        if (!Hibernator.start(this, backToApp = false, onDone = release)) wake.release()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.auto_title), NotificationManager.IMPORTANCE_MIN)
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(getString(R.string.auto_on))
            .setContentText(getString(R.string.auto_desc))
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        alarms().cancel(alarmIntent())
        unregisterReceiver(receiver)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "auto"
        private const val ACTION_RUN = "com.mostakim.hibernator.RUN"
        private const val DELAY_MS = 5 * 60 * 1000L

        /** Starts or stops the service to match the settings. */
        fun sync(context: Context) {
            val prefs = Prefs(context)
            val intent = Intent(context, AutoHibernateService::class.java)
            if (prefs.auto && prefs.mode != Mode.ACCESSIBILITY) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.stopService(intent)
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = AutoHibernateService.sync(context)
}
