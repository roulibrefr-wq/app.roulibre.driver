package app.roulibre.driver

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.net.Uri
import android.os.Bundle

class DriverApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createChannels(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { visible = true }
            override fun onActivityPaused(a: Activity) { visible = false }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    companion object {
        const val CHANNEL_RIDES = "demandes_course_v1"
        const val CHANNEL_SERVICE = "en_service_v1"

        /** L'appli est-elle à l'écran ? (le site fait alors sonner lui-même la demande de course) */
        @Volatile var visible = false

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_RIDES) == null) {
                val sound = Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + ctx.packageName + "/" + R.raw.roulibre_ring)
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_RIDES, ctx.getString(R.string.channel_rides), NotificationManager.IMPORTANCE_HIGH).apply {
                        description = ctx.getString(R.string.channel_rides_desc)
                        setSound(
                            sound,
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build(),
                        )
                        enableVibration(true)
                        vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 800)
                        lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    },
                )
            }
            if (nm.getNotificationChannel(CHANNEL_SERVICE) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_SERVICE, ctx.getString(R.string.channel_service), NotificationManager.IMPORTANCE_LOW).apply {
                        description = ctx.getString(R.string.channel_service_desc)
                        setShowBadge(false)
                    },
                )
            }
        }
    }
}
