package com.example.doctranslator

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.content.res.ColorStateList
import android.graphics.Outline
import android.view.ViewOutlineProvider
import android.view.Gravity
import android.view.View
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.OpenableColumns
import android.util.Base64
import android.view.WindowInsets
import android.webkit.*
import android.widget.*
import java.io.File
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private var printer: WebView? = null
    private var upload: File? = null      // فایلی که به گوگل داده می‌شود
    private var result: File? = null      // فایل آماده برای ذخیره
    private var base = "file"
    private var to = "fa"
    private val formats = listOf("docx", "epub", "html", "txt", "pdf")
    private val rtl get() = to in listOf("fa", "ar", "he", "iw", "ur", "ps")

    private val ink = 0xFF5E403C.toInt()
    private val muted = 0xFF957C77.toInt()
    private val bg = 0xFFF5F2F0.toInt()
    private val white = 0xFFFFFFFF.toInt()
    // هر دکمه: رنگ رویه و رنگ لبه زیرین
    private val cream = 0xFFFFFDF9.toInt() to 0xFFD9CCC3.toInt()
    private val mustard = 0xFFE8AE35.toInt() to 0xFFB57F12.toInt()
    private val blue = 0xFF5F7DCB.toInt() to 0xFF3E579E.toInt()
    private val pink = 0xFFE3948A.toInt() to 0xFFB8675F.toInt()
    private lateinit var header: LinearLayout
    private lateinit var home: ScrollView
    private lateinit var saveButton: TextView
    private lateinit var pickButton: TextView
    private var picked: Uri? = null
    private var pickedName = ""
    private var targetLang = "fa"
    private var wanted = "docx"

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun shape(color: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(18).toFloat()
    }
    private fun label(t: String, size: Float = 15f, color: Int = ink) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** دکمه برجسته: با لمس، رویه روی لبه فرو می‌رود و سایه جمع می‌شود */
    private fun paint3d(v: TextView, c: Pair<Int, Int>) {
        fun layers(top: Int, bottom: Int) = LayerDrawable(arrayOf(shape(c.second), shape(c.first))).apply {
            setLayerInset(0, 0, top, 0, 0)
            setLayerInset(1, 0, top, 0, bottom)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), layers(dp(4), dp(1)))
            addState(intArrayOf(), layers(0, dp(5)))
        }
        v.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), states, null)
        v.setTextColor(if (c == cream) ink else white)
        v.setPadding(dp(12), dp(11), dp(12), dp(16))
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) =
                o.setRoundRect(0, 0, view.width, view.height, dp(18).toFloat())
        }
    }

    private fun button(t: String, color: Pair<Int, Int>, click: () -> Unit) = label(t, 16f).apply {
        paint3d(this, color)
        val view = this
        isClickable = true
        // فرو رفتن متن و تغییر سایه هنگام لمس
        stateListAnimator = StateListAnimator().apply {
            fun anim(y: Int, z: Int) = ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, dp(y).toFloat()),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Z, dp(z).toFloat())).setDuration(90)
            addState(intArrayOf(android.R.attr.state_pressed), anim(2, -2))
            addState(intArrayOf(), anim(0, 2))
        }
        elevation = dp(3).toFloat()
        setOnClickListener { click() }
    }
    private fun LinearLayout.put(v: View, width: Int = -1, height: Int = -2) =
        addView(v, LinearLayout.LayoutParams(width, height).apply { setMargins(dp(5), dp(6), dp(5), dp(6)) })

    /** ردیف‌های انتخاب رنگی، سه‌تا در هر ردیف */
    private fun chips(box: LinearLayout, items: List<Pair<String, String>>, selected: String, pick: (String) -> Unit) {
        val all = ArrayList<Pair<String, TextView>>()
        fun paint(value: String) = all.forEach { (k, v) ->
            paint3d(v, if (k == value) mustard else cream)
        }
        items.chunked(3).forEach { group ->
            val row = LinearLayout(this)
            group.forEach { (value, title) ->
                val chip = button(title, cream) { paint(value); pick(value) }
                all.add(value to chip)
                row.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
            }
            box.addView(row)
        }
        paint(selected)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        header.put(ImageView(this).apply { setImageResource(R.drawable.mascot) }, dp(120), dp(108))
        header.put(label("مترجم فایل", 24f), -2)

        status = label("ابتدا فایل را انتخاب کنید.", 14f, muted).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(24))
        }
        pickButton = button("انتخاب فایل", mustard) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK)
        }
        box.put(pickButton)
        box.put(label("زبان مقصد", 13f, muted))
        chips(box, listOf("fa" to "فارسی", "en" to "English", "ar" to "العربية",
            "tr" to "Türkçe", "de" to "Deutsch", "fr" to "Français"), targetLang) { targetLang = it }
        box.put(label("فرمت خروجی", 13f, muted))
        chips(box, formats.map { it to it.uppercase() }, wanted) { wanted = it }
        box.put(button("ترجمه", blue) { startTranslation() })
        saveButton = button("ذخیره فایل ترجمه‌شده", pink) { result?.let { askSave(it) } }
        saveButton.visibility = View.GONE
        box.put(saveButton)
        home = ScrollView(this).apply { addView(box) }

        web = WebView(this)
        setupWeb()
        web.visibility = View.GONE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(bg)
        }
        root.put(header)
        root.put(status)
        root.addView(home, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        root.setOnApplyWindowInsetsListener { v, i: WindowInsets ->
            @Suppress("DEPRECATION")
            v.setPadding(dp(10), i.systemWindowInsetTop, dp(10), i.systemWindowInsetBottom)
            i
        }
        setContentView(root)
    }

    private fun showWeb(on: Boolean) {
        web.visibility = if (on) View.VISIBLE else View.GONE
        home.visibility = if (on) View.GONE else View.VISIBLE
        header.visibility = home.visibility
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.visibility == View.VISIBLE) showWeb(false)
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun setupWeb() {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            // حالت دسکتاپ: ترجمه فایل در حالت موبایل نمایش داده نمی‌شود
            userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"
        }
        web.addJavascriptInterface(Bridge(), "Android")
        // کد گیرنده قبل از همه کدهای سایت (و داخل فریم‌ها) اجرا می‌شود
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(web, HOOK, setOf("*"))
        web.webViewClient = object : WebViewClient() {
            // فقط صفحات گوگل، چون پل جاوااسکریپت فعال است
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.scheme == "blob" || r.url.scheme == "data") { download(r.url.toString()); return true }
                return !(r.url.scheme == "https" && r.url.host.orEmpty().endsWith(".google.com"))
            }

            override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) {
                v.evaluateJavascript(HOOK, null)
            }

            override fun onPageFinished(v: WebView, url: String) {
                v.evaluateJavascript(HOOK, null)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>,
                                           p: FileChooserParams): Boolean {
                val f = upload
                if (f == null) status.text = "ابتدا به صفحه اصلی برگردید و فایل را انتخاب کنید."
                cb.onReceiveValue(f?.let { arrayOf(FileProviderLite.uri(it)) })
                if (f != null) status.text = "حالا Translate و سپس Download translation را بزنید."
                return true
            }
        }
        web.setDownloadListener { url, _, _, _, _ -> download(url) }
    }

    private fun download(url: String) {
        status.text = "در حال دریافت فایل ترجمه‌شده..."
        if (url.startsWith("http")) {
            val cookie = CookieManager.getInstance().getCookie(url)
            val agent = web.settings.userAgentString
            work {
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                if (cookie != null) c.setRequestProperty("Cookie", cookie)
                c.setRequestProperty("User-Agent", agent)
                val bytes = c.inputStream.use { it.readBytes() }
                runOnUiThread { deliver(bytes) }
            }
        } else {
            val u = org.json.JSONObject.quote(url)
            web.evaluateJavascript(HOOK + ";window._grab($u)", null)
        }
    }

    private var lastDelivery = 0L
    private val kept = LinkedHashMap<String, String>()   // آدرس blob -> محتوای آن

    /** آیا متن docx دریافتی با متن فایل ارسالی یکی است؟ */
    private fun sameText(bytes: ByteArray): Boolean = runCatching {
        fun text(f: File) = java.util.zip.ZipFile(f).use { z ->
            val xml = z.getInputStream(z.getEntry("word/document.xml")).bufferedReader().readText()
            Regex("<w:t(?: [^>]*)?>([^<]*)</w:t>").findAll(xml).joinToString("") { it.groupValues[1] }
        }
        val got = File(cacheDir, "check.docx").apply { writeBytes(bytes) }
        val original = text(upload!!)
        original.isNotBlank() && text(got) == original
    }.getOrDefault(false)

    /** فایل دریافت‌شده را به فرمت خواسته‌شده تبدیل و ذخیره می‌کند */
    private fun deliver(bytes: ByteArray) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastDelivery < 4000) return     // یک کلیک ممکن است از دو مسیر برسد
        when {
            upload?.readBytes()?.contentEquals(bytes) == true -> {
                status.text = "این فایل اصلی بود، نه ترجمه. دوباره Download translation را بزنید."
                return
            }
            upload?.extension == "docx" && sameText(bytes) -> {
                status.text = "گوگل متن را ترجمه‌نشده برگرداند. صفحه را برگردید و دوباره «ترجمه» را بزنید."
                return
            }
        }
        lastDelivery = now
        status.text = "در حال ساخت خروجی..."
            val same = upload?.extension.orEmpty()
            val ext = if (same != "docx") same else chosen
            work {
                val got = File(cacheDir, "translated").apply { writeBytes(bytes) }
                val out = File(cacheDir, "out.$ext")
                when {
                    ext == same -> got.copyTo(out, true)
                    ext == "epub" -> Rich.epub(got, to, rtl, out, base)
                    ext == "txt" -> out.writeText(org.jsoup.Jsoup.parse(Rich.html(got, to, rtl, base)).body().wholeText())
                    else -> out.writeText(Rich.html(got, to, rtl, base))
                }
                runOnUiThread { if (ext == "pdf" && upload?.extension != "pdf") printPdf(out) else askSave(out) }
            }
    }

    inner class Bridge {
        @JavascriptInterface
        fun save(data: String) {
            val bytes = Base64.decode(data, Base64.DEFAULT)
            runOnUiThread { deliver(bytes) }
        }

        /** فایل همان لحظه ساخته‌شدن، از هر قابی، نگه داشته می‌شود */
        @JavascriptInterface
        fun keep(url: String, data: String) = runOnUiThread { kept[url] = data }

        @JavascriptInterface
        fun fail(url: String, message: String) = runOnUiThread {
            status.text = "در حال دریافت فایل ترجمه‌شده..."
            web.postDelayed({
                val original = upload?.readBytes()
                // فقط فایلی که با فایل ارسالی فرق دارد پذیرفته می‌شود
                val data = kept[url] ?: kept.values.lastOrNull {
                    original == null || !Base64.decode(it, Base64.DEFAULT).contentEquals(original)
                }
                if (data != null) deliver(Base64.decode(data, Base64.DEFAULT))
                else {
                    val start = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                    status.text = "دانلود نشد: ${url.take(60)} / start=$start / $message"
                }
            }, 2000)
            Unit
        }
    }

    private var chosen = "docx"

    private fun work(job: () -> Unit) = Thread {
        try { job() } catch (e: Throwable) { runOnUiThread { status.text = "خطا: ${e.message}" } }
    }.start()

    private fun askSave(f: File) {
        result = f
        showWeb(false)
        saveButton.visibility = View.VISIBLE
        status.text = "ترجمه آماده است."
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(mime(f.extension))
            .putExtra(Intent.EXTRA_TITLE, "$base.${f.extension}"), SAVE)
    }

    private fun mime(ext: String) = when (ext) {
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "epub" -> "application/epub+zip"
        "pdf" -> "application/pdf"
        "html" -> "text/html"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    /** اگر نام به شکل «book.docx (1)» شد، آن را «book (1).docx» می‌کند */
    private fun fixName(uri: Uri, ext: String): Uri = runCatching {
        val name = contentResolver.query(uri, null, null, null, null)!!.use {
            it.moveToFirst()
            it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
        }
        val bad = Regex("(.*)\\.$ext ?(\\(\\d+\\))").matchEntire(name) ?: return@runCatching uri
        val (stem, number) = bad.destructured
        android.provider.DocumentsContract.renameDocument(contentResolver, uri, "$stem $number.$ext") ?: uri
    }.getOrDefault(uri)

    private fun open(uri: Uri, ext: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime(ext))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: android.content.ActivityNotFoundException) {
            status.text = "فایل ذخیره شد، ولی برنامه‌ای برای باز کردن $ext روی گوشی نیست."
        }
    }

    private fun printPdf(htmlFile: File) {
        status.text = "در پنجره باز شده «Save as PDF» را انتخاب کنید."
        printer = WebView(this).apply {
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, url: String) {
                    (getSystemService(PRINT_SERVICE) as PrintManager).print(
                        base, v.createPrintDocumentAdapter(base),
                        PrintAttributes.Builder().build())
                }
            }
            // پسوند فایل pdf است ولی محتوای آن html است
            loadDataWithBaseURL(null, htmlFile.readText(), "text/html", "utf-8", null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, code: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (code != RESULT_OK) return
        if (request == SAVE) {
            val f = result ?: return
            work {
                contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
                val saved = fixName(uri, f.extension)
                runOnUiThread { status.text = "فایل ذخیره شد."; open(saved, f.extension) }
            }
            return
        }
        val name = contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: return
        picked = uri
        pickedName = name
        pickButton.text = name
        saveButton.visibility = View.GONE
        status.text = "زبان و فرمت را انتخاب کنید و «ترجمه» را بزنید."
    }

    private fun startTranslation() {
        val uri = picked
        if (uri == null) { status.text = "ابتدا فایل را انتخاب کنید."; return }
        val name = pickedName
        saveButton.visibility = View.GONE
        base = name.substringBeforeLast('.')
        to = targetLang
        chosen = wanted
        status.text = "در حال آماده‌سازی..."
        upload = null
        kept.clear()
        lastDelivery = 0L
        work {
            val ext = name.substringAfterLast('.', "").lowercase()
            val src = File(cacheDir, "input")
            contentResolver.openInputStream(uri)!!.use { i -> src.outputStream().use { i.copyTo(it) } }
            val ready = File(cacheDir, if (ext in listOf("pdf", "pptx", "xlsx")) "upload.$ext" else "upload.docx")
            when (ext) {
                "pdf", "docx", "pptx", "xlsx" -> src.copyTo(ready, true)
                "epub" -> Rich.epubToDocx(src, ready)
                "html", "htm", "xhtml" -> Rich.htmlToDocx(src, ready)
                "txt", "md" -> Convert.writeDocx(Convert.fromText(src.readText()), ready)
                else -> error("فرمت $ext پشتیبانی نمی‌شود")
            }
            if (ready.length() > 10 * 1024 * 1024) error("فایل بیش از ۱۰ مگابایت است")
            runOnUiThread {
                upload = ready
                status.text = "در سایت، دکمه Browse your files را بزنید."
                showWeb(true)
                web.loadUrl("https://translate.google.com/?sl=auto&tl=$to&op=docs&hl=en")
            }
        }
    }

    private companion object {
        const val PICK = 1
        const val SAVE = 2

        // هر راهی که سایت برای دانلود blob/data استفاده کند گرفته می‌شود
        const val HOOK = """
(function(){
  if (window._grab) return;
  var store = {map:{}};
  var make = URL.createObjectURL.bind(URL);
  URL.createObjectURL = function(o){
    var u = make(o);
    store.map[u] = o;
    try {
      var skip = /^(image|video|audio|font)\/|javascript|css|html/;
      if (o instanceof Blob && o.size > 500 && !skip.test(o.type) && !/^upload\./.test(o.name || '')) {
        var k = new FileReader();
        k.onload = function(){ Android.keep(u, k.result.split(',')[1]); };
        k.readAsDataURL(o);
      }
    } catch (e) {}
    return u;
  };
  if (window.webkitURL) window.webkitURL.createObjectURL = URL.createObjectURL;
  function read(b){
    var r = new FileReader();
    r.onload = function(){ Android.save(r.result.split(',')[1]); };
    r.readAsDataURL(b);
  }
  window._grab = function(u){
    var b = store.map[u];
    if (b) { read(b); return; }
    fetch(u).then(function(r){ return r.blob(); }).then(read)
      .catch(function(e){ Android.fail(u, String(e)); });
  };
  function isFile(a){ return a && a.href && /^(blob|data):/.test(a.href); }
  var click = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function(){
    if (isFile(this)) window._grab(this.href); else click.call(this);
  };
  var send = EventTarget.prototype.dispatchEvent;
  EventTarget.prototype.dispatchEvent = function(e){
    if (e.type === 'click' && this instanceof HTMLAnchorElement && isFile(this)) {
      window._grab(this.href); return true;
    }
    return send.call(this, e);
  };
  document.addEventListener('click', function(e){
    var a = e.target.closest && e.target.closest('a');
    if (isFile(a)) { e.preventDefault(); window._grab(a.href); }
  }, true);
})()
"""
    }
}
