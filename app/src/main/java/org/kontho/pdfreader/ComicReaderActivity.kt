// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import kotlin.math.roundToInt
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.content.pm.ActivityInfo
import android.content.Intent
import android.content.res.Configuration
import android.widget.EditText
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class ComicReaderActivity : ComponentActivity() {
    private val palette = Palette(true)
    private val handler = Handler(Looper.getMainLooper())
    private val decoder = Executors.newFixedThreadPool(2)
    private val prefs by lazy { getSharedPreferences(Ui.PREFS, MODE_PRIVATE) }

    private var source: ComicSource? = null
    private var bookKey = ""
    private var bookName = ""
    private var mode = MODE_LTR
    private lateinit var scrubber: ReaderScrubber
    private var currentPage = 0

    private lateinit var root: FrameLayout
    private lateinit var recycler: RecyclerView
    private lateinit var stripFrame: StripFrame
    private var zoomPercent = 100
    private var decodedStripZoom = 1f
    private lateinit var chrome: ReaderChrome
    private lateinit var loadingLabel: TextView
    private val snap = PagerSnapHelper()
    private var insetTop = 0
    private var insetBottom = 0
    private var bookUri: Uri? = null

    private val bitmapCache = object : LruCache<Int, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 6L).toInt().coerceAtLeast(16 * 1024)
    ) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount / 1024
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(window)
        Ui.applySystemBars(window, palette, Color.BLACK)
        KeepAwake.apply(window, this)

        val uri = intent.data ?: intent.getStringExtra(BookFormats.EXTRA_URI)?.let { Uri.parse(it) }
        bookName = intent.getStringExtra(BookFormats.EXTRA_NAME) ?: uri?.lastPathSegment ?: "Comic"
        if (uri == null) {
            finish()
            return
        }
        bookKey = BookFormats.key(uri)
        bookUri = uri

        root = FrameLayout(this).apply { setBackgroundColor(ReaderTheme.pageBackground(this@ComicReaderActivity)) }
        setContentView(root)
        ReaderComfort.install(this)
        loadingLabel = Ui.text(this, tr("Opening…", "খোলা হচ্ছে…"), 16f, Color.WHITE).apply { gravity = Gravity.CENTER }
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
                val opened = ComicArchive.open(this, uri, bookName) { percent ->
                    runOnUiThread { loadingLabel.text = tr("Opening… $percent%", "খোলা হচ্ছে… $percent%") }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        opened.close()
                    } else {
                        onSourceReady(opened)
                    }
                }
            } catch (error: Throwable) {
                runOnUiThread { fail(error.message ?: tr("Could not open this comic.", "এই কমিক খোলা যায়নি।")) }
            }
        }, "kontho-comic-open").apply { isDaemon = true }.start()
    }

    private fun tr(en: String, bn: String): String = if (Ui.isBangla(this)) bn else en

    private fun dp(value: Int): Int = Ui.dp(this, value)

    private fun fail(message: String) {
        if (isFinishing || isDestroyed) return
        KDialog(this)
            .setTitle(tr("Could not open comic", "কমিক খোলা যায়নি"))
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(tr("Close", "বন্ধ")) { _, _ -> finish() }
            .show()
    }

    private fun onSourceReady(opened: ComicSource) {
        if (opened.pageCount == 0) {
            opened.close()
            fail(tr("No pages were found in this file.", "এই ফাইলে কোনো পৃষ্ঠা পাওয়া যায়নি।"))
            return
        }
        source = opened
        root.removeView(loadingLabel)
        val legacy = prefs.getString("comic_mode_$bookKey", null) ?: prefs.getString("comic_mode", MODE_LTR) ?: MODE_LTR
        mode = toComicMode(ReaderScroll.mode(this, bookKey, fromComicMode(legacy)))
        currentPage = prefs.getInt("comic_page_$bookKey", 0).coerceIn(0, opened.pageCount - 1)

        recycler = RecyclerView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            itemAnimator = null
            setHasFixedSize(false)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        stripFrame = StripFrame(this).apply {
            onZoomFinished = { level ->
                zoomPercent = (level * 100).roundToInt()
                if (level > decodedStripZoom * 1.3f) {
                    decodedStripZoom = level
                    bitmapCache.evictAll()
                    recycler.adapter?.notifyDataSetChanged()
                }
            }
        }
        stripFrame.addView(recycler, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        root.addView(stripFrame, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (mode == MODE_WEBTOON) updateFromLayout()
            }

            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE && mode != MODE_WEBTOON) updateFromSnap()
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) chrome.hide()
            }
        })

        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (mode == MODE_WEBTOON) onStripTap(e.y, recycler.height)
                return false
            }
        })
        recycler.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                taps.onTouchEvent(e)
                return false
            }
        })

        buildChrome(opened.pageCount)
        applyMode(mode, currentPage)
        chrome.show()
    }

    private fun toggleKeepAwake() {
        val on = KeepAwake.toggle(this)
        KeepAwake.apply(window, this)
        android.widget.Toast.makeText(this, KeepAwake.message(this, on), android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun buildChrome(count: Int) {
        val actions = LinkedHashMap<ReaderAction, () -> Unit>()
        actions[ReaderAction.ROTATE] = { rotate() }
        actions[ReaderAction.SHARE] = { bookUri?.let { BookSharing.share(this, it, bookName) } }
        actions[ReaderAction.DOWNLOAD] = { bookUri?.let { BookSharing.download(this, it, bookName) } }
        actions[ReaderAction.CONTENTS] = { showGoToPage() }
        actions[ReaderAction.THEME] = { showTheme() }
        actions[ReaderAction.BOOKMARKS] = { showBookmarks() }
        actions[ReaderAction.NOTES] = { showNoteDialog() }
        actions[ReaderAction.TEXT_SIZE] = { showZoomDialog() }
        actions[ReaderAction.SLEEP_TIMER] = {
            chrome.pauseHide()
            SleepTimer.showDialog(this, false, { stopNarration() }) { chrome.keepVisible() }
        }
        actions[ReaderAction.DIRECTION] = { showModeDialog() }
        actions[ReaderAction.READ_ALOUD] = { toggleNarration() }
        actions[ReaderAction.KEEP_AWAKE] = { toggleKeepAwake() }
        actions[ReaderAction.SETTINGS] = { startActivity(Intent(this, SettingsActivity::class.java)) }
        chrome = ReaderChrome(
            this, root, BookKind.COMIC, BookFormats.title(bookName),
            ReaderChrome.Handlers(
                onBack = { finish() },
                onMenu = { showMenu(it) },
                actions = actions,
                isActive = {
                    (it == ReaderAction.KEEP_AWAKE && KeepAwake.enabled(this)) ||
                        (it == ReaderAction.READ_ALOUD && narrating && !narrationPaused) ||
                        (it == ReaderAction.SLEEP_TIMER && SleepTimer.active())
                },
                isVisible = { it != ReaderAction.SLEEP_TIMER }
            )
        )
        narrationPanel = NarrationPanel(
            this, root, false,
            onPlayPause = { toggleNarration() },
            onSleep = {
                chrome.pauseHide()
                SleepTimer.showDialog(this, false, { stopNarration() }) { chrome.keepVisible() }
            },
            onSkip = {
                chrome.pauseHide()
                ReadAloudFilter.showDialog(this, bookKey, BookFormats.title(bookName)) { chrome.keepVisible() }
            },
            onStop = { stopNarration() },
            onRestart = { restartNarration() },
            onClose = { panelOpen = false; stopNarration() }
        )
        scrubber = ReaderScrubber(this, root) { fraction, finished ->
            val last = (source?.pageCount ?: 1) - 1
            val page = (fraction * last).roundToInt().coerceIn(0, last.coerceAtLeast(0))
            if (finished) chrome.keepVisible() else {
                chrome.pauseHide()
                narrationPage = page
                if (page != currentPage) goTo(page)
                narrationUiChanged()
            }
        }
        chrome.attach(scrubber.view)
        applyInsets()
        updatePageLabel()
    }

    private fun applyInsets() {
        if (::recycler.isInitialized) {
            val strip = mode == MODE_WEBTOON
            recycler.clipToPadding = false
            recycler.setPadding(0, if (strip) insetTop else 0, 0, if (strip) insetBottom else 0)
        }
        if (!::chrome.isInitialized) return
        chrome.setInsets(insetTop, insetBottom)
    }

    private fun toggleBars() = chrome.toggle()

    private fun rotate() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }

    private fun showTheme() {
        chrome.pauseHide()
        ReaderChrome.showThemeDialog(this) { applyTheme() }
    }

    private fun applyTheme() {
        root.setBackgroundColor(ReaderTheme.pageBackground(this))
        recycler.adapter?.notifyDataSetChanged()
        chrome.keepVisible()
    }

    private fun showMenu(anchor: View) {
        chrome.pauseHide()
        val entries = ReaderMenus.build(this, ReaderMenus.Spec(
            narrating = narrating,
            onReadAloud = { if (narrating) stopNarration() else toggleNarration() },
            onVoiceSettings = { startActivity(Intent(this, VoiceSettingsActivity::class.java)) },
            pageCount = source?.pageCount ?: 0,
            currentPage = currentPage,
            onPage = { goTo(it) },
            onSearch = null,
            onRotate = { rotate() },
            keepAwake = KeepAwake.enabled(this),
            onKeepAwake = { toggleKeepAwake() },
            onShare = { bookUri?.let { BookSharing.share(this, it, bookName) } },
            onDownload = { bookUri?.let { BookSharing.download(this, it, bookName) } },
            onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) }
        ))
        ReaderMenuPopup.show(this, anchor, entries) { chrome.keepVisible() }
    }

    private var narrating = false
    private var narrationRun = 0
    private var tts: android.speech.tts.TextToSpeech? = null
    private var ttsReady = false
    private val ocrWorker = Executors.newSingleThreadExecutor()

    private lateinit var narrationPanel: NarrationPanel
    private var panelOpen = false
    private var narrationPaused = false
    private var narrationPage = 0

    private fun narrationUiChanged() {
        if (narrating) panelOpen = true
        if (::narrationPanel.isInitialized) {
            val count = source?.pageCount ?: 0
            val text = tr("Page ${narrationPage + 1} of $count", "পৃষ্ঠা ${narrationPage + 1} / $count")
            val fraction = if (count > 1) narrationPage / (count - 1f) else 0f
            narrationPanel.update(if (panelOpen) (narrating && !narrationPaused) else null, text, fraction)
            if (::chrome.isInitialized) chrome.bottomExtraDp = if (narrationPanel.isShowing) 88 else 0
        }
        if (::chrome.isInitialized) chrome.refresh()
    }

    private fun restartNarration() {
        stopNarration()
        narrating = true
        narrationPaused = false
        narrationUiChanged()
        narratePage(currentPage, ++narrationRun, 0)
    }

    private fun toggleNarration() {
        if (narrating && !narrationPaused) {
            narrationPaused = true
            narrationRun++
            tts?.stop()
            narrationUiChanged()
            return
        }
        if (narrating && narrationPaused) {
            narrationPaused = false
            narrationUiChanged()
            narratePage(narrationPage, ++narrationRun, 0)
            return
        }
        if (tts == null) {
            tts = android.speech.tts.TextToSpeech(this) { status ->
                ttsReady = status == android.speech.tts.TextToSpeech.SUCCESS
                if (ttsReady && narrateWhenReady) {
                    narrateWhenReady = false
                    toggleNarration()
                }
            }
            narrateWhenReady = true
            toast(tr("Speech engine is starting…", "স্পিচ ইঞ্জিন চালু হচ্ছে…"))
            return
        }
        if (!ttsReady) {
            toast(tr("Speech engine is still starting.", "স্পিচ ইঞ্জিন এখনও চালু হচ্ছে।"))
            return
        }
        narrating = true
        narrationPaused = false
        narrationUiChanged()
        toast(tr(
            "Reading the text found on each page. Speech bubbles may be read imperfectly.",
            "প্রতিটি পৃষ্ঠায় পাওয়া লেখা পড়া হচ্ছে। স্পিচ বাবলের লেখা নিখুঁত নাও হতে পারে।"
        ))
        narratePage(currentPage, ++narrationRun, 0)
    }

    private var narrateWhenReady = false

    private fun stopNarration() {
        narrating = false
        narrationPaused = false
        narrateWhenReady = false
        narrationRun++
        tts?.stop()
        narrationUiChanged()
    }

    private fun narratePage(page: Int, run: Int, emptyInARow: Int) {
        val count = source?.pageCount ?: return
        if (page >= count || emptyInARow >= 3) {
            if (run == narrationRun) {
                runOnUiThread {
                    if (emptyInARow >= 3) toast(tr("No more readable text was found.", "আর পড়ার মতো লেখা পাওয়া যায়নি।"))
                    stopNarration()
                }
            }
            return
        }
        ocrWorker.execute {
            if (run != narrationRun) return@execute
            val text = try { recognize(page) } catch (error: Throwable) {
                runOnUiThread {
                    toast(tr("Could not scan this page: ", "পৃষ্ঠা স্ক্যান করা যায়নি: ") + (error.localizedMessage ?: ""))
                    stopNarration()
                }
                return@execute
            }
            runOnUiThread {
                if (run != narrationRun || !narrating) return@runOnUiThread
                val segments = ReadAloudFilter.clean(this, bookKey, text.split(Regex("\\n\\s*\\n|\\n")).map { it.trim() }.filter { it.length > 1 })
                if (page != currentPage) goTo(page)
                if (segments.isEmpty()) {
                    narratePage(page + 1, run, emptyInARow + 1)
                } else {
                    speakSegments(segments, page, run)
                }
            }
        }
    }

    private fun speakSegments(segments: List<String>, page: Int, run: Int) {
        val speech = tts ?: return
        val joined = segments.joinToString(" ")
        speech.setLanguage(when {
            VoiceEngines.hasBangla(joined) -> java.util.Locale("bn", "BD")
            joined.any { it in '\u0600'..'\u06FF' } -> java.util.Locale("ar")
            else -> java.util.Locale.getDefault()
        })
        speech.setSpeechRate(prefs.getFloat("narration_rate", 0.85f).coerceIn(0.5f, 1.5f))
        speech.setPitch(prefs.getFloat("narration_pitch", 1.0f).coerceIn(0.5f, 1.5f))
        val last = "comic-$run-$page-${segments.lastIndex}"
        speech.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == last) runOnUiThread {
                    if (run == narrationRun && narrating) {
                        if (SleepTimer.unitFinished()) stopNarration() else narratePage(page + 1, run, 0)
                    }
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {}
        })
        segments.forEachIndexed { index, text ->
            speech.speak(
                text,
                if (index == 0) android.speech.tts.TextToSpeech.QUEUE_FLUSH else android.speech.tts.TextToSpeech.QUEUE_ADD,
                null, "comic-$run-$page-$index"
            )
        }
    }

    private fun recognize(page: Int): String {
        val languages = OcrEngines.languages(this)
        var announced = false
        val dataRoot = OcrModels.ensure(this, languages) { _, _ ->
            if (!announced) {
                announced = true
                runOnUiThread { toast(tr("Downloading text recognition data…", "লেখা চেনার ডেটা ডাউনলোড হচ্ছে…")) }
            }
        }
        val bitmap = decodePage(page, 1600) ?: return ""
        val tess = com.googlecode.tesseract.android.TessBaseAPI()
        try {
            if (!tess.init(dataRoot.absolutePath, languages.joinToString("+"), com.googlecode.tesseract.android.TessBaseAPI.OEM_LSTM_ONLY)) {
                throw java.io.IOException("Text recognition could not start.")
            }
            tess.setPageSegMode(com.googlecode.tesseract.android.TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
            tess.setImage(bitmap)
            return tess.getUTF8Text().orEmpty().trim()
        } finally {
            tess.recycle()
            bitmap.recycle()
        }
    }

    private fun toast(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    private fun showGoToPage() {
        val count = source?.pageCount ?: return
        chrome.pauseHide()
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText((currentPage + 1).toString())
            selectAll()
            setTextColor(Ui.palette(this@ComicReaderActivity).text)
        }
        KDialog(this)
            .setTitle(tr("Go to page (1–$count)", "পৃষ্ঠায় যান (১–$count)"))
            .setView(input)
            .setPositiveButton(tr("Go", "যান")) { _, _ ->
                input.text.toString().toIntOrNull()?.let { goTo(it - 1) }
                chrome.keepVisible()
            }
            .setNegativeButton(tr("Cancel", "বাতিল")) { _, _ -> chrome.keepVisible() }
            .show()
    }

    private fun onStripTap(y: Float, height: Int) {
        when (ReaderScroll.tapStep(this, ScrollMode.VERTICAL, 0f, y, 0, height)) {
            -1 -> recycler.smoothScrollBy(0, -(height * 0.85f).toInt())
            1 -> recycler.smoothScrollBy(0, (height * 0.85f).toInt())
            else -> toggleBars()
        }
    }

    private fun applyMode(newMode: String, page: Int) {
        mode = newMode
        bitmapCache.evictAll()
        val rtl = mode == MODE_RTL
        if (mode == MODE_WEBTOON) {
            snap.attachToRecyclerView(null)
            recycler.layoutManager = LinearLayoutManager(this, RecyclerView.VERTICAL, false)
        } else {
            recycler.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, rtl)
            snap.attachToRecyclerView(recycler)
        }
        stripFrame.zoomActive = mode == MODE_WEBTOON
        stripFrame.reset()
        decodedStripZoom = 1f
        if (mode == MODE_WEBTOON && zoomPercent > 100) stripFrame.post { stripFrame.setZoomCentered(zoomPercent / 100f) }
        applyInsets()
        recycler.adapter = PageAdapter()
        (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(page, 0)
        setPage(page)
    }

    private fun showZoomDialog() {
        chrome.pauseHide()
        val editor = ReaderControls.percentEditor(
            this, Ui.palette(this), tr("Zoom", "জুম"), 100, 400, 25, zoomPercent.coerceIn(100, 400)
        ) { percent ->
            zoomPercent = percent
            if (mode == MODE_WEBTOON) {
                stripFrame.setZoomCentered(percent / 100f)
            } else {
                for (i in 0 until recycler.childCount) {
                    (recycler.getChildAt(i) as? ZoomImageView)?.baseZoom = percent / 100f
                }
            }
        }
        KDialog(this)
            .setTitle(tr("Zoom", "জুম"))
            .setMessage(tr("Drag the slider, tap − or +, or type a number. You can also pinch the page.", "স্লাইডার টানুন, − বা + চাপুন, অথবা সংখ্যা লিখুন। পৃষ্ঠায় পিঞ্চ করেও জুম করা যায়।"))
            .setView(editor)
            .setPositiveButton(tr("Done", "শেষ")) { _, _ -> chrome.keepVisible() }
            .setOnCancelListener { chrome.keepVisible() }
            .show()
    }

    private fun showNoteDialog() {
        chrome.pauseHide()
        val page = currentPage
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP
            setTextColor(Ui.palette(this@ComicReaderActivity).text)
            hint = tr("Write a note for this page", "এই পৃষ্ঠার জন্য নোট লিখুন")
        }
        KDialog(this)
            .setTitle(tr("Notes · Page ${page + 1}", "নোট · পৃষ্ঠা ${page + 1}"))
            .setView(input)
            .setPositiveButton(tr("Add note", "নোট যোগ করুন")) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty()) {
                    val label = tr("Page ${page + 1}: ", "পৃষ্ঠা ${page + 1}: ")
                    Notes.add(this, bookKey, BookFormats.title(bookName), "c:$page", label + value)
                    android.widget.Toast.makeText(this, tr("Added to notes.", "নোটে যোগ হয়েছে।"), android.widget.Toast.LENGTH_SHORT).show()
                }
                chrome.keepVisible()
            }
            .setNeutralButton(tr("All notes", "সব নোট")) { _, _ ->
                startActivity(
                    Intent(this, NotesActivity::class.java)
                        .putExtra(NotesActivity.EXTRA_KEY, bookKey)
                        .putExtra(NotesActivity.EXTRA_TITLE, BookFormats.title(bookName))
                )
                chrome.keepVisible()
            }
            .setNegativeButton(tr("Cancel", "বাতিল")) { _, _ -> chrome.keepVisible() }
            .setOnCancelListener { chrome.keepVisible() }
            .show()
    }

    private fun fromComicMode(value: String): ScrollMode = when (value) {
        MODE_RTL -> ScrollMode.LTR
        MODE_WEBTOON -> ScrollMode.VERTICAL
        else -> ScrollMode.RTL
    }

    private fun toComicMode(value: ScrollMode): String = when (value) {
        ScrollMode.LTR -> MODE_RTL
        ScrollMode.VERTICAL -> MODE_WEBTOON
        ScrollMode.RTL -> MODE_LTR
    }

    private fun showBookmarks() {
        val count = source?.pageCount ?: return
        chrome.pauseHide()
        ReaderBookmarksDialog.show(
            this, bookKey, tr("Page ${currentPage + 1}", "পৃষ্ঠা ${currentPage + 1}"), "c:$currentPage",
            { item -> item.position.removePrefix("c:").toIntOrNull()?.let { goTo(it.coerceIn(0, count - 1)) } }
        ) { chrome.keepVisible() }
    }

    private fun showModeDialog() {
        chrome.pauseHide()
        ReaderScroll.showDialog(this, fromComicMode(mode), { chosen ->
            ReaderScroll.save(this, bookKey, chosen)
            val next = toComicMode(chosen)
            if (next != mode) applyMode(next, currentPage)
        }) { chrome.keepVisible() }
    }

    private fun goTo(page: Int) {
        val count = source?.pageCount ?: return
        val target = page.coerceIn(0, count - 1)
        (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(target, 0)
        setPage(target)
    }

    private fun step(delta: Int) {
        val count = source?.pageCount ?: return
        val target = (currentPage + delta).coerceIn(0, count - 1)
        if (target != currentPage) recycler.smoothScrollToPosition(target)
    }

    private fun onPageTap(x: Float, width: Int) {
        when (val turn = ReaderScroll.tapStep(this, fromComicMode(mode), x, 0f, width, 0)) {
            0 -> toggleBars()
            else -> step(turn)
        }
    }

    private fun updateFromSnap() {
        val manager = recycler.layoutManager as? LinearLayoutManager ?: return
        val view = snap.findSnapView(manager) ?: return
        setPage(manager.getPosition(view))
    }

    private fun updateFromLayout() {
        val manager = recycler.layoutManager as? LinearLayoutManager ?: return
        val count = source?.pageCount ?: return
        var first = manager.findFirstVisibleItemPosition()
        if (first < 0) return
        val view = manager.findViewByPosition(first)
        if (view != null && view.bottom < recycler.height / 3 && first + 1 < count) first++
        setPage(first)
    }

    private fun setPage(page: Int) {
        currentPage = page
        source?.pageCount?.let { ReadingProgress.set(this, bookKey, ReadingProgress.pageFraction(page, it), page) }
        updatePageLabel()
    }

    private fun updatePageLabel() {
        val count = source?.pageCount ?: return
        if (::scrubber.isInitialized) scrubber.setLabel(currentPage + 1, count)
    }

    private fun targetWidth(): Int {
        val screen = resources.displayMetrics.widthPixels
        return if (mode == MODE_WEBTOON) minOf((screen * decodedStripZoom).toInt(), 2400) else minOf(screen * 2, 2400)
    }

    private fun decodePage(index: Int, target: Int): Bitmap? {
        val pages = source ?: return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            pages.open(index).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= target) sample *= 2

            while ((bounds.outWidth / sample).toLong() * (bounds.outHeight / sample) * 4L > 24L * 1024 * 1024) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            pages.open(index).use { BitmapFactory.decodeStream(it, null, options) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun prefetch(index: Int) {
        val count = source?.pageCount ?: return
        if (index < 0 || index >= count || bitmapCache.get(index) != null) return
        val target = targetWidth()
        decoder.execute {
            if (bitmapCache.get(index) == null) decodePage(index, target)?.let { bitmapCache.put(index, it) }
        }
    }

    private class PageHolder(val image: ImageView) : RecyclerView.ViewHolder(image) {
        var boundIndex = -1
    }

    private inner class PageAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun getItemCount(): Int = source?.pageCount ?: 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val view: ImageView = if (mode == MODE_WEBTOON) {
                ImageView(parent.context).apply {
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
            } else {
                ZoomImageView(parent.context).apply {
                    baseZoom = zoomPercent / 100f
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    onTap = { x, width -> onPageTap(x, width) }
                }
            }
            return PageHolder(view)
        }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            holder.boundIndex = position
            val cached = bitmapCache.get(position)
            if (cached != null) {
                show(holder, cached)
            } else {
                holder.image.setImageDrawable(null)
                if (mode == MODE_WEBTOON) holder.image.minimumHeight = (resources.displayMetrics.widthPixels * 1.4f).toInt()
                val target = targetWidth()
                decoder.execute {
                    val bitmap = decodePage(position, target)
                    if (bitmap != null) bitmapCache.put(position, bitmap)
                    runOnUiThread {
                        if (!isDestroyed && holder.boundIndex == position && bitmap != null) show(holder, bitmap)
                    }
                }
            }
            prefetch(position + 1)
            if (mode != MODE_WEBTOON) prefetch(position - 1)
        }

        override fun onViewRecycled(holder: PageHolder) {
            holder.boundIndex = -1
            holder.image.setImageDrawable(null)
        }

        private fun show(holder: PageHolder, bitmap: Bitmap) {
            holder.image.minimumHeight = 0
            (holder.image as? ZoomImageView)?.baseZoom = zoomPercent / 100f
            holder.image.colorFilter = ReaderTheme.pageFilter(this@ComicReaderActivity)
            holder.image.setImageBitmap(bitmap)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (source != null && ::recycler.isInitialized) {
            val page = currentPage
            recycler.post { goTo(page) }
        }
    }

    override fun onPause() {
        super.onPause()
        if (source != null) {
            prefs.edit().putInt("comic_page_$bookKey", currentPage).apply()
        }
    }

    override fun onDestroy() {
        SleepTimer.cancel()
        handler.removeCallbacksAndMessages(null)
        narrationRun++
        tts?.stop()
        tts?.shutdown()
        ocrWorker.shutdownNow()
        if (::chrome.isInitialized) chrome.destroy()
        decoder.shutdownNow()
        try {
            source?.close()
        } catch (_: Exception) {
        }
        source = null
        super.onDestroy()
    }

    companion object {
        const val MODE_LTR = "ltr"
        const val MODE_RTL = "rtl"
        const val MODE_WEBTOON = "webtoon"
    }
}

private class StripFrame(context: android.content.Context) : FrameLayout(context) {
    var zoomActive = false
    var onZoomFinished: (Float) -> Unit = {}
    private var zoom = 1f
    private var offsetX = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var panning = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            applyZoom(zoom * detector.scaleFactor, detector.focusX)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            onZoomFinished(zoom)
        }
    })

    private val child: View? get() = if (childCount > 0) getChildAt(0) else null

    fun reset() {
        zoom = 1f
        offsetX = 0f
        child?.let {
            it.translationX = 0f
            val params = it.layoutParams
            if (params.width != ViewGroup.LayoutParams.MATCH_PARENT) {
                params.width = ViewGroup.LayoutParams.MATCH_PARENT
                it.layoutParams = params
            }
        }
    }

    fun setZoomCentered(level: Float) {
        applyZoom(level, width / 2f)
        onZoomFinished(zoom)
    }

    private fun applyZoom(requested: Float, focusX: Float) {
        val target = requested.coerceIn(1f, 4f)
        val view = child ?: return
        if (width == 0 || target == zoom) return
        val contentX = (focusX - offsetX) / zoom
        zoom = target
        offsetX = (focusX - contentX * zoom).coerceIn(-(width * zoom - width), 0f)
        val params = view.layoutParams
        params.width = (width * zoom).toInt()
        view.layoutParams = params
        view.translationX = offsetX
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (zoomActive) scaler.onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (!zoomActive) return false
        if (event.pointerCount > 1 || scaler.isInProgress) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                panning = false
            }
            MotionEvent.ACTION_MOVE -> if (zoom > 1.01f) {
                val dx = event.x - lastX
                val dy = event.y - lastY
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                    panning = true
                    lastX = event.x
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!zoomActive) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (panning && event.pointerCount == 1) {
                val dx = event.x - lastX
                lastX = event.x
                offsetX = (offsetX + dx).coerceIn(-(width * zoom - width), 0f)
                child?.translationX = offsetX
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> panning = false
        }
        return true
    }
}
