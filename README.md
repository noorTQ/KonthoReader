<p align="center"><img src="docs/images/banner.png" alt="Kontho Reader: Bangla books, ad-free" width="720"></p>

# Kontho Reader (কণ্ঠ)

**A free, open-source, ad-free Android reader built for Bangla books.** Read PDF, EPUB, Word, Excel, CSV, TXT and comics (CBZ/CBR), and listen to them in Bangla, English or Arabic.

**[⬇️ Download the latest APK](https://github.com/tariquzzaman3/Kontho-PDF-Reader/releases/latest)**

<p align="center">
  <img src="docs/images/read-aloud.jpg" width="190" alt="Read aloud">
  <img src="docs/images/sepia.jpg" width="190" alt="Sepia reading mode">
  <img src="docs/images/dark.jpg" width="190" alt="Dark mode">
  <img src="docs/images/splash.jpg" width="190" alt="Kontho Reader">
</p>

## Why Kontho

- **No ads, no accounts, no tracking.** Your books stay on your phone.
- **One reader for everything:** PDF · EPUB · DOCX · XLSX · CSV/TSV · TXT · CBZ · CBR. The same ⋮ menu, reading colours (light, dark, sepia, inverted), scroll direction and gestures in every format.
- **Bangla-first read aloud.** Choose the phone's voice, an optional offline Bangla voice (Meta MMS-TTS, one-time ~114 MB download), or a Microsoft Azure neural voice with your own free key. Sleep timer, speed control and a ✂ button to skip book titles and page numbers.
- **Text scan (OCR) for scanned PDFs** in Bangla, English and Arabic. Models download once, then it runs on the device.
- **Comments and notes.** See every PDF/Word comment in a list, tap to jump to its place, tap the 💬 mark in the file to open it. Select text and choose *Add to note*.
- **Comics and manga:** left-to-right, right-to-left or vertical strip, with pinch zoom.
- **Spreadsheets** open read-only, one chapter per sheet.
- **Library:** grid or list, folders, search, natural-order sort by name or date, and your choice of thumbnail page.
- Bangla and English interface, light/dark/system theme.

## Install

Download the APK from the [latest release](https://github.com/tariquzzaman3/Kontho-PDF-Reader/releases/latest), open it and allow installation when Android asks. Kontho can check for updates itself (Settings → Updates). Each release includes `APK-SHA256SUMS.txt` so you can verify the file.

## Privacy

Files and recognised text are never uploaded to an app server. The app only contacts GitHub (to download OCR models and check for updates) and, if you choose the Azure voice, Microsoft with your own key. Details: [privacy policy](docs/privacy-policy.md).

## Build from source

JDK 17, Gradle 8.13 and Android SDK platform 36 are required.

```bash
gradle --no-daemon clean assembleDebug bundleRelease
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## License and support

Free software under the **GNU GPL v3 or later** (see `LICENSE`); credits for the libraries and models used are in `THIRD_PARTY_NOTICES.md`. The optional Bangla voice model is CC BY-NC 4.0 (non-commercial). Contributions are welcome: see `CONTRIBUTING.md`.

If you'd like to support development: **[☕ SupportKori](https://www.supportkori.com/tariquzzaman)**
