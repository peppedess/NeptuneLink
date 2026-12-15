package com.peppedess.neptunelink

import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class NeptuneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "status",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<StatusWorker>(15, TimeUnit.MINUTES).build()
        )
    }
}

/**
 * Controllo ogni 15 minuti anche con l'app chiusa: così ti arriva l'avviso di fine stampa
 * anche quando la stampa l'hai lanciata dallo slicer sul PC.
 */
class StatusWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val host = Prefs.host(applicationContext) ?: return Result.success()
        val s = runCatching { NeptuneApi(host).status() }.getOrNull() ?: return Result.success()
        Notifications.handleTransition(applicationContext, s)
        if (s.active) {
            runCatching {
                applicationContext.getSystemService(NotificationManager::class.java)
                    .notify(Notifications.ID_PROGRESS, Notifications.progress(applicationContext, s))
            }
        }
        return Result.success()
    }
}

/** Pulsanti Pausa / Riprendi / Annulla nella notifica. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val host = Prefs.host(ctx) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val api = NeptuneApi(host)
            runCatching {
                when (intent.action) {
                    PAUSE -> api.pause()
                    RESUME -> api.resume()
                    CANCEL -> api.cancel()
                    else -> Unit
                }
            }.onFailure { Notifications.event(ctx, "Comando non riuscito", it.message ?: "") }
            runCatching {
                val s = api.status()
                if (s.active) ctx.getSystemService(NotificationManager::class.java)
                    .notify(Notifications.ID_PROGRESS, Notifications.progress(ctx, s))
                else Notifications.cancelProgress(ctx)
                Notifications.handleTransition(ctx, s)
            }
            pending.finish()
        }
    }

    companion object {
        const val PAUSE = "com.peppedess.neptunelink.PAUSE"
        const val RESUME = "com.peppedess.neptunelink.RESUME"
        const val CANCEL = "com.peppedess.neptunelink.CANCEL"
    }
}

/** Riquadro nelle Impostazioni rapide: stato e percentuale, tocco = apre l'app. */
class QuickTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val host = Prefs.host(this)
        if (host == null) { tile.state = Tile.STATE_UNAVAILABLE; tile.updateTile(); return }
        CoroutineScope(Dispatchers.Main).launch {
            val s = runCatching { NeptuneApi(host).status() }.getOrNull()
            val t = qsTile ?: return@launch
            when {
                s == null || s.state == "offline" -> { t.state = Tile.STATE_UNAVAILABLE; t.label = "Stampante"; setSub(t, "Non collegata") }
                s.active -> { t.state = Tile.STATE_ACTIVE; t.label = "${s.progress.toInt()}%"; setSub(t, if (s.paused) "In pausa" else s.file) }
                else -> { t.state = Tile.STATE_INACTIVE; t.label = "Stampante"; setSub(t, "Pronta · ${s.tn.toInt()}°/${s.tb.toInt()}°") }
            }
            t.updateTile()
        }
    }

    private fun setSub(t: Tile, s: String) { if (Build.VERSION.SDK_INT >= 29) t.subtitle = s }

    @Suppress("DEPRECATION")
    override fun onClick() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            startActivityAndCollapse(i)
        }
    }
}
