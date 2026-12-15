package com.peppedess.neptunelink

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Tiene aggiornata la Live Update mentre la stampa è in corso (polling ogni 3 s). */
class PrintMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val first = Notifications.progress(this, PrinterStatus(state = "printing", file = Prefs.lastFile(this)))
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifications.ID_PROGRESS, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifications.ID_PROGRESS, first)
        }
        if (job?.isActive != true) job = scope.launch { loop() }
        return START_STICKY
    }

    private suspend fun loop() {
        val host = Prefs.host(this) ?: return stop()
        val api = NeptuneApi(host)
        var failures = 0
        while (scope.isActive) {
            val s = runCatching { api.status() }.getOrNull()
            if (s == null) {
                if (++failures >= 20) { // ~1 minuto senza risposta
                    Notifications.event(this, "Stampante non raggiungibile", "Controlla la XIAO e il Wi-Fi")
                    Prefs.setLastState(this, "offline")
                    return stop()
                }
            } else {
                failures = 0
                Notifications.handleTransition(this, s)
                if (!s.active) return stop()
                getSystemService(NotificationManager::class.java).notify(Notifications.ID_PROGRESS, Notifications.progress(this, s))
            }
            delay(3000)
        }
    }

    private fun stop() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, PrintMonitorService::class.java)) }
        }
    }
}
