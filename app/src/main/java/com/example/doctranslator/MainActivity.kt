package com.example.doctranslator

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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

    private val ink = 0xFF6B5248.toInt()
    private val cream = 0xFFF7ECDF.toInt()
    private val coral = 0xFFEF8A73.toInt()
    private val blue = 0xFFB7C9DB.toInt()
    private val paper = 0xFFFFF8F0.toInt()
    private lateinit var header: LinearLayout
    private lateinit var home: ScrollView
    private lateinit var saveButton: TextView
    private var targetLang = "fa"
    private var wanted = "docx"

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun round(color: Int, stroke: Boolean = true) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(22).toFloat()
        if (stroke) setStroke(dp(2), ink)
    }
    private fun label(t: String, size: Float = 16f) = TextView(this).apply {
        text = t; textSize = size; setTextColor(ink); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private fun button(t: String, color: Int, click: () -> Unit) = label(t).apply {
        background = round(color)
        setPadding(dp(18), dp(12), dp(18), dp(12))
        isClickable = true
        setOnClickListener { click() }
    }
    private fun LinearLayout.put(v: View, width: Int = -1, height: Int = -2) =
        addView(v, LinearLayout.LayoutParams(width, height).apply { setMargins(dp(5), dp(6), dp(5), dp(6)) })

    /** ردیف‌های انتخاب رنگی، سه‌تا در هر ردیف */
    private fun chips(box: LinearLayout, items: List<Pair<String, String>>, selected: String, pick: (String) -> Unit) {
        val all = ArrayList<Pair<String, TextView>>()
        fun paint(value: String) = all.forEach { (k, v) -> v.background = round(if (k == value) blue else paper) }
        items.chunked(3).forEach { group ->
            val row = LinearLayout(this)
            group.forEach { (value, title) ->
                val chip = button(title, paper) { paint(value); pick(value) }
                all.add(value to chip)
                row.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
            }
            box.addView(row)
        }
        paint(selected)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = cream
        window.navigationBarColor = cream
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = round(coral)
            setPadding(dp(12), dp(8), dp(12), dp(16))
        }
        header.put(ImageView(this).apply { setImageResource(R.drawable.ic_fg) }, dp(150), dp(150))
        header.put(label("سلام! چی ترجمه کنیم؟", 22f))

        status = label("اول زبان و فرمت رو انتخاب کن 🐾", 15f).apply {
            background = round(paper)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(24))
        }
        box.put(label("ترجمه به", 18f))
        chips(box, listOf("fa" to "فارسی", "en" to "English", "ar" to "العربية",
            "tr" to "Türkçe", "de" to "Deutsch", "fr" to "Français"), targetLang) { targetLang = it }
        box.put(label("تحویل با فرمت", 18f))
        chips(box, formats.map { it to it.uppercase() }, wanted) { wanted = it }
        box.put(button("📄  انتخاب فایل", coral) {
            saveButton.visibility = View.GONE
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK)
        })
        saveButton = button("💾  ذخیره فایل ترجمه‌شده", blue) { result?.let { askSave(it) } }
        saveButton.visibility = View.GONE
        box.put(saveButton)
        home = ScrollView(this).apply { addView(box) }

        web = WebView(this)
        setupWeb()
        web.visibility = View.GONE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(cream)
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
        web.webViewClient = object : WebViewClient() {
            // فقط صفحات گوگل، چون پل جاوااسکریپت فعال است
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
                !(r.url.scheme == "https" && r.url.host.orEmpty().endsWith(".google.com"))

            override fun onPageFinished(v: WebView, url: String) {
                // blobها را نگه می‌داریم تا بعداً قابل دانلود باشند
                v.evaluateJavascript("if(!window._b){window._b={};var f=URL.createObjectURL.bind(URL);" +
                        "URL.createObjectURL=function(o){var u=f(o);window._b[u]=o;return u}}", null)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>,
                                           p: FileChooserParams): Boolean {
                val f = upload
                if (f == null) status.text = "برگرد و اول «انتخاب فایل» رو بزن."
                cb.onReceiveValue(f?.let { arrayOf(FileProviderLite.uri(it)) })
                if (f != null) status.text = "حالا Translate و سپس Download translation را بزنید."
                return true
            }
        }
        web.setDownloadListener { url, _, _, _, _ ->
            val u = org.json.JSONObject.quote(url)
            web.evaluateJavascript("(async()=>{var b=(window._b||{})[$u]||await(await fetch($u)).blob();" +
                    "var r=new FileReader();r.onload=()=>Android.save(r.result.split(',')[1]);r.readAsDataURL(b)})()", null)
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun save(data: String) {
            runOnUiThread { status.text = "در حال ساخت خروجی..." }
            val same = upload?.extension.orEmpty()
            val ext = if (same != "docx") same else chosen
            work {
                val got = File(cacheDir, "translated").apply { writeBytes(Base64.decode(data, Base64.DEFAULT)) }
                val out = File(cacheDir, "out.$ext")
                when {
                    ext == same -> got.copyTo(out, true)
                    ext == "epub" -> Rich.epub(got, to, rtl, out)
                    ext == "txt" -> out.writeText(org.jsoup.Jsoup.parse(Rich.html(got, to, rtl)).body().wholeText())
                    else -> out.writeText(Rich.html(got, to, rtl))
                }
                runOnUiThread { if (ext == "pdf" && upload?.extension != "pdf") printPdf(out) else askSave(out) }
            }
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
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "$base.$to.${f.extension}"), SAVE)
    }

    private fun printPdf(htmlFile: File) {
        status.text = "در پنجره باز شده «Save as PDF» را انتخاب کنید."
        printer = WebView(this).apply {
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, url: String) {
                    (getSystemService(PRINT_SERVICE) as PrintManager).print(
                        "$base.$to", v.createPrintDocumentAdapter("$base.$to"),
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
                runOnUiThread { status.text = "هورا! ذخیره شد 🎉" }
            }
            return
        }
        val name = contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: return
        base = name.substringBeforeLast('.')
        to = targetLang
        chosen = wanted
        status.text = "در حال آماده‌سازی..."
        upload = null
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

    private companion object { const val PICK = 1; const val SAVE = 2 }
}
