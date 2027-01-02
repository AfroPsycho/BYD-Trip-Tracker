# BYD Trip Tracker

[Türkçe](#türkçe) · [English](#english)

---

## Türkçe

BYD multimedya ünitesi (DiLink 3, Android 10) için yolculuk kaydedici. Haritada nereden nereye gittiğinizi, süreyi, hızı ve rakımı kaydeder; yolculukları birleştirmenizi ve bir zaman çizgisiyle baştan sona izlemenizi sağlar.

> **Durum: sürüm 0.7.0 (erken).** Hız, vites, elektrik, benzin, güç, batarya ve menzil araçtan okunur. Sürüşle ilgili hiçbir komut gönderilmez; tek istisna, açarsanız kadranın görünümünü değiştiren yol tarifi kartıdır. ADB, dashcam ve sentry motorunu başlatmak ve istenirse kadranda yol tarifi kartını açıp kapatmak için kullanılır; gerisi onsuz çalışır; konum GPS'ten gelir. Kamera, sentry motoru ve lastik basıncı park halinde bir Seal U DM-i'de denendi; canlı şarj gücü ve kilit bilgisi denenmedi. Araç değerlerinin birimleri henüz sürüş sırasında doğrulanmamıştır.

### Özellikler (0.7.0)

- D'ye alınca kayıt başlar, P'ye alınca biter. Vites okunamazsa hareketle başlar, uzun duruşta biter.
- P'ye alınca yolculuk özeti ekranda görünür (izin verilirse pencere, her durumda bildirim). Yakın iki yolculuk için birleştirme bildirimi gelir.
- İnternet yoksa rota boş zemin üzerine çizilir ve uyarı gösterilir.
- Hıza göre renklendirilmiş rota (OpenStreetMap), başlangıç A ve bitiş B işaretleri.
- Mesafe, süre, ortalama ve azami hız, elektrik, benzin, batarya, menzil, toplam tırmanış/iniş (yumuşatılmış GPS rakımı).
- **Yolculuk birleştirici:** mola verip araç söndürülmüş iki kaydı tek yolculuk yapın. Uygulama yakın kayıtları *önerir*, kendi kendine yalnızca arabayı söndürmeden verilen kısa molaları (en çok 15 dakika, Ayarlar'dan değişir) birleştirir ve bunu söyler. İstediğiniz zaman geri ayrılır. Mola süresi sürüş ortalamasını bozmaz.
- **Zaman çizgisi:** kaydırıcıyla arabayı rota üzerinde gezdirin, değerleri "bu ana kadar", "bu andan sonra" ve "toplam" olarak görün. İki uçlu aralık seçimi ve 1×/10×/60× oynatma vardır.
- Elektrik ayrı ayrı: harcanan, kazanılan (frenleme) ve net.
- Molada alınan şarj ve benzin, fiyat girilirse tutarıyla. Tüm şarjlar **Şarjlar** ekranında listelenir.
- **Yol tarifi:** yer arama ya da haritaya dokunma, ev, iş ve son yerler, dönüş okları, uygulamanın içinde gelen Türkçe ve İngilizce ses (internetsiz, aracın navigasyon kanalından), rotadan çıkınca yeniden hesaplama. Anahtarsız açık servislerle (Photon, Valhalla) çalışır; ücretsiz TomTom anahtarı Ayarlar’a girilirse trafik ve yazarken öneri eklenir.
- **Kadran:** dönüş oku, mesafe, yol adı, kalan süre ve varış saati BYD’nin kendi kartında gösterilir. Başta kapalıdır, Ayarlar → Yol tarifi’nden açılır ve ADB izni ister. Uygulama durursa kadran yaklaşık 3 saniyede normale döner (uygulamanın kendisiyle araçta henüz denenmedi).
- **Duraklar:** en fazla 10 duraklı rota; sürerken durak ekleme, silme, sıralama ve atlama. Multimedya kapanıp açılırsa kalan rotaya devam etmeyi önerir.
- **Telegram:** kendi botunuza Google Maps linki, konum ya da kayıtlı yer adı gönderin; araçta "Başlat / İptal et" penceresi açılır. Kayıtlı yerler araçta ve botta aynıdır. Bkz. [bot/](bot/README.md).
- **Çevrimdışı:** il, tüm Türkiye ya da ekrandaki alan indirilir; harita, arama ve yol tarifi internetsiz çalışır.
- **Dashcam:** D ya da R’ye alınca başlar, P’ye alınca durur; dört kamera, bir dakikalık dosyalar, varsayılan 5 GB kota. Sert fren, darbe ya da düğmeyle bayraklı klip. Yolculuk detayında video ile harita aynı imleçle yan yana izlenir; P’deyken bir bölüm, köşesinde harita, hız ve saatle tek MP4 olarak dışa aktarılır.
- **Sentry:** araç P’deyken ve kapalıyken harekette 15 saniye öncesiyle kayıt (darbe yalnızca araç açıkken algılanır, aracın algılayıcısı kapalıyken susuyor), 12 V ve batarya koruması, süre sınırı. ADB izni gerekir.
- **Uzaktan:** parolalı web arayüzü (aynı ağda) ve Telegram komutları (/durum, /konum, /bayraklar, /yolculuk, /sarj, /sentry).
- **Araç ekranı:** 12 V geçmişi, lastik basıncı, şarj gücü, aracın ve uygulamanın tüketim ortalamaları. Araç neyi veriyorsa o görünür.
- Türkçe/İngilizce arayüz, hesap veya bulut yok.

### Kurulum

Ayrıntılı rehber: [docs/KURULUM.md](docs/KURULUM.md).

1. [Releases](https://github.com/AfroPsycho/BYD-Trip-Tracker/releases/latest) sayfasından APK'yı indirin, USB belleğe kopyalayın ve multimedyada yükleyin.
2. İlk açılışta konum iznini verin.
3. BYD'nin **"Disable background Apps"** anahtarını kapalı tutun. BYD bu anahtarı her kurulum/güncellemede sıfırlar; sonrasında multimedyayı bir kez yeniden başlatın.

Güncelleme: Hakkında → *Güncellemeleri denetle* bir QR kod gösterir; telefonunuzla okutup sürüm numarasını karşılaştırın. Uygulama güncelleme için kendiliğinden internete bağlanmaz. Güncelleme APK'sı aynı anahtarla imzalı olmalıdır (bkz. [docs/SIGNING.md](docs/SIGNING.md)).

### Teşhis raporu

*Teşhis* ekranı bu aracın hangi veriyi bir uygulamaya açtığını okur (yalnızca okur). Araç verisiyle ilgili bir sorun olursa raporu geliştiriciye gönderin. Şasi numarası rapora yazılmaz. Ayrıntı: [docs/FIRST-RUN.md](docs/FIRST-RUN.md).

### Gizlilik

Hesap, reklam, analiz yok. Yolculuklar yalnızca cihazda kalır. Ağ trafiği haritadır; yol tarifi kullanırsanız arama metni, konum ve hedef harita servislerine gider (Photon, Valhalla, anahtar girilirse TomTom). Telegram botunu kurarsanız kayıtlı yerler ve son park yeri sizin Cloudflare hesabınızdaki bota gider; aracın durumu, son sürüşün ve son şarjların konumsuz özeti de. Rotalar gitmez. Video yalnızca siz botta birini seçerseniz gider. Teşhis ekranındaki hibrit ölçüm kaydı konum içermez ve yalnızca siz gönderirseniz cihazdan çıkar.

### Harita ve OpenStreetMap

Harita OpenStreetMap karolarını kullanır ve ekranda kaynak belirtir. OSM'nin karo sunucusu yoğun kullanıma izin vermez; uygulamayı geniş kitleyle paylaşacaksanız Ayarlar → Harita bölümünden kendi karo sağlayıcınızı girin.

### Derleme

GitHub Actions APK'yı derler ([.github/workflows/build.yml](.github/workflows/build.yml)). Yerelde: JDK 17 ve Android SDK ile `./gradlew assembleDebug`. Çekirdek mantık testleri: `./gradlew :core:test` ya da Gradle'sız `./run-core-tests.sh`.

### Lisans ve emeği geçenler

GPL-3.0-or-later. Bkz. [LICENSE](LICENSE) ve [AUTHORS](AUTHORS). Bu proje **sıfırdan yazılmıştır**; BYDMate ve Trip Recorder NG gibi toplulukların yöntemlerinden fikir alınmış, kod alınmamıştır. Tek istisna: kameranın açılışı MIT lisanslı OverDrive'ı izler ([bildirim](app/src/main/assets/licenses/OverDrive-MIT.txt)).

*AfroPsycho tarafından Claude (Anthropic) ile vibe kodlandı.* BYD ile bağlantısı yoktur; BYD tarafından onaylanmamıştır.

---

## English

A trip recorder for BYD head units (DiLink 3, Android 10). It records where you went on a map, time, speed and altitude, lets you merge trips and replay a whole journey with a timeline.

> **Status: version 0.7.0 (early).** Speed, gear, electricity, fuel, power, battery and range are read from the car (no command that has to do with driving is ever sent; the one exception is the view of the instrument cluster, if you switch the guidance card on). ADB is used to start the dashcam and sentry engine and, if you want it, to switch the guidance card on the instrument cluster on and off; everything else works without it; the position comes from GPS. The cameras, the sentry engine and tyre pressure were tried in a parked Seal U DM-i; live charging power and the lock have not been tried yet. The units of the car's values have not been verified while driving yet.

### Features (0.7.0)

- Recording starts in D and ends in P. If the gear cannot be read it starts when the car moves and ends after a long stop.
- A trip summary on screen when you select P (a window if allowed, always a notification), and a notification that offers to merge two trips that belong together.
- Without internet the route is drawn on an empty background, with a note.
- Route coloured by speed (OpenStreetMap) with A and B pins.
- Distance, duration, average and top speed, electricity, fuel, battery, range, total climb/descent (smoothed GPS altitude).
- **Trip merger:** join two records split by a stop. The app *suggests* nearby trips and merges by itself only short stops during which the car was never switched off (up to 15 minutes, set in Settings); it says so when it does. Splitting back is always possible. Break time does not distort the driving average.
- **Timeline:** drag a slider to move the car along the route and see numbers "up to now", "from now on" and "total". Two-handle range selection and 1×/10×/60× playback.
- Electricity split into used, gained (braking) and net.
- Charge and fuel taken in during breaks, with their cost when prices are set. All charges are listed under **Charging**.
- **Navigation:** place search or a tap on the map, home, work and recent places, turn arrows, voice guidance (Turkish and English voices are inside the app, work offline and use the car's navigation channel), a new route when you leave the old one. Works without a key on open services (Photon, Valhalla); with your own free TomTom key in Settings it knows the traffic and suggests places while you type.
- **Instrument cluster:** turn arrow, distance, road, time left and time of arrival on BYD's own card. Off at first; switched on in Settings → Navigation, and needs the ADB permission. Should the app stop, the normal view comes back within about 3 seconds (not yet tried in the car with the app itself).
- **Stops:** routes with up to 10 stops; add, remove, reorder or skip them on the way. After the head unit was off, the app offers to carry on.
- **Telegram:** send a Google Maps link, a location or the name of a saved place to your own bot, and the car asks "Start / Cancel". Saved places are the same in the car and in the bot. See [bot/](bot/README.md).
- **Offline:** download a province, all of Turkey or the area on screen; map, search and routes then work without internet.
- **Dashcam:** from D or R until P; four cameras, files of one minute, 5 GB by default. Flagged clips on hard braking, a knock or the button. A trip shows video and map side by side with one cursor; in P a part of it can be exported as one MP4 with the map, the speed and the time in the corner.
- **Sentry:** in P and with the car off, motion is recorded from 15 seconds before (knocks are only noticed with the car on, its sensor is silent otherwise); protects the 12 V and the main battery and has a time limit. Needs the ADB permission.
- **From afar:** a web page with a password (same network) and Telegram commands.
- **Car screen:** 12 V history, tyre pressure, charging power, the car's and the app's consumption side by side. Shows whatever the car tells.
- Turkish/English UI, no account or cloud.

### Install

1. Download the APK from [Releases](https://github.com/AfroPsycho/BYD-Trip-Tracker/releases/latest), copy it to a USB stick and install it on the head unit.
2. Grant the location permission on first start.
3. Keep BYD's **"Disable background Apps"** switch OFF. BYD resets it on every install or update; restart the head unit once afterwards.

Updates: About → *Check for updates* shows a QR code; scan it with your phone and compare the version. The app never goes online by itself to look for updates. Update APKs must be signed with the same key (see [docs/SIGNING.md](docs/SIGNING.md)).

### Diagnostics report

The *Diagnostics* screen reads which vehicle data this car exposes to an ordinary app (read only). Send the report to the developer if something is wrong with the vehicle data; the chassis number is left out. See [docs/FIRST-RUN.md](docs/FIRST-RUN.md).

### Privacy

No account, ads or analytics. Trips stay on the device. Network traffic is the map; if you use navigation, the search text, position and destination go to the map services (Photon, Valhalla, and TomTom if you enter a key). If you set up the Telegram bot, saved places and the last parking place go to the bot in your own Cloudflare account, and so do the state of the car and a summary of the last drive and charges without places. Routes do not. A video only goes there when you pick it in the chat. The hybrid measurement log on the Diagnostics screen holds no position and leaves the device only when you send it.

### Maps and OpenStreetMap

The map uses OpenStreetMap tiles and shows the credit on screen. OSM's tile server does not allow heavy use; if you distribute the app widely, enter your own tile provider under Settings → Map.

### Build

GitHub Actions builds the APK ([.github/workflows/build.yml](.github/workflows/build.yml)). Locally: JDK 17 and the Android SDK, then `./gradlew assembleDebug`. Core logic tests: `./gradlew :core:test`, or without Gradle `./run-core-tests.sh`.

### License and credits

GPL-3.0-or-later. See [LICENSE](LICENSE) and [AUTHORS](AUTHORS). This project is **written from scratch**; ideas and methods came from community projects such as BYDMate and Trip Recorder NG, no code was taken. The one exception: opening the camera follows OverDrive, MIT licence ([notice](app/src/main/assets/licenses/OverDrive-MIT.txt)).

*Vibe coded by AfroPsycho with Claude (Anthropic).* Not affiliated with or endorsed by BYD.
