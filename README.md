# VioraPlayer

IPTV player: an Android app (phone and TV, `android/`) with a real activation system and a control panel.

```
android/                                                        ← the app (Android: phone, TV, tablet)
download/                                                       ← the download page (the APK)
my/                                                             ← the customer page (own M3U / Xtream)
index.html                                                      ← sends visitors to download/
admin/index.html                                                ← control panel
api/                                                            ← PHP + SQLite server
push/OneSignalSDKWorker.js                                      ← web push worker (only used with OneSignal)
```

## التثبيت (عربي)

1. احصل على استضافة تدعم **PHP 8** مع **SQLite** و **cURL** وشهادة **HTTPS** (أغلب الاستضافات المشتركة الرخيصة تدعمها).
2. افتح `api/config.php` وغيّر `SETUP_KEY` من `CHANGE-ME` إلى كلمة سرية خاصة بك.
3. ارفع كل الملفات إلى الاستضافة (مثلاً إلى `public_html/`).
4. افتح `https://موقعك/admin/` وأدخل مفتاح الإعداد، واختر اسم مستخدم وكلمة مرور للمدير.
5. من **أكواد القوائم** أنشئ كوداً وضع فيه رابط M3U أو بيانات Xtream.
6. حمّل التطبيق من `https://موقعك/download/`، أدخل الكود واضغط تفعيل.

## Setup (English)

1. Hosting with **PHP 8**, **pdo_sqlite**, **cURL** and **HTTPS**.
2. Edit `api/config.php`: set `SETUP_KEY` to your own secret.
3. Upload everything (e.g. into `public_html/`).
4. Open `https://your-site/admin/`, enter the setup key, create the admin login.
5. Create a code under **Playlist codes** with an M3U URL or Xtream login.
6. Install the app from `https://your-site/download/`, enter the code, Activate.

## لوحة التحكم

| الصفحة | ماذا تفعل |
|---|---|
| الرئيسية | أرقام سريعة، رسم التفعيلات لآخر 14 يوماً، الأجهزة التي تنتهي قريباً، آخر النشاطات |
| إضافة جهاز | معرّف الجهاز، رابط الخادم، كود مرتبط، **مدة التفعيل** (تجربة، شهر، 3، 6، سنة، سنتان، مدى الحياة، تاريخ مخصص)، الحالة |
| الفريق | أعضاء بأدوار: مدير عام، مدير، موزّع (يرى ما أنشأه فقط)، ضيف (قراءة فقط) |
| إدارة التفعيلات | كل الأجهزة مع الكود والتواريخ والاتصال، فلترة وتجميع حسب الحساب |
| أكواد القوائم | أكواد 5–6 أرقام، M3U أو Xtream، عام أو لجهاز محدد، بدون إعلانات، حظر VPN |
| الإعدادات | التطبيق، الوصول، الحماية، **الإعلانات**، القنوات المحلية، TMDB و OneSignal، الأمان |
| أيقونات الشريط | أجهزة قاربت على الانتهاء، الإشعارات، ملاحظات العملاء، السجل |

### الإعلانات
- اختر الشبكات (AdMob، Unity، AppLovin، Meta، إعلاناتك الخاصة) ورتّبها حسب الأولوية.
- حدّد: أول إعلان بعد كم ثانية، أقل فاصل بين إعلانين، أقصى عدد خلال مدة، مدة الظهور، متى يظهر زر التخطي، ساعات العرض، ومتى يظهر (فتح التطبيق، تغيير القناة، قبل الفيلم، بين الحلقات).
- **مهم:** AdMob و Unity و AppLovin و Meta تعمل فقط داخل تطبيق أندرويد / iOS. في نسخة الويب تظهر **إعلاناتك الخاصة** (صورة + رابط) بنفس الجدول.
- الأكواد المعلّمة "بدون إعلانات" لا ترى أي إعلان.

### الإشعارات
- من صفحة الإشعارات أرسل رسالة للجميع أو لجهاز أو لكل من على كود. تظهر في جرس التطبيق وكنافذة منبثقة.
- للإشعارات الفورية التي تصل والتطبيق مغلق: أنشئ تطبيقاً في onesignal.com (Web Push)، وضع App ID و REST API key في الإعدادات ← التكاملات.

## Control panel

Dashboard, Add device (with activation-duration cards), Staff (roles: super admin, admin, reseller, guest), Manage activations, Playlist codes, Settings (app, access, protection, ads, local channels, integrations, security), plus quick icons for expiring devices, notifications, customer feedback and the activity history.

### Ads in the native app
AdMob, Unity Ads, AppLovin MAX and Meta Audience Network need the Android/iOS build. That build should inject:

```js
window.VioraAds = {
  showInterstitial(json) { /* show a full-screen ad; return true if one is shown */ },
  showBanner(json)       { /* show a banner; return true if shown */ },
  hideBanner()           { }
};
// and call window.onVioraAdClosed() when the full-screen ad is closed
```

`json` is `{net, app_id, banner, interstitial, rewarded}` from the panel. The app decides **when** (schedule, limits, placements); the network SDK decides **what**. Without the bridge (in the browser) the house ads are shown.

## How activation works

- The app creates a **Device ID** (shown on the activation screen and in Settings).
- **General code**: works on any device, up to *Max devices*. Blocked devices free their slot.
- **Specific device code**: only the bound Device ID can use it.
- **Activate by Device ID**: add a device in the panel (with its own server link), the customer taps *Activate by Device ID* — no code needed.
- The app re-checks with the server on every launch: blocking or expiring a code/device in the panel signs the device out.
- Playlists are fetched **by the server** (`api/playlist.php`), so customers never see the M3U/Xtream link.
- Xtream playlists are split automatically into Live TV, Movies (`/movie/`) and Series (`/series/`).

## Notes

- **VPN blocking** uses the free ip-api.com service, which is for non-commercial use. For a paid service switch to a paid IP-intelligence API in `is_vpn()` (`api/lib.php`), or set `VPN_CHECK` to `false`.
- **http streams**: if your provider's streams are `http://`, browsers block them inside an `https://` page. Use a provider with `https` streams.
- The database is in `api/data/` with an unguessable name; for extra safety set `DB_PATH` to a folder outside `public_html`.
- Activation attempts are rate-limited per IP (Settings → Protection), failed admin logins to 10 per 15 minutes.
- Movie and series details use TMDB when a key is set (Settings → Integrations); the key stays on the server.
- Push notifications need a OneSignal **Web Push** app for your domain; keep `push/OneSignalSDKWorker.js` on the server.
