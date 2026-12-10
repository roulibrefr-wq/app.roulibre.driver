package app.roulibre.driver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Bouton « Ignorer » : coupe la sonnerie (la demande reste visible dans l'appli jusqu'à expiration). */
class DismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("ride_id")?.let { RideMessagingService.cancel(context, it) }
    }
}
