# İlk çalıştırma ve Teşhis raporu (Türkçe) / First run and diagnostics (English)

## Araçta deneme listesi

1. APK'yı USB ile kurun, uygulamayı açın, **konum iznini** verin (arka plan konumu sorulursa izin verin).
2. BYD'nin **Disable background Apps** anahtarını kapatın, multimedyayı yeniden başlatın.
3. **Bu Yolculuk** ekranında durum "Aracın hareket etmesi bekleniyor" olmalı; GPS sinyali gelince doğruluk (±m) görünür.
4. Kısa bir sürüş yapın (en az birkaç yüz metre). Hız 5 km/s üzerinde ~3 sn kalınca durum "Yolculuk kaydediliyor"a döner; harita aracı izler.
5. Durup birkaç dakika bekleyin, aracı kapatıp açın: **10 dakikadan kısa** süre sonra yolculuk devam etmeli (aynı kayıt). 10 dakikadan uzun beklerseniz kayıt biter.
6. **Yolculuklarım** → kaydı açın: rota, A/B işaretleri, zaman çizgisi, grafikler, GPX/CSV.
7. İki ayrı yolculuk yapıp birleştirmeyi deneyin; sonra **Ayır** ile geri alın.
8. Multimedyayı kapatıp açın: uygulama kendiliğinden başlamalı (Ayarlar → otomatik başlat açıkken).

Sorun görürseniz ekran görüntüsü ve ne yaptığınızı gönderin.

## Teşhis raporu

1. Soldaki menüden **Teşhis** → **Teşhisi çalıştır**. Birkaç saniye sürer.
2. Rapor ekranda görünür ve ayrıca şu dosyaya kaydedilir:
   `Android/data/io.github.afropsycho.bydtriptracker/files/diagnostics/byd-trip-tracker-diagnostics.txt`
   (USB belleğe kopyalayabilirsiniz). **Raporu paylaş** düğmesi de vardır; paylaşım uygulaması yoksa dosyayı USB ile alın.
3. Raporu geliştiriciye gönderin. İçinde araç modeli/yazılım sürümü, görünen BYD paketleri, ADB durumu ve okunabilen/okunamayan araç sınıfları olur. Yolculuklarınızı ve konumunuzu içermez; ancak okunabilen araç değerlerinin o anki halini listeler. Bu değerlerin ne olduğunu önceden bilemediğim için göndermeden önce raporu şöyle bir gözden geçirin.

Rapordaki `missing` satırları da değerlidir: o sınıf bu yazılımda yok demektir. `EXCEPTION SecurityException` izin gerektiğini gösterir; Faz 2'de bunun için aracın kendi ADB köprüsünden geçen yardımcı süreç yazılacaktır.

## Faz 2 teşhisi (yalnızca okuma)

Teşhis ekranında **Faz 2 teşhisi** düğmesi vardır. Bu test, ilk raporda izin hatası veren araç verilerini (yakıt, batarya yüzdesi, hız, vites, motor gücü, 12 V) *izin veren bir bağlam* hilesiyle okumayı dener; ayrıca kamera çerçevesini (`bmmcamera.jar`) ve kadran ekranını kontrol eder. **Yalnızca okur, araca hiçbir komut göndermez** (hiçbir `set`, hiçbir ADB komutu).

Neden önemli: eğer bu yöntem gerçek sayılar döndürürse araç verisini **ADB'siz** okuyabiliriz. Hâlâ `SecurityException` veriyorsa, Faz 2'de ADB yardımcı süreci gerekir.

Çalıştırma (hepsi **park halinde**):

1. **Faz 2 teşhisi**'ne basın, raporu kaydedin/paylaşın (`byd-trip-tracker-diagnostics-phase2.txt`).
2. Mevcut kadran/navigasyon uygulamanız (ör. SealNav) **açıkken** bir kez çalıştırın.
3. O uygulamayı **kaldırıp aracı yeniden başlattıktan sonra** bir kez daha çalıştırın. Böylece kadran ekranını o uygulamanın mı açtığı kesinleşir.
4. Her iki raporu da gönderin.

---

## English

**Car test list:** install via USB, grant location, switch BYD's *Disable background Apps* OFF and restart, drive a few hundred metres (status turns to *Recording a trip*), check an ignition off/on under 10 minutes continues the same trip, open the trip in *Trips*, try merge and split, reboot the head unit and check it starts by itself.

**Diagnostics:** *Diagnostics → Run diagnostics*. The report is shown and saved to `Android/data/io.github.afropsycho.bydtriptracker/files/diagnostics/byd-trip-tracker-diagnostics.txt`; share it or copy it over USB. It contains the car model and software build, visible BYD packages, ADB state and which vehicle classes could or could not be read. It does not include your trips or location, but it lists the current values of whatever car getters could be read, and I cannot know in advance what those are, so glance through it before sending. `missing` lines are useful too, and `SecurityException` means a permission is needed, which phase 2 will handle through the car's ADB bridge.
