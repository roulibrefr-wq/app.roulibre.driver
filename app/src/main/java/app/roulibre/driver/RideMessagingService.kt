package app.roulibre.driver

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/** Messages Firebase envoyés par le serveur Roulibre (demande de course, fin de demande). */
class RideMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        Prefs.saveFcmToken(this, token)
        MainActivity.onFcmToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val d = message.data
        val ride = d["ride_id"] ?: return
        when (d["type"]) {
            "ride_request" -> showRideRequest(this, ride, d["title"] ?: "Nouvelle demande", d["body"] ?: "", d["expires_at"]?.toLongOrNull())
            "ride_cancel" -> cancel(this, ride)
        }
    }

    companion object {
        fun notifId(ride: String) = ride.hashCode()

        /** Notification qui sonne en boucle (FLAG_INSISTENT) jusqu'à la réponse ou la fin du délai. */
        fun showRideRequest(ctx: Context, ride: String, title: String, body: String, expiresAt: Long?) {
            val now = System.currentTimeMillis()
            val left = (expiresAt ?: (now + 60_000)) - now
            if (left < 2_000) return
            // Appli à l'écran : la fenêtre de demande du site s'affiche et sonne déjà.
            if (DriverApp.visible) return
            DriverApp.createChannels(ctx)

            val open = Intent(ctx, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("${MainActivity.HOME}?ride=$ride")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPi = PendingIntent.getActivity(ctx, notifId(ride), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val dismiss = Intent(ctx, DismissReceiver::class.java).putExtra("ride_id", ride)
            val dismissPi = PendingIntent.getBroadcast(ctx, notifId(ride), dismiss, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

            val n = NotificationCompat.Builder(ctx, DriverApp.CHANNEL_RIDES)
                .setSmallIcon(R.drawable.ic_notif)
                .setColor(ctx.getColor(R.color.accent))
                .setContentTitle("🚗 $title")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(left)
                .setContentIntent(openPi)
                .addAction(0, ctx.getString(R.string.see_ride), openPi)
                .addAction(0, ctx.getString(R.string.ignore), dismissPi)
                .build()
            n.flags = n.flags or Notification.FLAG_INSISTENT
            ctx.getSystemService(NotificationManager::class.java).notify(notifId(ride), n)
        }

        fun cancel(ctx: Context, ride: String) {
            ctx.getSystemService(NotificationManager::class.java).cancel(notifId(ride))
        }
    }
}
