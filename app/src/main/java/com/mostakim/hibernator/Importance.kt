package com.mostakim.hibernator

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method

/**
 * What an app is doing right now, from ActivityManager.getUidImportance. Android checks usage access
 * for it, but leaves it out of the public SDK, so it is called by name and may be missing on some phones.
 */
class Importance(context: Context) {
    private val manager = context.getSystemService(ActivityManager::class.java)

    /** An IMPORTANCE_ value of RunningAppProcessInfo, or null when Android does not answer. */
    fun of(uid: Int): Int? = try {
        method?.invoke(manager, uid) as? Int
    } catch (e: Exception) {
        null
    }

    companion object {
        private val method: Method? by lazy {
            try {
                if (Build.VERSION.SDK_INT >= 28) {
                    HiddenApiBypass.addHiddenApiExemptions("Landroid/app/ActivityManager;->getUidImportance")
                }
                ActivityManager::class.java.getMethod("getUidImportance", Int::class.javaPrimitiveType)
            } catch (e: Throwable) {
                null // Without it the app goes back to estimating.
            }
        }

        fun state(importance: Int): AppState = if (importance >= 1000) AppState.IDLE else AppState.AWAKE

        fun why(importance: Int): Why = when {
            importance <= 125 -> Why.FOREGROUND_SERVICE
            importance <= 300 -> Why.SERVICE
            else -> Why.CACHED
        }
    }
}
