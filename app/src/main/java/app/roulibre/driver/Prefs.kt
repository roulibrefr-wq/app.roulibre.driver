package app.roulibre.driver

import android.content.Context

/** Petites données gardées sur le téléphone (jamais de mot de passe). */
object Prefs {
    private const val FILE = "roulibre"

    private fun p(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun fcmToken(ctx: Context): String? = p(ctx).getString("fcm_token", null)
    fun saveFcmToken(ctx: Context, token: String) = p(ctx).edit().putString("fcm_token", token).apply()

    /** Session Supabase transmise par le site pour envoyer la position en arrière-plan. */
    data class Session(val url: String, val anonKey: String, val accessToken: String)

    fun session(ctx: Context): Session? {
        val s = p(ctx)
        val url = s.getString("sb_url", null) ?: return null
        val key = s.getString("sb_key", null) ?: return null
        val token = s.getString("sb_token", null) ?: return null
        return Session(url, key, token)
    }

    fun saveSession(ctx: Context, url: String, anonKey: String, accessToken: String) =
        p(ctx).edit().putString("sb_url", url).putString("sb_key", anonKey).putString("sb_token", accessToken).apply()

    fun updateAccessToken(ctx: Context, accessToken: String) = p(ctx).edit().putString("sb_token", accessToken).apply()

    fun clearSession(ctx: Context) = p(ctx).edit().remove("sb_url").remove("sb_key").remove("sb_token").apply()

    fun tracking(ctx: Context): Boolean = p(ctx).getBoolean("tracking", false)
    fun setTracking(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("tracking", on).apply()
}
