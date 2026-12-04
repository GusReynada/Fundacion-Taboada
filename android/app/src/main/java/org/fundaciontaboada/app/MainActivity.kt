package org.fundaciontaboada.app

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
import android.provider.MediaStore
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: View
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorContainer: LinearLayout
    private lateinit var errorTitle: TextView
    private lateinit var errorMessage: TextView
    private lateinit var retryButton: Button

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null
    private var hasMainFrameError = false
    private var lastAttemptedUrl: String = BuildConfig.APP_START_URL

    private val allowedHost: String? by lazy {
        Uri.parse(BuildConfig.APP_BASE_URL).host?.lowercase(Locale.ROOT)
    }

    private val networkExecutor = Executors.newSingleThreadExecutor()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            networkExecutor.execute {
                NotificationSyncManager.syncNow(applicationContext, isForeground = true)
            }
        } else {
            Toast.makeText(this, R.string.notif_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null

        if (callback == null) {
            return@registerForActivityResult
        }

        val uris = extractSelectedUris(result.resultCode, result.data)
        pendingCameraUri = null
        callback.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        bindViews()
        applyWindowInsets()
        configureSwipeRefresh()
        configureWebView()
        configureBackNavigation()

        NotificationHelper.createNotificationChannels(this)
        val initialTargetUrl = extractTargetUrlFromIntent(intent)

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
            if (initialTargetUrl != null) {
                loadUrlFresh(initialTargetUrl)
            }
        } else {
            // Limpia caché HTTP en disco al abrir en frío (conservando cookies de sesión)
            // para reflejar de inmediato cualquier despliegue nuevo en Hostinger.
            webView.clearCache(false)
            loadUrlFresh(initialTargetUrl ?: BuildConfig.APP_START_URL)
        }

        if (NotificationPrefs.hasAuthToken(this)) {
            requestNotificationPermissionIfNeeded()
            NotificationSyncManager.schedulePeriodicSync(this)
            networkExecutor.execute {
                NotificationSyncManager.syncNow(applicationContext, isForeground = true)
            }
        }
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        webView = findViewById(R.id.webView)
        progressBar = findViewById(R.id.progressBar)
        errorContainer = findViewById(R.id.errorContainer)
        errorTitle = findViewById(R.id.errorTitle)
        errorMessage = findViewById(R.id.errorMessage)
        retryButton = findViewById(R.id.retryButton)

        retryButton.setOnClickListener {
            reloadFresh()
        }
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun configureSwipeRefresh() {
        swipeRefresh.setColorSchemeColors(
            ContextCompat.getColor(this, R.color.brand_primary),
            ContextCompat.getColor(this, R.color.brand_accent)
        )
        swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            webView.scrollY > 0
        }
        swipeRefresh.setOnRefreshListener {
            reloadFresh()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = true
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = false
            userAgentString = "$userAgentString FundacionTaboadaApp/${BuildConfig.VERSION_NAME}"
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false

                if (scheme == "mailto") {
                    openMailInGmail(uri)
                    return true
                }

                if (scheme == "whatsapp") {
                    openWhatsAppUri(uri)
                    return true
                }

                if (scheme == "tel" || scheme == "sms") {
                    openExternalUri(uri)
                    return true
                }

                if (scheme == "https" || scheme == "http") {
                    val host = uri.host?.lowercase(Locale.ROOT)
                    if (host != null && host == allowedHost) {
                        if (scheme == "http") {
                            val httpsUri = uri.buildUpon().scheme("https").build()
                            view?.loadUrl(httpsUri.toString())
                            return true
                        }
                        return false
                    }
                    if (host == "wa.me" || host == "api.whatsapp.com") {
                        openWhatsAppHttpUri(uri)
                        return true
                    }
                    openExternalUri(uri)
                    return true
                }

                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (!url.isNullOrBlank() && url != "about:blank") {
                    lastAttemptedUrl = url
                }
                hasMainFrameError = false
                hideErrorState()
                progressBar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                progressBar.visibility = View.GONE
                swipeRefresh.isRefreshing = false
                CookieManager.getInstance().flush()
                if (!hasMainFrameError) {
                    webView.visibility = View.VISIBLE
                    syncNotificationTokenForUrl(url)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    showErrorState(
                        title = getString(R.string.error_offline_title),
                        message = getString(R.string.error_offline_message)
                    )
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                val status = errorResponse?.statusCode ?: 0
                if (request?.isForMainFrame == true && status >= 500) {
                    showErrorState(
                        title = getString(R.string.error_server_title),
                        message = getString(R.string.error_server_message, status)
                    )
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback

                val chooserIntent = buildFileChooserIntent(fileChooserParams)
                return try {
                    fileChooserLauncher.launch(chooserIntent)
                    true
                } catch (_: ActivityNotFoundException) {
                    this@MainActivity.filePathCallback?.onReceiveValue(null)
                    this@MainActivity.filePathCallback = null
                    Toast.makeText(
                        this@MainActivity,
                        R.string.error_no_file_picker,
                        Toast.LENGTH_SHORT
                    ).show()
                    false
                }
            }
        }
    }

    private fun configureBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (errorContainer.visibility == View.VISIBLE) {
                    finish()
                    return
                }

                // Si el modal de ficha de alumno está abierto, cerrarlo primero con el botón Atrás.
                webView.evaluateJavascript(
                    "(function(){" +
                        "var m=document.getElementById('studentModal');" +
                        "if(m && !m.hidden){" +
                        "var c=document.getElementById('modalCloseBtn');" +
                        "if(c){c.click();}else{m.hidden=true;}" +
                        "return true;" +
                        "}" +
                        "return false;" +
                        "})()"
                ) { result ->
                    if (result != "true") {
                        if (webView.canGoBack()) {
                            webView.goBack()
                        } else {
                            finish()
                        }
                    }
                }
            }
        })
    }

    private fun loadUrlFresh(url: String) {
        lastAttemptedUrl = url
        hideErrorState()
        webView.loadUrl(url)
    }

    private fun reloadFresh() {
        webView.clearCache(false)
        val currentUrl = webView.url
        if (hasMainFrameError || currentUrl.isNullOrBlank() || currentUrl == "about:blank") {
            loadUrlFresh(lastAttemptedUrl.ifBlank { BuildConfig.APP_START_URL })
        } else {
            hideErrorState()
            webView.reload()
        }
    }

    private fun showErrorState(title: String, message: String) {
        hasMainFrameError = true
        progressBar.visibility = View.GONE
        swipeRefresh.isRefreshing = false
        webView.visibility = View.INVISIBLE
        errorTitle.text = title
        errorMessage.text = message
        errorContainer.visibility = View.VISIBLE
    }

    private fun hideErrorState() {
        errorContainer.visibility = View.GONE
        webView.visibility = View.VISIBLE
    }

    private fun openMailInGmail(uri: Uri) {
        val sendTo = Intent(Intent.ACTION_SENDTO, uri)
        if (tryStartWithPackages(sendTo, listOf("com.google.android.gm"))) {
            return
        }
        if (tryStartActivity(Intent(Intent.ACTION_SENDTO, uri))) {
            return
        }
        openExternalUri(uri)
    }

    private fun openWhatsAppHttpUri(uri: Uri) {
        val host = uri.host?.lowercase(Locale.ROOT)
        val rawPhone = when (host) {
            "wa.me" -> uri.pathSegments.firstOrNull()
            "api.whatsapp.com" -> uri.getQueryParameter("phone")
            else -> null
        }
        val phone = rawPhone?.filter { it.isDigit() }
        if (phone.isNullOrBlank()) {
            openExternalUri(uri)
            return
        }

        val whatsappUri = Uri.Builder()
            .scheme("whatsapp")
            .authority("send")
            .appendQueryParameter("phone", phone)
            .apply {
                val text = uri.getQueryParameter("text")
                if (!text.isNullOrBlank()) {
                    appendQueryParameter("text", text)
                }
            }
            .build()

        openWhatsAppUri(whatsappUri, fallbackWebUri = uri)
    }

    private fun openWhatsAppUri(whatsappUri: Uri, fallbackWebUri: Uri? = null) {
        val intent = Intent(Intent.ACTION_VIEW, whatsappUri)
        if (tryStartWithPackages(intent, listOf("com.whatsapp", "com.whatsapp.w4b"))) {
            return
        }
        if (tryStartActivity(Intent(Intent.ACTION_VIEW, whatsappUri))) {
            return
        }
        if (fallbackWebUri != null) {
            openExternalUri(fallbackWebUri)
            return
        }
        Toast.makeText(this, R.string.error_no_external_app, Toast.LENGTH_SHORT).show()
    }

    private fun tryStartWithPackages(baseIntent: Intent, packages: List<String>): Boolean {
        for (pkg in packages) {
            val targeted = Intent(baseIntent).setPackage(pkg)
            if (tryStartActivity(targeted)) {
                return true
            }
        }
        return false
    }

    private fun tryStartActivity(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun openExternalUri(uri: Uri) {
        if (!tryStartActivity(Intent(Intent.ACTION_VIEW, uri))) {
            Toast.makeText(this, R.string.error_no_external_app, Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildFileChooserIntent(params: WebChromeClient.FileChooserParams?): Intent {
        val acceptTypes = params?.acceptTypes?.filter { it.isNotBlank() }.orEmpty()
        val wantsImage = acceptTypes.isEmpty() || acceptTypes.any { it.startsWith("image/") }

        val contentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (wantsImage) "image/*" else "*/*"
            if (acceptTypes.size > 1) {
                putExtra(Intent.EXTRA_MIME_TYPES, acceptTypes.toTypedArray())
            }
        }

        val extraIntents = mutableListOf<Intent>()
        if (wantsImage) {
            createCameraIntent()?.let { extraIntents.add(it) }
        }

        return Intent(Intent.ACTION_CHOOSER).apply {
            putExtra(Intent.EXTRA_INTENT, contentIntent)
            putExtra(Intent.EXTRA_TITLE, getString(R.string.file_chooser_title))
            if (extraIntents.isNotEmpty()) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, extraIntents.toTypedArray())
            }
        }
    }

    private fun createCameraIntent(): Intent? {
        val cameraIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        if (cameraIntent.resolveActivity(packageManager) == null) {
            return null
        }

        return try {
            val photoDir = File(cacheDir, "camera").apply { mkdirs() }
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val photoFile = File(photoDir, "foto_$timestamp.jpg")
            val photoUri = FileProvider.getUriForFile(
                this,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                photoFile
            )
            pendingCameraUri = photoUri
            cameraIntent.putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
            cameraIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            cameraIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            cameraIntent
        } catch (_: Exception) {
            pendingCameraUri = null
            null
        }
    }

    private fun extractSelectedUris(resultCode: Int, data: Intent?): Array<Uri>? {
        if (resultCode != Activity.RESULT_OK) {
            return null
        }

        val clipData = data?.clipData
        if (clipData != null && clipData.itemCount > 0) {
            return Array(clipData.itemCount) { index -> clipData.getItemAt(index).uri }
        }

        val dataUri = data?.data
        if (dataUri != null) {
            return arrayOf(dataUri)
        }

        val cameraUri = pendingCameraUri
        if (cameraUri != null) {
            return arrayOf(cameraUri)
        }

        return null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractTargetUrlFromIntent(intent)?.let { targetUrl ->
            loadUrlFresh(targetUrl)
        }
    }

    private fun isAllowedWebUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) {
            return false
        }
        val uri = url.toUri()
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
        return (scheme == "https" || scheme == "http") && host != null && host == allowedHost
    }

    private fun extractTargetUrlFromIntent(intent: Intent?): String? {
        val rawUrl = intent?.getStringExtra(NotificationHelper.EXTRA_TARGET_URL) ?: return null
        val uri = rawUrl.toUri()
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
        return if (scheme == "https" && host != null && host == allowedHost) rawUrl else null
    }

    private fun syncNotificationTokenForUrl(url: String?) {
        if (!isAllowedWebUrl(url)) {
            return
        }
        val cookies = CookieManager.getInstance().getCookie(url).orEmpty()
        networkExecutor.execute {
            val authenticated = NotificationSyncManager.refreshAuthTokenFromWebView(
                applicationContext,
                cookies
            )
            if (authenticated && !isFinishing && !isDestroyed) {
                runOnUiThread { requestNotificationPermissionIfNeeded() }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            return
        }

        if (!NotificationPrefs.wasPermissionPrompted(this) ||
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            NotificationPrefs.markPermissionPrompted(this)
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        networkExecutor.shutdown()
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }
}
