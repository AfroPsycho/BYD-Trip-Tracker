# BYD Trip Tracker

[Türkçe](#türkçe) · [English](#english)

---

## Türkçe

BYD multimedya ünitesi (DiLink 3, Android 10) için yolculuk kaydedici. Haritada nereden nereye gittiğinizi, süreyi, hızı ve rakımı kaydeder; yolculukları birleştirmenizi ve bir zaman çizgisiyle baştan sona izlemenizi sağlar.

> **Durum: sürüm 0.1 (erken).** GPS tabanlıdır. Elektrik, yakıt ve geri kazanım verisi bu sürümde **yoktur**; bunlar aracın veri bağlantısını gerektirir ve [Teşhis](#teşhis-raporu) raporundan sonra eklenecektir. Android arayüzü henüz gerçek bir araçta denenmemiştir.

### Özellikler (0.1)

- Araç hareket edince otomatik yolculuk kaydı; durunca biter. Kontak kısa süre kapanıp açılırsa aynı yolculuk sürer.
- Hıza göre renklendirilmiş rota (OpenStreetMap), başlangıç A ve bitiş B işaretleri.
- Mesafe, süre, ortalama ve azami hız, çıkış/iniş (yumuşatılmış GPS rakımı).
- **Yolculuk birleştirici:** mola verip araç söndürülmüş iki kaydı tek yolculuk yapın. Uygulama yakın kayıtları *önerir*, kendi kendine birleştirmez. İstediğiniz zaman geri ayrılır. Mola süresi sürüş ortalamasını bozmaz.
- **Zaman çizgisi:** kaydırıcıyla arabayı rota üzerinde gezdirin, değerleri "başlangıçtan bu ana", "bu andan sona" ve "toplam" olarak görün. İki uçlu aralık seçimi ve 1×/10×/60× oynatma vardır.
- GPX ve CSV dışa aktarma, Türkçe/İngilizce arayüz, hesap veya bulut yok.

Sonraki aşama (Faz 2, araç verisi): elektrik, yakıt, geri kazanım, batarya yüzdesi, şarj molası işaretleri, kWh/100 km ve L/100 km.

### Kurulum

1. [Releases](https://github.com/AfroPsycho/BYD-Trip-Tracker/releases/latest) sayfasından APK'yı indirin, USB belleğe kopyalayın ve multimedyada yükleyin.
2. İlk açılışta konum iznini verin.
3. BYD'nin **"Disable background Apps"** anahtarını kapalı tutun. BYD bu anahtarı her kurulum/güncellemede sıfırlar; sonrasında multimedyayı bir kez yeniden başlatın.

Güncelleme: Hakkında → *Güncellemeleri denetle* bir QR kod gösterir; telefonunuzla okutup sürüm numarasını karşılaştırın. Uygulama güncelleme için kendiliğinden internete bağlanmaz. Güncelleme APK'sı aynı anahtarla imzalı olmalıdır (bkz. [docs/SIGNING.md](docs/SIGNING.md)).

### Teşhis raporu

*Teşhis* ekranı bu aracın hangi veriyi bir uygulamaya açtığını okur (yalnızca okur). Raporu bir kez üretip geliştiriciye gönderin; Faz 2 bu rapora göre yazılır. Ayrıntı: [docs/FIRST-RUN.md](docs/FIRST-RUN.md).

### Gizlilik

Hesap, reklam, analiz yok. Yolculuklar yalnızca cihazda kalır. Tek ağ trafiği harita karolarıdır.

### Harita ve OpenStreetMap

Harita OpenStreetMap karolarını kullanır ve ekranda kaynak belirtir. OSM'nin karo sunucusu yoğun kullanıma izin vermez; uygulamayı geniş kitleyle paylaşacaksanız Ayarlar → Harita bölümünden kendi karo sağlayıcınızı girin.

### Derleme

GitHub Actions APK'yı derler ([.github/workflows/build.yml](.github/workflows/build.yml)). Yerelde: JDK 17 ve Android SDK ile `./gradlew assembleDebug`. Çekirdek mantık testleri: `./gradlew :core:test` ya da Gradle'sız `./run-core-tests.sh`.

### Lisans ve emeği geçenler

GPL-3.0-or-later. Bkz. [LICENSE](LICENSE) ve [AUTHORS](AUTHORS). Bu proje **sıfırdan yazılmıştır**; BYDMate ve Trip Recorder NG gibi toplulukların yöntemlerinden fikir alınmış, kod alınmamıştır.

*AfroPsycho tarafından Claude (Anthropic) ile vibe kodlandı.* BYD ile bağlantısı yoktur; BYD tarafından onaylanmamıştır.

---

## English

A trip recorder for BYD head units (DiLink 3, Android 10). It records where you went on a map, time, speed and altitude, lets you merge trips and replay a whole journey with a timeline.

> **Status: version 0.1 (early).** GPS based. Electricity, fuel and regeneration are **not** in this version: they need the car's data link and will be added after the diagnostics report. The Android UI has not yet been tried on a real car.

### Features (0.1)

- Automatic trip recording when the car moves; ends when it stops. A short ignition off/on continues the same trip.
- Route coloured by speed (OpenStreetMap) with A and B pins.
- Distance, duration, average and top speed, ascent/descent (smoothed GPS altitude).
- **Trip merger:** join two records split by a stop. The app *suggests* nearby trips and never merges by itself. Splitting back is always possible. Break time does not distort the driving average.
- **Timeline:** drag a slider to move the car along the route and see numbers "from start to now", "from now to end" and "total". Two-handle range selection and 1×/10×/60× playback.
- GPX and CSV export, Turkish/English UI, no account or cloud.

Next (phase 2, vehicle data): electricity, fuel, regeneration, battery %, charging breaks, kWh/100 km and L/100 km.

### Install

1. Download the APK from [Releases](https://github.com/AfroPsycho/BYD-Trip-Tracker/releases/latest), copy it to a USB stick and install it on the head unit.
2. Grant the location permission on first start.
3. Keep BYD's **"Disable background Apps"** switch OFF. BYD resets it on every install or update; restart the head unit once afterwards.

Updates: About → *Check for updates* shows a QR code; scan it with your phone and compare the version. The app never goes online by itself to look for updates. Update APKs must be signed with the same key (see [docs/SIGNING.md](docs/SIGNING.md)).

### Diagnostics report

The *Diagnostics* screen reads which vehicle data this car exposes to an ordinary app (read only). Generate the report once and send it to the developer; phase 2 is written from it. See [docs/FIRST-RUN.md](docs/FIRST-RUN.md).

### Privacy

No account, ads or analytics. Trips stay on the device. The only network traffic is map tiles.

### Maps and OpenStreetMap

The map uses OpenStreetMap tiles and shows the credit on screen. OSM's tile server does not allow heavy use; if you distribute the app widely, enter your own tile provider under Settings → Map.

### Build

GitHub Actions builds the APK ([.github/workflows/build.yml](.github/workflows/build.yml)). Locally: JDK 17 and the Android SDK, then `./gradlew assembleDebug`. Core logic tests: `./gradlew :core:test`, or without Gradle `./run-core-tests.sh`.

### License and credits

GPL-3.0-or-later. See [LICENSE](LICENSE) and [AUTHORS](AUTHORS). This project is **written from scratch**; ideas and methods came from community projects such as BYDMate and Trip Recorder NG, no code was taken.

*Vibe coded by AfroPsycho with Claude (Anthropic).* Not affiliated with or endorsed by BYD.
