package app.myown.notes.data

import app.myown.core.android.util.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.myown.notes.NotesApp
import app.myown.notes.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * « Suivi en direct » : pendant les courses, vérifie les notes suivies toutes les 20 secondes,
 * même écran éteint, et notifie chaque changement. S'arrête seul au bout de 3 heures, ou depuis
 * sa notification. Ce n'est pas du temps réel (Nextcloud ne pousse rien aux applis tierces) mais
 * le délai reste de l'ordre de la demi-minute.
 */
class LiveFollowService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        ensureChannel(this)
        val stop = PendingIntent.getService(this, 1, Intent(this, LiveFollowService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 2, it, PendingIntent.FLAG_IMMUTABLE) }
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.live_follow_of_notes))
            .setContentText(tr(R.string.checking_every_20_seconds))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, tr(R.string.stop), stop)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        ServiceCompat.startForeground(this, 42, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        running.value = true
        val repo = (application as NotesApp).repository
        scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        scope.launch {
            val end = System.currentTimeMillis() + MAX_MS
            // Lancé depuis le widget : la note devient suivie.
            intent?.getStringExtra(EXTRA_FOLLOW)?.let { repo.setFollowed(it, true) }
            while (isActive && System.currentTimeMillis() < end) {
                if (repo.dao.followed().isEmpty()) break
                repo.refreshFollowed()
                delay(20_000)
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15 limite ce type de service à 6 heures par jour : sans arrêt ici, l'appli serait interrompue. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        running.value = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "live_follow"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_FOLLOW = "follow"
        private const val MAX_MS = 3 * 60 * 60 * 1000L
        val running = MutableStateFlow(false)

        /** [follow] : note à suivre, en plus de celles qui le sont déjà. */
        fun startIntent(context: Context, follow: String? = null): Intent = Intent(context, LiveFollowService::class.java).putExtra(EXTRA_FOLLOW, follow)
        fun stopIntent(context: Context): Intent = Intent(context, LiveFollowService::class.java).setAction(ACTION_STOP)
        fun start(context: Context) = ContextCompat.startForegroundService(context, startIntent(context))
        fun stop(context: Context) { context.startService(stopIntent(context)) }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getSystemService(NotificationManager::class.java)
                    .createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.live_follow), NotificationManager.IMPORTANCE_LOW))
            }
        }
    }
}
