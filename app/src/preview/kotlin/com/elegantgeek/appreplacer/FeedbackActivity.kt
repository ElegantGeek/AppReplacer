package com.elegantgeek.appreplacer

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * 反馈表单用系统 WebView 在应用内打开。
 *
 * 这里只承载外部 WPS 表单，不是应用自己的 UI，也没有把任何 HTML
 * 预览塞进 APK；表单填完后直接在当前页面提交。
 */
class FeedbackActivity : Activity() {

    companion object {
        const val FORM_URL = "https://yunbiz.wps.cn/c/collect/cWnVfCoOzv4"
        private const val FILE_CHOOSER_REQUEST = 4098
    }

    private lateinit var skin: Skin
    private lateinit var web: WebView
    private lateinit var progress: ProgressBar
    private lateinit var error: TextView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pageError = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        skin = Skin(nightOf(this, Store.themeMode(this)))
        Log.add("Feedback WebView opened")

        window.statusBarColor = skin.bg
        window.navigationBarColor = skin.bg
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                window.insetsController?.setSystemBarsAppearance(
                    if (skin.night) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                )
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                if (skin.night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }

        val root = FrameLayout(this).apply { setBackgroundColor(skin.bg) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(14f), dpi(7f), dpi(14f), dpi(7f))
        }
        val back = TextView(this).apply {
            text = "←"
            setTextSize(20f)
            setTextColor(skin.ink)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            contentDescription = "返回"
            background = GradientDrawable().apply {
                cornerRadius = dpi(19f).toFloat()
                setColor(if (skin.night) 0x1FFFFFFF else 0x0F000000)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onBackPressed() }
        }
        top.addView(back, LinearLayout.LayoutParams(dpi(38f), dpi(38f)))
        top.addView(TextView(this).apply {
            text = "反馈"
            setTextSize(17f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dpi(12f), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(top, LinearLayout.LayoutParams(-1, dpi(52f)))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(skin.accent)
            backgroundTintList = ColorStateList.valueOf(skin.hair)
            visibility = View.VISIBLE
        }
        column.addView(progress, LinearLayout.LayoutParams(-1, dpi(2f)))

        val host = FrameLayout(this).apply { setBackgroundColor(skin.bg) }
        web = WebView(this).apply {
            setBackgroundColor(skin.bg)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadsImagesAutomatically = true
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = false
                displayZoomControls = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                userAgentString = "$userAgentString AppReplacer/${Update.currentVersion(this@FeedbackActivity)}"
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") return false
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    this@FeedbackActivity.progress.visibility = View.GONE
                    if (!pageError) this@FeedbackActivity.error.visibility = View.GONE
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame != false) showLoadError()
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: android.webkit.WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 400) {
                        showLoadError()
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    this@FeedbackActivity.progress.progress = newProgress
                    this@FeedbackActivity.progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    this@FeedbackActivity.fileCallback?.onReceiveValue(null)
                    this@FeedbackActivity.fileCallback = filePathCallback
                    val pick = runCatching {
                        fileChooserParams?.createIntent()
                            ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" }
                    }.getOrNull()
                    if (pick == null) {
                        filePathCallback?.onReceiveValue(null)
                        this@FeedbackActivity.fileCallback = null
                        return false
                    }
                    return runCatching {
                        startActivityForResult(Intent.createChooser(pick, "选择文件"), FILE_CHOOSER_REQUEST)
                        true
                    }.getOrElse {
                        filePathCallback?.onReceiveValue(null)
                        this@FeedbackActivity.fileCallback = null
                        false
                    }
                }
            }
        }
        host.addView(web, FrameLayout.LayoutParams(-1, -1))
        error = TextView(this).apply {
            text = "加载失败，点这里重试"
            setTextSize(14f)
            setTextColor(skin.soft)
            gravity = Gravity.CENTER
            isClickable = true
            visibility = View.GONE
            setBackgroundColor(skin.bg)
            setOnClickListener { loadForm() }
        }
        host.addView(error, FrameLayout.LayoutParams(-1, -1))
        column.addView(host, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        loadForm()
    }

    private fun loadForm() {
        pageError = false
        error.visibility = View.GONE
        progress.progress = 0
        progress.visibility = View.VISIBLE
        web.loadUrl(FORM_URL)
    }

    private fun showLoadError() {
        pageError = true
        progress.visibility = View.GONE
        error.visibility = View.VISIBLE
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == FILE_CHOOSER_REQUEST) {
            val callback = fileCallback
            fileCallback = null
            callback?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            )
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (this::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        if (this::web.isInitialized) {
            runCatching {
                web.stopLoading()
                web.loadUrl("about:blank")
                web.clearHistory()
                web.removeAllViews()
                web.destroy()
            }
        }
        super.onDestroy()
    }

    private fun dpi(v: Float): Int = (v * resources.displayMetrics.density).toInt()
}
