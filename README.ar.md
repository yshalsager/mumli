<div dir="rtl" align="right">

# مُملي (Mumli)

**تعرّف على الكلام دون إنترنت على أندرويد — بلا حساب، بلا شبكة، ولا يُرفع شيء.**

تفريغ صوتي فوري · تفريغ ملفات صوتية · إملاء ولوحة مفاتيح صوتية تعمل دون إنترنت

[English](README.md)

## التنزيل

<a href="https://play.google.com/store/apps/details?id=com.yshalsager.mumli&hl=ar"><img alt="احصل عليه من Google Play" src="https://play.google.com/intl/en_us/badges/static/images/badges/ar_badge_web_generic.png" height="80"></a>

النسخة الكاملة على Google Play. والملفات الموقّعة (APK) في [أحدث إصدار](https://github.com/yshalsager/mumli/releases/latest).

| النسخة | النماذج |
|---|---|
| `mumli-small.apk` | تتضمن كاشف اللغة فقط؛ استورد نماذج التعرّف وكشف الكلام (VAD) بنفسك |
| `mumli-full.apk` | تتضمن العربية والإنجليزية (و‏ru/uk) وكشف الكلام |

يتطلب أندرويد 6.0 فأعلى ومعالج **arm64-v8a**. بعد التثبيت امنح إذن الميكروفون.

## المزايا

- **ملف صوتي:** أي ملف يفكّه الهاتف (m4a، mp3، ogg، wav، flac…).
- **تسجيل:** سجّل ملاحظة في ملف Ogg Opus صغير (نحو 7–14 ميغابايت للساعة حسب «جودة التسجيل») ثم فرّغها أو احفظها أو شاركها.
- **تفريغ مباشر:** تظهر الكلمات أثناء حديثك.
- **المشاركة إلى مُملي:** شارك ملفًا صوتيًا من أي تطبيق ليُفرَّغ فورًا.
- **لوحة مفاتيح صوتية:** فعّل «إدخال مُملي الصوتي» واختر العربية أو الإنجليزية أو تلقائي.
- **الخصوصية:** لا يطلب التطبيق إذن `INTERNET`، والتعرّف يتم على الجهاز.
- **نتائج قابلة للنقل:** انسخ النص أو احفظه `.txt` أو شاركه.

## لقطات الشاشة

<img src="fastlane/metadata/android/ar/images/phoneScreenshots/01_transcript.png" width="240" /> <img src="fastlane/metadata/android/ar/images/phoneScreenshots/02_dark.png" width="240" /> <img src="fastlane/metadata/android/ar/images/phoneScreenshots/04_keyboard.png" width="240" />

النص في اللقطة ناتج عن عيّنة عربية مُصنَّعة (eSpeak)، وستختلف النتائج مع الكلام الحقيقي.

## التراخيص

مُملي مرخّص بموجب **GPL-3.0-or-later** (انظر [`LICENSE`](LICENSE)). المحرّك والنماذج من
[`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr)، وكاشف اللغة من
[`dkaraush/tinylid`](https://github.com/dkaraush/tinylid)، وبيانات التدريب YODAS v3 (CC BY 3.0)،
وكشف الكلام Silero VAD (MIT)، وترميز التسجيلات libopus (BSD-3-Clause). التفاصيل في [`NOTICE`](NOTICE). للبناء من المصدر وبقية التوثيق راجع [README.md](README.md).

</div>
