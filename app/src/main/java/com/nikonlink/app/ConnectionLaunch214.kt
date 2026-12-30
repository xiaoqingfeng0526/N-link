package com.nikonlink.app

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** One visible Activity may request startup once. Never treat an empty callback as a grant. */
internal class ConnectionLaunch214 {
    private var answered = false
    private var submitted = false
    private var warned = false

    private fun missing(host: Context): List<String> =
        (if (Build.VERSION.SDK_INT >= 31) listOf(
            Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT
        ) else listOf(Manifest.permission.ACCESS_FINE_LOCATION))
            .filter { ContextCompat.checkSelfPermission(host, it) != PackageManager.PERMISSION_GRANTED }

    fun requests(host: ComponentActivity): List<String> {
        val needed = missing(host)
        if (Build.VERSION.SDK_INT < 33) return needed
        val notifications = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(host, notifications) == PackageManager.PERMISSION_GRANTED)
            return needed
        // Unlike the required transport permissions, notifications are a one-time offer.
        val history = host.getSharedPreferences("connection_prompt214", Context.MODE_PRIVATE)
        if (history.getBoolean("asked", false) || host.shouldShowRequestPermissionRationale(notifications))
            return needed
        history.edit().putBoolean("asked", true).apply()
        return needed + notifications
    }

    fun bind(host: ComponentActivity, denied: () -> Unit, start: () -> Unit) {
        host.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resume(host, denied, start)
        })
    }

    fun resolved(host: ComponentActivity, denied: () -> Unit, start: () -> Unit) {
        answered = true
        resume(host, denied, start)
    }

    private fun resume(host: ComponentActivity, denied: () -> Unit, start: () -> Unit) {
        if (!answered || submitted || host.isFinishing || host.isDestroyed ||
            !host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (missing(host).isNotEmpty()) {
            if (!warned) {
                warned = true
                denied()
            }
            return
        }
        try {
            start()
            submitted = true
        } catch (e: IllegalStateException) {
            // Platform policy can still win a background transition. Retry only on the next visible resume.
            if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
        }
    }
}
