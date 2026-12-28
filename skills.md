# skills

## المهمة
إصلاح فشل بناء assembleRelease على GitHub Actions

## الجولة الأولى
- الفشل في checkReleaseAarMetadata بسبب geckoview:+ المنحل إلى 159 وهو يتطلب compileSdk 37
- مكتبات androidx الأحدث (core 1.19.1 و lifecycle 2.11.0) تتطلب AGP 9.1.0 والمشروع على 8.7.3

## الجولة الثانية
- المنصة platforms;android-37 غير متوفرة في صورة الـ runner، فلا يمكن استخدام compileSdk 37
- الحل: العودة إلى خط geckoview 147 بنطاق [147.0,148.0) مع compileSdk 36

## الجولة الثالثة
- نجح فحص checkReleaseAarMetadata وفشل دمج المانيفست: geckoview 147 يتطلب minSdk 26 والمشروع على 24
- الحل: رفع minSdk إلى 26 (يستثني أندرويد 7.0 و7.1)
- بديل غير مفضل: tools:overrideLibrary وقد يسبب انهيارًا على الأجهزة القديمة

## الوضع الحالي
- minSdk = 26
- compileSdk = 36 مع android.suppressUnsupportedCompileSdk=36
- geckoview بنطاق [147.0,148.0) وبعد أول بناء ناجح يُثبَّت على الإصدار المحلول
- فرض androidx.lifecycle على 2.8.7 وandroidx.core (core وcore-ktx) على 1.15.0
- الـ workflow يثبّت platforms;android-36

## إن فشل البناء مجددًا
- خطأ لا يجد geckoview ضمن النطاق: نغيّر النطاق إلى خط آخر (مثلًا [145.0,146.0))
- خطأ يطلب compileSdk 37 من Gecko: نخفض خط Gecko
- خطأ كوتلن في GeckoBrowserActivity.kt: نراجع واجهات GeckoSession وGeckoRuntime

## مهمة: خطأ NoneType lower أثناء التحميل
- التحليل ينجح (1280p و640p) والتحميل يفشل بالخطأ: 'NoneType' object has no attribute 'lower'
- السبب غير مؤكد دون traceback، والأرجح مسار دمج الصيغ داخل yt-dlp
- تم: لانستغرام تفضيل صيغة مفردة b[height<=H] قبل مسار الدمج (Engine.kt)
- تم: إضافة -v (الخيار --print-traces غير مدعوم في هذا الإصدار) وعرض آخر 600 حرف من رسالة الخطأ في بطاقة التنزيل (DownloadService.kt)
- التالي: إن استمر الخطأ نقرأ الـ traceback الظاهر في البطاقة ونحدد السطر الفعلي
- ملاحظة: زر تحديث المحرك قد لا يتوافق مع بايثون المضمّن في المكتبة 0.18.1، لذا نجرّبه بعد قراءة الـ traceback

## مهمة: إعادة تصميم الواجهة بثيم FreeLLMChat
- المرجع: FreeLLMChat-v2_9-16-1.zip (ui/Theme.kt): لون أساسي 2F7BFF، خلفية سوداء نقية بالوضع الداكن وبيضاء بالفاتح، أسطح 101010 و161616 داكنًا وF4F4F4 فاتحًا
- الخطوط: FontFamily.Serif للعناوين وخط النظام للنص، الزوايا 12/16/24/28
- ui/Theme.kt جديد: SesosTheme (يتبع ثيم النظام) مع Motion وSpacing وCorners وbounceClick
- ui/SesosScreen.kt أعيد تصميمه: عنوان Serif، شريط رابط بشكل حبة مع زر تحليل دائري، بطاقات مدورة بحدود رفيعة، أزرار الجودة كحبات، حالة الحسابات بنقطة ملونة، شريط تقدم مدور
- res/values و values-night: window_bg وthemes، ونصوص الشاشة الرئيسية انتقلت إلى strings.xml بالعربية والإنجليزية بدون نصوص عربية داخل الأكواد
- LoginActivity وGeckoBrowserActivity تستخدمان SesosTheme الآن، ونصوصهما العربية ما زالت داخل الكود
- أضيفت مكتبة material-icons-core فقط (أيقونات Refresh وSearch وCheck)
- لم يُجرَّب البناء محليًا، والتحقق بمراجعة ساكنة

## مهمة: إعادة تصميم شاشة المتصفح ونافذة المشاركة المنبثقة
- GeckoBrowserActivity: شريط علوي جديد (زر إغلاق دائري، اسم الموقع بخط Serif مع نقطة الحالة، زر تم بشكل حبة) وشريط أدوات حبة (رجوع، تحديث، كمبيوتر/جوال، WebView) مع احترام هوامش النظام عبر enableEdgeToEdge وsafeDrawing
- زر تنزيل هذا الفيديو صار حبة زرقاء تظهر بحركة من الأسفل وتفتح النافذة المنبثقة بدل الانتقال إلى التطبيق الأساسي، والمتصفح يبقى مفتوحًا
- ShareDownloadActivity جديدة بثيم شفاف وtaskAffinity فارغ وexcludeFromRecents، وفلتر ACTION_SEND انتقل إليها من MainActivity
- ui/SharePopup.kt: ورقة سفلية فوق التطبيق المصدر تحلل الرابط وتعرض الجودات وMP3 والصورة ثم تتحول إلى شريط تقدم مع إلغاء وفتح، والتحميل يكمل بالخلفية في DownloadService عند إغلاقها
- MainViewModel.popupStartedAt لربط عنصر التحميل بالنافذة عبر بادئة المعرف الزمنية
- Theme.kt: أضيف CircleButton
- نصوص جديدة في strings.xml بالعربية والإنجليزية
- لم يُجرَّب البناء، فأي خطأ ترجمة يُرسل لوجه للإصلاح

## إصلاح: خطأ ترجمة في GeckoBrowserActivity
- AnimatedVisibility داخل Box ضمن Column يلتقط نسخة ColumnScope الضمنية ويفشل
- الحل: استدعاء androidx.compose.animation.AnimatedVisibility باسمه الكامل
- البناء وصل إلى compileReleaseKotlin وهذا الخطأ الوحيد الذي ظهر

## مهمة: بحث يوتيوب، شريط تنقل عائم، أيقونة جديدة
- الأيقونة: adaptive icon من الصورة المرفقة. الخلفية بيضاء والمقدمة حرف S وزر التنزيل مستخرجان بقناة ألفا من الصورة (mipmap-*/ic_launcher_foreground.png) مع طبقة monochrome لأندرويد 13. تُحذف drawable/ic_launcher.xml القديمة والمانيفست يشير إلى mipmap
- بحث يوتيوب عبر yt-dlp نفسه: Yt.kt. الأغاني بـ ytsearch30 والقوائم بصفحة results مع sp=EgIQAw%253D%253D وكلاهما بـ --flat-playlist --dump-single-json. الصور المصغرة للأغاني تُبنى من i.ytimg.com. إن لم تظهر القوائم أو صورها فالسبب غالبًا تغيّر شكل نتائج يوتيوب وتُعالج بتحديث المحرك
- الشريط الواحد في الرئيسية يقبل رابطًا فيُحلَّل أو نصًا فيُبحث به. شاشة الرئيسية بثلاث حالات HomeMode: IDLE (تصفح بفئات وعمليات بحث أخيرة) وLINK (خيارات الجودة) وSEARCH (تبويب أغاني وقوائم)
- زر التنزيل الدائري بجانب كل أغنية ينزّل MP3 مباشرة ويتحول إلى حلقة تقدم ثم علامة صح. النقر على الصف يفتح خيارات الفيديو والجودات. فتح قائمة يعرض مقاطعها مع زر تحميل القائمة كلها MP3
- Engine.download للقوائم: إن فشل عنصر وبقيت ملفات ناجحة تُحفظ ولا يُعتبر الكل فاشلًا إلا عند الإلغاء. للصوت أُضيف --embed-metadata
- ui/AppShell.kt: شريط عائم بحبة (الرئيسية، المحلي، الإعدادات) مع نقطة على المحلي أثناء التنزيل، يختفي عند ظهور الكيبورد. MainActivity صار enableEdgeToEdge
- المحلي (LibraryScreen): التنزيلات الجارية ثم ملفات MediaStore تحت مجلد Sesos مع فلاتر وفتح ومشاركة وحذف بتأكيد. على أندرويد 9 وأقل طُلبت أذونات القراءة والكتابة عند التشغيل
- الإعدادات (SettingsScreen): الحسابات انتقلت إليها من الرئيسية، مع المحرك وتحديثه ومكان الحفظ وحول
- SesosScreen.kt حُذف وتوزعت محتوياته على Components.kt وHomeScreen.kt وSettingsScreen.kt
- إن فشل البناء: أرسل لوج compileReleaseKotlin، معظم الكود جديد ولم يُترجم فعليًا

## إصلاح: تعارض SesosScreen.kt القديم
- فشل البناء بـ Conflicting overloads لـ InfoCard وContext.open لأن نسخ الحزمة فوق المستودع لا يحذف SesosScreen.kt القديم
- الحل: الملف موجود الآن ويحتوي سطر package فقط حتى يستبدل القديم عند النسخ. يمكن حذفه يدويًا لاحقًا
- درس: عند حذف ملف من المشروع اترك بدله ملفًا فارغًا في الحزمة، أو احذفه يدويًا من المستودع

## مهمة: فشل التحميل + واجهة سلسة + splash متحركة
- سبب النص الفارغ بالرئيسية: Text خارج Surface يأخذ لون Black الافتراضي فيختفي على الخلفية السوداء. الحل: SesosTheme يوفّر LocalContentColor = onBackground
- فشل التحميل: الـ traceback ينتهي غالبًا بـ HTTP 403 من يوتيوب (عميلا android_vr وandroid_sdkless محجوبان). الحل في Engine.kt:
  - إزالة -v (كان يملأ رسالة الخطأ بالـ traceback)
  - تجربة عملاء يوتيوب بالتسلسل: default بدون android_vr، ثم tv/web_safari/mweb، ثم ios/web_safari
  - عند 403 أو sign in أو nsig: تحديث yt-dlp (قناة NIGHTLY) مرة واحدة ثم إعادة المحاولة
  - تحديث صامت بالخلفية عند التشغيل كل 12 ساعة (Engine.autoUpdate)
  - Engine.friendly يختصر الخطأ إلى سطر واحد، وبطاقة الخطأ فيها زر إعادة المحاولة
- الخيوط: DownloadService حتى 3 تنزيلات معًا (Semaphore) وإلغاء الـ scope عند الإغلاق، البحث بمجمّع خاص limitedParallelism(3) مع كاش 10 دقائق (Yt.kt)، تحديثات التقدم كل 1% فقط
- الأنيميشن: AnimatedContent للتبديل بين التبويبات، شريط التنقل ينزلق، animateItem بمفاتيح ثابتة بكل القوائم، staggerIn لبطاقات التصنيفات، شريط تقدم ناعم، كاش لصور المكتبة
- Splash: core-splashscreen + SplashOverlay.kt (نفس الأيقونة والخلفية، حرف S يتنفس، شارة التحميل ترتفع وترتد، موجة دائرية، ثم تكبير واختفاء). الطبقتان splash_s.png وsplash_badge.png مقتطعتان من أيقونة التطبيق
- لم يُجرَّب البناء. إن ظهر خطأ ترجمة نصلحه: أرجح موضع هو YoutubeDL.UpdateChannel.NIGHTLY (يمكن استبداله بـ STABLE)

## مهمة: مفتاح ريليس 40 سنة + أيقونة جديدة + معاينة الفيديو
- المفتاح: sesos-release.jks (PKCS12, RSA 4096, alias sesos, صلاحية 14600 يوم حتى 2066) خارج المشروع؛ يُرفع كأسرار GitHub: KEYSTORE_BASE64 وKEYSTORE_PASSWORD وKEY_ALIAS وKEY_PASSWORD
- الأيقونة: خلفية زرقاء متدرجة (drawable/ic_launcher_bg) + حرف S أبيض أكبر + شارة تحميل بيضاء بسهم أزرق. الطبقات splash_s وsplash_badge أعيد رسمها، وخلفية الـ splash color/splash_bg بنفس الأزرق
- المعاينة: زر تشغيل فوق صورة كل نتيجة أغاني → VideoPreviewDialog (media3 ExoPlayer). Engine.streamUrl يجلب رابط mp4/HLS حتى 480p عبر yt-dlp بنفس عملاء يوتيوب، وعند فشل التشغيل ينتقل للعميل التالي. من النافذة: تنزيل فيديو أو MP3
- لم يُجرَّب البناء

## إصلاح: فشل packageRelease (Password is not ASCII)
- الترجمة نجحت؛ الفشل بالتوقيع لأن سر KEY_PASSWORD في GitHub فيه سطر جديد/رموز غير مرئية
- build.gradle.kts يستخدم cleanSecret لتنظيف KEYSTORE_PASSWORD وKEY_ALIAS وKEY_PASSWORD (ASCII المطبوع فقط)

## مهمة: تقليل حجم التطبيق
- build.gradle.kts: splits.abi صار يضم arm64-v8a فقط (إزالة armeabi-v7a) لأن كل ABI يحمل نسخة كاملة من Gecko وPython وffmpeg
- الأجهزة 32-بت لم تعد مدعومة. للرجوع: أعد armeabi-v7a إلى include
- لم تُنفَّذ: R8 وshrinkResources (خطر على مكتبات yt-dlp وjackson بدون اختبار)، وإزالة ffmpeg (الدمج وMP3 يعتمدان عليه في Engine.kt)، وتحميل Gecko عند الطلب (يحتاج إعادة تصميم)
- لم يُجرَّب البناء

## مهمة: أداء وواجهة + workflow منفصل لـ armv7
- build.gradle.kts: قائمة الـ ABI تأتي من -Pabis (الافتراضي arm64-v8a)
- .github/workflows/build.yml يبني arm64 فقط، وbuild-armv7.yml يبني armeabi-v7a وحده ويرفع Sesos-apk-armv7
- ETA: حقل eta في DownloadItem، Engine.download يأخذ onEta قبل onProgress، DownloadRow يعرض النسبة مع الوقت المتبقي (النص eta_left)
- SearchSkeleton.kt: صفوف هيكلية نابضة بدل شريط التحميل في نتائج الأغاني والقوائم
- Baseline Profile: dependency profileinstaller وملف baseline-prof.txt بقواعد wildcard لحزمة com.sesos.app
- لم تُنفَّذ: تأخير FFmpeg.init (خطر تشغيل أمر قبل التهيئة)، وخيار تقليل الأنيميشن (Compose يحترم إعداد النظام أصلًا)، وحجم الصور (AsyncImage بحجم ثابت أصلًا)، وRTL (لا أيقونات اتجاهية مستعملة)
- لم يُجرَّب البناء

## مهمة: تسريع معاينة الفيديو وبدء التحميل
- Engine: تذكّر آخر عميل يوتيوب نجح (yt_client_ok في sesos_prefs) وتجربته أولًا في analyze وdownload وstreamUrl بدل البدء دائمًا بالعميل الأول الفاشل
- streamUrl: كاش للرابط 20 دقيقة، ومهلة اتصال 10 ثوان، ويحفظ JSON المعلومات كاملًا (saveInfoJson) فيبدأ التحميل بعد المعاينة بدون استخراج ثانٍ عبر --load-info-json
- VideoPreviewDialog: صورة مصغّرة معتمة فوق المشغّل أثناء التحميل، وDefaultLoadControl ببدء تشغيل بعد 0.8 ثانية من البيانات
- التحميل المباشر من القائمة بدون معاينة أو خيارات ما زال يحتاج استخراجًا كاملًا (بطء yt-dlp نفسه)
- لم يُجرَّب البناء

## إصلاح: خطأ readNBytes على armv7 + بطء جلب معلومات الفيديو
- الخطأ: NoSuchMethodError في readNBytes(int) لأن InputStream.readNBytes من Java 11 وغير موجودة بأندرويد أقدم من 13. وكان يخفي سبب فشل yt-dlp الحقيقي لأنه Error وليس Exception
- الحل: readCapped يدوية في Engine.kt، وfallbackImage لا تخفي خطأ yt-dlp الأصلي بعد الآن
- التسريع: Engine.quickInfo (oEmbed، أقل من ثانية) تعرض العنوان والصورة والجودات المعتادة فورًا، وتحليل yt-dlp الكامل يعمل بالتوازي ويحدّث النتيجة (MainViewModel.analyze)
- تحليل يوتيوب يجرّب عملاء متعددين بدل عميل واحد، ولكل محاولة مهلة (45/30 ثانية) تقتل العملية بدل الانتظار بلا نهاية (Engine.runYtdl)
- التحديث الصامت للمحرك لا يبدأ أثناء تحليل أو معاينة (busy)، وانتظار التحديث صار 20 ثانية بدل 60
- البحث (Yt.kt) صار بمهلة اتصال 10 ثوان
- لم يُجرَّب البناء

## مهمة: تصميم بأسلوب Snaptube + دعم العربية + تغيير اللغة من الإعدادات
- LocaleHelper.kt: لغة التطبيق (system / ar / en) محفوظة في sesos_prefs تحت المفتاح lang، وتُطبَّق بلف الـ Context في attachBaseContext لكل Activity وApplication وDownloadService. MainViewModel.str يستخدم LocaleHelper.wrap كي تتبع الرسائل اللغة فورًا
- values = العربية (الافتراضي) وvalues-en = الإنجليزية. اتجاه الواجهة RTL تلقائيًا مع العربية (supportsRtl)
- الإعدادات: بطاقة اللغة أولًا (لغة الجهاز / العربية / English) وتستدعي activity.recreate()
- الرئيسية: صف «مواقع سريعة» (يوتيوب وفيسبوك وإنستغرام) يفتح GeckoBrowserActivity بالرابط عبر extra اسمه url؛ نتائج البحث بطاقات فيديو 16:9 (VideoThumb) مع زر تشغيل وشارة المدة وشريحة MP3 وزر تنزيل أزرق يفتح الخيارات
- خيارات التنزيل: FormatList / FormatRow في Components.kt (صفوف MP4 بالجودات وMP3 والصورة) تُستخدم في InfoCard وSharePopup، ومؤشر «جارٍ تحديث الجودات» أثناء التحليل الكامل (MainViewModel.refining)
- شريط التنقل صار مسطحًا بعرض الشاشة (أيقونة + نص) بدل الحبة العائمة، والخطوط الافتراضية بدل Serif
- النصوص العربية داخل LoginActivity لم تُنقل للموارد بعد، لذلك لا تتبدل مع اللغة الإنجليزية
- لم يُجرَّب البناء

## مهمة: مشغل مدمج بصفحة الأغنية + تنزيل فيسبوك + تسريع تحليل الرابط
- المشغل: VideoPreviewDialog حُذف (الملف صار فيه سطر package فقط) وحل محله ui/InlinePlayer.kt داخل InfoCard. الضغط على صورة الأغنية أو صفها يفتح صفحة الأغنية (openOptions) والمشغل يعمل فيها مباشرة مع خيارات الجودة وMP3 تحتها
- تحليل واحد فقط لكل رابط: Engine.analyze يعيد MediaInfo فيه stream (StreamSource) يُستخرج من نفس JSON، فلا يوجد استخراج ثانٍ للمعاينة. Engine.streamUrl وstreamAttempts حُذفا
- الجودة التلقائية: Engine.targetHeight يحسب الارتفاع من أبعاد الشاشة وسرعة الشبكة (linkDownstreamBandwidthKbps). Engine.pickStream يختار mp4 مدموج بذلك الارتفاع، وإلا HLS متكيف، وإلا فيديو+صوت منفصلين بـ MergingMediaSource. ExoPlayer يقيّد الجودة بحجم الشاشة وtargetHeight
- أخطاء التشغيل: MainViewModel.onPlayerError يبطل الكاش ويدوّر عميل يوتيوب ويعيد التحليل حتى مرتين، ثم يظهر زر إعادة المحاولة (playerFailed وplayerGen)
- فيسبوك: السبب الأرجح لرسالة No video found هو إرسال user agent الجوال الخاص بجلسة تسجيل الدخول فتتغير صفحة فيسبوك عما يحلله yt-dlp. الآن تُجرَّب أوضاع: كوكيز بدون UA، ثم كوكيز مع UA، ثم بدون كوكيز، وعلى روابط مطبّعة (fbNormalize تحوّل m. وmbasic. إلى www وتحذف معاملات التتبع) ثم روابط watch/reel بالمعرّف. الوضع الناجح يُحفظ في fb_mode_ok. إن فشل كل شيء يقرأ fbScrape رابط الفيديو المباشر من صفحة فيسبوك بالكوكيز (browser_native_hd_url وغيره) وينزّله yt-dlp عبر MediaInfo.directUrl (EX_DIRECT في DownloadService)
- تسريع التحليل: بلا --sleep-requests ولا Throttle أثناء التحليل، مهلة 30 ثانية للمحاولة الأولى و22 للبقية وسقف إجمالي 50 ثانية، socket-timeout 8، تخطي skip=dash في يوتيوب، قراءة ملف المعلومات المحفوظ (15 دقيقة) فورًا، وللمواقع غير يوتيوب بطاقة سريعة من وسوم og تظهر بالتوازي (Engine.quickPage) دون انتظار yt-dlp
- أضيف إذن ACCESS_NETWORK_STATE
- لم يُجرَّب البناء. أرجح مواضع خطأ ترجمة: setViewportSizeToPhysicalDisplaySize في media3 1.4.1، وLocalLifecycleOwner من lifecycle.compose، ومقارنات compareBy في Engine.pickStream
- إن بقي خطأ فيسبوك أرسل رسالة الخطأ الجديدة من النافذة، وجرّب فتح الرابط الأصلي لمعرفة هل الفيديو خاص أو يتطلب عضوية

## مهمة: إصلاح تعليق التحميل الثاني من فيسبوك واستقرار التنزيلات

### الأسباب الجذرية (من قراءة الكود)
- عنصر التحميل لا يُسجَّل إلا داخل DownloadService.onStartCommand، وSharePopup يبحث عنه بمقارنة الطابع الزمني. أي فشل في بدء الخدمة (ForegroundServiceStartNotAllowedException كان يُبتلع بصمت) يترك الواجهة على "جارٍ بدء التحميل" للأبد
- سباق إيقاف: آخر مهمة تنتهي فتستدعي stopSelf() دون معرّف، فتُقتل الخدمة وفيها المهمة الجديدة، وonDestroy يلغي النطاق فيبقى العنصر الثاني بلا تقدم
- DownloadCenter.update كانت قراءة ثم كتابة غير ذرية: مهمتان متوازيتان تكتب إحداهما فوق الأخرى فتضيع حالة DONE أو ERROR
- مهمة ملغاة بسبب إغلاق الخدمة كانت تُعتبر فشلًا ويُحذف ملفها المؤقت
- SesosApp كان يحذف cacheDir/dl كله عند كل تشغيل فلا استئناف ممكن
- حالة MainViewModel (popupStartedAt) لا تُصفَّر عند اختيار فيديو جديد من المتصفح

### ما تم
- Models: ErrorType وحقول جديدة في DownloadItem (started, attempt, hidden, removing, resumable ...)
- DownloadCenter: تحديثات ذرية، تسجيل فوري مع منع التكرار، مهلة بدء 10 ثوانٍ، إخفاء المكتمل بعد 5 ثوانٍ مع بقاء السجل، إلغاء ثم تلاشي 600ms ثم إزالة وتراجع لمدة 3 ثوانٍ، استرجاع المقاطعة بعد إعادة التشغيل
- DownloadService: register قبل startForegroundService، التقاط الاستثناءات وبدائل بدء الخدمة، stopSelfResult بدل stopSelf، منع تكرار المهمة، حلقة إعادة محاولة بتأخير أسي مع jitter، تنظيف الملف المؤقت فقط عند الانتهاء أو الإلغاء النهائي، التحقق من اكتمال الملف قبل DONE
- DownloadErrors.kt: ErrorClassifier (شبكة، 403، مصادقة، رابط منتهٍ، صيغة غير مدعومة، تخزين) وRetryPolicy وExpiringUrl وIntegrity
- ExtractionCache.kt: كاش بحسب الرابط 5 دقائق ودمج الطلبات المتزامنة، ويستعمله Engine.analyze
- RangeProbe.kt: فحص دعم Range للروابط المباشرة، وEngine يضيف --continue
- data/DownloadDb.kt (Room) وdata/DownloadPrefs.kt (DataStore): حفظ الحالات وعدّاد الاسترجاع وتوقيت التنظيف
- TempCleaner.kt: تنظيف آمن لـ cacheDir/dl يحترم التنزيلات الحية والقابلة للاستئناف
- MainViewModel: resetForNewVideo وcurrentDownloadId، وSharePopup يتتبع العنصر بالمعرّف مع زر Retry
- إضافة المتصفح: webNavigation وأحداث التاريخ وفاصل 400ms لاكتشاف تغيّر الرابط دون إعادة تحميل
- واجهة: إزالة زر إخفاء من الملغى والفاشل، وتلاشي 600ms، وSnackbar تراجع 3 ثوانٍ في AppShell
- اللوغ بوسم SesosDL
- اختبارات JVM في app/src/test (ErrorClassifier وRetryPolicy وExpiringUrl وExtractionCache وIntegrity وTempCleaner.decide)
- build.gradle: KSP 2.0.21-1.0.28 وRoom 2.6.1 وDataStore 1.1.1

### لم يُجرَّب
- لا مترجم ولا SDK ولا شبكة في بيئة العمل: لم يُبنَ المشروع ولم تُشغَّل الاختبارات، والتحقق كان بمراجعة ساكنة وفحص توازن الأقواس
- إن فشل البناء: أرسل لوج compileReleaseKotlin أو kspReleaseKotlin، وأرجح مصادر الخطأ توافق إصدار KSP مع كوتلن 2.0.21 وتواقيع Room

### قائمة اختبار يدوي
- تنزيلان متتاليان من فيسبوك بالمتصفح الداخلي: الثاني يظهر فيه تقدم خلال ثوانٍ
- تنزيل ثانٍ فور انتهاء الأول بثوانٍ (سباق الإيقاف)
- فتح التطبيق وبدء تنزيل وهو في الخلفية على أندرويد 12 وأعلى (يجب ظهور خطأ واضح مع Retry لا تعليق)
- إلغاء: تلاشي 600ms ثم Snackbar تراجع 3 ثوانٍ، والتراجع يستأنف من الملف الجزئي
- فصل الشبكة أثناء التنزيل: محاولات بتأخير متزايد ثم خطأ شبكة مع Retry
- إغلاق التطبيق بالقوة أثناء التنزيل ثم فتحه: يُستأنف تلقائيًا (حتى 3 مرات)
- فحص cacheDir/dl بعد كل حالة: لا يُحذف مجلد تنزيل نشط أو قابل للاستئناف
- Logcat: tag:SesosDL

## مهمة: تحسين المعاينة ومحرك التنزيل (إكمال)
- كان الجزء الخلفي موجودًا (PreviewPolicy وNetworkMonitor وStorageGuard وDownloadScheduler وطابور Room وYtDlpUpdater) لكن الواجهة لم تُربط به، وMainViewModel.updateEngine كان يقارن Result بنص فيفشل
- InlinePlayer: أضيفت مكتبة media3-exoplayer-dash:1.4.1 ودعم MPD، وDefaultBandwidthMeter مشترك مع ExoPlayer وEngine.targetHeight()، ومراقب QualityGovernor كل ثانية: HLS/DASH تتكيف تحت سقف جديد، والملف العادي يُبدَّل من info.previews بنفس الثانية بدون تحليل جديد
- FormatList: اسم الدقة من Resolution.label بالأبعاد الفعلية، والحجم بجانبها: رقم عادي = مُبلَّغ من الموقع، ≈ = تقديري، وإن لم يوجد يُكتب غير معروف (لا تخمين). الحجم يمرّ إلى الطابور وفحص التخزين
- تحذير بيانات الجوال (MobileDataDialog): حجم معروف ≥100MB أو دفعة من 3 عناصر، مع تنزيل الآن أو انتظار Wi-Fi. لا يظهر إن كان تنزيل Wi-Fi فقط مفعّلًا
- DownloadRow: زر إيقاف مؤقت (إن كان الخادم يقبل الاستئناف) واستئناف، والنصوص انتقلت إلى strings
- قوائم التشغيل من رابط: UrlUtils.isPlaylistUrl وYt.playlistFromUrl (flat) وHomeMode.PLAYLIST وui/PlaylistPicker.kt: صور وعناوين ومدد وخانات اختيار، تحديد الكل وإلغاؤه وتنزيل المحدد (MP3 أو فيديو حتى 720p أو 360p مع توفير البيانات). كل عنصر يدخل الطابور وحده فيحترم حد التزامن ويتخطى المكرر
- الإعدادات: توفير البيانات وWi-Fi فقط والتزامن 1 إلى 4 (الافتراضي 2) وإصدار yt-dlp والنسخة السابقة والتحديث والرجوع والتحديث التلقائي (ui/SettingsCards.kt)
- إصلاح: بحث Yt وقوائمه كانت خارج Engine.tracked فكان يمكن للمحدّث استبدال الملفات أثناءها
- اختبارات جديدة: PreviewPolicyTest وResolutionAndSizeTest وStorageAndNetworkPolicyTest وYtDlpUpdaterTest وPlaylistUrlTest
- لم يُجرَّب البناء ولا الاختبارات (لا يتوفر Gradle ولا كوتلن هنا)، والتحقق بمراجعة ساكنة. إن فشل compileReleaseKotlin أرسل اللوج

## مهمة: تحسينات الأمان والإشعارات وإدارة الملفات (جزئية)
- تم: LogRedactor.kt (تنظيف الكوكيز والتوكنز والمسارات من أي نص)، DLog.kt (تنظيف + منع d/i في الإصدارات غير القابلة للتصحيح + سجل داخلي للتقرير)، SecureBox.kt (تشفير AES-256-GCM بمفتاح Android Keystore) وربط DLog.init في SesosApp
- لم يُربط بعد: SecureBox غير مستخدم في CookieStore، والكوكيز ما زالت نصًا صريحًا
- المتبقي: الإشعارات، قائمة الانتظار، المشاركة/الحذف، الحافظة، تقرير الخطأ، تشفير الكوكيز والترحيل، R8، تعديل workflow
- لم يُجرَّب البناء (لا يوجد Android SDK ولا مترجم Kotlin في بيئة العمل)

## Task: encrypted sessions, notifications, file management (completion)
- CookieStore: <site>.enc through SecureBox, legacy .txt migration, temporary cacheDir/ck copy for yt-dlp, shredded when idle
- DownloadNotifier + NotificationActionReceiver, contextual POST_NOTIFICATIONS, FileAccess + FileProvider
- Library delete approval flow, media details, queue UI (pauseAll/resumeAll/dismiss), ClipboardSuggester, ErrorReport
- Release uses R8 by default (-Pminify=false to disable); CI runs tests, compares lib/ entries, uploads mapping.txt
- DONE rows are no longer auto-hidden after 5 s; the queue shows them for 30 minutes
- resourceConfigurations used instead of localeFilters (AGP 8.7.3)
- Not built or tested locally (no Android SDK / Kotlin compiler)

## إصلاح: ترميز غير مدعوم في المعرض على armv7 + فشل التحويل/الحفظ
- السبب: اختيار الصيغة كان `bv*[ext=mp4]+ba[ext=m4a]/bv*+ba` فيلتقط AV1/VP9 (ext=mp4 لا يعني H.264) أو صوت Opus داخل mp4، والأجهزة 32-بت غالبًا بلا فك لها
- CodecPolicy.kt (جديد): isLegacyDevice، deviceDecodes عبر MediaCodecList، acceptsVideo، videoSelector (نقي وقابل للاختبار)، forceCompat لكل تنزيل
- وضع «توافق عالٍ» (AppSettings.compatMode، مفعّل افتراضيًا على 32-بت): -f يطلب avc1 + mp4a فقط مع -S vcodec:h264,res,acodec:m4a، وتُخفى الجودات غير المتوافقة من القائمة والمعاينة (يُتراجع للقائمة الكاملة إن لم يبق شيء)
- غير 32-بت: يُتجنب AV1 فقط إن لم يكن للجهاز فاك له
- Transcoder (في CodecPolicy.kt): بعد التنزيل يفحص الملف بـ MediaExtractor؛ صوت Opus/Vorbis في mp4 يُحوَّل إلى AAC مع نسخ الفيديو (سريع)، وفيديو بلا فاك يُحوَّل إلى H.264 (libx264 ثم mpeg4 احتياطًا، حد 720p) عبر ffmpeg المرفق. فشل التحويل يُبقي الملف الأصلي ويحفظه. التقدم يظهر بشريط التنزيل
- أنواع أخطاء جديدة CODEC_UNSUPPORTED وCONVERT_FAILED برسائل واضحة، وتُعاد المحاولة مرة واحدة تلقائيًا بوضع التوافق من الصفر
- إعدادان جديدان في بطاقة التنزيلات: توافق عالٍ، وتحويل تلقائي عند الحاجة
- MediaSaver: يحذف صف MediaStore المعلّق إذا فشل النسخ، ويتحقق من openOutputStream، ومايم mp4/webm صريح
- versionCode لكل ABI (armeabi-v7a=11، arm64-v8a=12) عبر androidComponents
- اختبارات: CodecPolicyTest
- لم يُنفَّذ: نسخة armv7 بدون Gecko (تحتاج product flavors وتقسيم المتصفح)
- لم يُجرَّب البناء، ومسار ffmpeg (libffmpeg.so) وتوفر libx264 في مكتبة youtubedl-android لم يُتحقق منهما على جهاز

## مهمة: تجديد الواجهة والهوية البصرية وإمكانية الوصول والأداء على الأجهزة الضعيفة
- الهوية: ui/Palette.kt (جديد) يحوي ألوان 3 أنماط كأعداد صحيحة (فاتح، أسود حقيقي، رمادي داكن #121212 بسلّم أسطح من 5 درجات) مع Contrast (حساب WCAG) وقائمة فحوص؛ Theme.kt أُعيد كتابته: خيار «الألوان» (سيسوس/الجهاز، يظهر من API 31 فقط) وأسلوب الداكن (AppSettings.colorMode/darkStyle كـ StateFlow محفوظة)، وإصلاح outline الفاتح (كان 1.4:1 فصار 4.5:1)، وتغيير اللون الثانوي الرتقالي إلى #B23A0A (فاتح) و#F0B070 (داكن) ودوره الآن «التحويل/التنبيه غير الخطأ»، والثالث للنجاح، والخطأ للإخفاقات فقط. جميع أزواج النص/الخلفية ≥ 4.5:1 (والحدود 3:1) بفحص آلي في ThemeContrastTest
- الخط: الاسم المضلل Serif أُزيل؛ loadAppFontFamily يبحث بالاسم عن res/font/sesos_sans_regular|medium|bold (.ttf/.otf) ويرجع إلى FontFamily.Default إن غابت؛ res/raw/keep.xml يحمي الملفات من المقلّص. TextStyle.content() لاتجاه النص حسب المحتوى في العناوين وأسماء القنوات
- إمكانية الوصول: كل الأيقونات داخل عناصر قابلة للنقر لها contentDescription مترجم؛ أهداف لمس ≥ 48dp (MinTouch وCircleButton وheightIn(min) بدل الارتفاعات الثابتة لتتحمل خط 130–200%)؛ دلالات: progressBarRangeInfo وstateDescription للمراحل، liveRegion للحالات والأخطاء، error() لبطاقة الخطأ، selectable/toggleable لصفوف الإعدادات والمرشحات والقوائم، heading() للعناوين، clearAndSetSemantics للهياكل العظمية والسبلاتش
- الحركة: MotionPolicy(reduce, lite) في Theme.kt: reduce من ANIMATOR_DURATION_SCALE==0 (مراقب حي) يجعل كل الحركات فورية (bounceClick وتبديل التبويبات والسبلاتش والشريط والنوافذ)؛ lite = وضع الأداء يقصّ المدد ويوقف التدرج والتكبير والنبض
- الرئيسية: حقل رابط كبير بلصق/مسح، شريحة الحافظة قابلة للإغلاق بحركة، مواقع سريعة بأيقونات (تعديل: إخفاء وترتيب محفوظان عبر QuickSiteLayout)، هياكل عظمية أثناء التحليل (InfoCardSkeleton) وفي البحث وقوائم التشغيل، حالة فارغة برسم متجهي، بطاقة خطأ مع إعادة المحاولة ونسخ التقرير
- بطاقة النتيجة: شارة «أعلى جودة» وحجمها التقريبي وترميزها ومدتها، ومساحة 16:9 ثابتة للمعاينة/المشغل مع Crossfade (mediaEnter) بدل Shared Element
- نافذة الخيارات/المشاركة: SegmentedButton للنوع (MP4/MP3/صورة) ثم قائمة الجودات؛ شارة «موصى بها» من RecommendedPicker (Engine.targetHeight مع تفضيل ما لا يحتاج تحويلًا)، شارة الترميز، وتحذير «قد يحتاج تحويلًا ≈ N د» (قاعدة تقريبية في ConvertEstimate وليست قياسًا). في وضع التوافق العالي ما زالت الجودات غير المتوافقة مخفية لكن تظهر ملاحظة من سطر واحد (MediaInfo.compatHidden)
- التنزيلات: DownloadItem.phase (تنزيل/تحويل، في الذاكرة فقط لتجنب ترحيل Room) تضبطه Transcoder عبر onStart؛ للتحويل أيقونة ولون وشريط أسمك وملاحظة؛ الإشعار يعكسه؛ بطاقة خطأ بحاوية ملونة وجملة قصيرة (errorSummary) وتفاصيل صغيرة وزرّا إعادة المحاولة ونسخ التقرير
- المكتبة: تجميع بالتاريخ (اليوم/أمس/أقدم) برؤوس لاصقة، بحث يتجاهل التشكيل وأشكال الألف، فرز (التاريخ/الاسم/الحجم)، تبديل قائمة/شبكة (الشبكة صفوف داخل LazyColumn فتبقى الرؤوس لاصقة)، مرشح «قيد التنزيل»، مفاتيح مستقرة، سحب: صفوف الطابور المنتهية/الفاشلة تُزال مع تراجع (snackbar في AppShell عبر DownloadCenter.dismissEvents)، وملفات المكتبة: سحب للمشاركة أو للحذف مع تأكيد (الحذف الحقيقي لا يُتراجع عنه). ThumbCache محدود بالبايتات (1/32 من الكومة، 2–8MB) بدل 96 صورة
- التنقل: NavigationBar من Material 3 بمؤشر وشارة عدد التنزيلات النشطة، وارتفاعه المقيس يغذي LocalBarInset
- RTL: ic_playlist وأسهم الاتجاه autoMirrored، وأرقام/أحجام/مدد/نِسب بحسب اللغة (LocalizedFormat) بوحدات من strings
- الأداء: «وضع الأداء» افتراضيه CodecPolicy.isLegacyDevice() وظاهر في الإعدادات؛ SesosApp يوفّر ImageLoader واحدًا (ذاكرة 15% أو 8% على الأجهزة الضعيفة، RGB_565 عليها، قرص 32MB) وكل الصور تُطلب بحجم صريح؛ التصفية/التجميع/الفرز داخل remember بمفاتيح
- الإعدادات: بطاقات بعناوين: المظهر (اللغة، الألوان، الداكن، وضع الأداء)، التنزيلات، المحرك، الحسابات، حول؛ كل صف مفتاح قابل للنقر كاملًا
- LoginActivity: نصوص عربية منقولة إلى strings_login.xml (عربي + إنجليزي) وTextDirection.Content
- نصوص جديدة في strings_ui.xml بالعربية والإنجليزية (values وvalues-en متطابقتان بالمفاتيح)
- اختبارات جديدة: UiLogicTest (RecommendedPicker وCodecLabel وConvertEstimate وQualitySummaries وDateGrouping وLibraryQuery وQuickSiteLayout وLocalizedFormat) وThemeContrastTest. لم تُعدَّل الاختبارات القديمة
- لم يُدرج ملف خط: لا شبكة هنا ولا خط عربي محلي. للتفعيل ضع Cairo أو IBM Plex Sans Arabic (OFL) في app/src/main/res/font/ بأسماء sesos_sans_regular.ttf وsesos_sans_medium.ttf وsesos_sans_bold.ttf وسيُحمَّل تلقائيًا
- أيقونات المواقع: رموز محايدة (فيديو/محادثة/كاميرا) على بلاطات بلون الموقع ولم تُضمَّن شعارات حقيقية؛ يمكن وضع الأصول الرسمية بنفس أسماء ic_site_*
- حدود: بطاقات نتائج البحث (Track) لا تحمل بيانات الجودة فلا شارة جودة/حجم عليها بل على بطاقة الرابط فقط؛ مرحلة استخراج MP3 لم تُفصل كمرحلة ثالثة؛ الانتقال من الصورة المصغّرة إلى الخيارات Crossfade+Scale لأن Shared Element تجريبي في Compose 1.7
- لم يُجرَّب البناء ولا الاختبارات ولا تشغيل التطبيق (لا Gradle ولا مترجم كوتلن ولا جهاز هنا): التحقق بمراجعة ساكنة وسكربتات لمطابقة مفاتيح strings ولحساب التباين. أرجّح أن تظهر أخطاء ترجمة صغيرة (واجهات Material3 التجريبية مثل SegmentedButton وSwipeToDismissBox وstickyHeader وFlowRow) فإن فشل compileDebugKotlin أرسل اللوج. لم تُفحص الواجهة على جهاز حقيقي: خط 200% وTalkBack وRTL وأداء armv7 كلها غير مختبرة

## إصلاح: فيديو armv7 يُحفظ لكن التطبيقات تقول «صيغة الترميز غير مدعومة» ويعمل الصوت فقط
- السبب المرجّح: فحص Transcoder.need كان يتحقق من وجود فاك للترميز فقط (H.264 موجود دائمًا)، بينما شرائح 32-بت كثيرًا ما تتوقف عند 720p أو عند بروفايل/مستوى أدنى، فيُترك الملف 1080p كما هو
- CodecPolicy.deviceDecodesFormat: يفحص الأبعاد ومعدل الإطارات والبروفايل/المستوى عبر MediaCodecInfo.VideoCapabilities؛ Probe صار يقرأ العرض والإطارات والبروفايل؛ need يأخذ formatOk اختياريًا (السلوك القديم عند غيابه)
- التحويل: سقف 720p أو 480p إن لم يدعم الشريحة 720p، و-profile:v main -level 3.1 -r 30 مع libx264؛ سجل تحذير إن لم يوجد libffmpeg.so (الملف الأصلي يُحفظ حينها)
- اختبار: TranscoderFormatTest
- لم يُجرَّب شيء على جهاز: إن استمر العطل فالسبب الآخر المحتمل أن ffmpeg غير موجود/لا يعمل على الجهاز، وسطر DLog «convert needed» في تقرير الخطأ يوضح ذلك. أرسل لي التقرير
- إصلاح بناء CI: HomeScreen كان ينقصه import androidx.compose.runtime.setValue (var editing by remember)

## إصلاح: «yt-dlp version: unknown» في بطاقة المحرك (arm64)
- YtDlpUpdater.locate يبحث الآن حتى عمق 6 وبأسماء yt-dlp وyt-dlp.zip وytdlp.zip؛ وإن لم يجده تُعرض نسخة المكتبة نفسها (YoutubeDL.version عبر reflection كي لا ينكسر البناء)
- لم يُجرَّب على جهاز. إن بقي «unknown» أو قال التحديث «الملفات غير موجودة» فتخطيط ملفات المكتبة 0.18.1 مختلف عن المتوقع وأحتاج مسار الملفات (ls لـ noBackupFilesDir/youtubedl-android)

## إصلاح: «The yt-dlp files were not found in this app build» عند تحديث المحرك (arm64)
- السبب: YtDlpUpdater.locate كان يبحث فقط عن ملف باسم yt-dlp أو yt-dlp.zip أو ytdlp.zip داخل مجلدين ثابتين، فإن اختلف تخطيط ملفات المكتبة على الجهاز عاد null وظهرت الرسالة (Outcome.UNSUPPORTED_LAYOUT)
- locate الآن: يقرأ بالانعكاس كل حقول File في YoutubeDL (مجلداتها ومسار الحزمة) ويضيفها لمجلدات البحث، ثم noBackupFilesDir وfilesDir حتى عمق 8، ويقبل أي اسم ملف يحوي حزمة yt-dlp كاملة (zipapp) أو مجلد مفكوك فيه __main__.py وyt_dlp/version.py، ويفضّل الاسم yt-dlp ثم ما يحوي ytdlp
- دعم تخطيط المجلد المفكوك في التحديث والرجوع: نسخة احتياطية name.prev، تثبيت بفك آمن (حماية zip-slip) في name.unz ثم استبدال، والتراجع عند فشل الاختبار
- إن بقي الفشل: الرسالة تعرض الآن بين قوسين مربعين قائمة مختصرة بما تحتويه مجلدات المكتبة (diagnose) وهي في سجل SesosDL، أرسلها لي لأحدد المسار الفعلي
- اختبار جديد: readsAnUnpackedPackageDirectory
- ملفات معدّلة: YtDlpUpdater.kt وMainViewModel.kt (describe) وYtDlpUpdaterTest.kt
- لم يُجرَّب البناء ولا الاختبارات (لا Gradle ولا مترجم كوتلن هنا): التحقق بمراجعة ساكنة. إن فشل compileReleaseKotlin أرسل اللوج
- ملاحظة: إن ظهر في القائمة أن الحزمة موجودة فقط في nativeLibraryDir (للقراءة فقط) فالتحديث اليدوي مستحيل هناك وسنحتاج إلى مسار آخر
- تشخيص أول من الجهاز: لا يوجد غير packages/python داخل no_backup/youtubedl-android، والقائمة قُصّت عند 220 حرفًا فلم يظهر مكان yt-dlp
- تعديل: diagnose يعرض ملفات nativeLibraryDir أولًا ثم مجلدات المكتبة حتى عمق 3 بدون مجلد python/usr، والرسالة تعرض حتى 700 حرف
- تشخيص ثانٍ: الملف موجود فعلًا في no_backup/youtubedl-android/yt-dlp/yt-dlp (3073120 بايت) والمكتبة تضع الحزمة هناك، لكن versionFromZip كان يرفضه لأن بنية الـ zip لا تطابق الفحص الصارم
- إصلاح: versionFromZip صار يقبل __main__.py أو أي مسار ينتهي به وyt_dlp/version.py بأي بادئة؛ وlocate له احتياط يقبل ملفًا باسم yt-dlp داخل مجلد اسمه yt-dlp بحجم كافٍ حتى لو لم تُقرأ نسخته، والتحديث يتحقق بالاختبار الدخاني ويتراجع إن فشل
- describeZip يظهر في diagnose سبب الرفض إن بقي
- تقدم: صار locate يلاقي الحزمة، والخطأ التالي «The update failed verification» = Outcome.VERIFY_FAILED من فحوص ما بعد التنزيل (السبب لم يكن ظاهرًا في الرسالة)
- إصلاح: الرسالة تعرض الآن detail مع VERIFY_FAILED؛ versionFromSource يقبل __version__ أو _pkg_version؛ فحص الحزمة المنزّلة لا يفشل إن لم تُقرأ النسخة من version.py (الأصالة مثبتة بمجموع SHA-256 الرسمي) بل يكتفي بأن تكون zip فيها __main__.py، ولا يفشل عند اختلاف النسخة عن وسم الإصدار (تحذير فقط)
- اختبار جديد: readsPackageVersionAlias
- السبب الفعلي لفشل التحقق: الملف المنزّل من yt-dlp يبدأ بسطر shebang (head=23212f7573722f62 أي #!/usr/b) ثم zip، وZipFile في أندرويد يرمي ZipException مع هذه البادئة
- إصلاح: قارئ zip خاص في YtDlpUpdater (readZipDirectory وreadEntryText) يقرأ الفهرس المركزي الواقع قبل سجل النهاية مباشرة بغض النظر عن البادئة، ويفك version.py بـ Inflater؛ عليه تقوم versionFromZip وisRunnableZip وdescribeZip. ZipFile يبقى فقط في unzipSafe لتخطيط المجلد المفكوك
- اختبار جديد: readsZipappWithInterpreterLine
- فشل CI في اختبار readsZipappWithInterpreterLine (YtDlpUpdaterTest سطر 102): ملف الحشو كان نمطًا دوريًا يُضغط إلى حجم صغير فيقل الملف عن MIN_BYTES (200KB) فيرفضه isRunnableZip؛ الإصلاح: حشو عشوائي بـ Random(7) لا ينضغط. الخلل في الاختبار وليس في الكود الرئيسي، والبناء المترجم نجح (compileDebugKotlin وcompileReleaseKotlin)

## إعادة تصميم شاشة تسجيل الدخول (GeckoBrowserActivity) وحذف WebView والكمبيوتر
- القرار: Gecko هو المحرك الوحيد؛ لا WebView ولا وضع كمبيوتر
- حُذف: LoginActivity.kt كاملًا، مدخله في AndroidManifest.xml، ملفا النصوص values/strings_login.xml وvalues-en/strings_login.xml (كل مفاتيح login_* كانت مستخدمة فيه وحده)، مفتاحا desktop_mode وmobile_mode من strings.xml بالنسختين، تبعية androidx.webkit من app/build.gradle.kts، والدالة CookieStore.saveFromWebView مع استيرادي CookieManager وWebSettings (لم تعد مستخدمة)
- looksLikeMedia انتقلت من LoginActivity إلى GeckoBrowserActivity.kt (internal)
- التصميم الجديد في GeckoScreen: بطاقة الصفحة بزوايا دائرية تملأ الشاشة (GeckoView بخلفية TextureView ليعمل القص بالزوايا)، ولوحة سفلية (dock) فيها مقبض، أيقونة الموقع واسمه وحالته، زر تم، ثم رجوع وتحديث وسطر خصوصية
- زر تم: يُغلق فقط عند وجود جلسة؛ بدونها يظهر تنبيه signin_finish_first، والضغط المطوّل يخرج دائمًا
- حالات الصفحة: تحميل أول (بالتقدم من ProgressDelegate مع مهلة 12 ثانية احتياطية)، خطأ مع إعادة المحاولة (onPageStop مع success=false)، نجاح عند ظهور جلسة جديدة مع زر متابعة التصفح، وشريط تقدم رفيع أثناء التنقل
- اللوحة تتوسع بالسحب للأعلى أو بالنقر على المقبض فتُظهر accounts_note وزر خروج وحذف (CookieStore.logout)
- زر الرجوع في اللوحة وزر النظام: يغلق التوسع أولًا، ثم يرجع في السجل، ثم يغلق الشاشة (BackHandler)
- نصوص جديدة في strings_signin.xml بالعربية والإنجليزية (مفاتيح signin_*)
- لم يُبنَ المشروع هنا؛ الواجهة الوحيدة غير المتحقق منها: GeckoView.setViewBackend وBACKEND_TEXTURE_VIEW (موجودتان في GeckoView منذ الإصدار 77 بحسب علمي). إن فشل compileDebugKotlin أرسل اللوج


## إصلاح فشل CI: تعذر العثور على NewPipeExtractor v0.26.1
- app/build.gradle.kts: المجموعة أصبحت com.github.TeamNewPipe (حالة الأحرف) والإصدار v0.26.5
- لم يُبنَ المشروع محلياً (لا شبكة)؛ التحقق عبر GitHub Actions، وإن فشل أرسل اللوج

## جودة المعاينة 360 وتسريع التحميل
- المعاينة تبدأ بـ 360p، واختيار الجودة من زر أعلى المشغل؛ أزيل الرفع التلقائي للجودة
- FastDownload.kt: تحميل يوتيوب المفرد بروابط NewPipe المباشرة (4 أجزاء متوازية، استئناف، دمج MediaMuxer)، ويرجع إلى yt-dlp عند عدم توفر H.264 أو رفض الرابط
- الصوت عبر المسار السريع يحفظ m4a بدل mp3
- قوائم التشغيل الكاملة والترجمة وSponsorBlock والبيانات الوصفية والمواقع الأخرى تبقى على yt-dlp
- لم يُبنَ محلياً

## تدعيم الأساس: الربط والتحميل والأمان
- يوتيوب: توحيد رابط الفيديو، وذاكرة 10 دقائق مشتركة بين التشغيل والتحميل لتسريع التجهيز، وإعادة محاولة عند انقطاع الشبكة
- التحميل السريع: تجديد الرابط المرفوض قبل الرجوع إلى yt-dlp، والرجوع عند فشل الدمج، وإصلاح اختفاء الوقت المتبقي
- أمان: فحص نطاقات الكوكيز بدقة، حد لحجم ملف الاستيراد، WebView يقبل https فقط ويمسح الكوكيز عند الإغلاق، منع تسرب كوكيز فيسبوك عبر التحويل، تشديد فحص الروابط المحلية
- لم يُبنَ محلياً

## المشاركة والعمل في الخلفية
- دمج Quick Sesos مع Sesos: خيار مشاركة واحد، وزر تنزيل سريع داخل النافذة، وزر متابعة في الخلفية
- فيسبوك: التنزيل السريع يحلل الرابط أولاً مثل المسار العادي
- انتظار عودة الشبكة حتى 15 دقيقة، وWakeLock أثناء التنزيل، وزر إعادة المحاولة في إشعار الفشل
- تحديث تقدم أدق في التحميل السريع
- لم يُبنَ محلياً

## GitHub Actions
- الإصدار: كل دفع إلى main ينشر Release بوسم build-N يضم APK للمعماريتين وملف SHA256
- Artifacts مضغوطة zip ومدة حفظها 7 أيام
- cleanup.yml أسبوعي (يبقي 5 إصدارات) مع dry_run للتشغيل اليدوي، و dependabot.yml
- checkout v7 و setup-java v6 و setup-gradle v6 (basic) و Gradle 8.14.3 و AGP 8.13.2
- لم يُشغَّل بعد على GitHub


## مهمة: هوية جديدة + إعادة تصميم الرئيسية وصفحة الفيديو والمحلي
- الأيقونة: خلفية زرقاء متدرجة (drawable/ic_launcher_bg.xml) وسهم تحميل زجاجي (mipmap-*/ic_launcher_foreground.png) وطبقة monochrome منفصلة (drawable-nodpi/ic_launcher_mono.png). الصور مولّدة بسكربت بايثون وليست مرسومة يدويًا
- السبلاش: شاشة سوداء نقية (splash_bg = #000000) والأيقونة كاملة في المنتصف (drawable-nodpi/splash_icon.png) والاسم Sesos تحتها. SplashOverlay.kt أعيدت كتابته بنفس الإحداثيات ليتطابق مع سبلاش النظام. splash_s.png وsplash_badge.png لم تعودا مستعملتين (يمكن حذفهما يدويًا)
- الرئيسية (HomeScreen.kt): حالة IDLE صارت شعارًا (logo_mark.png) فوق شريط البحث الموجود بمنتصف الشاشة، وتحته كتلة تتمرر وحدها: خطوات الاستخدام الثلاث، مواقع سريعة، عمليات البحث الأخيرة كحبات، التصنيفات كحبات. عند ظهور الكيبورد يختفي الشعار. باقي الحالات (LINK وSEARCH وPLAYLIST) تعرض رأسًا فيه زر رجوع وشريط البحث (وفي LINK زر الرجوع فقط)
- نتائج البحث: بطاقات بأسلوب يوتيوب (صورة 16:9 ثم أفاتار القناة والعنوان). البطاقة كلها قابلة للضغط وتفتح صفحة الفيديو، وزر دائري صغير لتنزيل MP3 مباشرة. التبويبات حبات معكوسة اللون. SearchSkeleton بنفس شكل البطاقة
- صفحة الفيديو (InfoCard في Components.kt): المشغل فوق ثم العنوان والقناة ثم زرا تحميل الفيديو وMP3 ثم بطاقة خيارات التحميل (FormatList). زر الفيديو يحمّل أعلى جودة متاحة (QualitySummaries). ChannelAvatar جديدة
- المحلي (LibraryScreen.kt): سطر ملخص (عدد الملفات والحجم) وبطاقات ملفات أكبر بصورة 88dp وشارة MP3/MP4/IMG، والبطاقة كلها تفتح الملف
- نصوص جديدة في values/strings_home.xml وvalues-en/strings_home.xml
- لم يُجرَّب البناء. أرجح مواضع خطأ ترجمة: WindowInsets.ime.getBottom في HomeIdle، وCrossfade مع spec العام، واستيرادات HomeScreen.kt الجديدة

## مهمة: حركات سلسة + إعادة تصميم نافذة المشاركة المنبثقة
- ui/SharePopup.kt أُعيد كتابته بالكامل. الحالات: تحليل (هيكل نابض) ← جاهز (زر التنزيل السريع + «كل الجودات والصيغ» قابلة للتوسيع) ← جارٍ التنزيل (ملء الحلقة داخل الدائرة) ← تم (شارة تحقق + وميض دائري وهزّة خفيفة)
- الزر الرئيسي يتحول بين الحالات: حبة كاملة العرض ← دائرة 56dp بحلقة تقدم ← حبة بلون ثالث مع «فتح الملف»، واللون والنص يتلاشيان بين الحالات
- الصورة المصغّرة تبقى ثابتة عبر كل الحالات وتخفت قليلًا أثناء التنزيل
- السحب للإغلاق على المقبض والرأس فقط حتى تعمل قائمة الجودات بالتمرير، والسحب يُحدَّث بشكل متزامن بدون كوروتين لكل حركة
- الخلفية تتلاشى حسب موضع النافذة، والدخول بزنبرك ناعم، والعناصر تظهر متتابعة
- كل الحركات تمر عبر LocalMotionPolicy (تقليل الحركة ووضع الأداء)
- النصوص الجديدة: share_ready_hint وshare_more_options وshare_fewer_options وshare_open_file وshare_saved_in في strings_ui.xml بالعربية والإنجليزية
- لم يُجرَّب البناء محليًا؛ أي خطأ ترجمة يُرسل لوجه للإصلاح
