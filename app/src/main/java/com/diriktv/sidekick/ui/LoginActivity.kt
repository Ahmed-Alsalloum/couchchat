package com.diriktv.sidekick.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.diriktv.sidekick.R
import com.diriktv.sidekick.data.Follows
import com.diriktv.sidekick.data.KickApi
import com.diriktv.sidekick.data.PairingServer
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URLDecoder

/**
 * Signs in through kick.com itself: scan the QR code and type the login on a phone, and the TV
 * fills it into kick.com's form, which loads out of sight behind the pairing screen. ☰ brings the
 * page forward to drive it with a D-pad pointer instead (or to pass a security check).
 * Once kick.com sets a session cookie we keep it.
 */
class LoginActivity : FragmentActivity() {
    private lateinit var web: WebView
    private lateinit var cursor: ImageView
    private lateinit var statusText: TextView
    private lateinit var pairPanel: android.view.View
    /** kick.com is in front and the D-pad moves the pointer. */
    private var webShown = false
    private val ui = Handler(Looper.getMainLooper())
    private var x = 0f
    private var y = 0f
    private var checking = false
    private var lastTried: String? = null
    /** Failed looks at the account behind a finished login, and when the next one is due. */
    private var checkFailures = 0
    private var nextCheck = 0L
    /** Which of [PAGES] is loading, and since when. */
    private var pageIndex = 0
    private var pageSince = 0L
    private var pointed = false
    /** kick.com was brought forward by itself, for something only the viewer can do there. */
    private var handedOver = false
    /** The message showing says why the last login failed: a page that's ready again doesn't replace it. */
    private var keepError = false
    private var signedIn = false

    private var server: PairingServer? = null
    private var pendingLogin: Pair<String, String>? = null
    private var formReady = false
    private var workingSince = 0L
    /** Where sign-in has got to; the phone page shows the same (see [setStatus]). */
    private var state = "loading"
    /** The login was typed on the TV, so a verification code is asked for here too. */
    private var typedHere = false
    private var typing: android.app.Dialog? = null

    companion object {
        /**
         * Where sign-in happens: a plain text page of kick.com's with the same Log in button. The
         * home page brings a video player and dozens of ads, which a TV can take minutes over.
         */
        private val PAGES = listOf("https://kick.com/community-guidelines", "https://kick.com/", "https://kick.com/community-guidelines")
        /** How long a page gets to show its login form before the next one is tried. */
        private const val LOAD_MS = 35_000L
        /** How long Kick gets to answer a login or a code. */
        private const val ANSWER_MS = 25_000L

        /** Ads, trackers and video: never needed to sign in, and most of what the page loads. */
        private val SKIPPED_HOSTS = listOf(
            "doubleclick.net", "googlesyndication.com", "googletagmanager.com", "googletagservices.com", "google-analytics.com",
            "adtrafficquality.google", "amazon-adsystem.com", "criteo.com", "criteo.net", "tiktok.com", "tiktokw.us", "facebook.com",
            "facebook.net", "quora.com", "datadoghq.com", "datadoghq-browser-agent.com", "useinsider.com", "yahoo.com", "id5-sync.com",
            "rtbhouse.com", "creativecdn.com", "pubmatic.com", "rubiconproject.com", "adnxs.com", "mux.com", "live-video.net",
        )

        /**
         * Presses kick.com's Log in button while its form isn't showing, every few seconds until it
         * is. A TV's page is 960 px wide, where Kick hides the button; pressing it works all the same.
         */
        private const val OPEN_LOGIN_JS = """
            (function(){var f=document.querySelector('input[name="emailOrUsername"]');
              if((f&&f.offsetParent!==null)||Date.now()-(window.__kopen||0)<4000)return;
              var all=[].slice.call(document.querySelectorAll('[data-testid="login"]'));
              var b=all.filter(function(x){return x.offsetParent!==null})[0]||all[0];
              if(b){window.__kopen=Date.now();b.click();}})();"""

        private const val FIRST_FIELD_JS = """
            (function(){var i=document.querySelector('input[name="emailOrUsername"]');
              if(!i||i.offsetParent===null)return '';var r=i.getBoundingClientRect();
              return (r.left+Math.min(r.width/2,120))+','+(r.top+r.height/2)+','+window.devicePixelRatio;})();"""

        /** Reports what the page is showing: the login form, a verification code prompt, or an error. */
        private const val PROBE_JS = """
            (function(){function vis(e){return e&&e.offsetParent!==null}
              var f=document.querySelector('input[name="emailOrUsername"]');
              var ins=[].slice.call(document.querySelectorAll('input')).filter(function(i){
                return vis(i)&&['hidden','checkbox','password','search'].indexOf(i.type)<0&&i.name!=='emailOrUsername';});
              var code=ins.filter(function(i){return /code|otp|verif/i.test(i.name+' '+i.id+' '+(i.autocomplete||'')+' '+(i.placeholder||''))
                ||i.inputMode==='numeric'||i.maxLength===1||i.maxLength===6;});
              var err=[].slice.call(document.querySelectorAll('[role=alert],[class*="error"],[class*="danger"],[class*="destructive"]'))
                .filter(vis).map(function(e){return e.textContent.trim()}).filter(function(t){return t&&t.length<200})[0]||'';
              if(!err){var bad=document.querySelector('[aria-invalid="true"]');var msg=bad&&bad.form&&bad.form.querySelector('[id$="-form-item-message"]');
                if(vis(msg))err=msg.textContent.trim();}
              var puzzle=[].slice.call(document.querySelectorAll('iframe[src*="bframe"],iframe[src*="challenges.cloudflare.com"]')).some(function(e){
                var q=e.getBoundingClientRect();return q.width>150&&q.height>150&&q.top>-50&&getComputedStyle(e).visibility!=='hidden';});
              if(window.__kerr){err=window.__kerr;window.__kerr='';}
              return JSON.stringify({form:vis(f),code:code.length>0,error:err,puzzle:puzzle||/^just a moment/i.test(document.title)});})();"""

        /** Sets a React-controlled input's value so the page notices it. */
        private const val SET_VALUE_FN = """
            function __kset(el,v){var s=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;
              s.call(el,v);el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}
            if(!window.__kwatch){window.__kwatch=1;window.__kerr='';new MutationObserver(function(ms){ms.forEach(function(m){
              m.addedNodes.forEach(function(n){var t=(n.textContent||'').trim();
                if(t&&t.length<200&&/attempt|invalid|incorrect|wrong|error|failed|try again|not found|match/i.test(t))window.__kerr=t;});});})
              .observe(document.body,{childList:true,subtree:true});}
            function __ksubmit(el){window.__kerr='';var f=el.form;var b=f&&f.querySelector('button[type=submit]');
              if(!b){b=[].slice.call(document.querySelectorAll('button')).filter(function(x){return x.offsetParent!==null&&x.getAttribute('data-testid')!=='login'
                &&/log in|verify|continue|submit|confirm/i.test(x.textContent)}).pop();}
              if(b)b.click();else if(f&&f.requestSubmit)f.requestSubmit();}
        """
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppFonts.install(this)
        setContentView(R.layout.activity_login)
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        statusText = findViewById(R.id.pairStatus)
        pairPanel = findViewById(R.id.pairPanel)
        val frame = findViewById<FrameLayout>(R.id.webFrame)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        // The page works out of sight, so its pictures can wait until somebody looks at it.
        web.settings.blockNetworkImage = true
        web.isFocusable = true
        web.isFocusableInTouchMode = true
        web.webViewClient = object : WebViewClient() {
            // The page only ever goes to kick.com (and the security checks it embeds), so a link
            // can't lead it somewhere the typed login would then be filled into.
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                request.isForMainFrame && !isAllowedHost(request.url)

            @Deprecated("Android 6 calls this one instead")
            @Suppress("OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = !isAllowedHost(android.net.Uri.parse(url))

            override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
                val host = request.url.host?.lowercase() ?: return null
                val skip = !request.isForMainFrame && SKIPPED_HOSTS.any { host == it || host.endsWith(".$it") }
                return if (skip) android.webkit.WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) else null
            }

            override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                if (!request.isForMainFrame || signedIn) return
                formReady = false
                setStatus("error", getString(R.string.login_offline))
                // Try again shortly rather than waiting out the whole time limit.
                pageSince = SystemClock.elapsedRealtime() - LOAD_MS + 5000
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        cursor = ImageView(this).apply { setImageResource(R.drawable.ic_cursor); visibility = android.view.View.INVISIBLE }
        frame.addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(cursor, FrameLayout.LayoutParams(dp(28), dp(28)))
        frame.post {
            x = frame.width / 2f
            y = frame.height / 3f
            moveCursor(0f, 0f)
        }

        onBackPressedDispatcher.addCallback(this) {
            // With the page in front, Back steps back through it and then returns to the QR code.
            when {
                !webShown -> finish()
                web.canGoBack() && web.url?.trimEnd('/') !in PAGES.map { it.trimEnd('/') } -> web.goBack()
                else -> showWeb(false)
            }
        }
        findViewById<TextView>(R.id.typeHere).apply {
            setOnClickListener { if (state == "code") typeCode() else typeLogin() }
            requestFocus()
        }
        findViewById<TextView>(R.id.openKick).setOnClickListener { showWeb(true) }
        startPairing()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        openPage(0)
        ui.postDelayed(poll, 1500)
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        typing?.dismiss()
        server?.stop()
        web.destroy()
        super.onDestroy()
    }

    private fun openPage(index: Int) {
        pageIndex = index
        pageSince = SystemClock.elapsedRealtime()
        formReady = false
        web.loadUrl(PAGES[index])
    }

    /** No login form yet: press the button for it, move on to another page in time, and say so when none works. */
    private fun waitForForm() {
        if (webShown) return
        web.evaluateJavascript(OPEN_LOGIN_JS, null)
        val waited = SystemClock.elapsedRealtime() - pageSince
        when {
            waited > LOAD_MS && pageIndex < PAGES.lastIndex -> openPage(pageIndex + 1)
            waited > LOAD_MS -> {
                pendingLogin = null
                val version = webViewVersion()?.substringBefore('.') ?: "?"
                setStatus("error", getString(R.string.login_no_form, version))
                openPage(0) // and keep trying
            }
            waited > 12_000 && state == "loading" -> setStatus("loading", getString(R.string.login_slow))
        }
    }

    private fun webViewVersion(): String? =
        if (android.os.Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage()?.versionName
        else runCatching { packageManager.getPackageInfo("com.google.android.webview", 0).versionName }.getOrNull()

    /** Brings kick.com forward by itself, for something only the viewer can do there. */
    private fun handOver(message: Int) {
        setStatus("error", getString(message))
        if (handedOver || webShown) return
        handedOver = true
        typing?.dismiss()
        showWeb(true)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    // region phone pairing

    private fun startPairing() {
        val s = PairingServer(this, onCredentials = { u, p -> onPhoneCredentials(u, p) }, onCode = { onPhoneCode(it) },
            logo = runCatching {
                java.io.ByteArrayOutputStream().also { out ->
                    android.graphics.BitmapFactory.decodeResource(resources, R.drawable.logo_wordmark)
                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                }.toByteArray()
            }.getOrNull())
        val url = if (s.start()) s.url() else null
        val qr = findViewById<ImageView>(R.id.qr)
        val urlText = findViewById<TextView>(R.id.pairUrl)
        if (url == null) {
            s.stop()
            qr.setImageResource(R.drawable.ic_info)
            urlText.setText(R.string.login_no_network)
            return
        }
        server = s
        qr.setImageBitmap(qrBitmap(url, dp(200)))
        urlText.text = url.substringBefore("/?")
        setStatus("loading", getString(R.string.login_loading))
    }

    /** Updates both the phone page and the TV's status line. */
    private fun setStatus(state: String, message: String) {
        this.state = state
        server?.status = JSONObject().put("state", state).put("message", message)
        statusText.text = message
        statusText.setTextColor(getColor(if (state == "error") R.color.error_text else R.color.ok_green))
    }

    // region typing on the TV

    private fun typeLogin() = type(getString(R.string.tv_login_title), code = false) { user, password ->
        typedHere = true
        onPhoneCredentials(user, password)
    }

    private fun typeCode() = type(getString(R.string.tv_login_code_title), code = true) { code, _ -> onPhoneCode(code) }

    /** A small form at the top of the screen, clear of the TV's keyboard. [onDone] gets what was typed. */
    @SuppressLint("InflateParams") // a dialog's content: it has no parent yet
    private fun type(title: String, code: Boolean, onDone: (String, String) -> Unit) {
        typing?.dismiss()
        val root = layoutInflater.inflate(R.layout.dialog_tv_login, null)
        val user = root.findViewById<android.widget.EditText>(R.id.loginUser)
        val password = root.findViewById<android.widget.EditText>(R.id.loginPassword)
        val dialog = androidx.activity.ComponentDialog(this, R.style.KickSheet)
        root.findViewById<TextView>(R.id.loginDialogTitle).text = title
        if (code) {
            user.setHint(R.string.tv_login_code)
            user.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            user.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
            password.visibility = android.view.View.GONE
        }
        fun submit() {
            val u = user.text.toString().trim()
            val p = password.text.toString()
            when {
                u.isEmpty() -> user.requestFocus()
                !code && p.isEmpty() -> password.requestFocus()
                else -> { dialog.dismiss(); onDone(u, p) }
            }
        }
        for (field in listOf(user, password)) field.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        root.findViewById<TextView>(R.id.loginSubmit).setOnClickListener { submit() }
        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(android.view.Gravity.TOP)
            // A password is on screen: keep it out of screenshots and recordings.
            addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        typing = dialog
        dialog.show()
        user.requestFocus()
    }

    // endregion

    private fun onPhoneCredentials(user: String, password: String) {
        pendingLogin = user to password
        handedOver = false
        keepError = false
        if (formReady) submitPending() else setStatus("working", getString(R.string.login_waiting))
    }

    /** kick.com itself, where a login may be typed in. */
    private fun onKick(url: String?): Boolean {
        val u = url?.let { android.net.Uri.parse(it) } ?: return false
        val host = u.host?.lowercase() ?: return false
        return u.scheme == "https" && (host == "kick.com" || host.endsWith(".kick.com"))
    }

    /** Where the sign-in page may navigate: kick.com, plus the bot checks it can send you through. */
    private fun isAllowedHost(uri: android.net.Uri): Boolean {
        if (uri.scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        fun under(domain: String) = host == domain || host.endsWith(".$domain")
        return under("kick.com") || under("challenges.cloudflare.com") || under("hcaptcha.com") ||
            under("recaptcha.net") || (under("google.com") && uri.path.orEmpty().startsWith("/recaptcha"))
    }

    private fun submitPending() {
        val (user, password) = pendingLogin ?: return
        // Never type the login into anything but kick.com.
        if (!onKick(web.url)) {
            setStatus("error", getString(R.string.login_wrong_page))
            pendingLogin = null
            return
        }
        pendingLogin = null
        workingSince = System.currentTimeMillis()
        setStatus("working", getString(R.string.login_signing_in, user))
        web.evaluateJavascript(
            SET_VALUE_FN + """
            (function(){var u=document.querySelector('input[name="emailOrUsername"]');
              var p=document.querySelector('input[type="password"]');
              if(!u||!p)return 'missing';
              __kset(u,${JSONObject.quote(user)});__kset(p,${JSONObject.quote(password)});
              setTimeout(function(){__ksubmit(p)},300);return 'ok';})();""",
        ) { result ->
            if (result.contains("missing")) {
                pendingLogin = user to password
                formReady = false
            }
        }
    }

    /** A code was handed to the page and its answer isn't known yet. */
    private var codeSent = false

    private fun onPhoneCode(code: String) {
        if (!onKick(web.url)) {
            setStatus("error", getString(R.string.login_code_wrong_page))
            return
        }
        workingSince = System.currentTimeMillis()
        codeSent = true
        setStatus("working", getString(R.string.login_checking_code))
        web.evaluateJavascript(
            SET_VALUE_FN + """
            (function(){function vis(e){return e&&e.offsetParent!==null}
              var c=${JSONObject.quote(code)};
              var ins=[].slice.call(document.querySelectorAll('input')).filter(function(i){
                return vis(i)&&['hidden','checkbox','password','search'].indexOf(i.type)<0&&i.name!=='emailOrUsername';});
              if(!ins.length)return 'missing';
              var boxes=ins.filter(function(i){return i.maxLength===1});
              var box=boxes.length>1?boxes[boxes.length-1]:ins[0];
              if(boxes.length>1){boxes.forEach(function(b,n){__kset(b,c.charAt(n)||'')});}else{__kset(box,c);}
              // The page sends a complete code by itself; pressing the button too would use it twice.
              setTimeout(function(){if(box.isConnected&&!box.disabled&&!window.__kerr)__ksubmit(box)},c.length===box.maxLength||boxes.length>1?3000:300);
              return 'ok';})();""",
            null,
        )
    }

    private val poll = object : Runnable {
        override fun run() {
            checkCookie()
            probePage()
            ui.postDelayed(this, 1500)
        }
    }

    private fun probePage() {
        if (signedIn) return
        web.evaluateJavascript(PROBE_JS) { raw ->
            val json = runCatching { JSONObject(JSONObject("{\"v\":$raw}").getString("v")) }.getOrNull() ?: return@evaluateJavascript
            val error = json.optString("error")
            // The login went through and the account behind it is being looked up.
            if (checkFailures > 0 || checking) return@evaluateJavascript
            val working = state == "working" && pendingLogin == null
            val waited = System.currentTimeMillis() - workingSince
            when {
                json.optBoolean("code") -> if (state != "code" && (state != "working" || waited > 5000 || !codeSent)) {
                    val first = !codeSent
                    codeSent = false
                    setStatus("code", if (!first && error.isNotBlank()) error
                        else getString(if (typedHere) R.string.tv_login_code_sent else R.string.login_enter_code))
                    if (first && typedHere && !webShown) typeCode()
                }
                working && error.isNotBlank() -> setStatus("error", error)
                json.optBoolean("puzzle") -> handOver(R.string.login_puzzle)
                working && waited > ANSWER_MS -> handOver(R.string.login_no_answer)
                json.optBoolean("form") -> {
                    val wasReady = formReady
                    formReady = true
                    if (!pointed) { pointed = true; pointAtFirstField(attempt = 0) }
                    if (pendingLogin != null) submitPending()
                    else if (state == "loading" || (!wasReady && !keepError)) setStatus("ready", getString(R.string.login_scan))
                }
                !working && state != "code" -> waitForForm()
            }
        }
    }

    // endregion

    // region pointer

    private fun showWeb(show: Boolean) {
        webShown = show
        if (show) web.settings.blockNetworkImage = false else pageSince = SystemClock.elapsedRealtime()
        pairPanel.visibility = if (show) android.view.View.GONE else android.view.View.VISIBLE
        cursor.visibility = if (show) android.view.View.VISIBLE else android.view.View.INVISIBLE
        if (show) web.requestFocus() else findViewById<android.view.View>(R.id.typeHere).requestFocus()
    }

    /** Waits for the login form to show up, then parks the pointer on its first field. */
    private fun pointAtFirstField(attempt: Int) {
        if (attempt > 90 || isFinishing) return
        web.evaluateJavascript(FIRST_FIELD_JS) { result ->
            val parts = result.trim('"').split(',').mapNotNull { it.toFloatOrNull() }
            if (parts.size == 3) {
                x = parts[0] * parts[2]
                y = parts[1] * parts[2]
                moveCursor(0f, 0f)
            } else {
                ui.postDelayed({ pointAtFirstField(attempt + 1) }, 1000)
            }
        }
    }

    private fun moveCursor(dx: Float, dy: Float) {
        val w = web.width.toFloat()
        val h = web.height.toFloat()
        x += dx
        y += dy
        // Pushing past the top/bottom edge scrolls the page.
        if (y < 0) { web.scrollBy(0, y.toInt()); y = 0f }
        if (h > 0 && y > h - 4) { web.scrollBy(0, (y - h + 4).toInt()); y = h - 4 }
        x = x.coerceIn(0f, (w - 4).coerceAtLeast(0f))
        cursor.translationX = x
        cursor.translationY = y
    }

    private fun click() {
        if (!web.hasFocus()) web.requestFocus()
        val t = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN to t, MotionEvent.ACTION_UP to t + 60).forEach { (action, time) ->
            val ev = MotionEvent.obtain(t, time, action, x, y, 0)
            ev.source = InputDevice.SOURCE_TOUCHSCREEN
            web.dispatchTouchEvent(ev)
            ev.recycle()
        }
    }

    // Overriding Activity.dispatchKeyEvent is standard; lint trips on AndroidX's restricted override of it.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_UP) showWeb(!webShown)
            return true
        }
        if (!webShown) return super.dispatchKeyEvent(event)
        val step = dp(14) * (1 + (event.repeatCount / 3).coerceAtMost(4)).toFloat()
        val handled = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (event.action == KeyEvent.ACTION_DOWN) moveCursor(-step, 0f); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (event.action == KeyEvent.ACTION_DOWN) moveCursor(step, 0f); true }
            KeyEvent.KEYCODE_DPAD_UP -> { if (event.action == KeyEvent.ACTION_DOWN) moveCursor(0f, -step); true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (event.action == KeyEvent.ACTION_DOWN) moveCursor(0f, step); true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) click()
                true
            }
            else -> false
        }
        return handled || super.dispatchKeyEvent(event)
    }

    // endregion

    private fun checkCookie() {
        if (checking || signedIn || SystemClock.elapsedRealtime() < nextCheck) return
        val cookies = CookieManager.getInstance().getCookie("https://kick.com") ?: return
        val raw = cookies.split(';').map { it.trim() }
            .firstOrNull { it.startsWith("session_token=") }?.substringAfter('=') ?: return
        val token = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        if (token.isBlank() || token == lastTried) return
        checking = true
        lifecycleScope.launch {
            val answer = KickApi.account(token)
            checking = false
            val me = answer.account
            when {
                me != null -> onSignedIn(token, me.first, me.second)
                // Left over from an earlier sign-in that has since ended: not this one.
                // (Kick answers an ended session with either a 401 or an empty account.)
                (answer.code == 401 || answer.code == 200) && state != "working" && checkFailures == 0 -> forget(token)
                else -> {
                    // Logged in, but the account didn't come back: that may well pass, so keep asking.
                    checkFailures++
                    nextCheck = SystemClock.elapsedRealtime() + (2000L * checkFailures).coerceAtMost(10_000)
                    if (checkFailures < 6) {
                        setStatus("working", getString(R.string.login_checking_account, answer.code))
                    } else {
                        checkFailures = 0
                        forget(token)
                        setStatus("error", getString(R.string.login_account_failed, answer.code))
                        keepError = true
                        openPage(0)
                    }
                }
            }
        }
    }

    /** Drops a session that doesn't work, so kick.com shows its login form again. */
    private fun forget(token: String) {
        lastTried = token
        val cookies = CookieManager.getInstance()
        for (domain in listOf("", "; Domain=.kick.com")) {
            cookies.setCookie("https://kick.com", "session_token=; Path=/$domain; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Secure")
        }
    }

    private fun onSignedIn(token: String, name: String, avatar: String?) {
        signedIn = true
        typing?.dismiss()
        Follows.signIn(this, token, name, avatar)
        CookieManager.getInstance().flush()
        setStatus("done", getString(R.string.login_done, name))
        Toast.makeText(this, getString(R.string.signed_in_as, name), Toast.LENGTH_LONG).show()
        setResult(RESULT_OK)
        // Give the phone a moment to see the success message before the server stops.
        ui.postDelayed({ finish() }, 3000)
    }
}
