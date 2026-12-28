# Sesos

[English](#english) · [العربية](#العربية)

---

## English

Sesos is an Android app for downloading videos, audio and images from links or by search. The interface is available in Arabic and English.

### Main features
- **Download from links:** video (MP4 in several qualities), audio (MP3) or images, from supported sites, using yt-dlp.
- **Search:** find songs and videos (YouTube) and download them, or a whole playlist.
- **Preview** a video before downloading.
- **Share from any app:** share a link to Sesos and choose the quality from a popup.
- **Background downloads:** queue (3 at a time), pause, resume, retry and cancel, with notifications.
- **Library:** downloaded files, with open, share and delete.
- **Tools:** batch links from a `.txt` file, scheduled downloads, watch a channel or playlist for new videos, embed subtitles and metadata, remove sponsor segments.
- **Sign-in for sites that need it:** session cookies are stored encrypted on the device.
- **Engine updates:** update or roll back yt-dlp from Settings.
- **Themes:** follows the system, dark, true black, and wallpaper colors on Android 12+.

### Requirements
Android 8.0 (API 26) or newer.

### Build
Requires Android Studio, or JDK 17 with the Android SDK.

```bash
./gradlew assembleDebug
```

For a signed release build, set `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` (see `app/build.gradle.kts`).

### License
This project is licensed under the **GNU General Public License v3.0** (see [LICENSE](LICENSE)). It is based on a project published by its author under the same license. If you use, modify or distribute it, you must follow GPL-3.0: keep the license and copyright notices, release the source code of your changes under the same license, and credit the original author.

Third-party libraries (yt-dlp, FFmpeg, NewPipeExtractor, Media3, Coil, Room, Jetpack Compose and others) remain under their own licenses.

Use the app only for content you have the right to download.

---

## العربية

Sesos تطبيق أندرويد لتنزيل الفيديوهات والصوت والصور من الروابط أو بالبحث. الواجهة متوفرة بالعربية والإنجليزية.

### أهم الميزات
- **التنزيل من الروابط:** فيديو (MP4 بعدة جودات) أو صوت (MP3) أو صور، من المواقع المدعومة عبر yt-dlp.
- **البحث:** ابحث عن أغانٍ وفيديوهات (يوتيوب) ونزّلها، أو قائمة تشغيل كاملة.
- **معاينة** الفيديو قبل التنزيل.
- **المشاركة من أي تطبيق:** شارك رابطًا إلى التطبيق واختر الجودة من نافذة منبثقة.
- **التنزيل بالخلفية:** طابور (3 تنزيلات في نفس الوقت)، وإيقاف مؤقت واستئناف وإعادة محاولة وإلغاء، مع إشعارات.
- **المكتبة:** الملفات المنزّلة، مع فتح ومشاركة وحذف.
- **الأدوات:** إضافة روابط من ملف `txt`، وتنزيلات مجدولة، ومتابعة قناة أو قائمة تشغيل لمعرفة الفيديوهات الجديدة، وتضمين الترجمة والبيانات، وحذف مقاطع الرعاية.
- **تسجيل الدخول للمواقع التي تحتاجه:** كوكيز الجلسة تُحفظ مشفّرة على الجهاز.
- **تحديث المحرك:** تحديث yt-dlp أو الرجوع للنسخة السابقة من الإعدادات.
- **الثيمات:** حسب النظام، والداكن، والأسود الكامل، وألوان الخلفية في أندرويد 12 وما بعده.

### المتطلبات
أندرويد 8.0 (API 26) أو أحدث.

### البناء
يحتاج Android Studio، أو JDK 17 مع Android SDK.

```bash
./gradlew assembleDebug
```

لبناء نسخة إصدار موقّعة، عيّن المتغيرات `KEYSTORE_FILE` و`KEYSTORE_PASSWORD` و`KEY_ALIAS` و`KEY_PASSWORD` (راجع `app/build.gradle.kts`).

### الترخيص
المشروع مرخّص بموجب **GNU General Public License v3.0** (انظر [LICENSE](LICENSE)). وهو مبني على مشروع نشره مؤلفه بنفس الترخيص. عند الاستخدام أو التعديل أو التوزيع يجب الالتزام بترخيص GPL-3.0: الإبقاء على إشعارات الترخيص وحقوق النشر، ونشر الكود المصدري لأي تعديل بنفس الترخيص، ونسب العمل الأصلي لمؤلفه.

المكتبات الخارجية (yt-dlp وFFmpeg وNewPipeExtractor وMedia3 وCoil وRoom وJetpack Compose وغيرها) تبقى تحت تراخيصها الخاصة.

استخدم التطبيق للمحتوى الذي تملك حق تنزيله فقط.
