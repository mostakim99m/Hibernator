package com.mostakim.hibernator

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Runs in a separate process started by Shizuku, with the shell user's rights. */
class ShellService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String): String = runProcess(arrayOf("sh", "-c", command)) ?: ""
}

private fun runProcess(command: Array<String>): String? = try {
    val process = ProcessBuilder(*command).redirectErrorStream(true).start()
    process.outputStream.close()
    val output = process.inputStream.bufferedReader().readText()
    if (!process.waitFor(20, TimeUnit.SECONDS)) {
        process.destroy()
        null
    } else if (process.exitValue() == 0) output else null
} catch (e: Exception) {
    null
}

interface Shell {
    /** The command's output, or null if it could not run. */
    suspend fun exec(command: String): String?
}

object RootShell : Shell {
    override suspend fun exec(command: String): String? = withContext(Dispatchers.IO) {
        runProcess(arrayOf("su", "-c", command))
    }

    suspend fun available(): Boolean = exec("id")?.contains("uid=0") == true
}

class ShizukuShell private constructor(private val context: Context) : Shell {
    private var service: IShellService? = null
    private var waiting: CompletableDeferred<IShellService?>? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val connected = if (binder != null && binder.pingBinder()) IShellService.Stub.asInterface(binder) else null
            service = connected
            waiting?.complete(connected)
            waiting = null
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    private suspend fun connect(): IShellService? = withContext(Dispatchers.Main) {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return@withContext it }
        if (!ready()) return@withContext null
        val pending = waiting ?: CompletableDeferred<IShellService?>().also {
            waiting = it
            try {
                val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
                    .daemon(false)
                    .processNameSuffix("shell")
                    .version(1)
                Shizuku.bindUserService(args, connection)
            } catch (e: Exception) {
                waiting = null
                it.complete(null)
            }
        }
        val connected = withTimeoutOrNull(8_000) { pending.await() }
        if (connected == null) waiting = null
        connected
    }

    override suspend fun exec(command: String): String? {
        val shell = connect() ?: return null
        return withContext(Dispatchers.IO) {
            try {
                shell.exec(command)
            } catch (e: Exception) {
                null
            }
        }
    }

    companion object {
        @Volatile
        private var instance: ShizukuShell? = null

        fun get(context: Context): ShizukuShell = instance ?: synchronized(this) {
            instance ?: ShizukuShell(context.applicationContext).also { instance = it }
        }

        fun running(): Boolean = try {
            Shizuku.pingBinder() && !Shizuku.isPreV11()
        } catch (e: Exception) {
            false
        }

        fun ready(): Boolean = running() && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        }
    }
}
