package app.roulibre.driver

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.firebase.messaging.FirebaseMessaging
import java.io.File
import java.lang.ref.WeakReference

/**
 * Écran unique de l'appli : le site chauffeur.roulibre.app, avec les fonctions du téléphone
 * (sonnerie appli fermée, GPS en arrière-plan, appareil photo, micro pour les appels, navigation GPS).
 * Toutes les améliorations du site arrivent dans l'appli sans mise à jour Play Store.
 */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var offline: View
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private var pendingGeo: Pair<String, GeolocationPermissions.Callback>? = null
    private var pendingMedia: PermissionRequest? = null
    private var started = false

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val askGeo = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val ok = res.values.any { it }
        pendingGeo?.let { (origin, cb) -> cb.invoke(origin, ok, false) }
        pendingGeo = null
        if (ok && Prefs.tracking(this)) LocationService.start(this)
    }

    private val askTrackingLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) LocationService.start(this)
    }

    private val askMedia = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val req = pendingMedia ?: return@registerForActivityResult
        pendingMedia = null
        val granted = req.resources.filter { r ->
            when (r) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> res[Manifest.permission.CAMERA] == true || has(Manifest.permission.CAMERA)
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> res[Manifest.permission.RECORD_AUDIO] == true || has(Manifest.permission.RECORD_AUDIO)
                else -> false
            }
        }.toTypedArray()
        if (granted.isEmpty()) req.deny() else req.grant(granted)
    }

    private val pickFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val cb = filePathCallback ?: return@registerForActivityResult
        filePathCallback = null
        if (r.resultCode != Activity.RESULT_OK) {
            cb.onReceiveValue(null)
            return@registerForActivityResult
        }
        val data = r.data
        val picked: Array<Uri>? = when {
            data?.clipData != null -> Array(data.clipData!!.itemCount) { data.clipData!!.getItemAt(it).uri }
            data?.data != null -> arrayOf(data.data!!)
            cameraUri != null -> arrayOf(cameraUri!!)
            else -> null
        }
        cb.onReceiveValue(picked)
    }

    private val askCameraForFile = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        pendingChooser?.let { (params, _) -> launchChooser(params, ok) }
        pendingChooser = null
    }
    private var pendingChooser: Pair<WebChromeClient.FileChooserParams, Unit>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        setContentView(R.layout.activity_main)
        web = findViewById(R.id.web)
        offline = findViewById(R.id.offline)
        findViewById<View>(R.id.retry).setOnClickListener {
            offline.visibility = View.GONE
            web.reload()
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = false // la sonnerie du site doit pouvoir jouer
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Grande taille de police Android : on la suit, mais plafonnée à 115 % pour que les écrans restent lisibles
            // sans mots coupés ni boutons qui débordent.
            textZoom = (resources.configuration.fontScale * 100).toInt().coerceIn(85, 115)
            allowFileAccess = false
            allowContentAccess = true
            userAgentString = "$userAgentString RoulibreDriverApp/${packageManager.getPackageInfo(packageName, 0).versionName}"
        }
        web.addJavascriptInterface(NativeBridge(this), "RoulibreNative")
        web.webViewClient = Client()
        web.webChromeClient = Chrome()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
            }
        })

        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState)
            started = true
            return
        }
        // On attend l'identifiant Firebase (3 s max) pour que le site l'enregistre dès l'ouverture.
        val first = intent?.data?.takeIf { isOurs(it) }
        val handler = Handler(Looper.getMainLooper())
        val go = Runnable { start(first) }
        handler.postDelayed(go, 3000)
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { t ->
                if (t.isSuccessful && t.result != null) Prefs.saveFcmToken(this, t.result)
                handler.removeCallbacks(go)
                start(first)
            }
        } catch (_: Exception) {
            /* Firebase indisponible : l'appli marche quand même (sans sonnerie appli fermée) */
        }
    }

    private fun start(link: Uri?) {
        if (started) return
        started = true
        val base = link ?: Uri.parse(HOME)
        val token = Prefs.fcmToken(this)
        val url = if (token != null) base.buildUpon().appendQueryParameter("fcm", token).build() else base
        web.loadUrl(url.toString())
        // Le chauffeur était en service : on relance l'envoi de position (le site confirmera ou arrêtera).
        if (Prefs.tracking(this)) LocationService.start(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val link = intent.data?.takeIf { isOurs(it) } ?: return
        if (started) web.loadUrl(link.toString()) else start(link)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        // Le site vérifie de lui-même s'il y a de nouvelles demandes en revenant au premier plan.
        web.evaluateJavascript("window.dispatchEvent(new Event('roulibre:resume'))", null)
    }

    // Volontairement pas de web.onPause() : le site doit continuer à tourner en arrière-plan
    // (renouvellement de session, file des demandes) tant que le chauffeur est en service.

    override fun onDestroy() {
        if (current?.get() === this) current = null
        web.destroy()
        super.onDestroy()
    }

    fun startTrackingWithPermission() {
        if (LocationService.hasLocation(this)) LocationService.start(this)
        else askTrackingLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    /** Pages ouvertes dans l'appli : uniquement le site chauffeur. Tout le reste s'ouvre à l'extérieur. */
    private fun isOurs(u: Uri) = u.scheme == "https" && u.host in OUR_HOSTS

    private fun openOutside(u: Uri) {
        try {
            when (u.scheme) {
                "http", "https" -> CustomTabsIntent.Builder()
                    .setDefaultColorSchemeParams(CustomTabColorSchemeParams.Builder().setToolbarColor(getColor(R.color.brand)).build())
                    .build()
                    .launchUrl(this, u)
                "intent" -> {
                    val i = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                    try {
                        startActivity(i)
                    } catch (e: ActivityNotFoundException) {
                        i.getStringExtra("browser_fallback_url")?.let { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
                    }
                }
                else -> startActivity(Intent(Intent.ACTION_VIEW, u)) // tel:, sms:, mailto:, geo:, waze:, maps…
            }
        } catch (_: Exception) {
            /* aucune appli pour ouvrir ce lien */
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            if (isOurs(u)) return false
            // Connexion Google : Google refuse les fenêtres intégrées, on passe par le navigateur
            // puis le lien de retour chauffeur.roulibre.app/auth/callback rouvre l'appli.
            openOutside(u)
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            offline.visibility = View.GONE
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) offline.visibility = View.VISIBLE
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            if (!origin.startsWith("https://chauffeur.roulibre.app") && !origin.startsWith("https://roulib2.vercel.app")) {
                callback.invoke(origin, false, false)
                return
            }
            if (LocationService.hasLocation(this@MainActivity)) {
                callback.invoke(origin, true, false)
            } else {
                pendingGeo = origin to callback
                askGeo.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            runOnUiThread {
                val host = request.origin?.host
                if (host !in OUR_HOSTS) {
                    request.deny()
                    return@runOnUiThread
                }
                val needed = request.resources.mapNotNull {
                    when (it) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
                        else -> null
                    }
                }
                if (needed.isEmpty()) {
                    request.deny()
                } else if (needed.all { has(it) }) {
                    request.grant(request.resources.filter {
                        it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                    }.toTypedArray())
                } else {
                    pendingMedia = request
                    askMedia.launch(needed.toTypedArray())
                }
            }
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = callback
            if (!has(Manifest.permission.CAMERA)) {
                pendingChooser = params to Unit
                askCameraForFile.launch(Manifest.permission.CAMERA)
            } else {
                launchChooser(params, true)
            }
            return true
        }
    }

    /** Choix d'un fichier : appareil photo (si autorisé) ou fichiers du téléphone (PDF, images). */
    private fun launchChooser(params: WebChromeClient.FileChooserParams, cameraOk: Boolean) {
        cameraUri = null
        val accept = params.acceptTypes.filter { it.isNotBlank() }
        val imagesOnly = accept.isNotEmpty() && accept.all { it.startsWith("image/") }
        val camera = if (cameraOk) {
            val dir = File(cacheDir, "photos").apply { mkdirs() }
            val f = File(dir, "photo_${System.currentTimeMillis()}.jpg")
            cameraUri = FileProvider.getUriForFile(this, "$packageName.files", f)
            Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, cameraUri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else null

        // <input capture> : photo directe (documents pris en photo sur le moment).
        if (params.isCaptureEnabled && camera != null) {
            pickFile.launch(camera)
            return
        }
        val content = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (accept.size == 1) accept[0] else "*/*"
            if (accept.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, accept.toTypedArray())
            if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        val chooser = Intent.createChooser(content, if (imagesOnly) "Ajouter une photo" else "Ajouter un document")
        if (camera != null) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(camera))
        try {
            pickFile.launch(chooser)
        } catch (_: Exception) {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = null
        }
    }

    companion object {
        const val HOME = "https://chauffeur.roulibre.app/"
        val OUR_HOSTS = setOf("chauffeur.roulibre.app", "roulib2.vercel.app")
        private var current: WeakReference<MainActivity>? = null

        /** Nouvel identifiant Firebase : le site l'enregistre pour le chauffeur connecté. */
        fun onFcmToken(token: String) {
            val a = current?.get() ?: return
            a.runOnUiThread {
                val safe = token.replace("\\", "").replace("'", "")
                a.web.evaluateJavascript("window.dispatchEvent(new CustomEvent('roulibre:fcm',{detail:'$safe'}))", null)
            }
        }
    }
}
