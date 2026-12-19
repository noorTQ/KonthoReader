// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import androidx.activity.ComponentActivity
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.LoadParams
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.IOException
import java.util.Locale
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.roundToInt

private data class Book(val uri: Uri, val name: String, val path: String? = null)

private class BookPermissionException(cause: Throwable) : IOException(cause.message, cause)

private class PickPdfWithHint(private val hint: () -> Uri?) : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        val intent = super.createIntent(context, input)
        val start = hint()
        if (start != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, start)
        }
        return intent
    }
}

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private val worker = Executors.newSingleThreadExecutor()
    private val thumbnailWorker = Executors.newSingleThreadExecutor()
    private val preferences by lazy { getSharedPreferences("kontho_library", MODE_PRIVATE) }
    private var books: List<Book> = emptyList()
    @Volatile private var libraryScanGeneration = 0
    @Volatile private var libraryScanRunning = false
    private var currentBook: Book? = null
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var decryptedPdfCacheFile: File? = null
    @Volatile private var activePdfPassword: String? = null
    @Volatile private var currentPage = 0
    private var pageCount = 0
    private var pageText = ""
    private val pageLinksByPage = mutableMapOf<Int, List<PdfLinkRegion>>()
    private val pageCommentsByPage = mutableMapOf<Int, List<PdfLinkRegion>>()
    private var loadedPdfComments: List<PdfExtras.Comment>? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isNarrating = false
    private var narrationPaused = false
    private var narrationCurrentSegmentIndex = 0
    private var narrationPageIndex = 0
    private var narrationSegments: List<String> = emptyList()
    private var narrationRunId = 0
    private val queuedOcrPages = ConcurrentHashMap.newKeySet<String>()
    private var lastNarrationUtteranceId: String? = null

    private var neuralActive = false

    private var neuralFallbackNotified = false
    private var lastNarrationMode = "device"
    private var continuousNarrationSession = false
    private var offlineOcrNoticeShown = false
    private var seenOcrCacheClearedAt = 0L
    private var showingLibrary = true
    private var settingsSnapshot = ""
    private var lastBookFolderUri: String? = null
    private var pendingFolderScan = false
    @Volatile private var readerGeneration = 0

    private lateinit var libraryGrid: GridLayout
    private lateinit var libraryCount: TextView
    private lateinit var librarySwipe: SwipeRefreshLayout
    private lateinit var readerScroll: ScrollView
    private lateinit var horizontalPageScroll: PagerScrollView
    private lateinit var pagesContainer: LinearLayout
    private lateinit var readerMenuButton: TextView
    private lateinit var readerPageTitle: TextView
    private lateinit var pageScrubber: TextView
    private var readerOptionsPopup: PopupWindow? = null
    private lateinit var readerPlaybackPanel: LinearLayout
    private lateinit var readerPlaybackButtons: LinearLayout
    private lateinit var readerPositionLabel: TextView
    private lateinit var readerPositionProgress: ProgressBar
    private lateinit var readerPauseButton: TextView
    private lateinit var progressPanel: LinearLayout
    private lateinit var progressLabel: TextView
    private lateinit var progressBar: ProgressBar
    private var progressAnimator: ValueAnimator? = null
    private val pageImages = mutableListOf<ImageView>()
    private val pageFrames = mutableListOf<FrameLayout>()
    private var pageDimensions: List<Pair<Int, Int>> = emptyList()
    private val pageBitmaps = mutableMapOf<Int, Bitmap>()
    private val pageTextCache = mutableMapOf<Int, String>()
    private val ocrTextCache = ConcurrentHashMap<String, String>()
    private val queuedPageRenders = mutableSetOf<Int>()
    private var zoomScale = 1.0f
    private var basePageWidthPx = 0
    private var scaleGestureDetector: ScaleGestureDetector? = null
    private var zoomGestureOccurred = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideReaderOverlaysRunnable = Runnable { hideReaderOverlays() }
    private var readerChrome: ReaderChrome? = null
    private var readerBackButton: View? = null
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDidMove = false

    private val openPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openGrantedPdf(uri)
    }

    private var rePickHint: Uri? = null
    private val rePickPdf = registerForActivityResult(PickPdfWithHint { rePickHint }) { uri ->
        if (uri != null) openGrantedPdf(uri)
    }

    private var pendingPermissionBook: Book? = null
    private val requestStoragePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val book = pendingPermissionBook
        pendingPermissionBook = null
        if (book != null) {
            if (granted) openBook(book) else showPermissionHelp(book, allowStoragePrompt = false)
        }
    }

    private val createPdfCopy = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { destination ->
        if (destination != null) copyCurrentBookTo(destination)
    }

    private val chooseBookFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            BookFolders.add(this, uri)
            refreshLibrary()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val theme = getSharedPreferences("kontho_library", MODE_PRIVATE).getString("app_theme", "system")
        val dark = when (theme) {
            "dark" -> true
            "light" -> false
            else -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        setTheme(if (dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        Ui.applySystemBars(window, Ui.palette(this))
        PDFBoxResourceLoader.init(applicationContext)
        tts = TextToSpeech(this, this)
        lastBookFolderUri = BookFolders.signature(this)
        showLibrary()

        refreshLibrary(fullScan = !preferences.getBoolean(KEY_LIBRARY_SCANNED, false))
        settingsSnapshot = currentSettingsSnapshot()
        if (!getSharedPreferences("kontho_library", MODE_PRIVATE).getBoolean("setup_done", false)) {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("first_run", true))
        }
        handleIncomingPdfIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingPdfIntent(intent)
    }

    private fun handleIncomingPdfIntent(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_VIEW) return
        val uri = incoming.data ?: return
        if (uri.scheme != "content" && uri.scheme != "file") {
            toast("Kontho can open PDF files shared by Android, but not direct web links.")
            return
        }
        if (uri.scheme == "file" && pointsIntoPrivateData(uri)) return
        openGrantedPdf(uri)
    }

    private fun pointsIntoPrivateData(uri: Uri): Boolean = try {
        val target = java.io.File(uri.path.orEmpty()).canonicalPath
        listOf(applicationInfo.dataDir, applicationInfo.deviceProtectedDataDir).any { root ->
            root != null && (target == root || target.startsWith("$root/"))
        }
    } catch (_: Exception) {
        true
    }

    private fun savedFolderUri(): Uri? =
        BookFolders.all(this).firstOrNull()

    private fun openGrantedPdf(uri: Uri) {
        keepReadPermission(uri)
        val stable = BookAccess.stableUri(this, uri, savedFolderUri())
        var name = displayName(uri)
        if (BookFormats.kindOf(name) == null) {
            BookFormats.extensionForMime(contentResolver.getType(uri))?.let { name = "$name.$it" }
        }
        val book = Book(stable, name)
        if (BookAccess.isDurable(this, stable)) rememberRecentBook(book)
        openBook(book)
    }

    private var offeredUpdateVersion: String? = null
    private var updatePollScheduled = false
    private var appResumed = false
    private val updatePoll = Runnable {
        updatePollScheduled = false
        offerDownloadedUpdate()
    }

    private fun offerDownloadedUpdate() {
        if (!preferences.getBoolean("setup_done", false) || !showingLibrary) return
        val installed = try { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() } catch (_: Exception) { return }
        Thread {
            val scan = UpdateInstaller.scan(this, installed)
            val found = scan.found
            if (found == null) {
                if (scan.downloading || UpdateInstaller.waitingForDownload(this)) {
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed && appResumed && !updatePollScheduled) {
                            updatePollScheduled = true
                            mainHandler.postDelayed(updatePoll, 3000L)
                        }
                    }
                }
                return@Thread
            }
            UpdateInstaller.clearWait(this)
            mainHandler.post {
                if (isFinishing || isDestroyed || offeredUpdateVersion == found.version) return@post
                offeredUpdateVersion = found.version
                KDialog(this)
                    .setTitle(tr("Update downloaded", "আপডেট ডাউনলোড হয়েছে"))
                    .setMessage(tr(
                        "Kontho ${found.version} is saved in your Downloads folder. Install it now?",
                        "কণ্ঠ ${found.version} আপনার Downloads ফোল্ডারে আছে। এখনই ইনস্টল করবেন?"
                    ))
                    .setNegativeButton(tr("Later", "পরে"), null)
                    .setPositiveButton(tr("Install", "ইনস্টল")) { _, _ ->
                        if (!UpdateInstaller.canInstall(this)) {
                            toast(tr("Allow Kontho to install apps, then come back.", "কণ্ঠকে অ্যাপ ইনস্টলের অনুমতি দিন, তারপর ফিরে আসুন।"))
                            offeredUpdateVersion = null
                            UpdateInstaller.requestPermission(this)
                        } else if (!UpdateInstaller.install(this, found)) {
                            toast(tr("Could not open the installer.", "ইনস্টলার খোলা যায়নি।"))
                        }
                    }
                    .show()
            }
        }.start()
    }

    private fun maybeCheckForUpdatesAutomatically() {
        if (!preferences.getBoolean("setup_done", false)) return
        if (!preferences.getBoolean("auto_check_updates", true)) return

        val now = System.currentTimeMillis()

        val lastSuccessfulCheck = preferences.getLong("last_update_success_ms", 0L)
        if (now - lastSuccessfulCheck < 24L * 60L * 60L * 1000L) return
        val lastAttempt = preferences.getLong("last_update_attempt_ms", 0L)
        if (now - lastAttempt < 30L * 60L * 1000L) return
        preferences.edit().putLong("last_update_attempt_ms", now).apply()

        GithubReleaseChecker.check(this) { result ->
            if (isFinishing || isDestroyed) return@check
            if (result.latestVersion != null) {
                preferences.edit()
                    .putLong("last_update_success_ms", System.currentTimeMillis())
                    .apply()
            }
            if (!preferences.getBoolean("auto_check_updates", true) || !result.updateAvailable) return@check

            val apkUrl = result.apkDownloadUrl
            AlertDialog.Builder(this)
                .setTitle("কণ্ঠ · Kontho Reader update")
                .setMessage(
                    "A newer version (${result.latestVersion}) is available. " +
                        "You have ${result.installedVersion}. Your default browser will open the APK download so you can save it in your Downloads folder."
                )
                .setPositiveButton("Download in browser") { _, _ ->
                    if (!apkUrl.isNullOrBlank()) {
                        openApkDownloadInBrowser(apkUrl)
                    } else {
                        try {
                            startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(result.releaseUrl ?: GithubReleaseChecker.RELEASES_URL)
                                ).addCategory(Intent.CATEGORY_BROWSABLE)
                            )
                        } catch (_: Exception) {
                            toast("Could not open the update page.")
                        }
                    }
                }
                .setNegativeButton("Later", null)
                .show()
        }
    }
    private fun openApkDownloadInBrowser(url: String) {
        if (!GithubReleaseChecker.isTrustedApkDownloadUrl(url)) {
            toast("The APK download link is not a trusted GitHub release.")
            return
        }
        try {
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }

            val browserPackage = packageManager.resolveActivity(
                browserIntent,
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
            )?.activityInfo?.packageName
            if (!browserPackage.isNullOrBlank() &&
                browserPackage != "android" &&
                browserPackage != packageName
            ) {
                browserIntent.setPackage(browserPackage)
            }
            UpdateInstaller.markDownloadStarted(this)
            startActivity(browserIntent)
        } catch (_: Exception) {
            toast("Could not open your default browser to download the APK.")
        }
    }

    private fun currentSettingsSnapshot(): String {
        val p = getSharedPreferences("kontho_library", MODE_PRIVATE)
        return listOf("app_theme", "app_accent", "app_language", "library_view", "grid_columns", "sort_field", "sort_descending", "book_folders", "book_folder_uri")
            .joinToString("|") { key -> p.all[key]?.toString() ?: "" }
    }

    override fun onResume() {
        super.onResume()
        appResumed = true

        val clearedAt = preferences.getLong(OcrEngines.KEY_CACHE_CLEARED_AT, 0L)
        if (clearedAt != seenOcrCacheClearedAt) {
            seenOcrCacheClearedAt = clearedAt
            ocrTextCache.clear()
        }

        if (ttsReady) {
            tts?.setSpeechRate(preferences.getFloat("narration_rate", 0.85f).coerceIn(0.5f, 1.5f))
            tts?.setPitch(preferences.getFloat("narration_pitch", 1.0f).coerceIn(0.5f, 1.5f))
        }
        maybeCheckForUpdatesAutomatically()
        offerDownloadedUpdate()
        applyKeepScreenAwakeFlag()
        val snapshot = currentSettingsSnapshot()
        val folderUri = BookFolders.signature(this)
        val folderChanged = folderUri != lastBookFolderUri
        if (settingsSnapshot.isNotEmpty() && snapshot != settingsSnapshot) {
            settingsSnapshot = snapshot
            lastBookFolderUri = folderUri
            if (folderChanged) pendingFolderScan = !folderUri.isNullOrBlank()
            if (showingLibrary) {
                val cachedBooks = books
                showLibrary()
                books = cachedBooks
                renderBookGrid()
                if (folderChanged && !folderUri.isNullOrBlank()) {
                    pendingFolderScan = false
                    refreshLibrary()
                }
            } else if (currentBook != null && pageDimensions.isNotEmpty()) {
                val selectedPage = currentPage
                val generation = ++readerGeneration
                buildReaderScreen()
                buildContinuousPages(generation, selectedPage)
            }
            return
        }
        if (snapshot.isNotEmpty()) settingsSnapshot = snapshot
        lastBookFolderUri = folderUri

        if (::libraryGrid.isInitialized && showingLibrary) renderBookGrid()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (showingLibrary) Ui.applySystemBars(window, Ui.palette(this))
        if (showingLibrary) {
            val cachedBooks = books
            showLibrary()
            books = cachedBooks
            renderBookGrid()

        } else if (currentBook != null && pageDimensions.isNotEmpty()) {
            val selectedPage = currentPage
            val generation = ++readerGeneration
            buildReaderScreen()
            buildContinuousPages(generation, selectedPage)
        }
        settingsSnapshot = currentSettingsSnapshot()
        lastBookFolderUri = BookFolders.signature(this)
    }

    private fun showLibrary() {
        readerGeneration++
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        stopReaderNarration()
        releaseReaderBitmaps()
        showingLibrary = true

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        applyKeepScreenAwakeFlag()
        currentBook = null
        activePdfPassword = null
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE

        val prefs = preferences
        val palette = Ui.palette(this)
        val dark = palette.dark
        val appLanguage = prefs.getString("app_language", "en") == "bn"
        setTheme(if (dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        fun label(en: String, bn: String) = if (appLanguage) bn else en
        Ui.applySystemBars(window, palette)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.kontho_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "কণ্ঠ · Kontho Reader logo"
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })

        val titleColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleColumn.addView(Ui.text(this, "কণ্ঠ", 24f, palette.accent, bold = true).apply { maxLines = 1 })
        titleColumn.addView(Ui.text(this, "KONTHO READER", 10f, palette.textMuted).apply {
            letterSpacing = 0.16f
            maxLines = 1
        })
        header.addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        header.addView(
            Ui.iconButton(this, palette, R.drawable.ic_search, label("Search books", "বই খুঁজুন")) {
                toggleSearchRow()
            },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) }
        )
        header.addView(
            Ui.iconButton(this, palette, R.drawable.ic_tune, label("Settings", "সেটিংস")) {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            },
            LinearLayout.LayoutParams(dp(44), dp(44))
        )
        root.addView(header, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(56)
        ))

        val sortRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        libraryCount = Ui.text(this, "", 13f, palette.textMuted)
        sortRow.addView(libraryCount, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val notesButton = Ui.text(this, tr("📝 Notes", "📝 নোট"), 13f, palette.accent, bold = true).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = Ui.rippleShape(palette.accentSoft, dp(16).toFloat(), palette.ripple)
            isClickable = true
            isFocusable = true
            maxLines = 1
            setOnClickListener { openNotes() }
        }
        filterButton = Ui.text(this, "", 13f, palette.accent, bold = true).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = Ui.rippleShape(palette.accentSoft, dp(16).toFloat(), palette.ripple)
            isClickable = true
            isFocusable = true
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { showViewDialog() }
        }
        updateFilterButton()
        sortRow.addView(notesButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6) })
        sortRow.addView(filterButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(sortRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4); bottomMargin = dp(8) })
        searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        val searchInput = EditText(this).apply {
            isSingleLine = true
            hint = label("Search your books…", "বই খুঁজুন…")
            setTextColor(palette.text)
            setHintTextColor(palette.textMuted)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    libraryFilter = libraryFilter.copy(query = s?.toString().orEmpty())
                    mainHandler.removeCallbacks(redrawFolders)
                    mainHandler.postDelayed(redrawFolders, 250)
                }
            })
        }
        searchInput.tag = "library_search_input"
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(Ui.text(this, "✕", 18f, palette.accent, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            isClickable = true
            isFocusable = true
            contentDescription = label("Close search", "সার্চ বন্ধ করুন")
            setOnClickListener { toggleSearchRow() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(searchRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) })

        val columns = if (prefs.getString("library_view", "grid") == "list") {
            1
        } else {
            prefs.getInt("grid_columns", 2).coerceIn(1, 10)
        }
        libraryGrid = GridLayout(this).apply {
            columnCount = columns
            alignmentMode = GridLayout.ALIGN_BOUNDS
            useDefaultMargins = false
        }
        val listScroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(88))
            addView(libraryGrid, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        librarySwipe = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(palette.accent)
            setProgressBackgroundColorSchemeColor(palette.surface)
            setOnRefreshListener {
                isRefreshing = false
                refreshLibrary()
            }
            addView(listScroll, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        val openPdfButton = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            contentDescription = label("Open a PDF", "PDF খুলুন")
            background = Ui.rippleShape(palette.accent, dp(28).toFloat(), 0x33FFFFFF)
            elevation = dp(6).toFloat()
            isClickable = true
            isFocusable = true
            addView(
                Ui.icon(this@MainActivity, R.drawable.ic_add, palette.onAccent, 26),
                LinearLayout.LayoutParams(dp(26), dp(26))
            )
            setOnClickListener { openPdf.launch(BookFormats.PICKER_TYPES) }
            Ui.pressable(this, 0.92f)
        }
        val libraryHolder = FrameLayout(this)
        libraryHolder.addView(librarySwipe, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        libraryHolder.addView(openPdfButton, FrameLayout.LayoutParams(
            dp(56), dp(56), Gravity.BOTTOM or Gravity.END
        ).apply { setMargins(0, 0, dp(4), dp(12)) })
        root.addView(libraryHolder, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        root.addView(createProgressPanel(dark), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)
        installContentInsets(root, dp(16), dp(8), dp(16), dp(8))
        renderBookGrid()
        worker.execute { closeCurrentRenderer() }
    }

    private fun installContentInsets(root: View, left: Int, top: Int, right: Int, bottom: Int) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(left + safe.left, top + safe.top, right + safe.right, bottom + safe.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun sortBooksInMemory() {
        val field = preferences.getString("sort_field", "name") ?: "name"
        val descending = preferences.getBoolean("sort_descending", false)
        books = LibrarySort.sort(books, field, descending, { it.name }, { modifiedFor(it) })
    }

    private fun refreshLibrary(fullScan: Boolean = true) {
        if (!::libraryGrid.isInitialized || !showingLibrary) return
        val generation = ++libraryScanGeneration
        libraryScanRunning = true
        setBusy(if (BookFolders.all(this).isEmpty()) "Finding recent books…" else "Scanning folders…")
        worker.execute {
            val found = LinkedHashMap<String, Book>()
            scanExcluded = BookFolders.excluded(this)
            val folderTree = savedFolderUri()

            val recentOriginals = HashMap<String, Uri>()
            preferences.getStringSet(KEY_RECENT_BOOKS, emptySet()).orEmpty().forEach { value ->
                if (generation != libraryScanGeneration) return@execute
                try {
                    val original = Uri.parse(value)
                    val stable = BookAccess.stableUri(this, original, folderTree)
                    when (BookAccess.probe(this, stable)) {

                        BookAccess.Access.DENIED -> {
                            forgetRecentBook(original)
                            return@forEach
                        }

                        BookAccess.Access.MISSING -> return@forEach
                        BookAccess.Access.OK -> Unit
                    }
                    found[stable.toString()] = Book(
                        stable,
                        preferences.getString(recentNameKey(original), null) ?: displayName(stable)
                    )
                    recentOriginals[stable.toString()] = original
                } catch (_: Exception) {

                }
            }

            if (!fullScan) {

                for (cached in loadLibraryCache()) {
                    if (generation != libraryScanGeneration) return@execute
                    val key = cached.uri.toString()
                    if (found.containsKey(key)) continue
                    if (cached.path != null && !java.io.File(cached.path).exists()) continue
                    try {
                        if (BookAccess.probe(this, cached.uri) == BookAccess.Access.OK) found[key] = cached
                    } catch (_: Exception) {
                    }
                }
            }

            mainHandler.post {
                if (generation == libraryScanGeneration && showingLibrary) {
                    books = found.values.toList().map { withAlias(it) }
                    renderBookGrid()
                }
            }

            if (fullScan && generation == libraryScanGeneration) {
                for (treeUri in BookFolders.all(this)) {
                    if (generation != libraryScanGeneration) break
                    try {
                        val folder = DocumentFile.fromTreeUri(this, treeUri)
                        if (folder != null && folder.canRead()) collectPdfBooks(folder, found, 0, generation)
                    } catch (_: SecurityException) {

                    } catch (_: Exception) {

                    }
                }

                if (AllFilesAccess.enabled(this)) {
                    for ((uri, name, path) in AllFilesAccess.scan(this) { generation != libraryScanGeneration }) {

                        if (path != null) {
                            if (!java.io.File(path).canRead()) continue
                        } else if (BookAccess.probe(this, uri) != BookAccess.Access.OK) continue
                        found.getOrPut(uri.toString()) { Book(uri, name, path) }
                    }
                }

                for ((uri, name, path) in BookFolders.savedDownloads(this)) {
                    if (BookAccess.probe(this, uri) == BookAccess.Access.OK) found.getOrPut(uri.toString()) { Book(uri, name, path) }
                }
            }

            if (generation != libraryScanGeneration) return@execute

            if (scanExcluded.isNotEmpty()) {
                found.values.removeAll { book ->
                    val folder = bookFolderDocId(book)
                    folder != null && LibraryFolders.isExcluded(scanExcluded, folder)
                }
            }

            val unique = BookAccess.dedupe(
                found.values.toList(), { it.uri }, { it.name },
                { uri -> fileSize(uri) },
                { it.path != null }
            )
            val removedDuplicates = unique.size != found.size
            if (removedDuplicates) {
                val kept = unique.map { it.uri.toString() }.toSet()
                recentOriginals.forEach { (shown, original) -> if (shown !in kept) forgetRecentBook(original) }
            }
            val field = preferences.getString("sort_field", "name") ?: "name"
            val descending = preferences.getBoolean("sort_descending", false)
            modifiedCache.clear()
            val shown = unique.map { withAlias(it) }
            val sorted = LibrarySort.sort(shown, field, descending, { it.name }, { modifiedFor(it) })
            if (fullScan) {
                saveLibraryCache(unique)
                preferences.edit().putBoolean(KEY_LIBRARY_SCANNED, true).apply()
            }
            mainHandler.post {
                if (generation != libraryScanGeneration) return@post
                libraryScanRunning = false
                if (!showingLibrary) {
                    pendingFolderScan = true
                    if (::librarySwipe.isInitialized) librarySwipe.isRefreshing = false
                    clearBusy()
                    return@post
                }
                books = sorted
                if (sorted.isEmpty() || removedDuplicates || folderMode() != "all") renderBookGrid() else reorderBookCards(sorted)
                if (::librarySwipe.isInitialized) librarySwipe.isRefreshing = false
                clearBusy()
            }
        }
    }

    @Volatile private var scanExcluded: List<String> = emptyList()

    private fun collectPdfBooks(
        folder: DocumentFile,
        found: LinkedHashMap<String, Book>,
        depth: Int,
        generation: Int
    ) {
        if (depth > 10 || generation != libraryScanGeneration) return
        for (file in folder.listFiles()) {
            if (generation != libraryScanGeneration) return
            try {
                if (file.isDirectory) {
                    val id = try { android.provider.DocumentsContract.getDocumentId(file.uri) } catch (_: Exception) { null }
                    if (id != null && LibraryFolders.isExcluded(scanExcluded, id)) continue
                    collectPdfBooks(file, found, depth + 1, generation)
                } else if (file.isFile && isPdf(file)) {
                    val uri = file.uri
                    val key = uri.toString()
                    val book = Book(uri, file.name ?: "Untitled book.pdf")
                    found[key] = book
                    mainHandler.post {
                        if (generation == libraryScanGeneration && showingLibrary && books.none { it.uri == uri }) {
                            books = books + book
                            appendBookCard(book)
                            if (books.size % 10 == 0) setBusy("Found ${books.size} books…")
                        }
                    }
                }
            } catch (_: SecurityException) {

            }
        }
    }

    private fun isPdf(file: DocumentFile): Boolean {
        return BookFormats.kindOf(file.name) != null ||
            file.type.equals("application/pdf", ignoreCase = true)
    }

    private fun renderBookGrid() {
        if (!::libraryGrid.isInitialized || !showingLibrary) return
        libraryGrid.removeAllViews()
        addColumnAnchors()
        shownBooks = applyLibraryFilter(books)
        updateLibraryCount()
        if (books.isNotEmpty() && shownBooks.isEmpty()) {
            libraryGrid.addView(
                Ui.text(this, tr("No books match your search or filter.", "অনুসন্ধান বা ফিল্টারের সাথে কোনো বই মেলেনি।"), 14f, Ui.palette(this).textMuted)
                    .apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(40), dp(16), dp(40)) },
                fullWidthCell()
            )
            return
        }
        if (books.isEmpty()) {
            val palette = Ui.palette(this)
            val bn = preferences.getString("app_language", "en") == "bn"
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(24), dp(56), dp(24), dp(40))
                addView(
                    Ui.icon(this@MainActivity, R.drawable.ic_book, palette.accent, 56),
                    LinearLayout.LayoutParams(dp(56), dp(56))
                )
                addView(
                    Ui.text(this@MainActivity, if (bn) "এখনো কোনো বই নেই" else "No books yet", 18f, palette.text, bold = true)
                        .apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(16) }
                )
                addView(
                    Ui.text(
                        this@MainActivity,
                        if (bn) "আপনার PDF ফোল্ডার বেছে নিন, অথবা নিচের + দিয়ে একটি PDF খুলুন।"
                        else "Choose your PDF folder, or tap + to open a single PDF.",
                        14f, palette.textMuted
                    ).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6); bottomMargin = dp(20) }
                )
                addView(Ui.primaryButton(
                    this@MainActivity, palette, if (bn) "PDF ফোল্ডার বেছে নিন" else "Choose PDF folder"
                ) { chooseBookFolder.launch(null) })
            }
            libraryGrid.addView(empty, GridLayout.LayoutParams().apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(0, libraryGrid.columnCount)
            })
            return
        }
        if (!libraryFilter.active && (folderMode() == "all" || folderPath.isEmpty())) addContinueReadingRow()
        renderByMode()
    }

    private var libraryFilter = LibraryFilter()
    private var shownBooks: List<Book> = emptyList()
    private lateinit var searchRow: LinearLayout
    private lateinit var filterButton: TextView

    private fun formatId(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "pdf"
        "epub" -> "epub"
        "docx" -> "docx"
        "txt" -> "txt"
        "csv", "tsv", "xlsx" -> "sheet"
        "cbz", "cbr" -> "comic"
        else -> "other"
    }

    private fun applyLibraryFilter(source: List<Book>): List<Book> {
        if (!libraryFilter.active) return source
        val favourites = BookShelf.favourites(this)
        val collections = BookShelf.collections(this)
        return source.filter { book ->
            val key = BookFormats.key(book.uri)
            LibraryFilter.matches(
                libraryFilter, BookFormats.title(book.name), formatId(book.name),
                key in favourites, ReadingProgress.fraction(this, key),
                collections.filterValues { key in it }.keys
            )
        }
    }

    private fun filterLabel(kind: String): String = when {
        kind == LibraryFilter.ALL -> tr("All books", "সব বই")
        kind == LibraryFilter.FAVOURITES -> tr("★ Favourites", "★ প্রিয়")
        kind == LibraryFilter.UNREAD -> tr("Not started", "শুরু হয়নি")
        kind == LibraryFilter.IN_PROGRESS -> tr("In progress", "পড়া চলছে")
        kind == LibraryFilter.FINISHED -> tr("Finished", "পড়া শেষ")
        kind.startsWith(LibraryFilter.FORMAT_PREFIX) -> when (kind.removePrefix(LibraryFilter.FORMAT_PREFIX)) {
            "pdf" -> "PDF"
            "epub" -> "EPUB"
            "docx" -> tr("Word", "ওয়ার্ড")
            "txt" -> tr("Text", "টেক্সট")
            "sheet" -> tr("Sheets", "স্প্রেডশিট")
            else -> tr("Comics", "কমিক")
        }
        kind.startsWith(LibraryFilter.COLLECTION_PREFIX) -> "📚 " + kind.removePrefix(LibraryFilter.COLLECTION_PREFIX)
        else -> kind
    }

    private fun updateFilterButton() {
        if (!::filterButton.isInitialized) return
        filterButton.text = if (libraryFilter.kind == LibraryFilter.ALL) modeLabel(folderMode()) + " ▾"
            else modeLabel(folderMode()) + " · " + filterLabel(libraryFilter.kind) + " ▾"
        filterButton.contentDescription = tr("View, sort and filter", "দেখা, সাজানো ও ফিল্টার")
    }

    private fun showViewDialog() {
        val pal = Ui.palette(this)
        val field = preferences.getString("sort_field", "name") ?: "name"
        val descending = preferences.getBoolean("sort_descending", false)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialog: android.app.Dialog? = null
        fun heading(text: String, first: Boolean = false) = box.addView(
            Ui.text(this, text, 13f, pal.accent, bold = true).apply { setPadding(dp(4), if (first) 0 else dp(14), 0, dp(4)) }
        )
        fun option(text: String, selected: Boolean, action: () -> Unit) = box.addView(
            Ui.text(this, (if (selected) "✓  " else "     ") + text, 15f, if (selected) pal.accent else pal.text, bold = selected).apply {
                setPadding(dp(8), dp(10), dp(8), dp(10))
                isClickable = true
                isFocusable = true
                background = Ui.rippleShape(Color.TRANSPARENT, dp(10).toFloat(), pal.ripple)
                setOnClickListener {
                    dialog?.dismiss()
                    action()
                }
            }
        )
        heading(tr("View", "দেখার ধরন"), true)
        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("folders", "tree", "all").forEach { mode ->
            val on = folderMode() == mode
            modes.addView(Ui.text(this, modeLabel(mode), 13f, if (on) Color.WHITE else pal.accent, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(4), dp(10), dp(4), dp(10))
                background = Ui.rippleShape(if (on) pal.accent else pal.accentSoft, dp(12).toFloat(), pal.ripple)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog?.dismiss()
                    setFolderMode(mode)
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        }
        box.addView(modes)
        heading(tr("Sort", "সাজান"))
        val sorts = listOf(
            Triple(tr("Name · A–Z", "নাম: শুরু থেকে শেষ"), "name", false),
            Triple(tr("Name · Z–A", "নাম: শেষ থেকে শুরু"), "name", true),
            Triple(tr("Date · newest first", "তারিখ · নতুন আগে"), "date", true),
            Triple(tr("Date · oldest first", "তারিখ · পুরোনো আগে"), "date", false)
        )
        sorts.forEach { (name, f, d) ->
            option(name, field == f && descending == d) {
                preferences.edit().putString("sort_field", f).putBoolean("sort_descending", d).apply()
                sortBooksInMemory()
                renderBookGrid()
                settingsSnapshot = currentSettingsSnapshot()
            }
        }
        heading(tr("Show", "দেখান"))
        val kinds = ArrayList<String>()
        kinds += listOf(LibraryFilter.ALL, LibraryFilter.FAVOURITES, LibraryFilter.IN_PROGRESS, LibraryFilter.UNREAD, LibraryFilter.FINISHED)
        kinds += listOf("pdf", "epub", "docx", "txt", "sheet", "comic").map { LibraryFilter.FORMAT_PREFIX + it }
        kinds += BookShelf.collections(this).keys.map { LibraryFilter.COLLECTION_PREFIX + it }
        kinds.forEach { kind ->
            option(filterLabel(kind), libraryFilter.kind == kind) {
                libraryFilter = libraryFilter.copy(kind = kind)
                folderPath = emptyList()
                updateFilterButton()
                renderBookGrid()
            }
        }
        option(tr("＋ New collection / category…", "＋ নতুন সংগ্রহ / বিভাগ…"), false) { promptNewCollection(null) }
        val scroll = ScrollView(this).apply { addView(box) }
        dialog = KDialog(this)
            .setTitle(tr("View, sort & filter", "দেখা, সাজানো ও ফিল্টার"))
            .setView(scroll)
            .setNegativeButton(tr("Close", "বন্ধ"), null)
            .show()
    }

    private fun promptNewCollection(book: Book?) {
        val input = EditText(this).apply {
            isSingleLine = true
            hint = tr("Collection / category name", "সংগ্রহ / বিভাগের নাম")
            setTextColor(Ui.palette(this@MainActivity).text)
            setHintTextColor(Ui.palette(this@MainActivity).textMuted)
        }
        KDialog(this)
            .setTitle(tr("New collection / category", "নতুন সংগ্রহ / বিভাগ"))
            .setView(input)
            .setNegativeButton(tr("Cancel", "বাতিল"), null)
            .setPositiveButton(tr("Create", "তৈরি করুন")) { _, _ ->
                val name = input.text.toString().trim()
                if (BookShelf.create(this, name)) {
                    if (book != null) {
                        BookShelf.setMember(this, name.take(40), BookFormats.key(book.uri), true)
                        showCollectionsDialog(book)
                    }
                    renderBookGrid()
                }
            }
            .show()
    }

    private fun showCollectionsDialog(book: Book) {
        val key = BookFormats.key(book.uri)
        val names = BookShelf.collections(this).keys.toList()
        if (names.isEmpty()) {
            promptNewCollection(book)
            return
        }
        val member = names.map { key in BookShelf.collectionsOf(this, key) }.toBooleanArray()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val palette = Ui.palette(this)
        names.forEachIndexed { index, name ->
            val row = Ui.text(this, "", 15f, palette.text).apply {
                setPadding(dp(4), dp(10), dp(4), dp(10))
                isClickable = true
                isFocusable = true
            }
            fun paint() { row.text = (if (member[index]) "☑  " else "☐  ") + name }
            paint()
            row.setOnClickListener {
                member[index] = !member[index]
                BookShelf.setMember(this, name, key, member[index])
                paint()
            }
            list.addView(row)
        }
        KDialog(this)
            .setTitle(tr("Collection / category", "সংগ্রহ / বিভাগ"))
            .setView(ScrollView(this).apply { addView(list) })
            .setPositiveButton(tr("Done", "সম্পন্ন")) { _, _ -> renderBookGrid() }
            .setNeutralButton(tr("＋ New", "＋ নতুন")) { _, _ -> promptNewCollection(book) }
            .setNegativeButton(tr("Delete one…", "একটি মুছুন…")) { _, _ ->
                KDialog(this)
                    .setTitle(tr("Delete which collection / category?", "কোন সংগ্রহ / বিভাগ মুছবেন?"))
                    .setSingleChoiceItems(names.toTypedArray(), -1) { dialog, which ->
                        dialog.dismiss()
                        BookShelf.delete(this, names[which])
                        if (libraryFilter.kind == LibraryFilter.COLLECTION_PREFIX + names[which]) {
                            libraryFilter = libraryFilter.copy(kind = LibraryFilter.ALL)
                            updateFilterButton()
                        }
                        renderBookGrid()
                    }
                    .setNegativeButton(tr("Cancel", "বাতিল"), null)
                    .show()
            }
            .show()
    }

    private fun cardTitle(book: Book): String =
        (if (BookShelf.isFavourite(this, BookFormats.key(book.uri))) "★ " else "") + BookFormats.title(book.name)

    private fun progressStrip(book: Book): View? {
        val fraction = ReadingProgress.fraction(this, BookFormats.key(book.uri))
        if (fraction <= 0.005f) return null
        val pal = Ui.palette(this)
        val done = fraction >= ReadingProgress.DONE
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.shape(pal.surfaceAlt, dp(2).toFloat())
            contentDescription = if (done) tr("Finished", "পড়া শেষ") else tr("${ReadingProgress.percent(fraction)}% read", "${ReadingProgress.percent(fraction)}% পড়া হয়েছে")
            addView(View(this@MainActivity).apply { background = Ui.shape(pal.accent, dp(2).toFloat()) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, fraction.coerceIn(0.02f, 1f)))
            if (fraction < 0.98f) addView(View(this@MainActivity),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (1f - fraction).coerceAtLeast(0.02f)))
        }
    }

    private fun addContinueReadingRow() {
        val recent = books
            .map { it to ReadingProgress.fraction(this, BookFormats.key(it.uri)) }
            .filter { ReadingProgress.inContinueList(this, BookFormats.key(it.first.uri)) }
            .sortedByDescending { ReadingProgress.lastRead(this, BookFormats.key(it.first.uri)) }
            .take(30)
            .map { it.first }
        if (recent.isEmpty()) return
        val pal = Ui.palette(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(Ui.text(this, tr("Continue reading", "পড়া চালিয়ে যান"), 14f, pal.accent, bold = true)
            .apply { setPadding(dp(4), dp(4), dp(4), dp(6)) })
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        recent.forEach { book ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                setOnClickListener { openBook(book) }
                setOnLongClickListener { showBookActions(book); true }
            }
            val image = ImageView(this).apply {
                tag = book.uri.toString()
                setBackgroundColor(pal.surfaceAlt)
                Ui.roundCorners(this, dp(8).toFloat())
                setImageResource(android.R.drawable.ic_menu_gallery)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val cover = FrameLayout(this)
            cover.addView(image, FrameLayout.LayoutParams(dp(84), dp(116)))
            cover.addView(Ui.text(this, "✕", 12f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                background = Ui.shape(0xB3000000.toInt(), dp(11).toFloat(), 0, 0)
                contentDescription = tr("Remove from continue reading", "চালিয়ে যাওয়া থেকে সরান")
                setOnClickListener {
                    ReadingProgress.dismiss(this@MainActivity, BookFormats.key(book.uri))
                    renderBookGrid()
                }
            }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply { topMargin = dp(4); marginEnd = dp(4) })
            tile.addView(cover, LinearLayout.LayoutParams(dp(84), dp(116)))
            progressStrip(book)?.let { tile.addView(it, LinearLayout.LayoutParams(dp(84), dp(3)).apply { topMargin = dp(4) }) }
            tile.addView(Ui.text(this, BookFormats.title(book.name), 11.5f, pal.text).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
            strip.addView(tile, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) })
            loadCoverThumbnail(book, image)
        }
        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }
        box.addView(scroller)
        box.addView(
            ScrollIndicator(this, scroller, pal.outline, pal.accent),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = dp(8); bottomMargin = dp(10) }
        )
        box.tag = "continue_row"
        libraryGrid.addView(box, fullWidthCell())
    }

    private fun toggleSearchRow() {
        if (!::searchRow.isInitialized) return
        val show = searchRow.visibility != View.VISIBLE
        searchRow.visibility = if (show) View.VISIBLE else View.GONE
        val input = searchRow.findViewWithTag<EditText>("library_search_input")
        if (show) {
            input?.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(input, 0)
        } else {
            input?.setText("")
            libraryFilter = libraryFilter.copy(query = "")
            renderBookGrid()
        }
    }

    private var folderPath: List<String> = emptyList()
    private val redrawFolders = Runnable { if (showingLibrary) renderBookGrid() }

    private fun folderMode(): String = preferences.getString("library_folders", "all") ?: "all"

    private fun modeLabel(mode: String) = when (mode) {
        "folders" -> tr("📁 Folders", "📁 ফোল্ডার")
        "tree" -> tr("🗂 Tree", "🗂 স্তর")
        else -> tr("▦ All files", "▦ সব ফাইল")
    }

    private fun setFolderMode(mode: String) {
        preferences.edit().putString("library_folders", mode).apply()
        folderPath = emptyList()
        updateFilterButton()
        renderBookGrid()
        libraryGrid.parent?.let { (it as? ScrollView)?.scrollTo(0, 0) }
    }

    private fun openNotes() {
        val names = books.map { BookFormats.key(it.uri) + "\u0001" + BookFormats.title(it.name) }.toTypedArray()
        startActivity(Intent(this, NotesActivity::class.java).putExtra(NotesActivity.EXTRA_NAMES, names))
    }

    private fun bookSegments(book: Book): List<String> {
        book.path?.let { LibraryFolders.segmentsFromFilePath(it) }?.let { return it }
        return try {
            when {
                book.uri.scheme == "file" -> book.uri.path?.let { LibraryFolders.segmentsFromFilePath(it) }
                book.uri.authority == "com.android.externalstorage.documents" ->
                    LibraryFolders.segmentsFromDocId(DocumentsContract.getDocumentId(book.uri))
                else -> null
            } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun bookFolderDocId(book: Book): String? {
        val docId = try {
            book.path?.let { LibraryFolders.docIdFromPath(it) }
                ?: when {
                    book.uri.scheme == "file" -> book.uri.path?.let { LibraryFolders.docIdFromPath(it) }
                    book.uri.authority == "com.android.externalstorage.documents" ->
                        DocumentsContract.getDocumentId(book.uri)
                    else -> null
                }
        } catch (_: Exception) { null }
        return docId?.let { LibraryFolders.parentDocId(it) }
    }

    private val unknownFolder = listOf("\u0000other")

    private fun renderByMode() {
        val mode = folderMode()
        if (mode == "all") {
            shownBooks.forEach { addBookCard(it) }
            return
        }
        fun segs(book: Book) = bookSegments(book)
        if (mode == "folders") {
            if (folderPath.isEmpty()) {
                val groups = LibraryFolders.flat(shownBooks, ::segs)
                libraryCount.text = tr("${groups.size} folders", "${groups.size}টি ফোল্ডার")
                for (group in groups) addFolderRow(group.name, group.path, group.items.size) {
                    folderPath = group.segments
                    renderBookGrid()
                }
                val unknown = shownBooks.count { segs(it).isEmpty() }
                if (unknown > 0) addFolderRow(tr("Other places", "অন্যান্য স্থান"), "", unknown) {
                    folderPath = unknownFolder
                    renderBookGrid()
                }
            } else {
                val inside = if (folderPath == unknownFolder) shownBooks.filter { segs(it).isEmpty() } else shownBooks.filter { segs(it) == folderPath }
                libraryCount.text = if (folderPath == unknownFolder) tr("Other places", "অন্যান্য স্থান") else folderPath.joinToString(" / ")
                addUpRow(tr("All folders", "সব ফোল্ডার")) { folderPath = emptyList(); renderBookGrid() }
                inside.forEach { addBookCard(it) }
            }
        } else {
            val level = LibraryFolders.level(shownBooks, ::segs, folderPath)
            libraryCount.text = if (folderPath.isEmpty()) tr("${level.folders.size} folders", "${level.folders.size}টি ফোল্ডার")
                else folderPath.joinToString(" / ")
            if (folderPath.isNotEmpty()) {
                val parent = folderPath.dropLast(1)
                addUpRow(if (parent.isEmpty()) tr("All folders", "সব ফোল্ডার") else parent.last()) {
                    folderPath = parent
                    renderBookGrid()
                }
            }
            for (sub in level.folders) addFolderRow(sub.name, "", sub.count) {
                folderPath = sub.path
                renderBookGrid()
            }

            if (folderPath.isNotEmpty()) level.files.forEach { addBookCard(it) }
        }
    }

    private fun addColumnAnchors() {
        val columns = libraryGrid.columnCount
        if (columns <= 1) return
        for (column in 0 until columns) {
            libraryGrid.addView(android.widget.Space(this), GridLayout.LayoutParams().apply {
                width = 0
                height = 0
                rowSpec = GridLayout.spec(0)
                columnSpec = GridLayout.spec(column, 1f)
            })
        }
    }

    private fun fullWidthCell() = GridLayout.LayoutParams().apply {
        width = ViewGroup.LayoutParams.MATCH_PARENT
        height = ViewGroup.LayoutParams.WRAP_CONTENT
        columnSpec = GridLayout.spec(0, libraryGrid.columnCount)
        setMargins(dp(2), dp(3), dp(2), dp(3))
    }

    private fun addFolderRow(title: String, subtitle: String, count: Int, onClick: () -> Unit) {
        val pal = Ui.palette(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = Ui.rippleShape(pal.surface, dp(14).toFloat(), pal.ripple, pal.outline, dp(1))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            contentDescription = "$title, $count"
        }
        row.addView(Ui.icon(this, R.drawable.ic_folder, pal.accent, 28), LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(14) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(Ui.text(this, title, 15f, pal.text, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        if (subtitle.isNotEmpty() && subtitle != title) {
            texts.addView(Ui.text(this, subtitle, 12f, pal.textMuted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Ui.text(this, count.toString(), 13f, pal.accent, bold = true).apply {
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = Ui.shape(pal.accentSoft, dp(12).toFloat())
        })
        libraryGrid.addView(row, fullWidthCell())
    }

    private fun addUpRow(parentName: String, onClick: () -> Unit) {
        val pal = Ui.palette(this)
        val row = Ui.text(this, "◂  " + parentName, 14f, pal.accent, bold = true).apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = Ui.rippleShape(pal.accentSoft, dp(14).toFloat(), pal.ripple)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            contentDescription = tr("Back to ", "ফিরে যান: ") + parentName
        }
        libraryGrid.addView(row, fullWidthCell())
    }

    private fun appendBookCard(book: Book) {
        if (!::libraryGrid.isInitialized || !showingLibrary) return
        if (folderMode() != "all" || libraryFilter.active) {
            mainHandler.removeCallbacks(redrawFolders)
            mainHandler.postDelayed(redrawFolders, 400)
            return
        }
        if (books.size == 1) { libraryGrid.removeAllViews(); addColumnAnchors() }
        addBookCard(book)
        updateLibraryCount()
    }

    private fun updateLibraryCount() {
        if (!::libraryCount.isInitialized) return
        val bn = preferences.getString("app_language", "en") == "bn"
        libraryCount.text = when {
            books.isEmpty() -> ""
            libraryFilter.active -> if (bn) "${shownBooks.size}/${books.size}টি বই" else "${shownBooks.size} of ${books.size} books"
            bn -> "${books.size}টি বই"
            books.size == 1 -> "1 book"
            else -> "${books.size} books"
        }
    }

    private fun addBookCard(book: Book) {
        val pal = Ui.palette(this)
        val listMode = preferences.getString("library_view", "grid") == "list"
        val gridColumns = if (listMode) 1 else preferences.getInt("grid_columns", 2).coerceIn(1, 10)
        val cardHorizontalPadding = if (listMode) 8 else when {
            gridColumns >= 8 -> 1
            gridColumns >= 5 -> 3
            else -> 8
        }
        val cardVerticalPadding = if (listMode) 5 else if (gridColumns >= 8) 2 else 5
        val card = LinearLayout(this).apply {
            tag = book.uri.toString()
            orientation = if (listMode) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(dp(cardHorizontalPadding), dp(cardVerticalPadding), dp(cardHorizontalPadding), dp(cardVerticalPadding))
            background = Ui.rippleShape(pal.surface, dp(14).toFloat(), pal.ripple, pal.outline, dp(1))
            elevation = dp(1).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { openBook(book) }
            setOnLongClickListener { showBookActions(book); true }
            contentDescription = "Open ${book.name}. Long press for more actions."
            Ui.pressable(this, 0.97f)
        }
        val cover: ImageView = if (listMode) {
            ImageView(this)
        } else {
            object : ImageView(this) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val widthMode = View.MeasureSpec.getMode(widthMeasureSpec)
                    val width = View.MeasureSpec.getSize(widthMeasureSpec)
                    if (widthMode == View.MeasureSpec.UNSPECIFIED || width <= 0) {
                        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    } else {

                        val a4Height = (width * 297f / 210f).roundToInt()
                        super.onMeasure(
                            widthMeasureSpec,
                            View.MeasureSpec.makeMeasureSpec(a4Height, View.MeasureSpec.EXACTLY)
                        )
                    }
                }
            }
        }.apply {
            tag = book.uri.toString()
            setBackgroundColor(pal.surfaceAlt)
            Ui.roundCorners(this, dp(8).toFloat())
            setImageResource(android.R.drawable.ic_menu_gallery)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = false
            contentDescription = "Cover of ${book.name}"
        }
        card.addView(cover, if (listMode) LinearLayout.LayoutParams(dp(64), dp(88)).apply { marginEnd = dp(10) }
            else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val title = TextView(this).apply {
            text = cardTitle(book)
            tag = "book_title"
            textSize = if (listMode) 14f else when {
                gridColumns >= 9 -> 8f
                gridColumns >= 7 -> 9f
                gridColumns >= 5 -> 11f
                else -> 14f
            }
            setTextColor(pal.text)
            typeface = Typeface.DEFAULT_BOLD
            minLines = 2
            maxLines = 2
            gravity = if (!listMode && gridColumns >= 8) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(2), dp(if (!listMode && gridColumns >= 8) 1 else 4), dp(2), 0)
        }
        val gridTitleHeight = when {
            gridColumns >= 8 -> dp(32)
            gridColumns >= 5 -> dp(38)
            else -> dp(44)
        }
        val gridCardMargin = when {
            gridColumns >= 8 -> dp(1)
            gridColumns >= 5 -> dp(2)
            else -> dp(4)
        }
        if (listMode) {
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(88)
                gravity = Gravity.CENTER_VERTICAL
                addView(title, matchWrap())
                progressStrip(book)?.let { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = dp(4); marginEnd = dp(6) }) }
            }
            card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            libraryGrid.addView(card, GridLayout.LayoutParams().apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(0, 1)
                setMargins(dp(2), dp(3), dp(2), dp(3))
            })
        } else {
            card.addView(title, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, gridTitleHeight
            ))
            progressStrip(book)?.let { card.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = dp(2); marginStart = dp(2); marginEnd = dp(2) }) }
            libraryGrid.addView(card, GridLayout.LayoutParams().apply {
                width = 0
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(gridCardMargin, gridCardMargin, gridCardMargin, dp(if (gridColumns >= 8) 2 else 8))
            })
        }
        loadCoverThumbnail(book, cover)

        val position = libraryGrid.childCount - 1 - (if (libraryGrid.columnCount > 1) libraryGrid.columnCount else 0)
        if (position in 0..13) Ui.revealIn(card, position * 35L, dp(10).toFloat())
    }

    private fun reorderBookCards(sortedBooks: List<Book>) {
        val cards = (0 until libraryGrid.childCount).mapNotNull { index ->
            libraryGrid.getChildAt(index).takeIf { it.tag is String }?.let { it.tag as String to it }
        }.toMap()
        val continueRow = (0 until libraryGrid.childCount).map { libraryGrid.getChildAt(it) }.firstOrNull { it.tag == "continue_row" }
        libraryGrid.removeAllViews()
        addColumnAnchors()
        continueRow?.let { libraryGrid.addView(it, it.layoutParams as GridLayout.LayoutParams) }
        sortedBooks.forEach { book ->
            val card = cards[book.uri.toString()] ?: return@forEach
            libraryGrid.addView(card, card.layoutParams as GridLayout.LayoutParams)
            card.findViewWithTag<TextView>("book_title")?.text = cardTitle(book)
        }
        updateLibraryCount()
    }

    private fun loadCoverThumbnail(book: Book, image: ImageView) {
        val kind = BookFormats.kindOf(book.name)
        thumbnailWorker.execute {
            var bitmap: Bitmap? = null
            try {
                if (kind == BookKind.EPUB || kind == BookKind.COMIC) {
                    val cover = BookCovers.load(this, book.uri, book.name, 360, 520)
                    runOnUiThread {
                        if (cover != null && !isFinishing && !isDestroyed && showingLibrary && image.tag == book.uri.toString()) {
                            image.setImageBitmap(cover)
                        } else cover?.recycle()
                    }
                    return@execute
                }
                contentResolver.openFileDescriptor(book.uri, "r")?.use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        if (renderer.pageCount > 0) {
                            val requestedPage = coverPageFor(book.uri).coerceIn(0, renderer.pageCount - 1)
                            renderer.openPage(requestedPage).use { page ->

                                val scale = minOf(360f / page.width, 520f / page.height)
                                val width = (page.width * scale).roundToInt().coerceAtLeast(1)
                                val height = (page.height * scale).roundToInt().coerceAtLeast(1)
                                val thumbnail = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                bitmap = thumbnail
                                thumbnail.eraseColor(Color.WHITE)
                                page.render(thumbnail, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                    }
                }
            } catch (_: Exception) {

            }

            val result = bitmap
            runOnUiThread {
                if (result != null && !isFinishing && !isDestroyed && showingLibrary && image.tag == book.uri.toString()) {
                    image.setImageBitmap(result)
                } else if (result != null) {
                    result.recycle()
                }
            }
        }
    }

    private fun openBook(requested: Book, startPage: Int = 0, password: String? = null) {
        val book = requested.copy(uri = BookAccess.stableUri(this, requested.uri, savedFolderUri()))
        val initialPage = if (startPage != 0) startPage else {
            val saved = ReadingProgress.page(this, BookFormats.key(book.uri))
            val fraction = ReadingProgress.fraction(this, BookFormats.key(book.uri))
            if (saved > 0 && fraction < ReadingProgress.DONE) saved else 0
        }
        val kind = BookFormats.kindOf(book.name)
        if (kind == BookKind.EPUB || kind == BookKind.COMIC) {
            val target = if (kind == BookKind.EPUB) EpubReaderActivity::class.java else ComicReaderActivity::class.java
            startActivity(
                Intent(this, target)
                    .setData(book.uri)
                    .putExtra(BookFormats.EXTRA_URI, book.uri.toString())
                    .putExtra(BookFormats.EXTRA_NAME, book.name)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
            return
        }
        activePdfPassword = password
        if (libraryScanRunning) {
            libraryScanGeneration++
            libraryScanRunning = false
            pendingFolderScan = true
        }
        val previousUri = currentBook?.uri
        if (previousUri != null && previousUri != book.uri &&
            !preferences.getBoolean("ocr_keep_cache", true)
        ) removeOcrCacheForUri(previousUri)
        showingLibrary = false
        currentBook = book
        currentPage = initialPage.coerceAtLeast(0)
        pageCount = 0
        pageText = ""
        pageTextCache.clear()
        pageDimensions = emptyList()
        pageLinksByPage.clear()
        pageCommentsByPage.clear()
        loadedPdfComments = null
        queuedPageRenders.clear()
        releaseReaderBitmaps()
        stopReaderNarration()
        val generation = ++readerGeneration
        buildReaderScreen()

        worker.execute {
            try {
                closeCurrentRenderer()
                val opened = try {
                    contentResolver.openFileDescriptor(book.uri, "r")
                } catch (error: Exception) {

                    if (BookAccess.isPermissionFailure(error)) throw BookPermissionException(error)
                    throw error
                }
                val sourceDescriptor = opened ?: throw IOException("Could not open this PDF.")
                val fileSize = sourceDescriptor.statSize
                if (fileSize > MAX_PDF_BYTES) {
                    sourceDescriptor.close()
                    throw IOException("This PDF is larger than 250 MB. Please choose a smaller or optimized copy.")
                }

                val renderer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {

                    fileDescriptor = sourceDescriptor
                    PdfRenderer(
                        sourceDescriptor,
                        LoadParams.Builder().setPassword(password).build()
                    )
                } else if (password == null) {
                    fileDescriptor = sourceDescriptor
                    PdfRenderer(sourceDescriptor)
                } else {

                    sourceDescriptor.close()
                    val decrypted = createDecryptedPdfCache(book.uri, password)
                    decryptedPdfCacheFile = decrypted
                    val decryptedDescriptor = ParcelFileDescriptor.open(
                        decrypted,
                        ParcelFileDescriptor.MODE_READ_ONLY
                    )
                    fileDescriptor = decryptedDescriptor
                    PdfRenderer(decryptedDescriptor)
                }
                pdfRenderer = renderer
                if (renderer.pageCount > MAX_PDF_PAGES) {
                    throw IOException("This PDF has more than 2,000 pages. Please split it into smaller files.")
                }
                val sizes = ArrayList<Pair<Int, Int>>(renderer.pageCount)
                for (index in 0 until renderer.pageCount) {
                    renderer.openPage(index).use { page ->
                        val shorterSide = minOf(page.width, page.height)
                        val longerSide = maxOf(page.width, page.height)
                        if (shorterSide <= 0 || longerSide > MAX_PAGE_DIMENSION_POINTS ||
                            longerSide.toFloat() / shorterSide > MAX_PAGE_ASPECT_RATIO
                        ) {
                            throw IOException("This PDF contains a page with unsupported dimensions.")
                        }
                        sizes += page.width to page.height
                    }
                }
                if (sizes.isEmpty()) throw IOException("This PDF has no pages.")
                val linkSnapshot = try {
                    PdfLinkSupport.read(contentResolver, book.uri, password)
                } catch (_: Exception) {
                    PdfLinkSnapshot(emptyMap())
                }

                runOnUiThread {
                    if (generation != readerGeneration || currentBook?.uri != book.uri || showingLibrary) return@runOnUiThread
                    pageDimensions = sizes
                    pageCount = sizes.size
                    pageLinksByPage.clear()
                    pageLinksByPage.putAll(linkSnapshot.linksByPage)
                    pageCommentsByPage.clear()
                    pageCommentsByPage.putAll(linkSnapshot.commentsByPage)
                    val restore = initialPage.coerceIn(0, (sizes.size - 1).coerceAtLeast(0))
                    currentPage = restore
                    buildContinuousPages(generation, restore)
                }
            } catch (error: Exception) {
                closeCurrentRenderer()
                activePdfPassword = null
                runOnUiThread {
                    if (generation == readerGeneration && currentBook?.uri == book.uri && !showingLibrary) {
                        if (error is BookPermissionException) {
                            showPermissionHelp(book)
                        } else if (error is SecurityException || error is InvalidPasswordException) {

                            requestPdfPassword(book, initialPage, incorrect = password != null)
                        } else if (BookAccess.isPermissionFailure(error)) {
                            showPermissionHelp(book)
                        } else {
                            Toast.makeText(this, "Could not open PDF: ${error.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }

    private fun buildReaderScreen() {
        val dark = when (preferences.getString("app_theme", "system")) {
            "dark" -> true
            "light" -> false
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        applyKeepScreenAwakeFlag()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.statusBarColor = Color.rgb(112, 119, 116)
        window.navigationBarColor = if (dark) Color.rgb(34, 38, 36) else Color.rgb(221, 225, 222)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        )
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            show(WindowInsetsCompat.Type.statusBars())
        }

        val root = object : FrameLayout(this) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {

                scaleGestureDetector?.onTouchEvent(event)
                return super.dispatchTouchEvent(event)
            }
        }.apply {
            setBackgroundColor(if (dark) Color.rgb(34, 38, 36) else Color.rgb(221, 225, 222))
        }
        horizontalPageScroll = PagerScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setBackgroundColor(if (dark) Color.rgb(34, 38, 36) else Color.rgb(221, 225, 222))
        }
        readerScroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(16))
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        pagesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), 0, dp(3), 0)
        }
        val width = contentPageWidth()
        readerScroll.addView(pagesContainer, ViewGroup.LayoutParams(
            width, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        horizontalPageScroll.addView(readerScroll, ViewGroup.LayoutParams(
            width, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        root.addView(horizontalPageScroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        readerPageTitle = TextView(this).apply {
            text = currentBook?.let { BookFormats.title(it.name) } ?: ""
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.argb(224, 22, 29, 26))
                setStroke(dp(1), Color.argb(80, 255, 255, 255))
            }
            setPadding(dp(52), 0, dp(14), 0)
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            elevation = dp(6).toFloat()
            contentDescription = currentBook?.name ?: "PDF file name"
        }
        root.addView(readerPageTitle, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(48), Gravity.TOP or Gravity.START
        ).apply {
            topMargin = dp(14)
            leftMargin = dp(12)
            rightMargin = dp(72)
        })

        readerMenuButton = TextView(this).apply {
            text = "⋮"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = glassBackground()
            elevation = dp(6).toFloat()
            contentDescription = if (preferences.getString("app_language", "en") == "bn") "আরও বিকল্প" else "More options"
            setOnClickListener {
                if (tag == "menu_open") {
                    readerOptionsPopup?.dismiss()
                    tag = null
                    text = "⋮"
                    showReaderOverlays()
                } else {
                    tag = "menu_open"
                    text = "×"
                    mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
                    showReaderMenu(this)
                }
            }
        }
        root.addView(readerMenuButton, FrameLayout.LayoutParams(dp(52), dp(52),
            Gravity.TOP or Gravity.END).apply {
            topMargin = dp(12)
            marginEnd = dp(12)
        })

        var scrubberDownRawY = 0f
        var scrubberDownAt = 0L
        var scrubberDragging = false
        val scrubberTouchSlop = ViewConfiguration.get(this).scaledTouchSlop
        pageScrubber = TextView(this).apply {
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            text = "⋮\n1/$pageCount"
            background = glassBackground()
            elevation = dp(8).toFloat()
            setPadding(dp(5), dp(5), dp(5), dp(5))
            contentDescription = "Drag to scroll through PDF pages"
            visibility = View.GONE
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        scrubberDownRawY = event.rawY
                        scrubberDownAt = event.eventTime
                        scrubberDragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val moved = kotlin.math.abs(event.rawY - scrubberDownRawY)
                        if (!scrubberDragging && moved > maxOf(scrubberTouchSlop.toFloat(), dp(9).toFloat()) &&
                            event.eventTime - scrubberDownAt >= 180L
                        ) {
                            scrubberDragging = true
                            view.alpha = 1f
                            view.scaleX = 1.06f
                            view.scaleY = 1.06f
                        }
                        if (scrubberDragging) {
                            val location = IntArray(2)
                            root.getLocationOnScreen(location)
                            val trackTop = dp(58)
                            val trackBottom = (root.height - dp(78)).coerceAtLeast(trackTop + dp(1))
                            val fraction = ((event.rawY - location[1] - trackTop) /
                                (trackBottom - trackTop).toFloat()).coerceIn(0f, 1f)
                            if (pdfScrollMode().horizontal) {
                                if (pageFrames.isNotEmpty()) scrollToPageNow((fraction * pageFrames.lastIndex).roundToInt())
                            } else {
                                val maximumScroll = (pagesContainer.height - readerScroll.height).coerceAtLeast(0)
                                readerScroll.scrollTo(0, (maximumScroll * fraction).roundToInt())
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (scrubberDragging) {
                            view.scaleX = 1f
                            view.scaleY = 1f
                            showReaderOverlays()
                        }
                        scrubberDragging = false
                        true
                    }
                    else -> true
                }
            }
        }
        root.addView(pageScrubber, FrameLayout.LayoutParams(dp(58), dp(62),
            Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(5)
        })

        readerPlaybackPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = glassBackground()
            setPadding(dp(9), dp(4), dp(9), dp(3))
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }
        readerPositionLabel = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        readerPlaybackPanel.addView(readerPositionLabel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(20)
        ))
        readerPositionProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            progressTintList = ColorStateList.valueOf(Color.rgb(98, 225, 164))
            progressBackgroundTintList = ColorStateList.valueOf(Color.argb(90, 255, 255, 255))
            setPadding(0, 0, 0, 0)
        }
        readerPlaybackPanel.addView(readerPositionProgress, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(3)
        ).apply { bottomMargin = dp(2) })
        readerPlaybackButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        readerPlaybackPanel.addView(readerPlaybackButtons, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        readerPauseButton = playbackButton("▶", "Play or pause reading") {
            if (narrationPaused) resumeReaderNarration()
            else if (isNarrating) pauseReaderNarration()
            else startReadAloud()
        }
        playbackButton("■", "Stop reading") {
            stopReaderNarration()
            showReaderOverlays()
        }
        playbackButton("↻", "Restart current page") {
            restartReaderNarration()
            showReaderOverlays()
        }
        playbackButton("×", "Close playback controls") {
            val closePlayer: () -> Unit = {
                stopReaderNarration()
                readerPlaybackPanel.visibility = View.GONE
                mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
                mainHandler.postDelayed(hideReaderOverlaysRunnable, READER_OVERLAY_HIDE_MS)
            }
            if (shouldConfirmStoppingContinuousNarration()) {
                confirmStoppingContinuousNarration(
                    messageEn = "Continuous reading is enabled. Closing the player now will stop read-aloud. Do you want to stop it?",
                    messageBn = "ধারাবাহিক পড়া চালু আছে। এখন প্লেয়ার বন্ধ করলে পড়ে শোনানো থেমে যাবে। আপনি কি পড়া থামাতে চান?",
                    confirmEn = "Stop reading",
                    confirmBn = "পড়া থামান",
                    onConfirm = closePlayer
                )
            } else {
                closePlayer()
            }
        }
        readerPlaybackButtons.addView(View(this).apply { setBackgroundColor(Color.argb(70, 255, 255, 255)) },
            LinearLayout.LayoutParams(dp(1), dp(26)).apply { marginStart = dp(4); marginEnd = dp(4) })
        playbackButton("☾", "Sleep timer") { showPdfSleepTimer() }.apply { alpha = 0.75f; textSize = 18f }
        playbackButton("✂", "Skip book name and page numbers") { showPdfReadAloudSkip() }.apply { alpha = 0.75f; textSize = 18f }
        root.addView(createProgressPanel(dark), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply {
            leftMargin = dp(14)
            rightMargin = dp(14)
            bottomMargin = dp(76)
        })
        root.addView(readerPlaybackPanel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = dp(16)
            leftMargin = dp(8)
            rightMargin = dp(8)
        })

        buildReaderActionBar(root)

        scaleGestureDetector = ScaleGestureDetector(this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val next = (zoomScale * detector.scaleFactor).coerceIn(0.6f, 3.0f)
                    if (kotlin.math.abs(next - zoomScale) >= 0.005f) {
                        zoomGestureOccurred = true
                        applyZoom(next, rerender = false)
                    }
                    return true
                }
            }
        )

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        readerScroll.setOnTouchListener { _, event ->
            val detector = scaleGestureDetector
            val scaling = detector?.isInProgress == true || event.pointerCount > 1

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownX = event.x
                    touchDownY = event.y
                    touchDidMove = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.x - touchDownX) > touchSlop ||
                        kotlin.math.abs(event.y - touchDownY) > touchSlop || scaling
                    ) touchDidMove = true
                }
                MotionEvent.ACTION_POINTER_DOWN -> touchDidMove = true
                MotionEvent.ACTION_POINTER_UP -> touchDidMove = true
                MotionEvent.ACTION_UP -> {
                    var pinched = false
                    if (zoomGestureOccurred) {
                        applyZoom(zoomScale, rerender = true)
                        zoomGestureOccurred = false
                        touchDidMove = true
                        pinched = true
                    }
                    val mode = pdfScrollMode()
                    if (!touchDidMove) {

                        val step = ReaderScroll.tapStep(this, mode, event.x - horizontalPageScroll.scrollX, event.y, horizontalPageScroll.width, readerScroll.height)
                        if (step == 0) showReaderOverlays() else pdfStep(step, mode)
                    } else if (!pinched && !scaling && zoomScale <= 1.05f) {
                        val step = PageTurn.swipeStep(mode, event.x - touchDownX, event.y - touchDownY, touchSlop * 4f)
                        if (step != 0) pdfStep(step, mode)
                    }
                }
                MotionEvent.ACTION_CANCEL -> touchDidMove = true
            }
            scaling
        }
        readerScroll.setOnScrollChangeListener { _, _, _, _, _ ->
            updateCurrentPageFromScroll()
            updateVisiblePages()
        }
        horizontalPageScroll.setOnScrollChangeListener { _, _, _, _, _ ->
            if (pdfScrollMode().horizontal) {
                updateCurrentPageFromScroll()
                updateVisiblePages()
            }
        }

        setContentView(root)
        ReaderComfort.install(this)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, 0)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        showReaderOverlays()
    }

    private var scrollModeKey: String? = null
    private var scrollModeValue = ScrollMode.VERTICAL

    private fun pdfScrollMode(): ScrollMode {
        val uri = currentBook?.uri?.toString() ?: return ScrollMode.VERTICAL
        if (scrollModeKey != uri) {
            scrollModeKey = uri
            scrollModeValue = ReaderScroll.mode(this, BookFormats.key(currentBook!!.uri), ScrollMode.VERTICAL)
        }
        return scrollModeValue
    }

    private fun pdfStep(step: Int, mode: ScrollMode) {
        if (pageImages.isEmpty()) return
        if (mode == ScrollMode.VERTICAL) {
            readerScroll.smoothScrollBy(0, (step * readerScroll.height * 0.85f).toInt())
        } else {
            val target = (currentPage + step).coerceIn(0, pageImages.size - 1)
            if (target != currentPage) showPage(target)
        }
    }

    private fun showScrollDialog() {
        val book = currentBook ?: return
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        ReaderScroll.showDialog(this, pdfScrollMode(), { chosen ->
            ReaderScroll.save(this, BookFormats.key(book.uri), chosen)
            val wasHorizontal = pdfScrollMode().horizontal
            scrollModeKey = book.uri.toString()
            scrollModeValue = chosen
            if (chosen.horizontal || wasHorizontal) {
                if (!showingLibrary && pageDimensions.isNotEmpty()) buildContinuousPages(++readerGeneration, currentPage)
            }
        }) { showReaderOverlays() }
    }

    private fun playbackButton(symbol: String, description: String, action: () -> Unit): TextView {
        return TextView(this).apply {
            text = symbol
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = description
            minWidth = dp(48)
            setPadding(dp(7), dp(7), dp(7), dp(7))
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
            readerPlaybackButtons.addView(this, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
    }

    private fun createProgressPanel(dark: Boolean): LinearLayout {
        progressAnimator?.cancel()
        progressAnimator = null
        val pal = Ui.palette(this)
        progressPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = Ui.shape(pal.surface, dp(14).toFloat(), pal.outline, dp(1))
            visibility = View.GONE
        }
        progressLabel = TextView(this).apply {
            textSize = 12f
            setTextColor(pal.text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val track = GradientDrawable().apply {
            cornerRadius = dp(5).toFloat()
            setColor(pal.accentSoft)
        }
        val fill = GradientDrawable().apply {
            cornerRadius = dp(5).toFloat()
            setColor(pal.accent)
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            background = null
            setPadding(0, 0, 0, 0)
            progressDrawable = LayerDrawable(arrayOf(
                track,
                ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
        }
        progressPanel.addView(progressLabel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })
        progressPanel.addView(progressBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(12)
        ))
        return progressPanel
    }

    private fun setBusy(message: String, percent: Int? = null) {
        mainHandler.post {
            if (!::progressPanel.isInitialized || !::progressLabel.isInitialized || !::progressBar.isInitialized) return@post
            progressPanel.visibility = View.VISIBLE
            progressLabel.text = message
            if (percent == null) {
                if (progressAnimator?.isRunning != true) {
                    progressAnimator?.cancel()
                    progressAnimator = ValueAnimator.ofInt(12, 100, 12).apply {
                        duration = 1_100L
                        repeatCount = ValueAnimator.INFINITE
                        interpolator = LinearInterpolator()
                        addUpdateListener { animation ->
                            if (::progressBar.isInitialized && progressPanel.visibility == View.VISIBLE) {
                                progressBar.progress = animation.animatedValue as Int
                            }
                        }
                        start()
                    }
                }
            } else {
                progressAnimator?.cancel()
                progressAnimator = null
                progressBar.progress = percent.coerceIn(0, 100)
            }
        }
    }

    private fun clearBusy() {
        mainHandler.post {
            progressAnimator?.cancel()
            progressAnimator = null
            if (::progressPanel.isInitialized) progressPanel.visibility = View.GONE
            if (::progressBar.isInitialized) {
                progressBar.isIndeterminate = false
                progressBar.progress = 0
            }
        }
    }

    private fun glassBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(26).toFloat()
        setColor(Color.argb(218, 25, 32, 29))
        setStroke(dp(1), Color.argb(90, 255, 255, 255))
    }

    private fun pagesTotalWidth(contentWidth: Int): Int =
        if (pdfScrollMode().horizontal) (contentWidth - dp(14) + dp(4)).coerceAtLeast(dp(124)) * pageDimensions.size.coerceAtLeast(1) + dp(6)
        else contentWidth

    private fun pageLeftOffset(index: Int): Int {
        val frame = pageFrames[index]
        return (frame.left - (horizontalPageScroll.width - frame.width) / 2).coerceAtLeast(0)
    }

    private fun scrollToPageNow(index: Int) {
        if (index !in pageFrames.indices) return
        readerScroll.scrollTo(0, 0)
        horizontalPageScroll.scrollTo(pageLeftOffset(index), 0)
    }

    private fun contentPageWidth(): Int {
        basePageWidthPx = (resources.displayMetrics.widthPixels - dp(20)).coerceAtLeast(dp(200))
        return (basePageWidthPx * zoomScale).roundToInt().coerceAtLeast(dp(200))
    }

    private fun applyZoom(newScale: Float, rerender: Boolean) {
        zoomScale = newScale.coerceIn(0.6f, 3.0f)
        val width = contentPageWidth()
        val oldScrollX = if (::horizontalPageScroll.isInitialized) horizontalPageScroll.scrollX else 0
        val totalWidth = pagesTotalWidth(width)
        if (::pagesContainer.isInitialized) {
            pagesContainer.layoutParams = pagesContainer.layoutParams.apply { this.width = totalWidth }
        }
        if (::readerScroll.isInitialized) {
            readerScroll.layoutParams = readerScroll.layoutParams.apply { this.width = totalWidth }
        }
        if (::horizontalPageScroll.isInitialized) horizontalPageScroll.locked = pdfScrollMode().horizontal && zoomScale <= 1.05f
        if (::horizontalPageScroll.isInitialized) {
            horizontalPageScroll.post {
                val maximum = (totalWidth - horizontalPageScroll.width).coerceAtLeast(0)
                horizontalPageScroll.scrollTo(oldScrollX.coerceIn(0, maximum), 0)
            }
        }
        pageFrames.forEachIndexed { index, frame ->
            val size = pageDimensions.getOrNull(index) ?: return@forEachIndexed
            val frameWidth = (width - dp(14)).coerceAtLeast(dp(120))
            val frameHeight = (frameWidth.toFloat() * size.second / size.first).roundToInt().coerceAtLeast(dp(160))
            frame.layoutParams = frame.layoutParams.apply {
                this.width = frameWidth
                this.height = frameHeight
            }
        }
        if (rerender && !showingLibrary && pageDimensions.isNotEmpty()) {
            val pageToRestore = currentPage
            val generation = ++readerGeneration
            buildContinuousPages(generation, pageToRestore)
        }
    }

    private fun applyKeepScreenAwakeFlag() {
        val keepAwake = !showingLibrary && preferences.getBoolean(KEY_KEEP_SCREEN_AWAKE, false)
        if (keepAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun rotateReaderScreen() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
    }

    private fun buildContinuousPages(generation: Int, restorePage: Int = currentPage) {
        pagesContainer.removeAllViews()
        pageImages.forEach { it.setImageDrawable(null) }
        pageImages.clear()
        pageFrames.clear()
        pageBitmaps.values.forEach { bitmap -> if (!bitmap.isRecycled) bitmap.recycle() }
        pageBitmaps.clear()
        queuedPageRenders.clear()

        val horizontal = pdfScrollMode().horizontal
        val reversed = pdfScrollMode() == ScrollMode.LTR
        val contentWidth = contentPageWidth()
        pagesContainer.orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        pagesContainer.gravity = if (horizontal) Gravity.CENTER_VERTICAL else Gravity.TOP
        readerScroll.isFillViewport = horizontal
        readerScroll.setPadding(0, if (horizontal) dp(8) else dp(4), 0, if (horizontal) dp(8) else dp(16))
        pagesContainer.layoutParams = pagesContainer.layoutParams.apply { width = pagesTotalWidth(contentWidth) }
        readerScroll.layoutParams = readerScroll.layoutParams.apply { width = pagesTotalWidth(contentWidth) }
        horizontalPageScroll.locked = horizontal && zoomScale <= 1.05f
        pageDimensions.forEachIndexed { index, size ->
            val imageWidth = (contentWidth - dp(14)).coerceAtLeast(dp(120))
            val pageHeight = (imageWidth.toFloat() * size.second / size.first)
                .roundToInt().coerceAtLeast(dp(160))
            val border = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(ReaderTheme.pageBackground(this@MainActivity))
                setStroke(dp(1), Color.rgb(185, 191, 188))
                cornerRadius = dp(2).toFloat()
            }
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = false
                setBackground(border)
                setPadding(dp(1), dp(1), dp(1), dp(1))
                contentDescription = "PDF page ${index + 1} of ${pageDimensions.size}"
            }
            val pageFrame = FrameLayout(this).apply {
                clipChildren = false
                clipToPadding = false
                addView(image, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ))
            }
            pagesContainer.addView(pageFrame, if (reversed) 0 else -1, LinearLayout.LayoutParams(imageWidth, pageHeight).apply {
                leftMargin = dp(2)
                rightMargin = dp(2)
                bottomMargin = if (horizontal) 0 else dp(5)
                gravity = if (horizontal) Gravity.CENTER_VERTICAL else Gravity.TOP
            })
            pageImages.add(image)
            pageFrames.add(pageFrame)
            installPageInteractions(image, index)
        }
        currentPage = restorePage.coerceIn(0, (pageDimensions.size - 1).coerceAtLeast(0))
        pageText = pageTextCache[currentPage].orEmpty()
        applyPdfColorMode()
        updatePageScrubberLabel()
        if (pageDimensions.isNotEmpty()) setBusy("Loading PDF page ${currentPage + 1}…")
        readerScroll.post {
            if (generation == readerGeneration && !showingLibrary && pageImages.isNotEmpty()) {
                if (horizontal) {
                    scrollToPageNow(currentPage)
                } else {
                    readerScroll.scrollTo(0, pageFrames[currentPage].top)
                    horizontalPageScroll.scrollTo(
                        ((contentWidth - horizontalPageScroll.width) / 2).coerceAtLeast(0), 0
                    )
                }
                updateVisiblePages()
            } else if (pageDimensions.isEmpty()) {
                clearBusy()
            }
        }
    }

    private fun updateCurrentPageFromScroll() {
        if (!::readerScroll.isInitialized || pageImages.isEmpty()) return
        val horizontal = pdfScrollMode().horizontal
        val visibleIndex = if (horizontal) {
            val targetX = horizontalPageScroll.scrollX + horizontalPageScroll.width / 2
            pageFrames.indices.minByOrNull { kotlin.math.abs((pageFrames[it].left + pageFrames[it].right) / 2 - targetX) } ?: 0
        } else {
            val targetY = readerScroll.scrollY + readerScroll.height / 2
            val found = pageFrames.indexOfFirst { targetY >= it.top && targetY <= it.bottom }
            (if (found >= 0) found else pageFrames.indexOfLast { it.top <= targetY }).coerceIn(0, pageFrames.lastIndex)
        }
        if (visibleIndex != currentPage) {
            currentPage = visibleIndex
            pageText = pageTextCache[currentPage].orEmpty()
            currentBook?.let {
                ReadingProgress.set(this, BookFormats.key(it.uri), ReadingProgress.pageFraction(currentPage, pageFrames.size), currentPage)
            }
            trimReaderBitmaps()
        }
        updatePageScrubberLabel()
    }

    private fun updateVisiblePages() {
        if (!::readerScroll.isInitialized || pageImages.isEmpty()) return
        val horizontal = pdfScrollMode().horizontal
        val viewportStart = if (horizontal) horizontalPageScroll.scrollX else readerScroll.scrollY
        val viewportEnd = viewportStart + if (horizontal) horizontalPageScroll.width else readerScroll.height
        val margin = (if (horizontal) horizontalPageScroll.width else readerScroll.height).coerceAtLeast(dp(500))
        pageImages.indices.filter { index ->
            val frame = pageFrames[index]
            val start = if (horizontal) frame.left else frame.top
            val end = if (horizontal) frame.right else frame.bottom
            end >= viewportStart - margin && start <= viewportEnd + margin
        }.forEach { renderPageIntoView(it, readerGeneration) }
        trimReaderBitmaps()
    }

    private fun renderPageIntoView(index: Int, generation: Int) {
        if (index !in pageImages.indices || generation != readerGeneration) return
        if (pageBitmaps[index]?.isRecycled == false || !queuedPageRenders.add(index)) return
        val dimensions = pageDimensions.getOrNull(index) ?: return
        val targetWidth = minOf(1500, maxOf(850, (basePageWidthPx * zoomScale.coerceAtMost(1.5f)).roundToInt()))
        val scale = minOf(
            targetWidth.toFloat() / dimensions.first,
            2500f / dimensions.second
        )
        val width = (dimensions.first * scale).roundToInt().coerceAtLeast(1)
        val height = (dimensions.second * scale).roundToInt().coerceAtLeast(1)
        val uri = currentBook?.uri ?: return
        if (index == currentPage) setBusy("Loading page ${index + 1}…")

        worker.execute {
            if (generation != readerGeneration) return@execute
            var bitmap: Bitmap? = null
            try {
                val renderer = pdfRenderer ?: throw IOException("No PDF is open.")
                renderer.openPage(index).use { page ->
                    val rendered = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap = rendered
                    rendered.eraseColor(Color.WHITE)
                    page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
                val result = bitmap
                mainHandler.post {
                    if (generation == readerGeneration && currentBook?.uri == uri) queuedPageRenders.remove(index)
                    if (result != null && generation == readerGeneration &&
                        currentBook?.uri == uri && index in pageImages.indices && !showingLibrary
                    ) {
                        pageBitmaps.remove(index)?.let { old ->
                            if (old !== result && !old.isRecycled) old.recycle()
                        }
                        pageBitmaps[index] = result
                        pageImages[index].setImageBitmap(result)
                        applyPdfColorMode()
                        trimReaderBitmaps()
                        if (index == currentPage) clearBusy()
                    } else {
                        result?.let { if (!it.isRecycled) it.recycle() }
                    }
                }
            } catch (_: Exception) {
                bitmap?.let { if (!it.isRecycled) it.recycle() }
                mainHandler.post {
                    if (generation == readerGeneration && currentBook?.uri == uri) queuedPageRenders.remove(index)
                    if (generation == readerGeneration && index == currentPage && !showingLibrary) {
                        clearBusy()
                        Toast.makeText(this, "Could not display page ${index + 1}.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun trimReaderBitmaps() {
        if (!::readerScroll.isInitialized) return
        val iterator = pageBitmaps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (kotlin.math.abs(entry.key - currentPage) > 2) {
                if (entry.key in pageImages.indices) pageImages[entry.key].setImageDrawable(null)
                if (!entry.value.isRecycled) entry.value.recycle()
                iterator.remove()
            }
        }
    }

    private fun releaseReaderBitmaps() {
        pageImages.forEach { image -> image.setImageDrawable(null) }
        pageBitmaps.values.forEach { bitmap ->
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        pageBitmaps.clear()
        queuedPageRenders.clear()
        pageTextCache.clear()
        pageDimensions = emptyList()
        pageImages.clear()
        pageFrames.clear()
    }

    private fun showReaderOverlays() {
        if (!::readerMenuButton.isInitialized || showingLibrary) return
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        readerMenuButton.visibility = View.VISIBLE
        if (::readerPageTitle.isInitialized) readerPageTitle.visibility = View.VISIBLE
        if (::pageScrubber.isInitialized) pageScrubber.visibility = View.VISIBLE
        readerPlaybackPanel.visibility = if (isNarrating || narrationPaused) View.VISIBLE else View.GONE
        showReaderActionBar()
        readerPauseButton.text = if (isNarrating && !narrationPaused) "Ⅱ" else "▶"
        updatePageScrubberLabel()
        mainHandler.postDelayed(hideReaderOverlaysRunnable, READER_OVERLAY_HIDE_MS)
    }

    private fun hideReaderOverlays() {
        if (!::readerMenuButton.isInitialized) return
        readerMenuButton.visibility = View.GONE
        if (::readerPageTitle.isInitialized) readerPageTitle.visibility = View.GONE
        if (::pageScrubber.isInitialized) pageScrubber.visibility = View.GONE
        readerChrome?.hide()
        readerBackButton?.visibility = View.GONE
        readerPlaybackPanel.visibility = if (isNarrating || narrationPaused) View.VISIBLE else View.GONE
    }

    private fun updatePageScrubberLabel() {
        if (!::pageScrubber.isInitialized) return
        pageScrubber.text = "⋮\n${(currentPage + 1).coerceAtLeast(1)}/${pageCount.coerceAtLeast(1)}"
    }

    private fun tr(en: String, bn: String): String =
        if (preferences.getString("app_language", "en") == "bn") bn else en

    private fun buildReaderActionBar(root: FrameLayout) {
        val back = Ui.iconButton(this, Palette(true), R.drawable.ic_back, tr("Back", "পেছনে")) { onBackPressed() }
        back.background = null
        back.elevation = dp(8).toFloat()
        back.visibility = View.GONE
        root.addView(back, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.START).apply {
            topMargin = dp(16)
            leftMargin = dp(16)
        })
        readerBackButton = back

        val actions = LinkedHashMap<ReaderAction, () -> Unit>()
        actions[ReaderAction.READ_ALOUD] = {
            if (narrationPaused) resumeReaderNarration()
            else if (isNarrating) pauseReaderNarration()
            else startReadAloud()
            showReaderOverlays()
        }
        actions[ReaderAction.ROTATE] = { rotateReaderScreen(); showReaderOverlays() }
        actions[ReaderAction.SHARE] = { shareCurrentBook() }
        actions[ReaderAction.DOWNLOAD] = { downloadCurrentBook() }
        actions[ReaderAction.CONTENTS] = { showPdfContents() }
        actions[ReaderAction.COMMENTS] = { showPdfComments() }
        actions[ReaderAction.TEXT_SIZE] = { showZoomDialog() }
        actions[ReaderAction.THEME] = { showReaderThemeDialog() }
        actions[ReaderAction.BOOKMARKS] = { showPdfBookmarks() }
        actions[ReaderAction.NOTES] = { openBookNotes() }
        actions[ReaderAction.KEEP_AWAKE] = {
            val enabled = !preferences.getBoolean(KEY_KEEP_SCREEN_AWAKE, false)
            preferences.edit().putBoolean(KEY_KEEP_SCREEN_AWAKE, enabled).apply()
            applyKeepScreenAwakeFlag()
            toast(KeepAwake.message(this, enabled))
        }
        actions[ReaderAction.PRINT] = { printCurrentBook() }
        actions[ReaderAction.DIRECTION] = { showScrollDialog() }
        actions[ReaderAction.SETTINGS] = { startActivity(Intent(this, SettingsActivity::class.java)) }
        readerChrome = ReaderChrome(
            this, root, BookKind.PDF, currentBook?.name ?: "",
            ReaderChrome.Handlers(
                actions = actions,
                isActive = {
                    (it == ReaderAction.READ_ALOUD && isNarrating && !narrationPaused) ||
                        (it == ReaderAction.KEEP_AWAKE && preferences.getBoolean(KEY_KEEP_SCREEN_AWAKE, false))
                },

                onEditing = { editing ->
                    if (editing) mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
                    else showReaderOverlays()
                }
            ),
            ownsTopBar = false, topOffsetDp = 4, autoHide = false
        )
    }

    private fun showReaderActionBar() {
        val chrome = readerChrome ?: return
        readerBackButton?.visibility = View.VISIBLE

        chrome.bottomExtraDp = if (isNarrating || narrationPaused) 88 else 0
        chrome.rebuildRow()
        chrome.show()
    }

    private fun showReaderThemeDialog() {
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        ReaderChrome.showThemeDialog(this) {
            applyPdfColorMode()
            showReaderOverlays()
        }
    }

    private fun showZoomDialog() {
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        val editor = ReaderControls.percentEditor(
            this, Ui.palette(this), tr("Zoom", "জুম"), 60, 300, 10, (zoomScale * 100).roundToInt()
        ) { percent ->
            if (kotlin.math.abs(zoomScale - percent / 100f) >= 0.005f) applyZoom(percent / 100f, rerender = true)
        }
        KDialog(this)
            .setTitle(tr("Zoom", "জুম"))
            .setMessage(tr("Drag the slider, tap − or +, or type a number.", "স্লাইডার টানুন, − বা + চাপুন, অথবা সংখ্যা লিখুন।"))
            .setView(editor)
            .setPositiveButton(tr("Done", "শেষ")) { _, _ -> showReaderOverlays() }
            .setOnCancelListener { showReaderOverlays() }
            .show()
    }

    private fun showPdfContents() {
        val book = currentBook ?: return
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        setBusy(tr("Reading contents…", "সূচিপত্র পড়া হচ্ছে…"))
        PdfExtras.loadOutline(this, book.uri, activePdfPassword) { entries ->
            clearBusy()
            if (entries == null) {
                toast(tr("Could not read this PDF's contents.", "এই PDF-এর সূচিপত্র পড়া যায়নি।"))
                showReaderOverlays()
            } else if (entries.isEmpty()) {
                KDialog(this)
                    .setTitle(tr("Contents", "সূচিপত্র"))
                    .setMessage(tr("This PDF has no contents list. Use the page slider on the right to move around.", "এই PDF-এ সূচিপত্র নেই। ঘুরে দেখতে ডানদিকের পেজ স্লাইডার ব্যবহার করুন।"))
                    .setPositiveButton(tr("OK", "ঠিক আছে")) { _, _ -> showReaderOverlays() }
                    .setOnCancelListener { showReaderOverlays() }
                    .show()
            } else {
                val labels = entries.map { "    ".repeat(it.depth) + it.title + "  ·  " + (it.page + 1) }.toTypedArray()
                KDialog(this)
                    .setTitle(tr("Contents", "সূচিপত্র"))
                    .setSingleChoiceItems(labels, -1) { _, which -> showPage(entries[which].page); showReaderOverlays() }
                    .setNegativeButton(tr("Close", "বন্ধ")) { _, _ -> showReaderOverlays() }
                    .setOnCancelListener { showReaderOverlays() }
                    .show()
            }
        }
    }

    private fun showPdfComments() {
        val book = currentBook ?: return
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        setBusy(tr("Reading comments…", "মন্তব্য পড়া হচ্ছে…"))
        PdfExtras.loadComments(this, book.uri, activePdfPassword) { comments ->
            clearBusy()
            if (comments == null) {
                toast(tr("Could not read this PDF's comments.", "এই PDF-এর মন্তব্য পড়া যায়নি।"))
                showReaderOverlays()
            } else if (comments.isEmpty()) {
                CommentsUi.showEmpty(this) { showReaderOverlays() }
            } else {
                showCommentList(comments)
            }
        }
    }

    private fun pdfCommentItems(comments: List<PdfExtras.Comment>) = comments.map { c ->
        val head = tr("Page ${c.page + 1}", "পৃষ্ঠা ${c.page + 1}") + if (c.author.isNotEmpty()) " · ${c.author}" else ""
        CommentsUi.Item(head, c.quote, c.text) { showPage(c.page); showReaderOverlays() }
    }

    private fun showCommentList(comments: List<PdfExtras.Comment>) {
        loadedPdfComments = comments
        CommentsUi.show(this, pdfCommentItems(comments)) { showReaderOverlays() }
    }

    private fun openCommentAt(pageIndex: Int, x: Float, y: Float) {
        val book = currentBook ?: return
        fun show(all: List<PdfExtras.Comment>) {
            val hit = all.withIndex()
                .filter { (_, c) -> c.page == pageIndex && x >= c.left && x <= c.right && y >= c.top && y <= c.bottom }
                .minByOrNull { (_, c) -> (c.right - c.left) * (c.bottom - c.top) } ?: return
            val items = pdfCommentItems(all)
            mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
            CommentsUi.showDetail(this, items, items[hit.index]) { showReaderOverlays() }
        }
        loadedPdfComments?.let { show(it); return }
        setBusy(tr("Reading comments…", "মন্তব্য পড়া হচ্ছে…"))
        PdfExtras.loadComments(this, book.uri, activePdfPassword) { comments ->
            clearBusy()
            if (comments != null) {
                loadedPdfComments = comments
                show(comments)
            }
        }
    }

    private fun downloadCurrentBook() {
        val book = currentBook
        if (book == null) {
            toast(tr("Open a PDF first.", "আগে একটি PDF খুলুন।"))
            return
        }
        var name = book.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "book" }
        if (!name.endsWith(".pdf", ignoreCase = true)) name += ".pdf"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && BookFolders.downloadFolder(this) == null) {
            createPdfCopy.launch(name)
            return
        }
        BookSharing.download(this, book.uri, name)
    }

    private fun showReaderMenu(anchor: View) {
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        val keepScreenAwake = preferences.getBoolean(KEY_KEEP_SCREEN_AWAKE, false)
        val entries = ReaderMenus.build(this, ReaderMenus.Spec(
            narrating = isNarrating,
            onReadAloud = { startReadAloud() },
            onVoiceSettings = { openVoiceSettings() },
            pageCount = pageCount,
            currentPage = currentPage,
            onPage = { showPage(it) },
            onSearch = { startPdfSearch() },
            onRotate = { rotateReaderScreen() },
            keepAwake = keepScreenAwake,
            onKeepAwake = {
                val enabled = !preferences.getBoolean(KEY_KEEP_SCREEN_AWAKE, false)
                preferences.edit().putBoolean(KEY_KEEP_SCREEN_AWAKE, enabled).apply()
                applyKeepScreenAwakeFlag()
                toast(KeepAwake.message(this, enabled))
            },
            onShare = { shareCurrentBook() },
            onPrint = { printCurrentBook() },
            onDownload = { downloadCurrentBook() },
            onCover = { saveCurrentPageAsCover() },
            onSettings = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        ))
        readerOptionsPopup = ReaderMenuPopup.show(this, anchor, entries) {
            readerOptionsPopup = null
            if (::readerMenuButton.isInitialized) {
                readerMenuButton.tag = null
                readerMenuButton.text = "⋮"
            }
            showReaderOverlays()
        }
    }

    private fun showPdfReadAloudSkip() {
        val book = currentBook ?: return
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        ReadAloudFilter.showDialog(this, BookFormats.key(book.uri), BookFormats.title(book.name)) { showReaderOverlays() }
    }

    private fun showPdfSleepTimer() {
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        SleepTimer.showDialog(this, false, { stopReaderNarration() }) { showReaderOverlays() }
    }

    private fun openBookNotes() {
        val book = currentBook ?: return
        startActivity(
            Intent(this, NotesActivity::class.java)
                .putExtra(NotesActivity.EXTRA_KEY, BookFormats.key(book.uri))
                .putExtra(NotesActivity.EXTRA_TITLE, BookFormats.title(book.name))
        )
    }

    private fun pdfKey(): String? = currentBook?.let { BookFormats.key(it.uri) }

    private fun showPdfBookmarks() {
        val key = pdfKey() ?: return
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        ReaderBookmarksDialog.show(
            this, key, "Page ${currentPage + 1}", "p:$currentPage",
            { item -> item.position.removePrefix("p:").toIntOrNull()?.let { showPage(it) } }
        ) { showReaderOverlays() }
    }

    private fun startPdfSearch() {
        val book = currentBook ?: return
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        BookSearchUi.promptQuery(this, { query -> runPdfSearch(book, query) }) { showReaderOverlays() }
    }

    private fun runPdfSearch(book: Book, query: String) {
        val generation = readerGeneration
        val total = pageCount
        setBusy("Searching…", 0)
        worker.execute {
            val hits = ArrayList<SearchHit>()
            var truncated = false
            try {
                contentResolver.openInputStream(book.uri).use { input ->
                    if (input == null) return@use
                    PDDocument.load(input, activePdfPassword.orEmpty(), MemoryUsageSetting.setupTempFileOnly()).use { document ->
                        val stripper = PDFTextStripper().apply { sortByPosition = true }
                        for (page in 0 until total) {
                            if (generation != readerGeneration || currentBook?.uri != book.uri) return@use
                            val text = pageTextCache[page]?.takeIf { it.isNotBlank() } ?: run {
                                stripper.startPage = page + 1
                                stripper.endPage = page + 1
                                stripper.getText(document)
                            }
                            hits += BookSearchUi.findHits(text, query, "Page ${page + 1}", "p:$page", 5)
                            if (hits.size >= 300) {
                                truncated = true
                                return@use
                            }
                            if (page % 10 == 0) setBusy("Searching… ${(page * 100) / total.coerceAtLeast(1)}%", (page * 100) / total.coerceAtLeast(1))
                        }
                    }
                }
            } catch (error: Exception) {
                mainHandler.post {
                    clearBusy()
                    toast("Search failed: ${error.localizedMessage ?: "unknown error"}")
                    showReaderOverlays()
                }
                return@execute
            }
            mainHandler.post {
                if (generation != readerGeneration || currentBook?.uri != book.uri || showingLibrary) return@post
                clearBusy()
                BookSearchUi.showResults(
                    this, query, hits, truncated,
                    { hit -> hit.position.removePrefix("p:").toIntOrNull()?.let { showPage(it) } },
                    { runPdfOcrSearch(book, query) }
                ) { showReaderOverlays() }
            }
        }
    }

    private fun runPdfOcrSearch(book: Book, query: String) {
        val total = pageCount
        if (total <= 0) return
        val generation = readerGeneration
        val language = OcrEngines.language(this)
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val bn = isBanglaUi()
        val status = Ui.text(this, "", 14f, Ui.palette(this).text).apply { setPadding(dp(4), dp(8), dp(4), dp(8)) }
        val dialog = KDialog(this)
            .setTitle(if (bn) "স্ক্যান করা লেখায় খোঁজা হচ্ছে…" else "Searching scanned text…")
            .setView(status)
            .setNegativeButton(if (bn) "থামান" else "Stop") { _, _ -> cancelled.set(true) }
            .setOnCancelListener { cancelled.set(true) }
            .show()
        worker.execute {
            val hits = ArrayList<SearchHit>()
            var truncated = false
            var failure: String? = null
            try {
                for (page in 0 until total) {
                    if (cancelled.get() || generation != readerGeneration || currentBook?.uri != book.uri) break
                    val cacheKey = ocrCacheKey(book.uri, page, language)
                    val cacheFile = ocrCacheFile(book.uri, page, language)
                    val text = ocrTextCache[cacheKey]?.takeIf { it.isNotBlank() }
                        ?: cacheFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
                        ?: recognizePdfPage(book.uri, page, language, showProgress = false).also { recognized ->
                            if (recognized.isNotBlank()) {
                                cacheFile.parentFile?.mkdirs()
                                cacheFile.writeText(recognized, Charsets.UTF_8)
                                cacheFile.setLastModified(System.currentTimeMillis())
                                enforceOcrCacheLimit(cacheFile)
                                ocrTextCache[cacheKey] = recognized
                            }
                        }
                    hits += BookSearchUi.findHits(text, query, "Page ${page + 1}", "p:$page", 5)
                    mainHandler.post {
                        status.text = (if (bn) "পৃষ্ঠা ${page + 1} / $total · ${hits.size}টি পাওয়া গেছে" else "Page ${page + 1} of $total · ${hits.size} found")
                    }
                    if (hits.size >= 300) {
                        truncated = true
                        break
                    }
                }
            } catch (error: Exception) {
                failure = error.localizedMessage ?: "unknown error"
            }
            mainHandler.post {
                dialog.dismiss()
                if (generation != readerGeneration || currentBook?.uri != book.uri || showingLibrary) return@post
                failure?.let { toast("Text scan failed: $it") }
                BookSearchUi.showResults(
                    this, query, hits, truncated,
                    { hit -> hit.position.removePrefix("p:").toIntOrNull()?.let { showPage(it) } }
                ) { showReaderOverlays() }
            }
        }
    }

    private fun openVoiceSettings() {
        readerOptionsPopup?.dismiss()
        startActivity(Intent(this, VoiceSettingsActivity::class.java))
    }

    private fun applySavedBanglaVoice(speech: TextToSpeech) {
        val savedVoiceName = preferences.getString("bangla_tts_voice_name", null) ?: return
        val voice = speech.voices.orEmpty().firstOrNull {
            it.name == savedVoiceName && it.locale.language.equals("bn", ignoreCase = true)
        } ?: return
        speech.setVoice(voice)
    }

    private fun showPage(index: Int) {
        if (index !in 0 until pageCount || index !in pageImages.indices) return
        currentPage = index
        pageText = pageTextCache[index].orEmpty()
        readerScroll.post {
            if (index in pageImages.indices) {
                if (pdfScrollMode().horizontal) {
                    readerScroll.scrollTo(0, 0)
                    horizontalPageScroll.smoothScrollTo(pageLeftOffset(index), 0)
                } else {
                    readerScroll.smoothScrollTo(0, pageFrames[index].top)
                }
                renderPageIntoView(index, readerGeneration)
            }
        }
    }

    private fun extractText(uri: Uri, pageNumber: Int, password: String? = activePdfPassword): String {
        val fileSize = contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            ?: throw IOException("Could not inspect this PDF.")
        if (fileSize > MAX_PDF_BYTES) {
            throw IOException("This PDF is larger than 250 MB. Please choose a smaller or optimized copy.")
        }
        contentResolver.openInputStream(uri).use { input ->
            if (input == null) return ""
            PDDocument.load(input, password.orEmpty(), MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val stripper = PDFTextStripper().apply {
                    startPage = pageNumber
                    endPage = pageNumber
                    sortByPosition = true
                }
                return stripper.getText(document)
            }
        }
    }

    private fun installPageInteractions(image: ImageView, pageIndex: Int) {
        var downX = 0f
        var downY = 0f
        var didMove = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        image.isClickable = true
        image.setOnClickListener { showReaderOverlays() }

        var longFired = false
        val longPress = Runnable {
            longFired = true
            image.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            if (LongPressTools.enabled(this)) showPageTextSelectionDialog(pageIndex)
        }
        image.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    didMove = false
                    longFired = false
                    mainHandler.removeCallbacks(longPress)
                    mainHandler.postDelayed(longPress, READER_TEXT_SELECT_PRESS_MS)
                    false
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    mainHandler.removeCallbacks(longPress)
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.x - downX) > slop ||
                        kotlin.math.abs(event.y - downY) > slop
                    ) {
                        didMove = true
                        mainHandler.removeCallbacks(longPress)
                    }
                    false
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPress)
                    if (longFired) {
                        longFired = false
                        true
                    } else if (didMove || kotlin.math.abs(event.x - downX) > slop ||
                        kotlin.math.abs(event.y - downY) > slop
                    ) {
                        false
                    } else {
                        val contentWidth = (image.width - image.paddingLeft - image.paddingRight).coerceAtLeast(1)
                        val contentHeight = (image.height - image.paddingTop - image.paddingBottom).coerceAtLeast(1)
                        val x = ((event.x - image.paddingLeft) / contentWidth).coerceIn(0f, 1f)
                        val y = ((event.y - image.paddingTop) / contentHeight).coerceIn(0f, 1f)
                        val link = pageLinksByPage[pageIndex].orEmpty()
                            .filter { x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }
                            .minByOrNull { (it.right - it.left) * (it.bottom - it.top) }
                        if (link != null) {
                            confirmOpenPdfLink(link.url)
                            true
                        } else if (pageCommentsByPage[pageIndex].orEmpty().any { x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }) {
                            openCommentAt(pageIndex, x, y)
                            true
                        } else {
                            false
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPress)
                    didMove = true
                    longFired = false
                    false
                }
                else -> false
            }
        }
    }

    private fun confirmOpenPdfLink(url: String) {
        val safeUri = try { Uri.parse(url) } catch (_: Exception) { null }
        if (safeUri == null || safeUri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https")) {
            toast("This PDF link is not a supported web address.")
            return
        }
        val host = safeUri.host ?: url
        AlertDialog.Builder(this)
            .setTitle("Open this link?")
            .setMessage("This link points to $host. Kontho will leave the reader and open it in your default browser. Continue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open in browser") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, safeUri).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: Exception) {
                    toast("No browser is available to open this link.")
                }
            }
            .show()
    }

    private fun showPageTextSelectionDialog(pageIndex: Int) {
        val book = currentBook ?: return
        if (pageIndex !in 0 until pageCount) return
        val cached = pageTextCache[pageIndex]?.takeIf { it.isNotBlank() }
        if (cached != null) {
            displayPageTextSelectionDialog(pageIndex, cached)
            return
        }
        val generation = readerGeneration
        setBusy("Extracting selectable text from page ${pageIndex + 1}…")
        worker.execute {
            try {
                val extracted = extractText(book.uri, pageIndex + 1).trim()
                mainHandler.post {
                    if (generation != readerGeneration || currentBook?.uri != book.uri || showingLibrary) return@post
                    clearBusy()
                    if (extracted.isBlank()) {

                        toast("No selectable text on this page. Scanning it to read the text…")
                        scanPageForSelection(pageIndex)
                    } else {
                        pageTextCache[pageIndex] = extracted
                        if (currentPage == pageIndex) pageText = extracted
                        displayPageTextSelectionDialog(pageIndex, extracted)
                    }
                }
            } catch (error: Exception) {
                mainHandler.post {
                    if (generation == readerGeneration && currentBook?.uri == book.uri) {
                        clearBusy()
                        toast("Could not extract text: ${error.localizedMessage ?: "unknown error"}")
                    }
                }
            }
        }
    }

    private fun ocrPageText(uri: Uri, pageIndex: Int, language: String): String {
        val cacheKey = ocrCacheKey(uri, pageIndex, language)
        ocrTextCache[cacheKey]?.takeIf { it.isNotBlank() }?.let { return it }
        val cacheFile = ocrCacheFile(uri, pageIndex, language)
        val saved = if (cacheFile.isFile) cacheFile.readText(Charsets.UTF_8) else null
        val text = saved?.takeIf { it.isNotBlank() } ?: recognizePdfPage(uri, pageIndex, language)
        if (text.isNotBlank()) {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(text, Charsets.UTF_8)
            cacheFile.setLastModified(System.currentTimeMillis())
            enforceOcrCacheLimit(cacheFile)
            ocrTextCache[cacheKey] = text
        }
        return text
    }

    private fun scanPageForSelection(pageIndex: Int) {
        val book = currentBook ?: return
        if (pageIndex !in 0 until pageCount) return
        val generation = readerGeneration
        val language = OcrEngines.language(this)
        setBusy("Scanning page ${pageIndex + 1}…")
        worker.execute {
            try {
                val text = ocrPageText(book.uri, pageIndex, language).trim()
                mainHandler.post {
                    if (generation != readerGeneration || currentBook?.uri != book.uri || showingLibrary) return@post
                    clearBusy()
                    if (text.isBlank()) toast("Could not find any text on this page.")
                    else displayPageTextSelectionDialog(pageIndex, text, fromOcr = true)
                }
            } catch (error: Exception) {
                mainHandler.post {
                    if (generation == readerGeneration && currentBook?.uri == book.uri) {
                        clearBusy()
                        toast("Text scan failed: ${error.localizedMessage ?: "check your connection and language download"}")
                    }
                }
            }
        }
    }

    private fun displayPageTextSelectionDialog(pageIndex: Int, extracted: String, fromOcr: Boolean = false) {
        val book = currentBook ?: return
        val dark = preferences.getString("app_theme", "system") == "dark"
        val textView = TextView(this).apply {
            text = extracted
            textSize = 15f
            setTextColor(if (dark) Color.rgb(238, 242, 239) else Color.rgb(32, 44, 39))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(textView, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        fun selectedText(): String {
            val start = textView.selectionStart
            val end = textView.selectionEnd
            val value = textView.text.toString()
            return if (start >= 0 && end > start && end <= value.length) {
                value.substring(start, end).trim()
            } else value.trim()
        }
        textView.customSelectionActionModeCallback = object : android.view.ActionMode.Callback {
            override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                menu.add(android.view.Menu.NONE, 9201, 100, "Add to note")
                return true
            }

            override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu) = false

            override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                if (item.itemId != 9201) return false
                val start = textView.selectionStart.coerceAtLeast(0)
                val end = textView.selectionEnd.coerceAtLeast(0)
                val chosen = textView.text.toString().substring(minOf(start, end), maxOf(start, end)).trim()
                mode.finish()
                if (chosen.isBlank()) toast("Select the text to add to a note first.")
                else {
                    val saved = Notes.add(this@MainActivity, BookFormats.key(book.uri), BookFormats.title(book.name), "p:$pageIndex", chosen)
                    toast(if (saved) "Added to notes. Find it under Notes." else "Already in your notes.")
                }
                return true
            }

            override fun onDestroyActionMode(mode: android.view.ActionMode) {}
        }
        val defineButton = Button(this).apply {
            text = "Define in browser"
            isAllCaps = false
        }
        val highlightButton = Button(this).apply {
            text = "Add to note"
            isAllCaps = false
        }
        val ocrButton = Button(this).apply {
            text = "Scan page to read its text (scanned or garbled text)"
            isAllCaps = false
        }
        val selectionContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360)
            ))
            addView(defineButton, matchWrap())
            addView(highlightButton, matchWrap())
            if (!fromOcr) addView(ocrButton, matchWrap())
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (fromOcr) "Scanned text · Page ${pageIndex + 1}" else "Select text · Page ${pageIndex + 1}")
            .setView(selectionContent)
            .setNegativeButton("Back", null)
            .setNeutralButton("Copy", null)
            .setPositiveButton("Search web", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                dialog.dismiss()
            }
            ocrButton.setOnClickListener {
                dialog.dismiss()
                scanPageForSelection(pageIndex)
            }
            highlightButton.setOnClickListener {
                val selected = selectedText()
                if (selected.isBlank()) toast("Select the text to save as a note first.")
                else {
                    Notes.add(this, BookFormats.key(book.uri), BookFormats.title(book.name), "p:$pageIndex", selected)
                    toast("Note saved. Find it under Notes.")
                }
            }
            defineButton.setOnClickListener {
                val selected = selectedText().take(500)
                if (selected.isBlank()) toast("Select a word or phrase first.")
                else {
                    dialog.dismiss()
                    openSearchInDefaultBrowser(selected, define = true)
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val selected = selectedText()
                if (selected.isBlank()) {
                    toast("Select some text first.")
                } else {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("PDF text", selected))
                    toast("Text copied.")
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selected = selectedText().take(1500)
                if (selected.isBlank()) toast("Select some text first.")
                else {
                    dialog.dismiss()
                    openSearchInDefaultBrowser(selected, define = false)
                }
            }
        }
        dialog.show()
    }

    private fun openSearchInDefaultBrowser(query: String, define: Boolean) {
        val search = if (define) "define: $query" else query
        val encoded = URLEncoder.encode(search, Charsets.UTF_8.name())
        val uri = Uri.parse("https://www.google.com/search?q=$encoded")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: Exception) {
            toast("No browser is available to search this text.")
        }
    }

    private fun applyPdfColorMode() {
        val filter = ReaderTheme.pageFilter(this)
        val background = ReaderTheme.pageBackground(this)
        pageImages.forEach { image ->
            image.colorFilter = filter
            (image.background as? GradientDrawable)?.setColor(background)
        }
    }

    private fun saveCurrentPageAsCover() {
        val book = currentBook ?: return
        if (pageCount <= 0) return
        preferences.edit().putInt(coverPageKey(book.uri), currentPage).apply()
        toast("Book cover updated to page ${currentPage + 1}.")
    }

    private fun startReadAloud() {
        if (pageCount <= 0 || currentBook == null) {
            toast("Open a PDF first.")
            return
        }
        when (OcrEngines.plan(this)) {
            OcrEngines.Plan.USE_KONTHO -> startOcrReadAloud()
            OcrEngines.Plan.USE_DEVICE -> startDeviceDefaultReadAloud()
            OcrEngines.Plan.USE_DEVICE_OFFLINE -> {
                if (!offlineOcrNoticeShown) {
                    offlineOcrNoticeShown = true
                    toast(
                        if (isBanglaUi()) "ইন্টারনেট নেই, তাই ফোনের ডিফল্ট ব্যবহার হচ্ছে। অনলাইনে এলে আরও ভালো লেখা স্ক্যান ডাউনলোড করতে পারবেন।"
                        else "You are offline, so the phone default is used. Download the better text scan when you are online."
                    )
                }
                startDeviceDefaultReadAloud()
            }
            OcrEngines.Plan.OFFER_DOWNLOAD -> offerBetterOcrDownload { startDeviceDefaultReadAloud() }
        }
    }

    private fun isBanglaUi() = preferences.getString("app_language", "en") == "bn"

    private fun ocrDownloadSizeText(): String {
        val mb = (OcrModels.downloadBytes(OcrEngines.languages(this)) + 512L * 1024L) / (1024L * 1024L)
        return "$mb MB"
    }

    private fun offerBetterOcrDownload(onSkip: () -> Unit) {
        val bn = isBanglaUi()
        val size = ocrDownloadSizeText()
        AlertDialog.Builder(this)
            .setTitle(if (bn) "আরও ভালো লেখা স্ক্যান ডাউনলোড করবেন?" else "Download the better text scan?")
            .setMessage(
                if (bn) "কণ্ঠ লেখা স্ক্যান স্ক্যান করা পৃষ্ঠা বাংলা, English ও আরবিতে পড়তে পারে। এটি একবারের ছোট ডাউনলোড (প্রায় $size), এরপর অফলাইনেই চলে।"
                else "Kontho text scan reads scanned pages in Bangla, English and Arabic. It is a small one-time download (about $size) and then works offline."
            )
            .setPositiveButton(if (bn) "ডাউনলোড" else "Download") { _, _ -> downloadOcrThenRead(onSkip) }
            .setNegativeButton(if (bn) "ফোনের ডিফল্ট ব্যবহার করুন" else "Use phone default") { _, _ -> onSkip() }
            .setNeutralButton(if (bn) "আর জিজ্ঞেস করবেন না" else "Don't ask again") { _, _ ->
                OcrEngines.setStopAsking(this, true)
                onSkip()
            }
            .setOnCancelListener { onSkip() }
            .show()
    }

    private fun downloadOcrThenRead(onFailure: () -> Unit) {
        val uri = currentBook?.uri ?: return
        val generation = readerGeneration
        val languages = OcrEngines.language(this).split('+')
        setBusy("Downloading text scan…", 0)
        worker.execute {
            try {
                OcrModels.ensure(this, languages) { label, percent -> setBusy(label, percent) }
                mainHandler.post {
                    clearBusy()
                    if (generation == readerGeneration && currentBook?.uri == uri && !showingLibrary) startOcrReadAloud()
                }
            } catch (error: Exception) {
                mainHandler.post {
                    clearBusy()
                    if (generation == readerGeneration && currentBook?.uri == uri && !showingLibrary) {
                        toast("Could not download text scan: ${error.localizedMessage ?: "unknown error"}. Using the phone default.")
                        onFailure()
                    }
                }
            }
        }
    }

    private fun handleScannedPageWithoutOcr(pageIndex: Int) {
        val languages = OcrEngines.languages(this)
        val stay = {
            toast(
                if (isBanglaUi()) "এই পৃষ্ঠায় নির্বাচনযোগ্য লেখা নেই। স্ক্যান পড়তে সেটিংস → লেখা স্ক্যান থেকে কণ্ঠ লেখা স্ক্যান ডাউনলোড করুন।"
                else "No selectable text on this page. Download Kontho text scan in Settings → text scan to read scanned pages."
            )
            showReaderOverlays()
        }
        when {
            OcrModels.isInstalled(this, languages) -> {
                toast(if (isBanglaUi()) "স্ক্যান করা পৃষ্ঠা, কণ্ঠ লেখা স্ক্যান দিয়ে পড়া হচ্ছে।" else "Scanned page: reading it with Kontho text scan.")
                startOcrReadAloud(pageIndex)
            }
            OcrEngines.isOnline(this) && !OcrEngines.stopAsking(this) -> offerBetterOcrDownload(stay)
            else -> stay()
        }
    }

    private fun startDeviceDefaultReadAloud() {
        if (pageCount <= 0 || currentBook == null) {
            toast("Open a PDF first.")
            return
        }
        stopReaderNarration()
        lastNarrationMode = "device"
        val requestedPage = currentPage
        val generation = readerGeneration
        val cached = pageTextCache[requestedPage]
        if (cached != null) {
            speakTextOnCurrentPage(cached, requestedPage, "device")
            return
        }
        val uri = currentBook?.uri ?: return
        setBusy("Preparing the voice…")
        worker.execute {
            try {
                val extracted = extractText(uri, requestedPage + 1).trim()
                mainHandler.post {
                    if (generation != readerGeneration || currentBook?.uri != uri || showingLibrary) return@post
                    pageTextCache[requestedPage] = extracted
                    if (currentPage == requestedPage) pageText = extracted
                    speakTextOnCurrentPage(extracted, requestedPage, "device")
                }
            } catch (error: Exception) {
                mainHandler.post {
                    if (generation == readerGeneration && currentBook?.uri == uri) {
                        clearBusy()
                        Toast.makeText(this, "Could not extract selectable text: ${error.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun startOcrReadAloud(pageIndex: Int = currentPage, continueRun: Boolean = false) {
        if (pageCount <= 0 || currentBook == null) {
            toast("Open a PDF first.")
            return
        }
        if (!continueRun) stopReaderNarration()
        val requestedPage = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        lastNarrationMode = "ocr"
        continuousNarrationSession = preferences.getBoolean("ocr_continue_next_page", true)
        narrationPageIndex = requestedPage
        if (currentPage != requestedPage) showPage(requestedPage)
        updateReadingPosition(requestedPage, false)
        val generation = readerGeneration
        val uri = currentBook?.uri ?: return
        val language = OcrEngines.language(this)
        val cacheKey = ocrCacheKey(uri, requestedPage, language)
        val inMemory = ocrTextCache[cacheKey]
        if (inMemory != null) {
            speakTextOnCurrentPage(inMemory, requestedPage, "ocr")
            return
        }
        setBusy("Scanning page ${requestedPage + 1}…")
        worker.execute {
            try {
                val cacheFile = ocrCacheFile(uri, requestedPage, language)
                val cachedText = if (cacheFile.isFile) cacheFile.readText(Charsets.UTF_8) else null
                val recognizedText = cachedText?.takeIf { it.isNotBlank() }
                    ?: recognizePdfPage(uri, requestedPage, language)
                cacheFile.parentFile?.mkdirs()
                if (recognizedText.isNotBlank()) {
                    cacheFile.writeText(recognizedText, Charsets.UTF_8)
                    cacheFile.setLastModified(System.currentTimeMillis())
                    enforceOcrCacheLimit(cacheFile)
                }
                ocrTextCache[cacheKey] = recognizedText
                mainHandler.post {
                    if (generation != readerGeneration || currentBook?.uri != uri || showingLibrary) return@post
                    speakTextOnCurrentPage(recognizedText, requestedPage, "ocr")
                }
            } catch (error: Exception) {
                mainHandler.post {
                    if (generation == readerGeneration && currentBook?.uri == uri) {
                        continuousNarrationSession = false
                        clearBusy()
                        Toast.makeText(
                            this,
                            "Text scan failed: ${error.localizedMessage ?: "check your connection and language download"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun ocrCacheKey(uri: Uri, pageIndex: Int, language: String): String =
        "ocr-v3::${uri}#${pageIndex + 1}#${language}"

    private fun ocrCacheDirectory(): File {
        val legacyCache = File(cacheDir, "ocr")
        if (legacyCache.isDirectory) legacyCache.deleteRecursively()
        return File(filesDir, "ocr-cache")
    }

    private fun ocrCacheFile(uri: Uri, pageIndex: Int, language: String): File =
        File(ocrCacheDirectory(), "ocr_v3_${uri.toString().hashCode()}_page_${pageIndex + 1}_${language.replace('+', '_')}.txt")

    private fun prefetchNextOcrPage(pageIndex: Int, uri: Uri, language: String) {
        if (!preferences.getBoolean("ocr_prefetch_next_page", true)) return
        val nextPage = pageIndex + 1
        if (nextPage !in 0 until pageCount) return
        val cacheKey = ocrCacheKey(uri, nextPage, language)
        if (ocrTextCache.containsKey(cacheKey) || !queuedOcrPages.add(cacheKey)) return
        worker.execute {
            try {
                val cacheFile = ocrCacheFile(uri, nextPage, language)
                val savedText = if (cacheFile.isFile) cacheFile.readText(Charsets.UTF_8) else null
                val recognizedText = savedText?.takeIf { it.isNotBlank() }
                    ?: recognizePdfPage(uri, nextPage, language, showProgress = false)
                if (recognizedText.isNotBlank()) {
                    cacheFile.parentFile?.mkdirs()
                    cacheFile.writeText(recognizedText, Charsets.UTF_8)
                    cacheFile.setLastModified(System.currentTimeMillis())
                    enforceOcrCacheLimit(cacheFile)
                    ocrTextCache[cacheKey] = recognizedText
                }
            } catch (_: Exception) {

            } finally {
                queuedOcrPages.remove(cacheKey)
            }
        }
    }

    private fun enforceOcrCacheLimit(protectedFile: File? = null) {
        val limitMb = preferences.getInt("ocr_cache_limit_mb", 50)
        if (limitMb <= 0) return
        val directory = ocrCacheDirectory()
        if (!directory.exists()) return
        val files = directory.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }
            .sortedBy { it.lastModified() }.toList()
        var totalBytes = files.sumOf { it.length() }
        val limitBytes = limitMb.toLong() * 1024L * 1024L
        for (file in files) {
            if (totalBytes <= limitBytes) break
            if (protectedFile != null && file.absolutePath == protectedFile.absolutePath) continue
            val size = file.length()
            if (file.delete()) totalBytes -= size
        }
    }

    private fun removeOcrCacheForUri(uri: Uri) {
        val hash = uri.toString().hashCode()
        for (directory in listOf(ocrCacheDirectory(), File(cacheDir, "ocr"))) {
            if (!directory.isDirectory) continue
            directory.listFiles()?.filter { file ->
                file.isFile && (file.name.startsWith("ocr_v3_${hash}_page_") ||
                    file.name.startsWith("ocr_v2_${hash}_page_") ||
                    file.name.startsWith("${hash}_page_"))
            }?.forEach { it.delete() }
        }
        ocrTextCache.keys.filter { it.contains(uri.toString()) }.forEach { ocrTextCache.remove(it) }
    }

    private fun recognizePdfPage(
        uri: Uri,
        pageIndex: Int,
        language: String,
        showProgress: Boolean = true
    ): String {
        val dataRoot = ensureOcrModels(language)
        val dimensions = pageDimensions.getOrNull(pageIndex)
            ?: throw IOException("Page dimensions are not ready.")

        val maxWidth = 1600
        val maxHeight = 2500
        val scale = minOf(
            maxWidth.toFloat() / dimensions.first,
            maxHeight.toFloat() / dimensions.second
        )
        val width = (dimensions.first * scale).roundToInt().coerceAtLeast(1)
        val height = (dimensions.second * scale).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val renderer = pdfRenderer ?: throw IOException("No PDF is open.")
            renderer.openPage(pageIndex).use { page ->
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            }
            if (showProgress) setBusy("Scanning page ${pageIndex + 1}…")
            val tess = TessBaseAPI()
            try {
                if (!tess.init(dataRoot.absolutePath, language, TessBaseAPI.OEM_LSTM_ONLY)) {
                    throw IOException("Tesseract could not initialize the selected text scan language.")
                }

                tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                tess.setImage(bitmap)
                var recognized = tess.getUTF8Text().orEmpty().trim()

                if (countOcrCharacters(recognized) < 24) {
                    tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
                    tess.setImage(bitmap)
                    val sparseText = tess.getUTF8Text().orEmpty().trim()
                    if (countOcrCharacters(sparseText) > countOcrCharacters(recognized)) {
                        recognized = sparseText
                    }
                }
                return recognized
            } finally {
                tess.recycle()
            }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun countOcrCharacters(text: String): Int =
        text.count { it.isLetterOrDigit() }

    private fun ensureOcrModels(language: String): File =
        OcrModels.ensure(this, language.split('+')) { label, percent -> setBusy(label, percent) }

    private fun cleanNarrationPageText(text: String): String {
        val lines = text.lines().map { it.trim() }.toMutableList()
        if (lines.isEmpty()) return text.trim()

        val bookTitle = currentBook?.name
            ?.substringBeforeLast('.', missingDelimiterValue = currentBook?.name ?: "")
            ?.trim()
            ?.takeIf { it.length >= 3 }
        val maxHeaderLines = minOf(3, lines.size)
        val maxFooterLines = minOf(3, lines.size)

        if (preferences.getBoolean("read_aloud_skip_book_title", true) && bookTitle != null) {
            for (index in 0 until maxHeaderLines) {
                if (lines[index].isNotBlank() && isLikelyBookTitle(lines[index], bookTitle)) {
                    lines[index] = ""
                }
            }
            for (index in (lines.size - maxFooterLines).coerceAtLeast(0) until lines.size) {
                if (lines[index].isNotBlank() && isLikelyBookTitle(lines[index], bookTitle)) {
                    lines[index] = ""
                }
            }
        }

        if (preferences.getBoolean("read_aloud_skip_page_numbers", true)) {
            val pageNumberPattern = Regex(
                """^[\[({\-–—•·\s]*\d{1,5}[\])}\-–—•·\s]*$"""
            )
            for (index in 0 until maxHeaderLines) {
                if (pageNumberPattern.matches(lines[index])) lines[index] = ""
            }
            for (index in (lines.size - maxFooterLines).coerceAtLeast(0) until lines.size) {
                if (pageNumberPattern.matches(lines[index])) lines[index] = ""
            }
        }
        val joined = lines.joinToString("\n")
        val manual = currentBook?.let { ReadAloudFilter.dropLines(joined, ReadAloudFilter.phrases(this, BookFormats.key(it.uri))) } ?: joined
        return manual.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun isLikelyBookTitle(line: String, bookTitle: String): Boolean {
        fun normalize(value: String): String = value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), "")
        val normalizedLine = normalize(line)
        val normalizedTitle = normalize(bookTitle)
        if (normalizedLine.isBlank() || normalizedTitle.isBlank()) return false
        return normalizedLine == normalizedTitle ||
            (normalizedLine.length >= 5 && normalizedTitle.contains(normalizedLine) &&
                normalizedLine.length.toFloat() / normalizedTitle.length >= 0.65f)
    }

    private fun speakTextOnCurrentPage(text: String, pageIndex: Int, mode: String) {
        val narrationText = cleanNarrationPageText(text)
        if (narrationText.isBlank()) {
            if (mode == "ocr") continuousNarrationSession = false
            clearBusy()
            if (mode == "ocr") {
                toast("Text scan found no readable text on this page.")
                showReaderOverlays()
            } else {
                handleScannedPageWithoutOcr(pageIndex)
            }
            return
        }

        val chosenEngine = VoiceEngines.selected(this)
        if (chosenEngine != VoiceEngines.SYSTEM && VoiceEngines.hasBangla(narrationText)) {
            if (VoiceEngines.isReady(this, chosenEngine)) {
                startNeuralNarration(narrationText, pageIndex, mode)
                return
            }
            noticeDeviceVoiceFallback(
                if (chosenEngine == VoiceEngines.MMS) {
                    "The offline Bangla voice is not downloaded yet, so the device voice is used. Open Settings → Voice."
                } else {
                    "No Azure key is saved yet, so the device voice is used. Open Settings → Voice."
                }
            )
        }
        neuralActive = false
        if (!ttsReady) {
            if (mode == "ocr") continuousNarrationSession = false
            clearBusy()
            toast("Speech engine is still starting. Please try again.")
            return
        }
        val speech = tts ?: run {
            if (mode == "ocr") continuousNarrationSession = false
            return
        }
        val defaultLocale = Locale.getDefault()
        val banglaCharacterCount = narrationText.count { it in '\u0980'..'\u09FF' }
        val arabicCharacterCount = narrationText.count {
            it in '\u0600'..'\u06FF' ||
                it in '\u0750'..'\u077F' ||
                it in '\u08A0'..'\u08FF' ||
                it in '\uFB50'..'\uFDFF' ||
                it in '\uFE70'..'\uFEFF'
        }
        val hasBanglaCharacters = banglaCharacterCount > 0
        val hasArabicCharacters = arabicCharacterCount > 0
        val preferredLocale = if (mode == "ocr") {
            val selectedLanguages =
                OcrEngines.language(this).split('+')
            when {
                selectedLanguages == listOf("ben") -> Locale("bn", "BD")
                selectedLanguages == listOf("eng") -> Locale.ENGLISH
                selectedLanguages == listOf("ara") -> Locale("ar")
                "ara" in selectedLanguages && arabicCharacterCount > banglaCharacterCount ->
                    Locale("ar")
                "ben" in selectedLanguages && hasBanglaCharacters -> Locale("bn", "BD")
                "eng" in selectedLanguages -> Locale.ENGLISH
                "ara" in selectedLanguages -> Locale("ar")
                "ben" in selectedLanguages -> Locale("bn", "BD")
                else -> defaultLocale
            }
        } else if (hasBanglaCharacters) {
            Locale("bn", "BD")
        } else if (hasArabicCharacters) {
            Locale("ar")
        } else {
            defaultLocale
        }
        var localeResult = speech.setLanguage(preferredLocale)
        var usingDefaultVoice = false
        if (localeResult < TextToSpeech.LANG_AVAILABLE && preferredLocale != defaultLocale) {
            localeResult = speech.setLanguage(defaultLocale)
            usingDefaultVoice = localeResult >= TextToSpeech.LANG_AVAILABLE
        }
        if (localeResult < TextToSpeech.LANG_AVAILABLE) {
            if (mode == "ocr") continuousNarrationSession = false
            clearBusy()
            toast("The selected speech voice is not available. Open Android text-to-speech settings to install a voice.")
            return
        }
        if (usingDefaultVoice && mode == "ocr" && preferredLocale.language == "bn") {
            toast("A Bangla voice is not installed; using the device default voice. Install one in Android TTS settings when available.")
        } else if (usingDefaultVoice && mode == "ocr" && preferredLocale.language == "ar") {
            toast("An Arabic voice is not installed; using the device default voice. Install one in Android TTS settings when available.")
        }
        if (preferredLocale.language == "bn") {
            applySavedBanglaVoice(speech)
        }
        speech.setSpeechRate(preferences.getFloat("narration_rate", 0.85f).coerceIn(0.5f, 1.5f))
        speech.setPitch(preferences.getFloat("narration_pitch", 1.0f).coerceIn(0.5f, 1.5f))
        val segments = splitNarrationText(narrationText)
        if (segments.isEmpty()) {
            if (mode == "ocr") continuousNarrationSession = false
            clearBusy()
            toast("No readable text was found on this page.")
            return
        }

        lastNarrationMode = mode
        narrationPageIndex = pageIndex
        updateReadingPosition(pageIndex, pageIndex != currentPage)
        narrationSegments = segments
        narrationCurrentSegmentIndex = 0
        narrationPaused = false
        isNarrating = true
        queueNarrationSegments(0)
        if (mode == "ocr") {
            val uri = currentBook?.uri
            val language = OcrEngines.language(this)
            if (uri != null) prefetchNextOcrPage(pageIndex, uri, language)
        }
        clearBusy()
        showReaderOverlays()
    }

    private fun updateReadingPosition(pageIndex: Int, scrollToPage: Boolean) {
        narrationPageIndex = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        val shownPage = narrationPageIndex + 1
        val percent = if (pageCount > 0) (shownPage * 100f / pageCount).roundToInt() else 0
        if (::readerPositionLabel.isInitialized) {
            val bn = preferences.getString("app_language", "en") == "bn"
            val show = preferences.getBoolean("show_reading_position", true)
            readerPositionLabel.visibility = if (show) View.VISIBLE else View.GONE
            readerPositionProgress.visibility = if (show) View.VISIBLE else View.GONE
            readerPositionLabel.text = if (bn) {
                "পড়া: পৃষ্ঠা ${shownPage} / ${pageCount} · ${percent}%"
            } else {
                "Reading: page ${shownPage} of ${pageCount} · ${percent}%"
            }
            readerPositionProgress.progress = percent.coerceIn(0, 100)
        }
        if (scrollToPage && !showingLibrary && narrationPageIndex != currentPage) {
            showPage(narrationPageIndex)
        }
    }

    private fun startNeuralNarration(narrationText: String, pageIndex: Int, mode: String) {
        val segments = splitNarrationText(narrationText)
        if (segments.isEmpty()) {
            if (mode == "ocr") continuousNarrationSession = false
            clearBusy()
            toast("No readable text was found on this page.")
            return
        }
        tts?.stop()
        neuralActive = true
        lastNarrationMode = mode
        narrationPageIndex = pageIndex
        updateReadingPosition(pageIndex, pageIndex != currentPage)
        narrationSegments = segments
        narrationCurrentSegmentIndex = 0
        narrationPaused = false
        isNarrating = true
        speakNeural(0)
        if (mode == "ocr") {
            val uri = currentBook?.uri
            val language = OcrEngines.language(this)
            if (uri != null) prefetchNextOcrPage(pageIndex, uri, language)
        }
        clearBusy()
        showReaderOverlays()
    }

    private fun speakNeural(startIndex: Int) {
        val speaker = VoiceRuntime.speaker(this, VoiceEngines.selected(this))
        if (speaker == null || narrationSegments.isEmpty() || startIndex !in narrationSegments.indices) {
            isNarrating = false
            narrationPaused = false
            showReaderOverlays()
            return
        }
        val rate = preferences.getFloat("narration_rate", 0.85f).coerceIn(0.5f, 1.5f)
        speaker.speak(narrationSegments, startIndex, rate, object : SegmentSpeaker.Callback {
            override fun onSegmentStarted(index: Int) {
                narrationCurrentSegmentIndex = index
                if (!narrationPaused) isNarrating = true
                if (::readerPauseButton.isInitialized) {
                    readerPauseButton.text = if (isNarrating && !narrationPaused) "Ⅱ" else "▶"
                }
            }

            override fun onFinished() {
                handleNarrationFinished()
            }

            override fun onError(message: String) {

                if (ttsReady && tts != null && narrationSegments.isNotEmpty()) {
                    noticeDeviceVoiceFallback("${message.trimEnd('.', ' ')}. Using the device voice instead.")
                    neuralActive = false
                    queueNarrationSegments(narrationCurrentSegmentIndex.coerceIn(0, narrationSegments.lastIndex))
                    return
                }
                stopReaderNarration()
                toast(message)
                showReaderOverlays()
            }

            override fun onInterrupted() {
                pauseReaderNarration()
            }
        })
    }

    private fun noticeDeviceVoiceFallback(message: String) {
        if (neuralFallbackNotified) return
        neuralFallbackNotified = true
        toast(message)
    }

    private fun handleNarrationFinished() {
        val nextPage = narrationPageIndex + 1
        val continueToNext = lastNarrationMode == "ocr" &&
            preferences.getBoolean("ocr_continue_next_page", true) &&
            nextPage in 0 until pageCount && currentBook != null
        isNarrating = false
        narrationPaused = false
        lastNarrationUtteranceId = null
        if (::readerPauseButton.isInitialized) readerPauseButton.text = "▶"
        if (SleepTimer.unitFinished()) {
            continuousNarrationSession = false
            showReaderOverlays()
            return
        }
        if (continueToNext) {
            startOcrReadAloud(nextPage, continueRun = true)
        } else {
            continuousNarrationSession = false
            showReaderOverlays()
        }
    }

    private fun queueNarrationSegments(startIndex: Int) {
        if (neuralActive) {
            speakNeural(startIndex)
            return
        }
        VoiceRuntime.stopAll()
        val speech = tts ?: return
        if (narrationSegments.isEmpty() || startIndex !in narrationSegments.indices) {
            isNarrating = false
            narrationPaused = false
            showReaderOverlays()
            return
        }
        val run = ++narrationRunId
        lastNarrationUtteranceId = "kontho-run-$run-segment-${narrationSegments.lastIndex}"
        for (index in startIndex until narrationSegments.size) {
            val queueMode = if (index == startIndex) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val result = speech.speak(
                narrationSegments[index],
                queueMode,
                null,
                "kontho-run-$run-segment-$index"
            )
            if (result == TextToSpeech.ERROR) {
                stopReaderNarration()
                toast("Speech could not start. Check Android text-to-speech settings.")
                return
            }
            if (index < narrationSegments.lastIndex) {
                speech.playSilentUtterance(
                    450L,
                    TextToSpeech.QUEUE_ADD,
                    "kontho-run-$run-pause-$index"
                )
            }
        }
    }

    private fun pauseReaderNarration() {
        if (!isNarrating) return
        narrationPaused = true
        isNarrating = false

        tts?.stop()
        VoiceRuntime.stopAll()
        showReaderOverlays()
    }

    private fun resumeReaderNarration() {
        if (!narrationPaused) {
            if (!isNarrating) restartReaderNarration()
            return
        }
        narrationPaused = false
        isNarrating = true
        queueNarrationSegments(narrationCurrentSegmentIndex.coerceIn(0, narrationSegments.lastIndex))
        showReaderOverlays()
    }

    private fun restartReaderNarration() {
        val pageToRestart = narrationPageIndex
        stopReaderNarration()
        if (lastNarrationMode == "ocr") startOcrReadAloud(pageToRestart) else startDeviceDefaultReadAloud()
    }

    private fun stopReaderNarration() {
        tts?.stop()
        VoiceRuntime.stopAll()
        neuralActive = false
        neuralFallbackNotified = false
        isNarrating = false
        narrationPaused = false
        continuousNarrationSession = false
        narrationSegments = emptyList()
        narrationCurrentSegmentIndex = 0
        lastNarrationUtteranceId = null
        if (::readerPauseButton.isInitialized) readerPauseButton.text = "▶"
        if (::readerPlaybackPanel.isInitialized) readerPlaybackPanel.visibility = View.GONE
    }

    private fun splitNarrationText(text: String, maxLength: Int = 2500): List<String> {
        val paragraphs = text.trim()
            .split(Regex("\\n\\s*\\n+"))
            .map { it.replace(Regex("\\s*\\n\\s*"), " ").trim() }
            .filter { it.isNotBlank() }
        val segments = mutableListOf<String>()
        for (paragraph in paragraphs) {
            var remaining = paragraph
            while (remaining.length > maxLength) {
                var cut = remaining.lastIndexOf(' ', maxLength)
                if (cut < maxLength / 2) cut = maxLength
                segments += remaining.substring(0, cut).trim()
                remaining = remaining.substring(cut).trimStart()
            }
            if (remaining.isNotBlank()) segments += remaining
        }
        return segments
    }

    override fun onInit(statusCode: Int) {
        ttsReady = statusCode == TextToSpeech.SUCCESS
        if (ttsReady) {
            tts?.setSpeechRate(preferences.getFloat("narration_rate", 0.85f).coerceIn(0.5f, 1.5f))
            tts?.setPitch(preferences.getFloat("narration_pitch", 1.0f).coerceIn(0.5f, 1.5f))
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    val segment = utteranceId?.substringAfterLast("-segment-")?.toIntOrNull()
                    mainHandler.post {
                        if (!isFinishing && !showingLibrary) {
                            if (segment != null) narrationCurrentSegmentIndex = segment
                            if (!narrationPaused) isNarrating = true
                            if (::readerPauseButton.isInitialized) readerPauseButton.text = if (isNarrating && !narrationPaused) "Ⅱ" else "▶"
                        }
                    }
                }

                override fun onDone(utteranceId: String?) {
                    if (utteranceId != null && utteranceId == lastNarrationUtteranceId) {
                        mainHandler.post {
                            if (utteranceId != lastNarrationUtteranceId) return@post
                            handleNarrationFinished()
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId != null && utteranceId == lastNarrationUtteranceId) {
                        mainHandler.post {
                            if (!narrationPaused) {
                                isNarrating = false
                                narrationPaused = false
                                continuousNarrationSession = false
                                lastNarrationUtteranceId = null
                                if (::readerPauseButton.isInitialized) readerPauseButton.text = "▶"
                                showReaderOverlays()
                            }
                        }
                    }
                }
            })
        }
    }

    private fun shareCurrentBook() {
        val book = currentBook
        if (book == null) {
            toast("Open a PDF before sharing.")
            return
        }
        try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, AllFilesAccess.shareable(this@MainActivity, book.uri))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Share ${book.name}"))
        } catch (error: Exception) {
            toast("Could not share this PDF: ${error.localizedMessage ?: "unknown error"}")
        }
    }

    private fun printCurrentBook() {
        val book = currentBook
        if (book == null) {
            toast("Open a PDF before printing.")
            return
        }
        val printManager = getSystemService(PRINT_SERVICE) as? PrintManager
        if (printManager == null) {
            toast("Printing is not available on this device.")
            return
        }

        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(book.name)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                    .build()
                callback.onLayoutFinished(info, oldAttributes != newAttributes)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                try {
                    val source = contentResolver.openInputStream(book.uri)
                        ?: throw IOException("Could not read the selected PDF.")
                    source.use { input ->
                        ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (cancellationSignal?.isCanceled == true) {
                                    throw java.io.InterruptedIOException("Print cancelled.")
                                }
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                            }
                            output.flush()
                        }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (error: Exception) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onWriteCancelled()
                    } else {
                        callback.onWriteFailed(error.localizedMessage ?: "Could not prepare this PDF for printing.")
                    }
                }
            }
        }

        try {
            printManager.print(book.name, adapter, null)
        } catch (error: Exception) {
            toast("Could not start printing: ${error.localizedMessage ?: "unknown error"}")
        }
    }

    private fun copyCurrentBookTo(destination: Uri) {
        val book = currentBook ?: return
        val source = book.uri
        setBusy("Saving opened book…")
        worker.execute {
            try {
                val total = try { DocumentFile.fromSingleUri(this, source)?.length() ?: -1L } catch (_: Exception) { -1L }
                contentResolver.openInputStream(source).use { input ->
                    if (input == null) throw IOException("Could not read the open PDF.")
                    contentResolver.openOutputStream(destination, "w").use { output ->
                        if (output == null) throw IOException("Could not create the selected PDF file.")
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        var lastUpdate = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            copied += count
                            if (total > 0 && copied - lastUpdate >= 512 * 1024) {
                                lastUpdate = copied
                                setBusy("Saving opened book…", (copied * 100L / total).toInt())
                            }
                        }
                        output.flush()
                    }
                }
                mainHandler.post {
                    clearBusy()
                    Toast.makeText(this, "Book copy saved.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                mainHandler.post {
                    clearBusy()
                    Toast.makeText(this, "Could not save book: ${error.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun keepReadPermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {

        } catch (_: IllegalArgumentException) {

        }
    }

    private val modifiedCache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun modifiedFor(book: Book): Long = modifiedCache.getOrPut(book.uri.toString()) {
        try {
            val direct = when {
                book.path != null -> java.io.File(book.path).lastModified()
                book.uri.scheme == "file" -> java.io.File(book.uri.path.orEmpty()).lastModified()
                else -> 0L
            }
            if (direct > 0L) direct else DocumentFile.fromSingleUri(this, book.uri)?.lastModified() ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    private fun showBookActions(book: Book) {
        val bn = isBanglaUi()
        val favourite = BookShelf.isFavourite(this, BookFormats.key(book.uri))
        val labels = if (bn) arrayOf("খুলুন", if (favourite) "★ প্রিয় থেকে সরান" else "☆ প্রিয়তে যোগ করুন", "সংগ্রহ / বিভাগ…", "নাম পরিবর্তন", "মুছুন")
            else arrayOf("Open", if (favourite) "★ Remove from favourites" else "☆ Add to favourites", "Collection / category…", "Rename", "Delete")
        KDialog(this)
            .setTitle(BookFormats.title(book.name))
            .setSingleChoiceItems(labels, -1) { _, which ->
                when (which) {
                    0 -> openBook(book)
                    1 -> {
                        BookShelf.toggleFavourite(this, BookFormats.key(book.uri))
                        renderBookGrid()
                    }
                    2 -> showCollectionsDialog(book)
                    3 -> renameBook(book)
                    4 -> KDialog(this)
                        .setTitle(if (bn) "বই মুছবেন?" else "Delete this book?")
                        .setMessage(if (bn) "এতে আসল ফাইলটি মুছে যাবে।" else "This deletes the actual file and cannot be undone.")
                        .setNegativeButton(if (bn) "বাতিল" else "Cancel", null)
                        .setPositiveButton(if (bn) "মুছুন" else "Delete") { _, _ ->
                            val success = try {
                                if (book.uri.scheme == "file") java.io.File(book.uri.path ?: "").delete()
                                else DocumentFile.fromSingleUri(this, book.uri)?.delete() == true
                            } catch (_: Exception) { false }
                            if (success) {
                                removeOcrCacheForUri(book.uri)
                                forgetRecentBook(book.uri)
                                preferences.edit().remove(aliasKey(book.uri)).apply()
                                refreshLibrary(fullScan = false)
                            } else toast(if (bn) "ফাইলটি মুছতে অনুমতি নেই।" else "Android does not allow deleting this file. Check folder permissions.")
                        }.show()
                }
            }
            .setNegativeButton(if (bn) "বন্ধ" else "Close", null)
            .show()
    }

    private fun aliasKey(uri: Uri) = "book_alias_${uri.toString().hashCode()}"

    private fun withAlias(book: Book): Book {
        val alias = preferences.getString(aliasKey(book.uri), null)
        return if (alias.isNullOrBlank()) book else book.copy(name = alias)
    }

    private fun libraryCacheFile() = File(filesDir, "library_cache.json")

    private fun fileSize(uri: Uri): Long = try {
        if (uri.scheme == "file") {
            java.io.File(uri.path.orEmpty()).length()
        } else {
            val fromProvider = contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
            if (fromProvider > 0L) fromProvider else DocumentFile.fromSingleUri(this, uri)?.length() ?: 0L
        }
    } catch (_: Exception) { 0L }

    private fun saveLibraryCache(list: List<Book>) {
        try {
            val array = org.json.JSONArray()
            list.forEach { array.put(org.json.JSONObject().put("u", it.uri.toString()).put("n", it.name).put("p", it.path ?: "")) }
            libraryCacheFile().writeText(array.toString())
        } catch (_: Exception) {
        }
    }

    private fun loadLibraryCache(): List<Book> = try {
        val file = libraryCacheFile()
        if (!file.exists()) emptyList() else {
            val array = org.json.JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val uri = item.optString("u")
                val name = item.optString("n")
                if (uri.isBlank() || name.isBlank()) null else Book(Uri.parse(uri), name, item.optString("p").ifBlank { null })
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun renameBook(book: Book) {
        val bn = isBanglaUi()
        val dot = book.name.lastIndexOf('.')
        val extension = if (dot > 0 && book.name.length - dot <= 6) book.name.substring(dot) else ""
        val baseName = book.name.removeSuffix(extension)
        val palette = Ui.palette(this)
        val input = EditText(this).apply {
            setText(baseName)
            setSelection(baseName.length)
            setSingleLine(true)
            setTextColor(palette.text)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (extension.isNotEmpty()) {
                addView(Ui.text(this@MainActivity, extension, 15f, palette.textMuted, bold = true), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(4) })
            }
        }
        KDialog(this)
            .setTitle(if (bn) "নাম পরিবর্তন" else "Rename")
            .setMessage(if (bn) "শুধু নাম বদলানো যায়; ফাইলের ধরন ($extension) ঠিক থাকে।" else "Only the name can be changed; the file type ($extension) stays the same.")
            .setView(row)
            .setNegativeButton(if (bn) "বাতিল" else "Cancel", null)
            .setPositiveButton(if (bn) "সংরক্ষণ" else "Save") { _, _ ->
                val cleaned = input.text.toString().replace(Regex("[\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim().trimEnd('.')
                if (cleaned.isBlank()) {
                    toast(if (bn) "নাম খালি রাখা যাবে না।" else "The name cannot be empty.")
                    return@setPositiveButton
                }
                val newName = cleaned + extension
                if (newName == book.name) return@setPositiveButton
                val renamed = try {
                    if (book.uri.scheme == "file") {
                        val from = java.io.File(book.uri.path ?: "")
                        val to = java.io.File(from.parentFile, newName)
                        if (!to.exists() && from.renameTo(to)) Uri.fromFile(to) else null
                    } else {
                        android.provider.DocumentsContract.renameDocument(contentResolver, book.uri, newName)
                    }
                } catch (_: Exception) {
                    null
                }
                if (renamed != null) {
                    preferences.edit().remove(aliasKey(book.uri)).apply()
                    forgetRecentBook(book.uri)
                    rememberRecentBook(Book(renamed, newName))
                    refreshLibrary()
                } else {

                    preferences.edit().putString(aliasKey(book.uri), newName).apply()
                    toast(
                        if (bn) "Android ফাইলটির নাম বদলাতে দেয়নি, তাই নতুন নামটি শুধু কণ্ঠের ভেতরে সংরক্ষিত হলো।"
                        else "Android did not allow changing the file itself, so the new name is saved inside Kontho only."
                    )
                    refreshLibrary(fullScan = false)
                }
            }.show()
    }

    private fun forgetRecentBook(uri: Uri) {
        val recent = getSharedPreferences("kontho_library", MODE_PRIVATE)
            .getStringSet("recent_books", emptySet())?.toMutableSet() ?: mutableSetOf()
        recent.remove(uri.toString())
        getSharedPreferences("kontho_library", MODE_PRIVATE).edit().putStringSet("recent_books", recent).apply()
    }

    private fun rememberRecentBook(book: Book) {
        val key = book.uri.toString()
        val recent = preferences.getStringSet(KEY_RECENT_BOOKS, emptySet())?.toMutableSet()
            ?: mutableSetOf()
        recent.add(key)
        preferences.edit()
            .putStringSet(KEY_RECENT_BOOKS, recent)
            .putString(recentNameKey(book.uri), book.name)
            .apply()
    }

    private fun displayName(uri: Uri): String {
        var result: String? = null
        var cursor: Cursor? = null
        try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) result = cursor.getString(column)
            }
        } catch (_: Exception) {

        } finally {
            cursor?.close()
        }
        return result ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Untitled book.pdf"
    }

    private fun coverPageFor(uri: Uri): Int = preferences.getInt(coverPageKey(uri), 0).coerceAtLeast(0)

    private fun coverPageKey(uri: Uri) = "cover_page_${uri.toString().hashCode()}"
    private fun recentNameKey(uri: Uri) = "recent_name_${uri.toString().hashCode()}"

    private fun createDecryptedPdfCache(uri: Uri, password: String): File {
        val decrypted = File.createTempFile("kontho-unlocked-", ".pdf", cacheDir)
        try {
            val input = contentResolver.openInputStream(uri)
                ?: throw IOException("Could not read this password-protected PDF.")
            input.use {
                PDDocument.load(it, password, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    document.setAllSecurityToBeRemoved(true)
                    document.save(decrypted)
                }
            }
            if (!decrypted.isFile || decrypted.length() <= 0L) {
                throw IOException("Could not prepare the protected PDF for this Android version.")
            }
            return decrypted
        } catch (error: Exception) {
            decrypted.delete()
            throw error
        }
    }

    private fun showPermissionHelp(book: Book, allowStoragePrompt: Boolean = true) {
        if (isFinishing || isDestroyed) return

        if (allowStoragePrompt && book.uri.scheme == "file" && Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingPermissionBook = book
            requestStoragePermission.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
            return
        }

        showLibrary()
        forgetRecentBook(book.uri)
        refreshLibrary(fullScan = false)
        val bn = isBanglaUi()
        AlertDialog.Builder(this)
            .setTitle(if (bn) "কণ্ঠ এই PDF পড়তে পারছে না" else "Kontho can't read this PDF")
            .setMessage(
                if (bn) "Android এই ফাইলটি পড়ার অনুমতি দেয়নি। এটি অন্য অ্যাপ থেকে খোলা হলে অনুমতির মেয়াদ শেষ হয়ে যেতে পারে। এটি পাসওয়ার্ড দেওয়া PDF নয়। ফাইলটি আবার বেছে নিন, অথবা আপনার PDF ফোল্ডার বেছে নিন।"
                else "Android did not give Kontho permission to read this file. This can happen when a file was opened from another app and its permission expired. It is not a password problem. Choose the file again, or choose the folder where your PDFs are."
            )
            .setPositiveButton(if (bn) "ফাইল বেছে নিন" else "Choose the file") { _, _ ->
                rePickHint = book.uri
                rePickPdf.launch(arrayOf("application/pdf"))
            }
            .setNeutralButton(if (bn) "ফোল্ডার বেছে নিন" else "Choose PDF folder") { _, _ ->
                chooseBookFolder.launch(null)
            }
            .setNegativeButton(if (bn) "বাতিল" else "Cancel", null)
            .show()
    }

    private fun requestPdfPassword(book: Book, initialPage: Int, incorrect: Boolean) {
        if (isFinishing || isDestroyed || showingLibrary || currentBook?.uri != book.uri) return

        val passwordInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            isSingleLine = true
            hint = "PDF password"
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (incorrect) "Incorrect PDF password" else "Password-protected PDF")
            .setMessage(
                if (incorrect) "That password did not unlock this PDF. Please try again."
                else "Enter the password to open this PDF. Kontho keeps it in memory only while this document is open."
            )
            .setView(passwordInput)
            .setNegativeButton("Back to library", null)
            .setPositiveButton("Open PDF", null)
            .create()

        dialog.setOnCancelListener {
            if (!isFinishing && !isDestroyed && currentBook?.uri == book.uri) showLibrary()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                dialog.dismiss()
                showLibrary()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = passwordInput.text?.toString().orEmpty()
                if (password.isEmpty()) {
                    passwordInput.error = "Enter the PDF password"
                    return@setOnClickListener
                }
                dialog.dismiss()
                openBook(book, initialPage, password)
            }
        }
        dialog.show()
        passwordInput.requestFocus()
    }

    private fun closeCurrentRenderer() {
        try {
            pdfRenderer?.close()
        } catch (_: Exception) {
        }
        pdfRenderer = null
        try {
            fileDescriptor?.close()
        } catch (_: Exception) {
        }
        fileDescriptor = null
        decryptedPdfCacheFile?.let { file ->
            try { file.delete() } catch (_: Exception) { }
        }
        decryptedPdfCacheFile = null
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    override fun onDestroy() {
        SleepTimer.cancel()
        if (isFinishing && !preferences.getBoolean("ocr_keep_cache", true)) {
            currentBook?.uri?.let { removeOcrCacheForUri(it) }
        }
        readerGeneration++
        libraryScanGeneration++
        libraryScanRunning = false
        mainHandler.removeCallbacks(hideReaderOverlaysRunnable)
        progressAnimator?.cancel()
        progressAnimator = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tts?.stop()
        tts?.shutdown()
        if (isFinishing) VoiceRuntime.releaseAll() else VoiceRuntime.stopAll()
        releaseReaderBitmaps()
        worker.execute { closeCurrentRenderer() }
        worker.shutdown()
        thumbnailWorker.shutdown()
        super.onDestroy()
    }

    override fun onPause() {
        appResumed = false
        mainHandler.removeCallbacks(updatePoll)
        updatePollScheduled = false
        super.onPause()
    }

    override fun onStop() {
        currentBook?.let {
            if (pageFrames.isNotEmpty()) {
                ReadingProgress.set(this, BookFormats.key(it.uri), ReadingProgress.pageFraction(currentPage, pageFrames.size), currentPage)
            }
        }
        if (!preferences.getBoolean("read_aloud_background", false)) {
            stopReaderNarration()
        }
        super.onStop()
    }

    private fun shouldConfirmStoppingContinuousNarration(): Boolean {
        return lastNarrationMode == "ocr" &&
            preferences.getBoolean("ocr_continue_next_page", true) &&
            (isNarrating || narrationPaused || continuousNarrationSession)
    }

    private fun confirmStoppingContinuousNarration(
        messageEn: String,
        messageBn: String,
        confirmEn: String,
        confirmBn: String,
        onConfirm: () -> Unit
    ) {
        val isBangla = preferences.getString("app_language", "en") == "bn"
        AlertDialog.Builder(this)
            .setTitle(if (isBangla) "ধারাবাহিক পড়া চলছে" else "Continuous reading is active")
            .setMessage(if (isBangla) messageBn else messageEn)
            .setNegativeButton(if (isBangla) "পড়া চালিয়ে যান" else "Keep reading", null)
            .setPositiveButton(if (isBangla) confirmBn else confirmEn) { _, _ -> onConfirm() }
            .show()
    }

    private fun performLeaveCurrentPdf() {
        val uri = currentBook?.uri
        if (uri != null && !preferences.getBoolean("ocr_keep_cache", true)) {
            removeOcrCacheForUri(uri)
        }
        stopReaderNarration()
        showLibrary()
        if (pendingFolderScan) {
            pendingFolderScan = false
            refreshLibrary()
        }
    }

    private fun leaveCurrentPdf() {
        performLeaveCurrentPdf()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!showingLibrary) {
            if (shouldConfirmStoppingContinuousNarration()) {
                confirmStoppingContinuousNarration(
                    messageEn = "Continuous reading is enabled. Leaving this PDF now will stop read-aloud. Do you want to leave the reader?",
                    messageBn = "ধারাবাহিক পড়া চালু আছে। এখন এই PDF থেকে বের হলে পড়ে শোনানো থেমে যাবে। আপনি কি রিডার থেকে বের হতে চান?",
                    confirmEn = "Stop and leave PDF",
                    confirmBn = "থামিয়ে PDF বন্ধ করুন",
                    onConfirm = { leaveCurrentPdf() }
                )
            } else {
                leaveCurrentPdf()
            }
        } else if (folderMode() != "all" && folderPath.isNotEmpty()) {

            folderPath = if (folderMode() == "tree") folderPath.dropLast(1) else emptyList()
            renderBookGrid()
        } else {
            super.onBackPressed()
        }
    }

    companion object {
        private const val MAX_PDF_BYTES = 250L * 1024L * 1024L
        private const val MAX_PDF_PAGES = 2_000
        private const val MAX_PAGE_DIMENSION_POINTS = 14_400
        private const val MAX_PAGE_ASPECT_RATIO = 20f
        private const val KEY_RECENT_BOOKS = "recent_books"
        private const val READER_OVERLAY_HIDE_MS = 4_000L
        private const val KEY_LIBRARY_SCANNED = "library_scanned_once"
        private const val READER_TEXT_SELECT_PRESS_MS = 4_000L
        const val KEY_KEEP_SCREEN_AWAKE = "keep_screen_awake"
    }
}
