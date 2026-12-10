package app.roulibre.driver

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Chauffeur « en service » : envoie sa position à Roulibre (publish_driver_fix) toutes les 12 s environ,
 * même appli en arrière-plan ou écran éteint. Notification permanente « Vous êtes en service ».
 * Sans position récente (3 min), le chauffeur n'apparaît plus dans les recherches des clients.
 */
class LocationService : Service() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var last: Location? = null
    private var lastSent = 0L
    private var expired = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            r.lastLocation?.let {
                last = it
                send(it, false)
            }
        }
    }

    // Battement de cœur : un téléphone immobile ne renvoie plus de position ; on republie la dernière toutes les 30 s.
    private val beat = object : Runnable {
        override fun run() {
            last?.let { send(it, true) }
            main.postDelayed(this, 30_000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || Prefs.session(this) == null || !hasLocation(this)) {
            stopEverything()
            return Service.START_NOT_STICKY
        }
        DriverApp.createChannels(this)
        val n = notification(getString(R.string.service_text))
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTIF_ID, n)
        startUpdates()
        main.removeCallbacks(beat)
        main.postDelayed(beat, 30_000)
        return Service.START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startUpdates() {
        if (!hasLocation(this)) return
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000)
            .setMinUpdateIntervalMillis(5_000)
            .build()
        fused.removeLocationUpdates(callback)
        fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
        fused.lastLocation.addOnSuccessListener { it?.let { l -> last = l; send(l, true) } }
    }

    private fun send(l: Location, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSent < 12_000) return
        lastSent = now
        val s = Prefs.session(this) ?: return
        io.execute {
            try {
                val body = JSONObject()
                    .put("p_lat", l.latitude)
                    .put("p_lng", l.longitude)
                    .put("p_heading", if (l.hasBearing()) l.bearing.toDouble() else JSONObject.NULL)
                    .put("p_accuracy", if (l.hasAccuracy()) l.accuracy.toDouble() else JSONObject.NULL)
                val c = URL("${s.url.trimEnd('/')}/rest/v1/rpc/publish_driver_fix").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15_000
                c.readTimeout = 15_000
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("apikey", s.anonKey)
                c.setRequestProperty("Authorization", "Bearer ${s.accessToken}")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = c.responseCode
                c.disconnect()
                // Jeton expiré (le site n'a pas pu le renouveler, appli fermée depuis longtemps).
                val nowExpired = code == 401
                if (nowExpired != expired) {
                    expired = nowExpired
                    main.post { updateNotification() }
                }
            } catch (_: Exception) {
                /* pas de réseau : nouvel essai au prochain point */
            }
        }
    }

    private fun updateNotification() {
        val text = getString(if (expired) R.string.service_expired else R.string.service_text)
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, DriverApp.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(getColor(R.color.accent))
            .setContentTitle(getString(R.string.service_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun stopEverything() {
        main.removeCallbacks(beat)
        try { fused.removeLocationUpdates(callback) } catch (_: Exception) {}
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacks(beat)
        try { fused.removeLocationUpdates(callback) } catch (_: Exception) {}
        io.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 7001
        private const val ACTION_STOP = "app.roulibre.driver.STOP_TRACKING"

        fun hasLocation(ctx: Context) =
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        /** À appeler appli à l'écran (Android interdit de démarrer le suivi de position depuis l'arrière-plan). */
        fun start(ctx: Context) {
            if (!hasLocation(ctx)) return
            ContextCompat.startForegroundService(ctx, Intent(ctx, LocationService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, LocationService::class.java))
        }
    }
}
