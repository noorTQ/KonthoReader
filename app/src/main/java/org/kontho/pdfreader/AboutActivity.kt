// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

class AboutActivity : PageActivity() {
    override fun pageTitle() = t("About Kontho", "কণ্ঠ পরিচিতি")

    override fun build() {
        paragraph("কণ্ঠ · Kontho Reader", bold = true).textSize = 20f
        paragraph(t("Version ${versionName()}", "সংস্করণ ${versionName()}"), muted = true)
        paragraph(t(
            "Read PDF, EPUB, Word, Excel, CSV, TXT and comics (CBZ, CBR), keep comments and notes, use Bengali, English and Arabic text scan on PDFs, and listen through your phone's voices.",
            "PDF, EPUB, Word, Excel, CSV, TXT ও কমিক (CBZ, CBR) পড়ুন, মন্তব্য ও নোট রাখুন, PDF-এ বাংলা, ইংরেজি ও আরবি লেখা স্ক্যান ব্যবহার করুন এবং ফোনের কণ্ঠে শুনুন।"
        ))
        button(t("GitHub project", "GitHub প্রকল্প")) { openLink("https://github.com/tariquzzaman3/Kontho-PDF-Reader") }

        section(t("LICENSE AND CREDITS", "লাইসেন্স ও কৃতজ্ঞতা"))
        paragraph(t(
            "Kontho Reader is free software under the GNU General Public License v3 or later. You may use, study, share and change it; versions you share must stay open under the same license.\n\n" +
                "It uses AndroidX, PdfBox-Android, Tesseract (via Tesseract4Android), sherpa-onnx with ONNX Runtime, Bouncy Castle and Material icons, all under permissive licenses, plus Tesseract language data (Apache-2.0). Reading CBR comics uses the junrar library (UnRAR license).\n\n" +
                "The optional offline Bangla voice is Meta MMS-TTS (CC BY-NC 4.0, non-commercial). Azure voices need your own Microsoft key.\n\n" +
                "Source code and full notices are on GitHub.",
            "কণ্ঠ Reader একটি মুক্ত সফটওয়্যার, GNU General Public License v3 বা পরবর্তী সংস্করণের অধীনে। আপনি এটি ব্যবহার, অধ্যয়ন, শেয়ার ও পরিবর্তন করতে পারেন; শেয়ার করা সংস্করণ একই লাইসেন্সে উন্মুক্ত থাকতে হবে।\n\n" +
                "এতে AndroidX, PdfBox-Android, Tesseract (Tesseract4Android হয়ে), sherpa-onnx ও ONNX Runtime, Bouncy Castle এবং Material আইকন ব্যবহার হয়েছে, সবই উদার লাইসেন্সে; সঙ্গে Tesseract ভাষা ডেটা (Apache-2.0)। CBR কমিক পড়তে junrar লাইব্রেরি (UnRAR লাইসেন্স) ব্যবহার হয়।\n\n" +
                "ঐচ্ছিক অফলাইন বাংলা কণ্ঠ Meta MMS-TTS (CC BY-NC 4.0, অবাণিজ্যিক)। Azure কণ্ঠের জন্য আপনার নিজের Microsoft কী লাগে।\n\n" +
                "সোর্স কোড ও পূর্ণ বিবরণ GitHub-এ আছে।"
        ))
        button(t("Source and notices", "সোর্স ও বিবরণ")) {
            openLink("https://github.com/tariquzzaman3/Kontho-PDF-Reader/blob/main/THIRD_PARTY_NOTICES.md")
        }

        section(t("PRIVACY POLICY", "গোপনীয়তা নীতি"))
        paragraph(t(
            "Kontho uses the PDF, EPUB, Word, Excel, CSV, TXT and comic files you open, and the folder you choose through Android's picker. Book references, preferences, cover-page choices, reading positions, text scan text cache and downloaded text scan models are kept in app storage.\n\n" +
                "The app has no accounts, ads, analytics, or app-operated server that receives your files or recognized text scan text. On first text scan use it downloads public Tesseract language models from GitHub. When automatic update checks are on, it also requests public GitHub release information at most once a day, or when you check by hand in Settings → Updates. These requests never include your files or text scan text; GitHub may log ordinary connection details such as your IP address.\n\n" +
                "Read aloud uses the voice you choose. Phone voices may process speech on the device or through the voice provider; the optional offline Bangla voice runs on the device; Azure voices send the text being read to Microsoft with your own key. You can clear the text scan cache in text scan settings.",
            "কণ্ঠ আপনার খোলা PDF, EPUB, Word, Excel, CSV, TXT ও কমিক ফাইল এবং Android পিকারে বেছে নেওয়া ফোল্ডার ব্যবহার করে। বইয়ের তালিকা, সেটিংস, কভার পৃষ্ঠা, পড়ার অবস্থান, লেখা স্ক্যান লেখা ও ডাউনলোড করা লেখা স্ক্যান মডেল অ্যাপ-স্টোরেজে থাকে।\n\n" +
                "অ্যাপে অ্যাকাউন্ট, বিজ্ঞাপন, অ্যানালিটিক্স বা আপনার ফাইল/লেখা স্ক্যান লেখা গ্রহণকারী নিজস্ব সার্ভার নেই। প্রথম লেখা স্ক্যান ব্যবহারে GitHub থেকে Tesseract মডেল ডাউনলোড হয়। স্বয়ংক্রিয় আপডেট পরীক্ষা চালু থাকলে দিনে সর্বোচ্চ একবার, অথবা সেটিংস → আপডেট থেকে হাতে পরীক্ষা করলে, GitHub-এর প্রকাশিত রিলিজের তথ্য দেখা হয়। এতে আপনার ফাইল বা লেখা স্ক্যান লেখা পাঠানো হয় না; GitHub IP ঠিকানার মতো সংযোগ-তথ্য লগ করতে পারে।\n\n" +
                "Read aloud আপনার বেছে নেওয়া কণ্ঠ ব্যবহার করে। ফোনের কণ্ঠ ডিভাইসে বা কণ্ঠ সরবরাহকারীর মাধ্যমে প্রক্রিয়াকৃত হতে পারে; ঐচ্ছিক অফলাইন বাংলা কণ্ঠ ডিভাইসেই চলে; Azure কণ্ঠে পড়া লেখা আপনার নিজের কী দিয়ে Microsoft-এ যায়। লেখা স্ক্যান ক্যাশ লেখা স্ক্যান সেটিংস থেকে মুছতে পারেন।"
        ))
        paragraph(t("Storage access", "স্টোরেজ অ্যাক্সেস"), bold = true)
        paragraph(t(
            "Kontho does not ask for access to all your files unless you turn on the optional all-files access to list books automatically. It reads only the files you open and scans only the folders you choose. Your books stay where you keep them. Renaming a book changes only that file's name, never its type, and the Download button copies a book to your Downloads folder only when you tap it. Temporary copies of EPUB and comic files and the text scan text cache stay in app storage.",
            "বই নিজে থেকে তালিকায় আনতে আপনি ঐচ্ছিক সব-ফাইল অ্যাক্সেস চালু না করলে কণ্ঠ আপনার সব ফাইলে অ্যাক্সেস চায় না। শুধু আপনার খোলা ফাইল পড়ে এবং আপনার বেছে নেওয়া ফোল্ডারই স্ক্যান করে। বই আপনার রাখা জায়গাতেই থাকে। নাম পরিবর্তনে শুধু ফাইলের নাম বদলায়, ধরন নয়; আর ডাউনলোড বোতাম চাপলেই কেবল বইয়ের কপি আপনার ডাউনলোড ফোল্ডারে যায়। EPUB ও কমিকের অস্থায়ী কপি এবং লেখা স্ক্যান লেখার ক্যাশ অ্যাপ-স্টোরেজে থাকে।"
        ))
        paragraph(t("Contact: GitHub repository issues.", "যোগাযোগ: GitHub repository issues।"), muted = true)
        button(t("Open full policy online", "অনলাইনে সম্পূর্ণ নীতি খুলুন")) {
            openLink("https://github.com/tariquzzaman3/Kontho-PDF-Reader/blob/main/docs/privacy-policy.md")
        }
    }
}
