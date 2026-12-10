package app.roulibre.driver

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.webkit.JavascriptInterface
import androidx.core.app.NotificationManagerCompat

/**
 * Fonctions du téléphone accessibles au site chauffeur, sous le nom window.RoulibreNative.
 * Seul le site chauffeur.roulibre.app est chargé dans l'appli (voir MainActivity).
 */
class NativeBridge(private val activity: MainActivity) {
    private val ctx get() = activity.applicationContext

    @JavascriptInterface fun isApp(): Boolean = true

    @JavascriptInterface fun version(): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""

    /** Identifiant Firebase du téléphone (sonnerie des demandes de course appli fermée). */
    @JavascriptInterface fun fcmToken(): String = Prefs.fcmToken(ctx) ?: ""

    /** Passage « en service » : la position continue d'être envoyée appli en arrière-plan. */
    @JavascriptInterface fun startTracking(supabaseUrl: String, anonKey: String, accessToken: String) {
        if (!supabaseUrl.startsWith("https://") || accessToken.isBlank()) return
        Prefs.saveSession(ctx, supabaseUrl, anonKey, accessToken)
        Prefs.setTracking(ctx, true)
        activity.runOnUiThread { activity.startTrackingWithPermission() }
    }

    /** Le site renouvelle la session toutes les heures environ : on garde le nouveau jeton. */
    @JavascriptInterface fun updateSession(accessToken: String) {
        if (accessToken.isNotBlank() && Prefs.session(ctx) != null) Prefs.updateAccessToken(ctx, accessToken)
    }

    /** Hors service ou déconnexion : plus aucune position envoyée. */
    @JavascriptInterface fun stopTracking() {
        Prefs.setTracking(ctx, false)
        Prefs.clearSession(ctx)
        LocationService.stop(ctx)
    }

    /** Le chauffeur a répondu à la demande : on coupe la sonnerie du téléphone. */
    @JavascriptInterface fun cancelRide(rideId: String) {
        RideMessagingService.cancel(ctx, rideId)
    }

    @JavascriptInterface fun notificationsEnabled(): Boolean = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    @JavascriptInterface fun openNotificationSettings() {
        activity.runOnUiThread {
            activity.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
            )
        }
    }

    /** Réglage « Batterie : sans restriction », pour que la sonnerie et le GPS ne soient pas coupés. */
    @JavascriptInterface fun openBatterySettings() {
        activity.runOnUiThread {
            try {
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
            } catch (_: Exception) {
                activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }
}
