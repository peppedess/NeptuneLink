package com.peppedess.neptunelink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build

object Notifications {
    const val CH_PROGRESS = "progress"
    const val CH_EVENTS = "events"
    const val ID_PROGRESS = 1
    const val ID_EVENT = 2

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_PROGRESS, "Stampa in corso", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Avanzamento e temperature della stampa"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_EVENTS, "Avvisi stampante", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Stampa completata, errori, stampante scollegata"
            }
        )
    }

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun action(ctx: Context, act: String, label: String, req: Int): Notification.Action {
        val pi = PendingIntent.getBroadcast(
            ctx, req, Intent(ctx, ActionReceiver::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_tile), label, pi).build()
    }

    fun fmtTime(s: Long): String {
        if (s < 0) return "–"
        val h = s / 3600; val m = (s % 3600) / 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    /** Notifica con avanzamento: su Android 16+ è una Live Update (chip in barra di stato). */
    fun progress(ctx: Context, s: PrinterStatus): Notification {
        val pct = s.progress.toInt().coerceIn(0, 100)
        val title = if (s.paused) "In pausa · ${s.file}" else s.file.ifEmpty { "Stampa in corso" }
        val text = buildString {
            append("$pct%")
            if (s.remaining >= 0) append(" · mancano ~${fmtTime(s.remaining)}")
            append(" · ugello ${s.tn.toInt()}° · piatto ${s.tb.toInt()}°")
        }
        val b = Notification.Builder(ctx, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openApp(ctx))
            .addAction(if (s.paused) action(ctx, ActionReceiver.RESUME, "Riprendi", 1) else action(ctx, ActionReceiver.PAUSE, "Pausa", 1))
            .addAction(action(ctx, ActionReceiver.CANCEL, "Annulla", 2))

        if (Build.VERSION.SDK_INT >= 36) {
            val style = Notification.ProgressStyle()
                .setStyledByProgress(true)
                .setProgressSegments(listOf(Notification.ProgressStyle.Segment(100)))
                .setProgress(pct)
            b.setStyle(style)
            // Live Update (chip in barra di stato). Via riflessione per non dipendere dalla versione esatta dell'SDK.
            b.extras.putBoolean("android.requestPromotedOngoing", true)
            runCatching { b.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType).invoke(b, true) }
            runCatching { b.javaClass.getMethod("setShortCriticalText", String::class.java).invoke(b, "$pct%") }
        } else {
            b.setProgress(100, pct, false)
        }
        return b.build()
    }

    fun event(ctx: Context, title: String, text: String) {
        val n = Notification.Builder(ctx, CH_EVENTS)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
            .build()
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(ID_EVENT, n) }
    }

    fun cancelProgress(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(ID_PROGRESS)

    /** Confronta lo stato precedente con quello nuovo e manda gli avvisi giusti. */
    fun handleTransition(ctx: Context, s: PrinterStatus) {
        val prev = Prefs.lastState(ctx)
        val prevFile = Prefs.lastFile(ctx)
        val wasActive = prev == "printing" || prev == "paused"
        if (wasActive && !s.active) {
            when (s.state) {
                "idle" -> if (s.msg.startsWith("Error", true)) event(ctx, "Stampa interrotta", s.msg)
                          else event(ctx, "Stampa completata ✔", prevFile)
                else -> event(ctx, "Stampante scollegata", "La stampa di $prevFile potrebbe essersi fermata")
            }
            cancelProgress(ctx)
        }
        Prefs.setLastState(ctx, s.state)
        if (s.active) Prefs.setLastFile(ctx, s.file)
    }
}
