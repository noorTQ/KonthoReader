// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.annotation.SuppressLint
import android.content.Intent
import android.view.View
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.LinearLayout
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URLDecoder
import java.util.Locale

private class ReaderWebView(context: android.content.Context) : WebView(context) {
    var toolsEnabled: () -> Boolean = { false }
    var toolTitles: List<Pair<Int, String>> = emptyList()
    var onTool: (Int, String) -> Unit = { _, _ -> }

    fun verticalRange(): Int = computeVerticalScrollRange()
    fun horizontalRange(): Int = computeHorizontalScrollRange()

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? =
        super.startActionMode(wrap(callback), type)

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? =
        super.startActionMode(wrap(callback))

    private fun wrap(base: ActionMode.Callback?): ActionMode.Callback? {
        if (base == null || !toolsEnabled()) return base
        return object : ActionMode.Callback2() {
            private fun addTools(menu: Menu) {
                toolTitles.forEachIndexed { index, (id, title) ->
                    if (menu.findItem(id) == null) menu.add(Menu.NONE, id, 100 + index, title)
                }
            }

            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                val result = base.onCreateActionMode(mode, menu)
                addTools(menu)
                return result
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                val result = base.onPrepareActionMode(mode, menu)
                addTools(menu)
                return result
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (toolTitles.none { it.first == item.itemId }) return base.onActionItemClicked(mode, item)
                val id = item.itemId
                evaluateJavascript("(function(){var s=window.getSelection();return s?s.toString():'';})()") { raw ->
                    val text = try {
                        (org.json.JSONTokener(raw).nextValue() as? String).orEmpty().trim()
                    } catch (_: Exception) {
                        ""
                    }
                    mode.finish()
                    onTool(id, text)
                }
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) = base.onDestroyActionMode(mode)

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
                (base as? ActionMode.Callback2)?.onGetContentRect(mode, view, outRect)
                    ?: super.onGetContentRect(mode, view, outRect)
            }
        }
    }
}

class EpubReaderActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences(Ui.PREFS, MODE_PRIVATE) }
    private val palette by lazy { Ui.palette(this) }

    private var book: EpubBook? = null
    private var bookKey = ""
    private var bookName = ""
    private var bookUri: Uri? = null

    private var chapter = 0
    private var sizes: List<Long> = emptyList()
    private var pageWindow: IntRange = 0..0
    private var continuous = true
    private var pendingRatio: Float? = null
    private var textZoom = 110
    private var horizontal = false
    private var scrollMode = ScrollMode.VERTICAL

    private lateinit var root: FrameLayout
    private lateinit var web: ReaderWebView
    private lateinit var chrome: ReaderChrome
    private lateinit var loadingLabel: TextView
    private var insetTop = 0
    private var insetBottom = 0
    private lateinit var scrubber: ReaderScrubber
    private var seeking = false
    private var docComments: List<DocComment> = emptyList()

    private class DocComment(val number: Int, val author: String, val date: String, val text: String, val chapter: Int, val anchor: String)

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var narrating = false
    private var narrationPaused = false
    private var narrationSegments: List<String> = emptyList()
    private var narrationIndex = 0
    private var narrationRun = 0
    private var narrateWhenLoaded = false
    private var narrationChapter = 0
    private var narrationNextChapter: Int? = null
    private var neuralActive = false

    private fun tr(en: String, bn: String): String = if (Ui.isBangla(this)) bn else en
    private fun dp(value: Int): Int = Ui.dp(this, value)
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(window)
        KeepAwake.apply(window, this)

        val uri = intent.data ?: intent.getStringExtra(BookFormats.EXTRA_URI)?.let { Uri.parse(it) }
        bookName = intent.getStringExtra(BookFormats.EXTRA_NAME) ?: uri?.lastPathSegment ?: "Book"
        if (uri == null) {
            finish()
            return
        }
        bookUri = uri
        bookKey = BookFormats.key(uri)
        textZoom = prefs.getInt("epub_zoom", 110)
        continuous = prefs.getBoolean("epub_continuous", true)
        val legacyHorizontal = (prefs.getString("epub_direction_$bookKey", null)
            ?: prefs.getString("epub_direction", "vertical")) == "horizontal"
        scrollMode = ReaderScroll.mode(this, bookKey, if (legacyHorizontal) ScrollMode.RTL else ScrollMode.VERTICAL)
        horizontal = scrollMode.horizontal

        root = FrameLayout(this)
        setContentView(root)
        ReaderComfort.install(this)
        applyThemeColors()
        loadingLabel = Ui.text(this, tr("Opening…", "খোলা হচ্ছে…"), 16f, ReaderTheme.textColors(this).text)
            .apply { gravity = Gravity.CENTER }
        root.addView(loadingLabel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            insetTop = bars.top
            insetBottom = bars.bottom
            applyInsets()
            insets
        }
        ViewCompat.requestApplyInsets(root)

        Thread({
            try {
                val showProgress = { percent: Int ->
                    runOnUiThread { loadingLabel.text = tr("Opening… $percent%", "খোলা হচ্ছে… $percent%") }
                }
                val file: File = if (DocConverter.isConverted(bookName)) DocConverter.epubFor(this, uri, bookName, showProgress)
                    else ArchiveCache.fileFor(this, uri, "epub", showProgress)
                val opened = EpubBook.open(file)
                runOnUiThread {
                    if (isFinishing || isDestroyed) opened.close() else onBookReady(opened)
                }
            } catch (error: Throwable) {
                runOnUiThread { fail((error.message ?: error.javaClass.simpleName).ifBlank { tr("Could not open this book.", "এই বইটি খোলা যায়নি।") }) }
            }
        }, "kontho-epub-open").apply { isDaemon = true }.start()
    }

    private fun fail(message: String) {
        if (isFinishing || isDestroyed) return
        KDialog(this)
            .setTitle(tr("Could not open book", "বই খোলা যায়নি"))
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(tr("Close", "বন্ধ")) { _, _ -> finish() }
            .show()
    }

    private fun applyThemeColors() {
        val c = ReaderTheme.textColors(this)
        root.setBackgroundColor(c.background)
        Ui.applySystemBars(window, Palette(c.dark), c.background)
        window.statusBarColor = c.background
        if (::web.isInitialized) web.setBackgroundColor(c.background)
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun onBookReady(opened: EpubBook) {
        book = opened
        root.removeView(loadingLabel)

        web = ReaderWebView(this).apply {
            setBackgroundColor(ReaderTheme.textColors(this@EpubReaderActivity).background)
            settings.apply {

                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                setGeolocationEnabled(false)
                blockNetworkLoads = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                textZoom = this@EpubReaderActivity.textZoom
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            webViewClient = readerClient()
            toolsEnabled = { LongPressTools.enabled(this@EpubReaderActivity) }
            toolTitles = listOf(
                TOOL_NOTE to tr("Add to note", "নোটে যোগ করুন"),
                TOOL_DEFINE to tr("Define", "অর্থ খুঁজুন")
            )
            onTool = { id, text -> handleTool(id, text) }
            setOnScrollChangeListener { _, _, _, _, _ -> updateSeek() }
        }
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (!horizontal) {
                    val type = web.hitTestResult.type
                    if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                        return false
                    }
                }
                onTapAt(e.x, e.y)
                return true
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (!horizontal || e1 == null) return false
                val step = PageTurn.swipeStep(scrollMode, e2.x - e1.x, e2.y - e1.y, Ui.dp(this@EpubReaderActivity, 48).toFloat())
                if (step != 0) turn(step)
                return true
            }
        })
        web.setOnTouchListener { _, event ->
            taps.onTouchEvent(event)

            horizontal
        }
        root.addView(web, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        loadDocComments(opened)
        buildChrome()
        buildScrubber()
        applyInsets()

        sizes = opened.spine.map { opened.sizeOf(it) }
        val saved = prefs.getString("epub_pos_$bookKey", null)
        var startChapter = 0
        var ratio: Float? = null
        saved?.split(':')?.let { parts ->
            startChapter = parts.getOrNull(0)?.toIntOrNull() ?: 0
            ratio = parts.getOrNull(1)?.toFloatOrNull()
        }
        openWindow(startChapter.coerceIn(0, opened.spine.size - 1), ratio, null)
        chrome.show()
    }

    private fun windowUrl(range: IntRange) = "https://$HOST/$WINDOW_PREFIX${range.first}-${range.last}.html"

    private fun openWindow(start: Int, ratio: Float?, fragment: String?) {
        val opened = book ?: return
        pageWindow = EpubWindow.range(sizes, start.coerceIn(0, opened.spine.size - 1), continuous)
        loadWindow(ratio, fragment)
    }

    private fun openWindowEndingAt(end: Int) {
        pageWindow = EpubWindow.rangeEndingAt(sizes, end, continuous)
        loadWindow(null, "kontho-end")
    }

    private fun loadWindow(ratio: Float?, fragment: String?) {
        pendingRatio = ratio
        chapter = EpubWindow.chapterAt(sizes, pageWindow, ratio ?: 0f)
        web.loadUrl(windowUrl(pageWindow) + if (fragment != null && ratio == null) "#$fragment" else "")
    }

    private fun goToChapter(index: Int, fragment: String? = null) {
        val opened = book ?: return
        val target = index.coerceIn(0, opened.spine.size - 1)
        if (target in pageWindow) {
            chapter = target
            web.loadUrl(windowUrl(pageWindow) + "#" + (fragment ?: EpubWindow.chapterAnchor(target)))
        } else {
            openWindow(target, null, fragment ?: EpubWindow.chapterAnchor(target))
        }
    }

    private fun readerClient() = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            if (url.host != HOST) return blocked()
            val path = try {
                URLDecoder.decode((url.encodedPath ?: "").removePrefix("/").replace("+", "%2B"), "UTF-8")
            } catch (_: Exception) {
                return blocked()
            }
            val opened = book ?: return blocked()
            if (path.startsWith(WINDOW_PREFIX)) {
                val numbers = path.removePrefix(WINDOW_PREFIX).removeSuffix(".html").split('-')
                val first = numbers.getOrNull(0)?.toIntOrNull() ?: return blocked()
                val last = numbers.getOrNull(1)?.toIntOrNull() ?: return blocked()
                if (first < 0 || last < first || last >= opened.spine.size) return blocked()
                val chapters = (first..last).mapNotNull { index ->
                    val chapterPath = opened.spine[index]
                    opened.read(chapterPath)?.let { EpubWindow.Chapter(index, chapterPath, String(it, Charsets.UTF_8)) }
                }
                val combined = EpubWindow.combine(chapters, opened.spine, HOST, windowUrl(first..last))
                return WebResourceResponse(
                    "text/html", "UTF-8", 200, "OK",
                    mapOf("Content-Security-Policy" to "script-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'"),
                    ByteArrayInputStream(styled(combined.toByteArray(Charsets.UTF_8)))
                )
            }
            val bytes = opened.read(path) ?: return WebResourceResponse(
                "text/plain", "UTF-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0))
            )
            val mime = opened.mimeOf(path)
            return WebResourceResponse(mime, null, ByteArrayInputStream(bytes))
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (url.scheme == "kontho-comment") {
                openDocComment(url.schemeSpecificPart?.toIntOrNull())
                return true
            }
            if (url.host == HOST) {
                val path = URLDecoder.decode((url.encodedPath ?: "").removePrefix("/").replace("+", "%2B"), "UTF-8")

                if (path.startsWith(WINDOW_PREFIX)) return false
                val index = book?.spine?.indexOf(path) ?: -1
                if (index >= 0) {
                    goToChapter(index, url.fragment)
                    return true
                }
                return false
            }
            if (url.scheme == "http" || url.scheme == "https") {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: Exception) {
                }
            }
            return true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            val ratio = pendingRatio
            pendingRatio = null
            view.postDelayed({
                if (ratio != null) scrollToRatio(ratio)
                updateSeek()
                if (narrateWhenLoaded) {
                    narrateWhenLoaded = false
                    startNarration(fromStart = true, chapterOverride = narrationNextChapter)
                }
            }, 180)
        }
    }

    private fun blocked() = WebResourceResponse(
        "text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0))
    )

    private fun styled(bytes: ByteArray): ByteArray {
        val c = ReaderTheme.textColors(this)
        fun hex(color: Int) = String.format("#%06X", color and 0xFFFFFF)
        val sectionCss = if (horizontal) {
            "section[data-ch]+section[data-ch]{break-before:column!important;}"
        } else {
            "section[data-ch]+section[data-ch]{margin-top:2.2em!important;padding-top:1.4em!important;" +
                "border-top:1px solid rgba(128,128,128,0.35)!important;}"
        }
        val layout = sectionCss + if (horizontal) {
            "html{overflow:hidden!important;height:100%!important;}" +
                "body{height:100vh!important;box-sizing:border-box!important;margin:0!important;" +
                "padding:18px 20px!important;column-width:calc(100vw - 40px)!important;column-gap:40px!important;" +
                "column-fill:auto!important;overflow:visible!important;}"
        } else {
            "body{margin:0!important;padding:14px 20px 28px!important;}"
        }
        val css = "<style>html,body{background:${hex(c.background)}!important;color:${hex(c.text)}!important;}" +
            "body{line-height:1.6;-webkit-text-size-adjust:100%;overflow-wrap:anywhere;}" + layout +
            "body *{color:inherit!important;background-color:transparent!important;}" +
            "a,a *{color:${hex(c.link)}!important;}img{max-width:100%!important;max-height:90vh!important;height:auto!important;}" +
            ".kt-tw{overflow-x:auto!important;max-width:100%!important;margin:0.6em 0!important;}" +
            ".kt-tw table{max-width:none!important;border-collapse:collapse!important;}" +
            ".kt-tw td,.kt-tw th{min-width:7em;vertical-align:top;padding:4px 8px;overflow-wrap:normal!important;word-break:normal!important;}</style>"
        val html = tableWrap(String(bytes, Charsets.UTF_8))
        val at = html.indexOf("</head>", ignoreCase = true)
        val out = if (at >= 0) html.substring(0, at) + css + html.substring(at) else css + html
        return out.toByteArray(Charsets.UTF_8)
    }

    private fun tableWrap(html: String): String =
        html.replace(Regex("<table(?=[\\s>])", RegexOption.IGNORE_CASE), "<div class=\"kt-tw\"><table")
            .replace(Regex("</table>", RegexOption.IGNORE_CASE), "</table></div>")

    private fun position(): Float {
        return if (horizontal) {
            val range = (web.horizontalRange() - web.width).coerceAtLeast(1)
            (web.scrollX.toFloat() / range).coerceIn(0f, 1f)
        } else {
            val range = (web.verticalRange() - web.height).coerceAtLeast(1)
            (web.scrollY.toFloat() / range).coerceIn(0f, 1f)
        }
    }

    private fun scrollToRatio(ratio: Float) {
        if (horizontal) {
            val range = (web.horizontalRange() - web.width).coerceAtLeast(0)
            val pages = if (web.width > 0) Math.round(range * ratio / web.width.toFloat()) else 0
            web.scrollTo((pages * web.width).coerceAtMost(range), 0)
        } else {
            val range = (web.verticalRange() - web.height).coerceAtLeast(0)
            web.scrollTo(0, (range * ratio).toInt())
        }
    }

    private fun onTapAt(x: Float, y: Float) {
        val step = ReaderScroll.tapStep(this, scrollMode, x, y, web.width, web.height)
        if (step == 0) chrome.toggle() else turn(step)
    }

    private fun turn(direction: Int) {
        val opened = book ?: return
        chrome.hide()
        if (horizontal) {
            val range = (web.horizontalRange() - web.width).coerceAtLeast(0)
            val target = web.scrollX + direction * web.width
            when {
                target < 0 && web.scrollX <= 0 -> previousWindow()
                target > range && web.scrollX >= range - 2 -> nextWindow()
                else -> web.scrollTo(target.coerceIn(0, range), 0)
            }
        } else {
            val range = (web.verticalRange() - web.height).coerceAtLeast(0)
            val step = (web.height * 0.88f).toInt()
            val target = web.scrollY + direction * step
            when {
                direction < 0 && web.scrollY <= 0 -> previousWindow()
                direction > 0 && web.scrollY >= range - 2 -> nextWindow()
                else -> web.scrollTo(0, target.coerceIn(0, range))
            }
        }
    }

    private fun currentChapter(): Int {
        if (book == null || !::web.isInitialized) return chapter
        chapter = EpubWindow.chapterAt(sizes, pageWindow, position())
        return chapter
    }

    private fun toggleContinuous() {
        val here = currentChapter()
        continuous = !continuous
        prefs.edit().putBoolean("epub_continuous", continuous).apply()
        toast(
            if (continuous) tr("Continuous scrolling is on: chapters flow into each other.", "নিরবচ্ছিন্ন স্ক্রল চালু: অধ্যায়গুলো একটার পর একটা চলবে।")
            else tr("Continuous scrolling is off: one chapter at a time.", "নিরবচ্ছিন্ন স্ক্রল বন্ধ: একবারে একটি অধ্যায়।")
        )
        openWindow(here, null, EpubWindow.chapterAnchor(here))
    }

    private fun nextWindow() {
        val opened = book ?: return
        if (pageWindow.last < opened.spine.size - 1) openWindow(pageWindow.last + 1, null, null)
    }

    private fun previousWindow() {
        if (pageWindow.first > 0) openWindowEndingAt(pageWindow.first - 1)
    }

    private fun toggleKeepAwake() {
        val on = KeepAwake.toggle(this)
        KeepAwake.apply(window, this)
        toast(KeepAwake.message(this, on))
    }

    private fun buildChrome() {
        val actions = LinkedHashMap<ReaderAction, () -> Unit>()
        actions[ReaderAction.READ_ALOUD] = { toggleNarration() }
        actions[ReaderAction.ROTATE] = { rotate() }
        actions[ReaderAction.SHARE] = { bookUri?.let { BookSharing.share(this, it, bookName) } }
        actions[ReaderAction.DOWNLOAD] = { bookUri?.let { BookSharing.download(this, it, bookName) } }
        actions[ReaderAction.CONTENTS] = { showContents() }
        actions[ReaderAction.TEXT_SIZE] = { showTextDialog() }
        actions[ReaderAction.THEME] = { showTheme() }
        actions[ReaderAction.BOOKMARKS] = { showBookmarks() }
        actions[ReaderAction.NOTES] = { openBookNotes() }
        actions[ReaderAction.COMMENTS] = { showDocComments() }
        actions[ReaderAction.SLEEP_TIMER] = { showSleepTimer() }
        actions[ReaderAction.DIRECTION] = { showDirectionDialog() }
        actions[ReaderAction.KEEP_AWAKE] = { toggleKeepAwake() }
        actions[ReaderAction.SETTINGS] = { startActivity(Intent(this, SettingsActivity::class.java)) }
        chrome = ReaderChrome(
            this, root, BookKind.EPUB, BookFormats.title(bookName),
            ReaderChrome.Handlers(
                onBack = { finish() },
                onMenu = { showMenu(it) },
                actions = actions,
                isActive = {
                    (it == ReaderAction.READ_ALOUD && narrating && !narrationPaused) ||
                        (it == ReaderAction.SLEEP_TIMER && SleepTimer.active()) ||
                        (it == ReaderAction.KEEP_AWAKE && KeepAwake.enabled(this))
                },
                isVisible = { it != ReaderAction.SLEEP_TIMER }
            )
        )
        narrationPanel = NarrationPanel(
            this, root, true,
            onPlayPause = { toggleNarration() },
            onSleep = { showSleepTimer() },
            onSkip = { showReadAloudSkip() },
            onStop = { stopNarration() },
            onRestart = { startNarration(fromStart = true) },
            onClose = { panelOpen = false; stopNarration() }
        )
        updateChapterLabel()
    }

    private lateinit var narrationPanel: NarrationPanel
    private var panelOpen = false

    private fun narrationUiChanged() {
        if (narrating) panelOpen = true
        if (::narrationPanel.isInitialized) {
            val opened = book
            val text = if (opened != null) tr("Chapter ${narrationChapter + 1} of ${opened.spine.size}", "অধ্যায় ${narrationChapter + 1} / ${opened.spine.size}") else ""
            val fraction = if (narrationSegments.isEmpty()) 0f else narrationIndex / narrationSegments.size.toFloat()
            narrationPanel.update(if (panelOpen) (narrating && !narrationPaused) else null, text, fraction)
            if (::chrome.isInitialized) chrome.bottomExtraDp = if (narrationPanel.isShowing) 88 else 0
        }
        if (::chrome.isInitialized) chrome.refresh()
    }

    private fun applyInsets() {
        if (!::root.isInitialized) return
        if (::web.isInitialized) {
            (web.layoutParams as? FrameLayout.LayoutParams)?.let {
                it.topMargin = insetTop
                it.bottomMargin = insetBottom
                web.layoutParams = it
            }
        }
        if (::chrome.isInitialized) chrome.setInsets(insetTop, insetBottom)
    }

    private fun loadDocComments(opened: EpubBook) {
        docComments = try {
            val raw = opened.read(DocConverter.COMMENTS_PATH)?.let { String(it, Charsets.UTF_8) } ?: return
            val array = org.json.JSONArray(raw)
            (0 until array.length()).map {
                val o = array.getJSONObject(it)
                DocComment(o.optInt("n"), o.optString("a"), o.optString("d"), o.optString("t"), o.optInt("c"), o.optString("i"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun docCommentItems() = docComments.map { c ->
        val who = listOf(c.author, c.date).filter { it.isNotBlank() }.joinToString(" · ")
        CommentsUi.Item("💬 ${c.number}" + (if (who.isNotEmpty()) " · $who" else ""), "", c.text) {
            goToChapter(c.chapter, c.anchor)
            chrome.keepVisible()
        }
    }

    private fun showDocComments() {
        chrome.pauseHide()
        if (docComments.isEmpty()) {
            CommentsUi.showEmpty(this) { chrome.keepVisible() }
            return
        }
        CommentsUi.show(this, docCommentItems()) { chrome.keepVisible() }
    }

    private fun openDocComment(number: Int?) {
        val index = docComments.indexOfFirst { it.number == number }
        if (index < 0) return
        chrome.pauseHide()
        val items = docCommentItems()
        CommentsUi.showDetail(this, items, items[index]) { chrome.keepVisible() }
    }

    private fun openBookNotes() {
        startActivity(
            Intent(this, NotesActivity::class.java)
                .putExtra(NotesActivity.EXTRA_KEY, bookKey)
                .putExtra(NotesActivity.EXTRA_TITLE, BookFormats.title(bookName))
        )
    }

    private fun handleTool(id: Int, text: String) {
        if (text.isBlank()) {
            toast(tr("Select some text first.", "আগে কিছু লেখা বাছাই করুন।"))
            return
        }
        when (id) {
            TOOL_NOTE -> {
                val saved = Notes.add(this, bookKey, BookFormats.title(bookName), "e:${pageWindow.first}:${position()}", text)
                toast(if (saved) tr("Note saved. Find it under Notes.", "নোট সংরক্ষিত হয়েছে। নোট-এ দেখুন।") else tr("Already saved.", "আগেই সংরক্ষিত আছে।"))
            }
            TOOL_DEFINE -> {
                val query = java.net.URLEncoder.encode("define: " + text.take(300), "UTF-8")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$query")).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: Exception) {
                    toast(tr("No browser is available.", "কোনো ব্রাউজার নেই।"))
                }
            }
        }
    }

    private fun buildScrubber() {
        scrubber = ReaderScrubber(this, root) { fraction, finished ->
            if (finished) {
                seeking = false
                seekTo(fraction)
                chrome.keepVisible()
            } else {
                if (!seeking) chrome.pauseHide()
                seeking = true
                showScrubberLabel(fraction)
                liveSeek(fraction)
            }
        }
        chrome.attach(scrubber.view)
        updateSeek()
    }

    private fun showScrubberLabel(g: Float) {
        val pages = pageCountEstimate()
        scrubber.setLabel((g * (pages - 1)).toInt() + 1, pages)
    }

    private fun windowBytes(): Long = pageWindow.sumOf { sizes.getOrElse(it) { 0L } }.coerceAtLeast(1L)

    private fun globalFraction(): Float {
        val total = sizes.sum().coerceAtLeast(1L)
        val before = sizes.take(pageWindow.first).sum()
        return ((before + position() * windowBytes()) / total).coerceIn(0f, 1f)
    }

    private fun pageCountEstimate(): Int = (sizes.sum() / 2600L).toInt().coerceAtLeast(1)

    private fun updateSeek() {
        if (!::scrubber.isInitialized || seeking || sizes.isEmpty() || !::web.isInitialized) return
        showScrubberLabel(globalFraction())
    }

    private fun chapterFor(target: Long): Int {
        var acc = 0L
        for (i in sizes.indices) {
            if (acc + sizes[i] > target || i == sizes.lastIndex) return i
            acc += sizes[i]
        }
        return 0
    }

    private fun liveSeek(g: Float) {
        val total = sizes.sum().coerceAtLeast(1L)
        val target = (g * total).toLong()
        if (chapterFor(target) !in pageWindow) return
        val before = sizes.take(pageWindow.first).sum()
        scrollToRatio(((target - before) / windowBytes().toFloat()).coerceIn(0f, 1f))
    }

    private fun seekTo(g: Float) {
        val total = sizes.sum().coerceAtLeast(1L)
        val target = (g * total).toLong()
        val chapterIndex = chapterFor(target)
        if (chapterIndex in pageWindow) {
            liveSeek(g)
            return
        }
        val window = EpubWindow.range(sizes, chapterIndex, continuous)
        val before = sizes.take(window.first).sum()
        val size = window.sumOf { sizes.getOrElse(it) { 0L } }.coerceAtLeast(1L)
        openWindow(chapterIndex, ((target - before) / size.toFloat()).coerceIn(0f, 1f), null)
    }

    private fun updateChapterLabel() {

    }

    private fun rotate() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }

    private fun showTheme() {
        chrome.pauseHide()
        ReaderChrome.showThemeDialog(this) {
            applyThemeColors()
            reloadHere()
            chrome.keepVisible()
        }
    }

    private fun reloadHere() {
        if (book == null) return
        openWindow(pageWindow.first, position(), null)
    }

    private fun showMenu(anchor: View) {
        chrome.pauseHide()
        val pages = pageCountEstimate()
        val entries = ReaderMenus.build(this, ReaderMenus.Spec(
            narrating = narrating,
            onReadAloud = { if (narrating) stopNarration() else startNarration(fromStart = false) },
            onVoiceSettings = { startActivity(Intent(this, VoiceSettingsActivity::class.java)) },
            pageCount = pages,
            currentPage = (globalFraction() * (pages - 1)).toInt().coerceIn(0, pages - 1),
            onPage = { p -> seekTo(if (pages <= 1) 0f else p / (pages - 1f)) },
            onSearch = { startBookSearch() },
            onRotate = { rotate() },
            keepAwake = KeepAwake.enabled(this),
            onKeepAwake = { toggleKeepAwake() },
            extras = listOf(ReaderMenuEntry.Action(
                if (continuous) tr("Continuous scrolling: On", "নিরবচ্ছিন্ন স্ক্রল: চালু")
                else tr("Continuous scrolling: Off", "নিরবচ্ছিন্ন স্ক্রল: বন্ধ"),
                { toggleContinuous() }
            )),
            onShare = { bookUri?.let { BookSharing.share(this, it, bookName) } },
            onDownload = { bookUri?.let { BookSharing.download(this, it, bookName) } },
            onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) }
        ))
        ReaderMenuPopup.show(this, anchor, entries) { chrome.keepVisible() }
    }

    private fun saveReadingProgress() {
        val opened = book ?: return
        val total = sizes.sum().coerceAtLeast(1L)
        val ratio = position()
        val here = EpubWindow.chapterAt(sizes, pageWindow, ratio).coerceIn(0, (sizes.size - 1).coerceAtLeast(0))
        val before = sizes.take(here).sum()
        var fraction = before.toFloat() / total
        if (here >= opened.spine.size - 1) fraction = maxOf(fraction, ratio)
        ReadingProgress.set(this, bookKey, fraction)
    }

    private fun showReadAloudSkip() {
        chrome.pauseHide()
        ReadAloudFilter.showDialog(this, bookKey, BookFormats.title(bookName)) { chrome.keepVisible() }
    }

    private fun showSleepTimer() {
        chrome.pauseHide()
        SleepTimer.showDialog(this, true, { stopNarration() }) { chrome.keepVisible() }
    }

    private fun showBookmarks() {
        val opened = book ?: return
        chrome.pauseHide()
        val chapterIndex = currentChapter()
        val title = opened.chapterTitle(opened.spine[chapterIndex.coerceIn(0, opened.spine.size - 1)])
            ?: tr("Section ${chapterIndex + 1}", "অংশ ${chapterIndex + 1}")
        ReaderBookmarksDialog.show(
            this, bookKey, title, "e:${pageWindow.first}:${position()}",
            { item ->
                val parts = item.position.removePrefix("e:").split(':')
                val first = parts.getOrNull(0)?.toIntOrNull()
                val ratio = parts.getOrNull(1)?.toFloatOrNull()
                if (first != null) openWindow(first, ratio, null)
            }
        ) { chrome.keepVisible() }
    }

    private fun startBookSearch() {
        val opened = book ?: return
        chrome.pauseHide()
        BookSearchUi.promptQuery(this, { query ->
            toast(tr("Searching…", "খোঁজা হচ্ছে…"))
            Thread {
                val hits = ArrayList<SearchHit>()
                var truncated = false
                for ((index, path) in opened.spine.withIndex()) {
                    val html = opened.read(path)?.let { String(it, Charsets.UTF_8) }.orEmpty()
                    val text = EpubText.paragraphs(html, Int.MAX_VALUE).joinToString("\n")
                    val label = opened.chapterTitle(path) ?: tr("Section ${index + 1}", "অংশ ${index + 1}")
                    hits += BookSearchUi.findHits(text, query, label, "c:$index", 4)
                    if (hits.size >= 200) {
                        truncated = true
                        break
                    }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    BookSearchUi.showResults(
                        this, query, hits, truncated,
                        { hit -> hit.position.removePrefix("c:").toIntOrNull()?.let { goToChapter(it) } }
                    ) { chrome.keepVisible() }
                }
            }.start()
        }) { chrome.keepVisible() }
    }

    private fun showDirectionDialog() {
        chrome.pauseHide()
        ReaderScroll.showDialog(this, scrollMode, { chosen ->
            ReaderScroll.save(this, bookKey, chosen)
            val wantHorizontal = chosen.horizontal
            val changedLayout = wantHorizontal != horizontal
            scrollMode = chosen
            if (changedLayout) {
                val ratio = position()
                horizontal = wantHorizontal
                openWindow(pageWindow.first, ratio, null)
            }
        }) { chrome.keepVisible() }
    }

    private fun showContents() {
        val opened = book ?: return
        chrome.pauseHide()
        val entries = opened.toc
        if (entries.isEmpty()) {
            val titles = opened.spine.mapIndexed { i, _ -> tr("Section ${i + 1}", "অংশ ${i + 1}") }.toTypedArray()
            KDialog(this)
                .setTitle(tr("Contents", "সূচিপত্র"))
                .setSingleChoiceItems(titles, currentChapter()) { _, which -> goToChapter(which) }
                .setNegativeButton(tr("Close", "বন্ধ")) { _, _ -> chrome.keepVisible() }
                .show()
            return
        }
        val here = currentChapter()
        val current = entries.indexOfLast { opened.spine.indexOf(it.path) in 0..here }.coerceAtLeast(0)
        KDialog(this)
            .setTitle(tr("Contents", "সূচিপত্র"))
            .setSingleChoiceItems(entries.map { it.title }.toTypedArray(), current) { _, which ->
                val entry = entries[which]
                val index = opened.spine.indexOf(entry.path)
                if (index >= 0) goToChapter(index, entry.fragment)
            }
            .setNegativeButton(tr("Close", "বন্ধ")) { _, _ -> chrome.keepVisible() }
            .show()
    }

    private fun showTextDialog() {
        chrome.pauseHide()
        val editor = ReaderControls.percentEditor(
            this, palette, tr("Text size", "লেখার আকার"), 50, 300, 10, textZoom
        ) { percent ->
            if (percent != textZoom) {
                textZoom = percent
                prefs.edit().putInt("epub_zoom", textZoom).apply()
                web.settings.textZoom = textZoom

                if (horizontal) reloadHere()
            }
        }
        KDialog(this)
            .setTitle(tr("Text size", "লেখার আকার"))
            .setMessage(tr("Drag the slider, tap − or +, or type a number.", "স্লাইডার টানুন, − বা + চাপুন, অথবা সংখ্যা লিখুন।"))
            .setView(editor)
            .setPositiveButton(tr("Done", "শেষ")) { _, _ -> chrome.keepVisible() }
            .setOnCancelListener { chrome.keepVisible() }
            .show()
    }

    private fun toggleNarration() {
        when {
            narrating && !narrationPaused -> pauseNarration()
            narrating && narrationPaused -> resumeNarration()
            else -> startNarration(fromStart = false)
        }
        narrationUiChanged()
    }

    private fun ensureSpeech(): Boolean {
        if (tts == null) {
            tts = TextToSpeech(this) { status -> ttsReady = status == TextToSpeech.SUCCESS }
            toast(tr("Speech engine is starting. Tap read aloud again in a moment.", "স্পিচ ইঞ্জিন চালু হচ্ছে। একটু পরে আবার ট্যাপ করুন।"))
            return false
        }
        if (!ttsReady) {
            toast(tr("Speech engine is still starting.", "স্পিচ ইঞ্জিন এখনও চালু হচ্ছে।"))
            return false
        }
        return true
    }

    private fun startNarration(fromStart: Boolean, chapterOverride: Int? = null) {
        val opened = book ?: return
        val reading = (chapterOverride ?: currentChapter()).coerceIn(0, opened.spine.size - 1)
        narrationChapter = reading
        val html = opened.read(opened.spine[reading])?.let { String(it, Charsets.UTF_8) }.orEmpty()
        val segments = ReadAloudFilter.clean(this, bookKey, EpubText.paragraphs(html))
        if (segments.isEmpty()) {

            if (narrating && reading < opened.spine.size - 1) {
                narrating = true
                continueWithChapter(reading + 1)
            } else {
                narrating = false
                toast(tr("There is no text to read in this chapter.", "এই অধ্যায়ে পড়ার মতো লেখা নেই।"))
            }
            return
        }
        val text = segments.joinToString(" ")
        val engine = VoiceEngines.selected(this)
        neuralActive = engine != VoiceEngines.SYSTEM && VoiceEngines.hasBangla(text) && VoiceEngines.isReady(this, engine)
        if (!neuralActive && !ensureSpeech()) return
        narrationSegments = segments

        val chapterStart = EpubWindow.startRatio(sizes, pageWindow, reading)
        val chapterShare = (EpubWindow.startRatio(sizes, pageWindow, reading + 1) - chapterStart).coerceAtLeast(0.0001f)
        val within = ((position() - chapterStart) / chapterShare).coerceIn(0f, 1f)
        narrationIndex = if (fromStart || chapterOverride != null || reading !in pageWindow) 0
            else (within * segments.size).toInt().coerceIn(0, segments.size - 1)
        narrating = true
        narrationPaused = false
        speakFrom(narrationIndex)
        narrationUiChanged()
    }

    private fun speakFrom(start: Int) {
        val segments = narrationSegments
        if (start !in segments.indices) return
        val run = ++narrationRun
        val rate = prefs.getFloat("narration_rate", 0.85f).coerceIn(0.5f, 1.5f)
        if (neuralActive) {
            val speaker = VoiceRuntime.speaker(this, VoiceEngines.selected(this))
            if (speaker == null) {
                narrating = false
                return
            }
            speaker.speak(segments, start, rate, object : SegmentSpeaker.Callback {
                override fun onSegmentStarted(index: Int) {
                    if (run == narrationRun) narrationIndex = index
                }

                override fun onFinished() {
                    if (run == narrationRun) onChapterNarrated()
                }

                override fun onError(message: String) {
                    if (run != narrationRun) return

                    neuralActive = false
                    if (ensureSpeech()) speakFrom(narrationIndex) else stopNarration()
                }

                override fun onInterrupted() {
                    if (run == narrationRun) pauseNarration()
                }
            })
            return
        }
        val speech = tts ?: return
        val text = segments.joinToString(" ")
        val locale = when {
            VoiceEngines.hasBangla(text) -> Locale("bn", "BD")
            text.any { it in '\u0600'..'\u06FF' } -> Locale("ar")
            else -> Locale.getDefault()
        }
        speech.setLanguage(locale)
        speech.setSpeechRate(rate)
        speech.setPitch(prefs.getFloat("narration_pitch", 1.0f).coerceIn(0.5f, 1.5f))
        speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val parts = utteranceId?.split('-') ?: return
                if (parts.size == 3 && parts[0] == "epub" && parts[1].toIntOrNull() == run) {
                    parts[2].toIntOrNull()?.let { narrationIndex = it }
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == "epub-$run-${segments.lastIndex}") runOnUiThread { if (run == narrationRun) onChapterNarrated() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {}
        })
        for (index in start until segments.size) {
            speech.speak(
                segments[index],
                if (index == start) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                null,
                "epub-$run-$index"
            )
        }
    }

    private fun onChapterNarrated() {
        val opened = book ?: return
        if (narrating && SleepTimer.unitFinished()) {
            stopNarration()
            return
        }
        if (narrating && !narrationPaused && narrationChapter < opened.spine.size - 1) {
            continueWithChapter(narrationChapter + 1)
        } else {
            narrating = false
            narrationUiChanged()
        }
    }

    private fun continueWithChapter(next: Int) {
        if (next in pageWindow) {
            chapter = next
            web.loadUrl(windowUrl(pageWindow) + "#" + EpubWindow.chapterAnchor(next))
            startNarration(fromStart = true, chapterOverride = next)
        } else {
            narrationNextChapter = next
            narrateWhenLoaded = true
            openWindow(next, null, EpubWindow.chapterAnchor(next))
        }
    }

    private fun silence() {
        narrationRun++
        VoiceRuntime.stopAll()
        tts?.stop()
    }

    private fun pauseNarration() {
        if (!narrating) return
        narrationPaused = true
        silence()
        narrationUiChanged()
    }

    private fun resumeNarration() {
        narrationPaused = false
        speakFrom(narrationIndex)
        narrationUiChanged()
    }

    private fun stopNarration() {
        narrating = false
        narrationPaused = false
        narrateWhenLoaded = false
        silence()
        if (::chrome.isInitialized) narrationUiChanged()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (book != null && ::web.isInitialized) web.postDelayed({ reloadHere() }, 200)
    }

    override fun onPause() {
        super.onPause()
        if (book != null && ::web.isInitialized) {
            prefs.edit().putString("epub_pos_$bookKey", "${pageWindow.first}:${position()}").apply()
            saveReadingProgress()
        }
        if (narrating && !narrationPaused) pauseNarration()
    }

    override fun onDestroy() {
        SleepTimer.cancel()
        stopNarration()
        tts?.shutdown()
        tts = null
        if (::chrome.isInitialized) chrome.destroy()
        if (::web.isInitialized) {
            root.removeView(web)
            web.destroy()
        }
        try {
            book?.close()
        } catch (_: Exception) {
        }
        book = null
        super.onDestroy()
    }

    companion object {
        private const val TOOL_NOTE = 9101
        private const val TOOL_DEFINE = 9102
        private const val HOST = "kontho-epub.local"
        private const val WINDOW_PREFIX = "__book__/"
    }
}
