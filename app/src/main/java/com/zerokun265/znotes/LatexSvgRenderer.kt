package com.zerokun265.znotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.ceil

data class RenderedLatex(
    val latex: String,
    val svgMarkup: String,
    val pngBytes: ByteArray,
    val aspectRatio: Float
)

/**
 * 100% offline LaTeX -> standalone SVG + crisp transparent PNG renderer backed by
 * bundled MathJax 3 (`assets/mathjax/tex-svg.js`, Apache-2.0).
 *
 * Uses a single lazily-created offscreen WebView to compile LaTeX into pure SVG paths
 * (no external fonts, crisp at 900% zoom, embeddable directly into SVG exports) and
 * captures a tight-cropped high-DPI transparent PNG for zero-overhead native GPU canvas
 * rendering inside `PageRenderer`.
 */
object LatexSvgRenderer {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var sharedWebView: WebView? = null
    private var ready = false
    private val queue = ArrayDeque<RenderJob>()
    private var activeJob: RenderJob? = null
    private var activeTimeoutRunnable: Runnable? = null
    private var jobCounter = 0L

    private data class RenderJob(
        val id: Long,
        val context: Context,
        val latex: String,
        val colorInt: Int,
        val onResult: (RenderedLatex?) -> Unit
    )

    fun render(
        context: Context,
        latex: String,
        colorInt: Int = Color.parseColor("#FF111827"),
        onResult: (RenderedLatex?) -> Unit
    ) {
        val clean = latex.trim()
        if (clean.isEmpty()) {
            mainHandler.post { onResult(null) }
            return
        }
        mainHandler.post {
            queue.addLast(RenderJob(++jobCounter, context.applicationContext, clean, colorInt, onResult))
            ensureWebView(context.applicationContext)
            pumpNext()
        }
    }

    private fun resetWebViewAndFailActive(appCtx: Context?) {
        activeTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        activeTimeoutRunnable = null
        val failed = activeJob
        activeJob = null
        ready = false
        val old = sharedWebView
        sharedWebView = null
        if (old != null) {
            runCatching {
                old.stopLoading()
                old.destroy()
            }
        }
        failed?.onResult(null)
        if (queue.isNotEmpty() && appCtx != null) {
            ensureWebView(appCtx)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun ensureWebView(appCtx: Context) {
        if (sharedWebView != null) return
        val wv = WebView(appCtx).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            settings.domStorageEnabled = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = false
            layout(0, 0, 2800, 1400)
        }
        wv.addJavascriptInterface(object {
            @JavascriptInterface
            fun onMathJaxReady() {
                mainHandler.post {
                    ready = true
                    pumpNext()
                }
            }

            @JavascriptInterface
            fun onSvgRendered(svg: String, cssW: Float, cssH: Float, dpr: Float) {
                mainHandler.post {
                    captureRenderedSvg(wv, svg, cssW, cssH, dpr)
                }
            }

            @JavascriptInterface
            fun onRenderError(err: String) {
                mainHandler.post {
                    activeTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                    activeTimeoutRunnable = null
                    val finished = activeJob
                    activeJob = null
                    finished?.onResult(null)
                    pumpNext()
                }
            }
        }, "ZNotesMathBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                mainHandler.post {
                    resetWebViewAndFailActive(appCtx)
                }
                return true
            }
        }
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8"/>
              <style>
                html, body { margin:0; padding:0; width:10000px; height:4000px; background:transparent; overflow:visible; }
                #out { position:fixed; left:0; top:0; display:inline-block; white-space:nowrap; padding:16px; color:#111827; font-size:112px; line-height:1.15; }
                #out svg { display:block; shape-rendering:geometricPrecision; }
                mjx-assistive-mml { display:none !important; }
              </style>
              <script>
                window.MathJax = {
                  tex: {
                    inlineMath: [['$', '$']],
                    displayMath: [['$$', '$$']],
                    packages: {'[+]': ['ams', 'boldsymbol', 'color']}
                  },
                  svg: { fontCache: 'none' },
                  options: { enableMenu: false, menuOptions: { settings: { assistiveMml: false } } },
                  startup: {
                    pageReady: function() {
                      if (window.ZNotesMathBridge) ZNotesMathBridge.onMathJaxReady();
                    }
                  }
                };
              </script>
              <script src="file:///android_asset/mathjax/tex-svg.js"></script>
            </head>
            <body>
              <div id="out"></div>
              <script>
                function renderFormula(latex, cssColor) {
                  try {
                    var out = document.getElementById('out');
                    out.innerHTML = '';
                    out.style.color = cssColor;
                    out.style.fontSize = '112px';
                    var node = MathJax.tex2svg(latex, { display: true });
                    var svg = node.querySelector('svg');
                    if (!svg) {
                      ZNotesMathBridge.onRenderError('no svg');
                      return;
                    }
                    svg.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
                    out.appendChild(svg);

                    var dpr = window.devicePixelRatio || 1;
                    var rect = out.getBoundingClientRect();
                    var maxCssW = Math.floor(2700 / dpr);
                    var maxCssH = Math.floor(1320 / dpr);
                    var fit = Math.min(1.0, maxCssW / Math.max(1, rect.width), maxCssH / Math.max(1, rect.height));
                    if (fit < 0.99) {
                      var scaledFont = Math.max(20, Math.floor(112 * fit));
                      out.style.fontSize = scaledFont + 'px';
                      rect = out.getBoundingClientRect();
                    }

                    var w = Math.max(24, Math.ceil(rect.width) + 8);
                    var h = Math.max(24, Math.ceil(rect.height) + 8);
                    var markup = svg.outerHTML;
                    setTimeout(function() {
                      ZNotesMathBridge.onSvgRendered(markup, w, h, dpr);
                    }, 40);
                  } catch (e) {
                    ZNotesMathBridge.onRenderError(String(e));
                  }
                }
              </script>
            </body>
            </html>
        """.trimIndent()
        wv.loadDataWithBaseURL("file:///android_asset/mathjax/", html, "text/html", "UTF-8", null)
        sharedWebView = wv
    }

    private fun pumpNext() {
        if (!ready || activeJob != null) return
        val next = queue.removeFirstOrNull() ?: return
        val wv = sharedWebView ?: return
        activeJob = next

        val timeout = Runnable {
            if (activeJob?.id == next.id) {
                activeTimeoutRunnable = null
                activeJob = null
                next.onResult(null)
                pumpNext()
            }
        }
        activeTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        activeTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, 6500L)

        val hexColor = String.format("#%06X", next.colorInt and 0xFFFFFF)
        val jsLiteral = JSONObject.quote(next.latex)
        wv.evaluateJavascript("renderFormula($jsLiteral, '$hexColor');", null)
    }

    private fun captureRenderedSvg(wv: WebView, svg: String, cssW: Float, cssH: Float, dpr: Float) {
        val job = activeJob
        if (job == null) {
            pumpNext()
            return
        }
        val effectiveDpr = dpr.coerceIn(1f, 4.0f)
        val pxW = (ceil(cssW * effectiveDpr).toInt() + 16).coerceIn(96, 2880)
        val pxH = (ceil(cssH * effectiveDpr).toInt() + 16).coerceIn(64, 1440)

        wv.measure(
            View.MeasureSpec.makeMeasureSpec(pxW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(pxH, View.MeasureSpec.EXACTLY)
        )
        wv.layout(0, 0, pxW, pxH)

        mainHandler.postDelayed({
            if (activeJob?.id != job.id) return@postDelayed
            activeTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            activeTimeoutRunnable = null
            try {
                val rawBmp = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(rawBmp)
                canvas.drawColor(Color.TRANSPARENT)
                wv.draw(canvas)
                val cropped = trimTransparentMargins(rawBmp, padPx = 14)
                if (cropped !== rawBmp) rawBmp.recycle()

                val pngStream = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.PNG, 100, pngStream)
                val ratio = cropped.width.toFloat() / cropped.height.coerceAtLeast(1).toFloat()
                cropped.recycle()

                val res = RenderedLatex(
                    latex = job.latex,
                    svgMarkup = svg,
                    pngBytes = pngStream.toByteArray(),
                    aspectRatio = ratio.coerceIn(0.25f, 12f)
                )
                activeJob = null
                job.onResult(res)
            } catch (_: Throwable) {
                activeJob = null
                job.onResult(null)
            } finally {
                pumpNext()
            }
        }, 70L)
    }

    private fun trimTransparentMargins(src: Bitmap, padPx: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val a = (pixels[row + x] ushr 24) and 0xFF
                if (a > 8) {
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return src
        val l = (minX - padPx).coerceAtLeast(0)
        val t = (minY - padPx).coerceAtLeast(0)
        val r = (maxX + padPx + 1).coerceAtMost(w)
        val b = (maxY + padPx + 1).coerceAtMost(h)
        return Bitmap.createBitmap(src, l, t, (r - l).coerceAtLeast(1), (b - t).coerceAtLeast(1))
    }

    private fun escapeJsString(s: String): String = buildString(s.length + 16) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '\'' -> append("\\'")
                '\n' -> append("\\n")
                '\r' -> Unit
                else -> append(ch)
            }
        }
    }
}
