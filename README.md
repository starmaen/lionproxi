# Lion Proxi

عميل بروكسي SOCKS5 لأندرويد (نفق VPN كامل + تقسيم الحركة + بث الشبكة) — Kotlin / Jetpack Compose.
للاستخدام الشخصي والتعلم. الكود مكتوب من الصفر، ومحرك النفق هو [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) (MIT).

- نفق VPN كامل عبر بروكسي SOCKS5 (مصادقة + UDP + DNS عبر البروكسي)
- تقسيم الحركة حسب التطبيق (الكل / المحدد فقط / الكل عدا المحدد)
- بث الشبكة: خادم محلي SOCKS5/HTTP لأجهزة الـ Hotspot
- فحص البروكسي قبل الاتصال لتفادي «متصل بلا إنترنت»
- تخزين البيانات مشفّر بـ Android Keystore

البناء: GitHub Actions → Run workflow → Artifacts → `lionproxi-apk`.
