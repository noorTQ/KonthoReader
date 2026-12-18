# Kontho Reader

**Kontho (কণ্ঠ) is a free, open-source Android reader for PDF, EPUB, Word (.docx), Excel (.xlsx), CSV, text (.txt) and comic (CBZ/CBR) files, with a Bangla-first read-aloud and OCR for scanned books.**

Built with Kotlin for Android and released under the GPL-3.0 licence. Kontho reads Bangla, English and Arabic: it can recognise text on scanned or image-only PDF pages with OCR and read it aloud, and it reads EPUB books, DOCX documents and TXT files aloud too. Every reader looks and works the same: the same ⋮ menu, reading colours (light, dark, sepia, inverted), scroll direction and gestures, and buttons you place where you like.

**Supported files:** PDF · EPUB · DOCX · XLSX · CSV · TXT · CBZ · CBR (comics and manga).

## Download

Download the latest APK from the [permanent latest GitHub Release page](https://github.com/tariquzzaman3/Kontho-PDF-Reader/releases/latest). This link automatically points to the newest published stable release.

Install the APK on your Android device. Your PDF files remain in the folders and locations you choose. OCR recognition can vary with scan quality and page layout, while read-aloud voice options depend on the Android text-to-speech engine installed on your device.

## License

Kontho Reader is free software under the **GNU GPL v3 or later** (see `LICENSE`): you may use, study, share and change it, and any version you share must stay open under the same license. Credits and the licenses of the libraries and models it uses are in `THIRD_PARTY_NOTICES.md`. The optional Bangla voice model is CC BY-NC 4.0 (non-commercial). Contributions are welcome: see `CONTRIBUTING.md`.

## Support Kontho

Kontho is free to use. If you would like to support its development, visit the creator's SupportKori page:

**[☕ Support Kontho on SupportKori](https://www.supportkori.com/tariquzzaman)**

This link opens the external support page; no personal bank-account number is published in this repository.

## Key Features

### Read scanned PDFs in Bangla, English and Arabic

- **OCR for image-based pages:** Recognizes text from scanned or picture-based PDF pages that ordinary text extraction cannot read.
- **Recognition quality as a priority:** Any OCR selection that includes Bangla or Arabic uses Tesseract's `tessdata_best` models when available. English-only OCR uses `tessdata_fast` for quicker recognition.
- **Seven OCR language options:** Choose Bangla, English, Arabic, any two together, or all three. All three languages are selected by default.
- **On-device page recognition:** After the required language models have been downloaded, page recognition runs on the device. A first-time model download requires an internet connection.
- **Page-by-page processing:** Each page is rendered at OCR-friendly resolution and processed separately to help control memory use. Sparse-text pages receive an additional recognition attempt.

### Read aloud

- Three reading voices in **Settings → Voice**, listed best first:
  1. **Azure neural voice** (online, optional): the most natural Bangla (Nabanita or Pradeep). You bring your own free Microsoft Azure Speech key (about 500,000 characters per month are free); Kontho shows how much this phone has used this month.
  2. **Offline Bangla voice** (optional): Meta MMS-TTS Bengali run on-device with sherpa-onnx. One-time download of about 114 MB, then no internet needed. It fixes the letters ড় ঢ় য়, reads numbers aloud (১৯৭১ → এক হাজার নয়শো একাত্তর), and can respell unwritten vowels (আশাকরি → আশাকোরি). English words inside Bangla text are skipped by this voice. The voice is licensed CC BY-NC 4.0 (non-commercial).
  3. **Device voice** (default): Android's built-in text-to-speech. Works immediately, offline.
- If a chosen voice is not set up yet, Kontho falls back to the device voice and tells you.
- Provides controls for reading speed, plus play, pause/resume, stop, restart, and close.
- Provides a shortcut to Android Text-to-speech settings so readers can change engines or install available Bangla voice data.
- Can be selected as a default PDF reader on Android, and can open PDF files shared or opened from other apps. Android requires the user to confirm the default app.
- Can scan the next OCR page while the current page is being read and continue to the next page automatically when that option is enabled. When continuous OCR reading is active, closing the playback controls or leaving the PDF prompts for confirmation before stopping narration.
- Displays the page currently being narrated and the reading progress through the book.
- Offers options to skip standalone page numbers and repeated page-header or footer lines that match the PDF filename. These filters are best-effort and may not identify every printed page number or title.

### PDF library and reader

- Import books through Android's document picker or add as many library folders as you like (and remove them again in Settings → Book folders). Choose a download folder of your own, too.
- **Also reads EPUB books, Word (.docx) documents, text (.txt) files and CBZ/CBR comics and manga** (left-to-right, right-to-left or vertical-strip reading). The same reader controls, reading colours and button row are used for every format. Read aloud works for PDF, EPUB, Word, text, spreadsheets and comics; OCR ("Text scan") is for PDFs.
- Browse books in grid or list view, sort by name (natural number order, so Book 2 comes before Book 10) or modification date (unknown dates last), and choose a page for a book's thumbnail. During folder scans, each PDF appears as soon as it is discovered; the selected sort order is restored when scanning finishes.
- Read pages in one continuous vertical scroll and use pinch gestures or the reader menu to adjust zoom.
- Rotate the reading screen, keep the display awake while a PDF is open, jump to a page, share a PDF, print it, or save a copy.
- Use light, dark, or system appearance and choose English or বাংলা for the app interface.

- **PDF page:** five quick icons (read aloud, night view, rotate, share, download) show with the ⋮ menu for 4 seconds. Download saves to Downloads.

### Comments, notes and more

- **Comments in PDF and Word:** open a list of every comment with a short preview and an **Open** button for the full text. Tap a row to jump to its place in the file; tap the 💬 mark in the file to open that comment, and **Back** returns to the same row in the list.
- **Add to note:** select text and choose *Add to note* in the long-press menu (PDF and EPUB-based readers). Comics can add notes too.
- **Read-aloud skip (✂):** drop book titles, page numbers or any phrase you list, per book, on top of the automatic filters.
- **Comics:** pinch to zoom, a zoom-level button, a text-size button and a vertical strip (webtoon) mode.
- **Spreadsheets:** `.xlsx` and `.csv`/`.tsv` open read-only, one chapter per sheet, with dates and numbers formatted (up to 100,000 rows and 200 columns). Old `.xls` and `.doc` files are not supported.
- **Updates:** the in-app updater waits for the APK to finish downloading before offering to install it.

### Settings layout

- **Settings → Appearance:** theme, light-theme colour, library layout, grid columns (hidden for List).
- **Settings → Reading voice:** voice engine, speed, pitch and read-aloud options. The settings button in the PDF page menu opens it.

### OCR settings

- **Settings → Reading → OCR** lists the engines best first: **Kontho OCR** (Bangla, English, Arabic; small one-time download, then offline) and **Phone default** (text already inside the PDF).
- Download or delete the Kontho OCR models by hand, like the voices. Offline, Kontho uses the phone default; online, it offers the better OCR download.
- A single **Read aloud** button in the PDF page uses the engine you chose.

### OCR cache and preferences

- Saves recognized text in app-private storage so previously scanned pages can be reused.
- Configures the OCR text-cache limit (in Settings → OCR) to 10, 25, 50, 100, 250, or 500 MB, or no limit. When the limit is reached, older cached pages are removed first.
- Lets readers retain a book's OCR cache or clear it when leaving the book. OCR text cache and downloaded language models use separate storage.
- Includes settings for next-page pre-scanning, automatic continuation, reading-position visibility, and background playback.

## Reading a scanned PDF

1. Open Kontho and select a PDF from the library, or use the PDF picker to open one.
2. Open the reader menu and choose **Read aloud · Accurate OCR** for pages that are scans or images rather than selectable text.
3. Open the read-aloud settings and choose Bangla, English, Arabic, or a combination that matches the document. The default is **Bangla + English + Arabic**.
4. On first use, connect to the internet so Kontho can download the selected OCR models. The default three-language setting downloads about 39 MB in total. Later recognition runs locally using the downloaded models.
5. Start reading. Use the playback controls to pause, resume, restart the page, or stop. Enable next-page pre-scanning and automatic continuation for a more continuous listening experience.

For PDFs that already contain selectable text, use **Read aloud** instead. Text extraction can be quicker because it does not require OCR.

## OCR and speech: what to expect

Kontho uses the open-source Tesseract4Android OCR engine. The app prioritizes higher-recognition-quality models for Bangla and Arabic where possible, but OCR is not perfect. Results depend on scan resolution, contrast, page alignment, font size, and page layout. Some pages may require correction or a repeat scan.

By default speech comes from the Android TTS engine, which can sound synthetic. For a more natural voice, open Settings → **Voice** and choose the offline Bangla voice or an Azure neural voice. The offline voice is a character-based model: it can still mispronounce some words, so the vowel-fix option is a best-effort heuristic. The device voice can be changed in Settings → **Bangla speech voice & engine**.

## Privacy and storage

- PDFs and recognized OCR text are handled in the app; Kontho does not upload them to an app-operated server.
- Tesseract language models are downloaded from the public Tesseract repositories on GitHub when needed.
- If automatic update checks are enabled, the app requests public GitHub release information. These requests do not contain PDF files or recognized OCR text.
- When an update is available, Kontho downloads the published APK directly through Android Download Manager, shows download progress in the system notification, and opens Android’s package installer when finished. Android may ask you to allow Kontho to install apps.
- Depending on the Android TTS engine and its settings, speech may be processed locally or by the TTS provider. If you choose the Azure voice, the text being read is sent to Microsoft Azure with your own key; see the privacy policy.
- OCR text and language models are stored separately in app-private storage. You can clear the OCR text cache from the OCR options.

See the [privacy policy](docs/privacy-policy.md) for more details.

## Current limitations

- Excel and CSV files are read-only; old `.xls` and `.doc` files and RAR5 comics are not supported.
- Recognition can be less reliable for low-resolution scans, small text, unusual fonts, multi-column pages, and complex layouts.
- The title-skip option compares likely header/footer lines with the PDF filename; it cannot reliably detect every printed book title.
- Background playback depends on Android keeping the app process alive. Force-stopping the app or having the operating system terminate its process stops playback.
- Kontho currently reads text aloud during playback; exporting narration as standalone audiobook files is not implemented.
- Renaming and deleting PDFs depend on the permissions provided by Android and the selected document provider.

## Testing

Every pull request runs the compile and unit tests, plus an emulator job that opens a sample PDF, EPUB, DOCX, XLSX, CSV, TXT and CBZ in the real app and checks the readers do not crash. Testing on physical phones is still done by hand.

## Build from source

### Requirements

- JDK 17
- Gradle 8.13
- Android SDK platform 36
- An internet connection for Gradle dependencies and any OCR language models that are not already available

### Build commands

From the repository root, run:

```bash
gradle --no-daemon clean assembleDebug bundleRelease
```

The expected output paths are:

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Release Android App Bundle: `app/build/outputs/bundle/release/app-release.aab`

GitHub Actions builds and uploads a debug APK and a release AAB for build inspection. The installable, signed APK is published separately on the GitHub Releases page.

## Project status and release preparation

Kontho is under active development. Before distributing a build, verify the latest GitHub Actions run and test the resulting APK on a physical Android device, especially with scanned Bangla, English and Arabic PDFs and the intended device TTS voices.

For release requirements, see the [Google Play release checklist](docs/GOOGLE_PLAY_RELEASE_CHECKLIST.md). Store listing details, data-safety declarations, app signing, and final submission still need to be completed in Play Console.
