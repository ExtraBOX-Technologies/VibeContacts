package tech.extrabox.vibecontacts.nearby

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.App
import tech.extrabox.vibecontacts.MainActivity
import tech.extrabox.vibecontacts.R
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.localsend.IncomingOffer

/** Keeps LocalSend reachable while the app is closed, and transfers alive if it is closed mid-way. */
class NearbyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nearby = app.nearby
        show(app.notices.ongoing(sendingTo = null))
        nearby.hold(TAG)
        scope.launch {
            nearby.sends.collect { sends ->
                show(app.notices.ongoing(sends.values.find { it.state.isActive }?.peer?.alias))
            }
        }
        scope.launch {
            combine(app.settings.settings, nearby.busy) { settings, busy -> settings.alwaysReady || busy }
                .distinctUntilChanged()
                .collect { needed -> if (!needed) stopSelf() }
        }
    }

    @SuppressLint("InlinedApi")
    private fun show(notification: Notification) {
        ServiceCompat.startForeground(
            this,
            Notices.ONGOING_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        app.nearby.release(TAG)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "service"

        /** Starts the service whenever it is needed. It stops by itself. */
        fun keepInStep(app: App, scope: CoroutineScope): Job = scope.launch {
            combine(app.settings.settings, app.nearby.busy) { settings, busy ->
                settings.alwaysReady || busy
            }.distinctUntilChanged().collect { needed -> if (needed) start(app) }
        }

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, NearbyService::class.java))
            } catch (_: IllegalStateException) {
                // Not allowed from the background just now. Opening the app starts it again.
            }
        }
    }
}

/** The notifications around cards coming in. */
class Notices(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(OFFERS, "Incoming contact cards", NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "Someone nearby wants to send you a contact" },
                NotificationChannel(ONGOING, "Receiving in the background", NotificationManager.IMPORTANCE_MIN)
                    .apply { setShowBadge(false) },
            ),
        )
    }

    private fun builder(channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_nearby)
        .setColor(context.getColor(R.color.ic_launcher_background))
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_NEARBY),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )

    fun ongoing(sendingTo: String?): Notification = builder(ONGOING)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setContentTitle(if (sendingTo == null) "Ready to receive contacts" else "Sending to $sendingTo")
        .setContentText(if (sendingTo == null) "Devices nearby can send you cards with LocalSend" else null)
        .build()

    fun offer(offer: IncomingOffer) {
        manager.notify(
            OFFER_ID,
            builder(OFFERS)
                .setContentTitle("Contact card from ${offer.sender.alias}")
                .setContentText(cardNames(offer))
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setDeleteIntent(OfferReceiver.intent(context, offer.sessionId, accept = false))
                .addAction(0, "Decline", OfferReceiver.intent(context, offer.sessionId, accept = false))
                .addAction(0, "Accept", OfferReceiver.intent(context, offer.sessionId, accept = true))
                .build(),
        )
    }

    fun withdrawOffer() = manager.cancel(OFFER_ID)

    fun arrived(from: String) = result("Contact card from $from", "Tap to look at it and add it.")

    fun message(from: String, text: String) = result("Message from $from", text)

    private fun result(title: String, text: String) {
        manager.notify(
            RESULT_ID,
            builder(OFFERS)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        const val ONGOING_ID = 1
        private const val OFFER_ID = 2
        private const val RESULT_ID = 3
        private const val OFFERS = "offers"
        private const val ONGOING = "ongoing"

        /** The names on the files, which is what senders put there. */
        fun cardNames(offer: IncomingOffer): String =
            offer.files.joinToString { it.fileName.substringBeforeLast('.').take(60) }
    }
}

/** Accept and Decline on the notification. */
class OfferReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getStringExtra(SESSION) ?: return
        val nearby = context.app.nearby
        if (intent.getBooleanExtra(ACCEPT, false)) nearby.acceptAll(sessionId) else nearby.decline(sessionId)
        context.app.notices.withdrawOffer()
    }

    companion object {
        private const val SESSION = "session"
        private const val ACCEPT = "accept"

        fun intent(context: Context, sessionId: String, accept: Boolean): PendingIntent {
            return PendingIntent.getBroadcast(
                context,
                if (accept) 1 else 0,
                Intent(context, OfferReceiver::class.java)
                    .putExtra(SESSION, sessionId)
                    .putExtra(ACCEPT, accept),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}
