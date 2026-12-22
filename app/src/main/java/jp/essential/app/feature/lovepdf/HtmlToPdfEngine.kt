package jp.essential.app.feature.lovepdf

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * HTML ファイルまたは HTTPS Web サイトを A4 マルチページ PDF へ変換するエンジン。
 */
internal object HtmlToPdfEngine {

    private const val WEB_A4_WIDTH_PX = 794
    private const val WEB_A4_HEIGHT_PX = 1123
    private const val PDF_A4_WIDTH_PT = 595
    private const val PDF_A4_HEIGHT_PT = 842
    private const val PAGE_MARGIN_PX = 36

    @Volatile
    private var wholeDocEnabled = false

    fun ensureWholeDocumentDrawEnabled() {
        if (!wholeDocEnabled) {
            runCatching { WebView.enableSlowWholeDocumentDraw() }
            wholeDocEnabled = true
        }
    }

    /** ユーザー入力 URL を正規化・検証する（HTTPS のみ許可）。 */
    fun normalizeAndValidateUrl(rawInput: String): String {
        val trimmed = rawInput.trim()
        require(trimmed.isNotEmpty()) { "URL を入力してください" }
        val normalized = if (!trimmed.contains("://")) "https://$trimmed" else trimmed
        val uri = Uri.parse(normalized)
        val scheme = uri.scheme?.lowercase().orEmpty()
        require(scheme == "https") {
            if (scheme == "http") "セキュリティ設定により https:// の URL のみ読み込めます"
            else "有効な https:// URL を入力してください"
        }
        val host = uri.host.orEmpty().lowercase()
        require(host.isNotBlank() && !isBlockedInternalHost(host)) {
            "有効な外部サイトの URL を入力してください"
        }
        return uri.toString()
    }

    /** SSRF 対策としてループバック・プライベート IP・リンクローカルホストを拒否する。 */
    internal fun isBlockedInternalHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase().removePrefix("[").removeSuffix("]")
        if (host.isEmpty() || host == "localhost" || host == "::1" || host == "0.0.0.0" || host.endsWith(".local")) {
            return true
        }
        val ipv4 = host.split('.')
        if (ipv4.size == 4 && ipv4.all { it.toIntOrNull() in 0..255 }) {
            val a = ipv4[0].toInt()
            val b = ipv4[1].toInt()
            if (a == 127 || a == 10 || a == 0) return true
            if (a == 169 && b == 254) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
        }
        if (host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:")) return true
        return false
    }

    /** 参照した HTML ファイルからテキストを読み込む。 */
    suspend fun readHtmlFromUri(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("HTML ファイルを開けませんでした")
        require(bytes.size <= 16 * 1024 * 1024) { "HTML ファイルが大きすぎます（上限 16MB）" }
        String(bytes, Charsets.UTF_8)
    }

    /**
     * WebView で URL または HTML を読み込み、A4 マルチページ PDF ファイルを生成する。
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun convertToPdf(
        context: Context,
        url: String? = null,
        rawHtml: String? = null,
        suggestedOutputName: String = "Essential-Web.pdf",
    ): PdfTempOutput {
        require(!url.isNullOrBlank() || !rawHtml.isNullOrBlank()) { "URL または HTML を指定してください" }
        val validatedUrl = url?.let(::normalizeAndValidateUrl)
        val outFile = File(context.cacheDir, "Essential-html-${UUID.randomUUID()}.pdf")

        return withContext(Dispatchers.Main) {
            ensureWholeDocumentDrawEnabled()
            val pageFinished = CompletableDeferred<Unit>()
            val webView = WebView(context).apply {
                setBackgroundColor(Color.WHITE)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.defaultTextEncodingName = "utf-8"
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val s = request.url.scheme?.lowercase()
                        return s != "https" && s != "about" && s != "data"
                    }

                    override fun onPageFinished(view: WebView, loadedUrl: String?) {
                        if (!pageFinished.isCompleted) pageFinished.complete(Unit)
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        if (request.isForMainFrame && !pageFinished.isCompleted) {
                            pageFinished.completeExceptionally(
                                IllegalStateException("ページを読み込めませんでした（${error.description}）"),
                            )
                        }
                    }
                }
            }

            try {
                val widthSpec = View.MeasureSpec.makeMeasureSpec(WEB_A4_WIDTH_PX, View.MeasureSpec.EXACTLY)
                val heightSpec = View.MeasureSpec.makeMeasureSpec(WEB_A4_HEIGHT_PX, View.MeasureSpec.EXACTLY)
                webView.measure(widthSpec, heightSpec)
                webView.layout(0, 0, WEB_A4_WIDTH_PX, WEB_A4_HEIGHT_PX)

                if (validatedUrl != null) {
                    webView.loadUrl(validatedUrl)
                } else {
                    webView.loadDataWithBaseURL("https://essential.local/", rawHtml!!, "text/html", "utf-8", null)
                }

                withTimeout(25_000L) { pageFinished.await() }
                // 画像や Web フォントの描画落ち着きを待機する。
                delay(650L)

                val layoutJson = evaluatePageMetrics(webView)
                val contentHeight = max(WEB_A4_HEIGHT_PX, layoutJson.first.coerceAtMost(WEB_A4_HEIGHT_PX * 40))
                val breakCandidates = layoutJson.second

                val fullWidthSpec = View.MeasureSpec.makeMeasureSpec(WEB_A4_WIDTH_PX, View.MeasureSpec.EXACTLY)
                val fullHeightSpec = View.MeasureSpec.makeMeasureSpec(contentHeight, View.MeasureSpec.EXACTLY)
                webView.measure(fullWidthSpec, fullHeightSpec)
                webView.layout(0, 0, WEB_A4_WIDTH_PX, contentHeight)
                // 再レイアウト反映を 1 フレーム待つ。
                delay(180L)

                val pageSlices = computePageSlices(contentHeight, breakCandidates)
                val scale = PDF_A4_WIDTH_PT.toFloat() / WEB_A4_WIDTH_PX.toFloat()

                val document = PdfDocument()
                try {
                    pageSlices.forEachIndexed { idx, (sliceTop, sliceBottom) ->
                        val pageInfo = PdfDocument.PageInfo.Builder(PDF_A4_WIDTH_PT, PDF_A4_HEIGHT_PT, idx + 1).create()
                        val page = document.startPage(pageInfo)
                        val canvas: Canvas = page.canvas
                        canvas.drawColor(Color.WHITE)
                        canvas.save()
                        val clipBottomPt = ((sliceBottom - sliceTop) * scale).coerceAtMost(PDF_A4_HEIGHT_PT.toFloat())
                        canvas.clipRect(0f, 0f, PDF_A4_WIDTH_PT.toFloat(), clipBottomPt)
                        canvas.scale(scale, scale)
                        canvas.translate(0f, -sliceTop.toFloat())
                        webView.draw(canvas)
                        canvas.restore()
                        document.finishPage(page)
                    }
                    withContext(Dispatchers.IO) {
                        FileOutputStream(outFile).use { document.writeTo(it) }
                    }
                } finally {
                    document.close()
                }

                val size = outFile.length()
                check(size > 0L) { "PDF を生成できませんでした" }
                PdfTempOutput(
                    filePath = outFile.absolutePath,
                    suggestedName = suggestedOutputName,
                    mimeType = "application/pdf",
                    pageCount = pageSlices.size,
                    sizeBytes = size,
                )
            } finally {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    /** Android 標準の印刷／PDF 保存ダイアログ経由で Web ページを印刷出力したい場合の補助機能。 */
    fun launchSystemPrintForWebView(context: Context, webView: WebView, jobName: String) {
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val adapter = webView.createPrintDocumentAdapter(jobName)
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()
        manager.print(jobName, adapter, attrs)
    }

    private suspend fun evaluatePageMetrics(webView: WebView): Pair<Int, List<Int>> {
        val deferred = CompletableDeferred<Pair<Int, List<Int>>>()
        val script = """
            (function() {
                var body = document.body;
                var docEl = document.documentElement;
                var h = Math.max(
                    body ? body.scrollHeight : 0,
                    docEl ? docEl.scrollHeight : 0,
                    body ? body.offsetHeight : 0,
                    docEl ? docEl.offsetHeight : 0
                );
                var pts = [];
                var els = document.querySelectorAll('h1,h2,h3,h4,p,li,tr,blockquote,pre,img,section,article');
                for (var i = 0; i < els.length && pts.length < 600; i++) {
                    var r = els[i].getBoundingClientRect();
                    if (r.height > 6 && r.top > 0) {
                        pts.push(Math.round(r.top + window.scrollY));
                    }
                }
                return JSON.stringify({ height: h, breaks: pts });
            })();
        """.trimIndent()

        Handler(Looper.getMainLooper()).post {
            webView.evaluateJavascript(script) { raw ->
                runCatching {
                    val unquoted = org.json.JSONTokener(raw ?: "{}").nextValue()?.toString().orEmpty()
                    val obj = org.json.JSONObject(if (unquoted.startsWith("{")) unquoted else "{}")
                    val h = obj.optInt("height", WEB_A4_HEIGHT_PX).coerceAtLeast(WEB_A4_HEIGHT_PX)
                    val arr: JSONArray? = obj.optJSONArray("breaks")
                    val breaks = ArrayList<Int>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            breaks.add(arr.optInt(i))
                        }
                    }
                    deferred.complete(h to breaks.distinct().sorted())
                }.onFailure {
                    deferred.complete(WEB_A4_HEIGHT_PX to emptyList())
                }
            }
        }
        return withTimeout(5_000L) { deferred.await() }
    }

    /** 要素の上端でなるべく切れないように各ページのスライス [topPx, bottomPx) を決定する。 */
    internal fun computePageSlices(totalHeightPx: Int, breakCandidates: List<Int>): List<Pair<Int, Int>> {
        val maxPageSpan = WEB_A4_HEIGHT_PX - PAGE_MARGIN_PX
        val slices = ArrayList<Pair<Int, Int>>()
        var currentTop = 0
        var guard = 0
        while (currentTop < totalHeightPx && guard++ < 60) {
            val idealEnd = currentTop + WEB_A4_HEIGHT_PX
            if (idealEnd >= totalHeightPx) {
                slices.add(currentTop to totalHeightPx)
                break
            }
            val safeCut = breakCandidates.lastOrNull {
                it in (currentTop + (maxPageSpan * 0.55f).roundToInt())..(currentTop + maxPageSpan)
            } ?: idealEnd
            slices.add(currentTop to safeCut)
            currentTop = safeCut
        }
        return slices.ifEmpty { listOf(0 to totalHeightPx) }
    }
}
