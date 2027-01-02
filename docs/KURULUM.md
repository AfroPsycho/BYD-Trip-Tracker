# Kurulum rehberi (sürüm 0.7.0)

Uygulamayı ilk kez kuran biri için baştan sona adımlar. 1-5 uygulamayı çalıştırır; 6-9 isteğe bağlıdır. Araçtaki adımları **park halindeyken** yapın.

BYD'nin kendi menülerindeki adlar yazılım sürümüne göre değişebilir. Uygulamanın kendi düğmeleri burada yazdığı gibidir.

## 1. APK'yı kurun

1. APK'yı bilgisayara indirin ve USB belleğe kopyalayın.
2. Belleği araca takın, multimedyanın dosya yöneticisinden APK'ya dokunun ve kurun.
3. Eski sürüm varsa **kaldırmayın**, üstüne kurun. Yolculuklarınız ve ayarlarınız kalır.

## 2. Konum izni

1. Uygulamayı açın ve konum iznini verin.
2. Android "Her zaman izin ver" seçeneğini sorarsa onu seçin.
3. **Bu Yolculuk** ekranında "Konum izni her zaman açık değil" uyarısı görürseniz **Uygulama ayarlarını aç** → İzinler → Konum → **Her zaman izin ver**.

## 3. Arka planda çalışma

1. **Ayarlar** → **BYD ayarını aç**.
2. Açılan listede **BYD Trip Tracker** anahtarını **KAPALI** yapın. Bu liste kendiliğinden başlaması *engellenen* uygulamaların listesidir (İngilizcesi "Disable background Apps").
3. Multimedyayı yeniden başlatın.

BYD bu anahtarı her kurulum ve güncellemeden sonra yeniden açar; bu adımı her güncellemede tekrarlayın.

## 4. Pencere izni

**Ayarlar** → **Sürüş sonu penceresi** → **İzin ver** → BYD Trip Tracker'ı açın. Bu izin sürüş özetinin ve Telegram'dan gelen yol tarifinin başka uygulamaların üstünde görünmesini sağlar. İzin yoksa bildirim olarak gelirler.

## 5. Fiyatlar

**Ayarlar** → **Fiyatlar ve kapasite**: kWh ve litre fiyatını yazın. Boş bırakırsanız maliyet gösterilmez.

## 6. Harita

Harita ve yol tarifi anahtarsız çalışır. Trafik bilgisi ve yazarken öneri için ücretsiz TomTom anahtarı girebilirsiniz:

1. Bilgisayarda [developer.tomtom.com](https://developer.tomtom.com) adresinde hesap açın (kredi kartı istemez) ve API anahtarını kopyalayın.
2. Araçta **Ayarlar** → **Yol tarifi** → **TomTom anahtarı** alanına yazın, **Anahtarı dene**'ye basın. "Anahtar çalışıyor." görünmeli.
3. **Sesi dene**'ye basın. "300 metre sonra sağa dönün" gibi bir cümle duymalısınız.

**Yolda internet kesilirse:** Yol tarifi başlayınca rota ve haritanın o rotaya gereken dar şeridi araca alınır, tarif internetsiz sürer. Sizin bir şey yapmanız gerekmez; saklananlar 24 saat sonra silinir. Uzun bir yola çıkarken tarifi internet varken başlatın.

## 7. Telegram botu

Bilgisayarda ya da telefonda, bir kez yapılır. Araca Telegram kurulmaz.

**Botu oluşturun**

1. Telegram'da **@BotFather** sohbetini açın, `/newbot` yazın.
2. Bota bir ad, sonra `bot` ile biten bir kullanıcı adı verin.
3. BotFather'ın verdiği anahtarı kopyalayın. Bu anahtar bir şifredir: GitHub'a, sohbete ya da ekran görüntüsüne koymayın.

**Botu Cloudflare'e kurun**

4. [bot sayfasındaki](../bot/README.md) **Deploy to Cloudflare** düğmesine basın ve Cloudflare hesabınızla girin.
5. Cloudflare GitHub hesabınızı bağlamanızı ister; botun bir kopyasını oraya koyar.
6. **BOT_TOKEN** alanına BotFather'ın anahtarını yapıştırın, adı `byd-trip-bot` bırakın ve kurulumu başlatın.
7. Bitince size `https://byd-trip-bot.ADINIZ.workers.dev` gibi bir adres verir. Yeni adresin açılması birkaç dakika sürebilir.

**Botu sahiplenin**

8. Bu adresi tarayıcıda açın, **Telegram'da aç** düğmesine, Telegram'da da **Başlat**'a basın. Botu ilk başlatan sahibi olur.

**Aracı eşleştirin**

9. Bot size bir eşleştirme kodu verir. 30 dakika geçerlidir; yenisi için `/arac` yazın.
10. Araçta **Ayarlar** → **Telegram**: **Bot adresi** ve **Eşleştirme kodu** alanlarını doldurup **Eşleştir**'e basın. "Bota bağlı." yazısı görünmeli.

**Kullanın**

- Bota bir Google Maps linki, enlem boylam ya da Telegram konumu gönderin. Araçta pencere açılır: **Başlat** ya da **İptal et**. 30 saniye dokunmazsanız pencere kapanır, konum **Harita** ekranında bekler.
- Araç kapalıysa bot 10 dakika dener. Süreyi `/sure 15` gibi değiştirebilirsiniz.
- **➕ Yeni konum kaydet** ile evi, işi ve istediğiniz yerleri kaydedin; sonra tek düğmeyle gönderin.

**Başkasının da kullanması**

1. Bota `/kisiler` yazın ve **➕ Kişi davet et**'e basın. Bot tek kullanımlık, 24 saat geçerli bir link verir.
2. Linki o kişiye gönderin. Linke basıp Telegram'da **Başlat**'a dokunur.
3. Bot size sorar: **Onayla**. Kişi artık araca konum gönderebilir, aracın yerini ve durumunu görebilir, videoları isteyebilir ve bildirim alır.
4. Çıkarmak için yine `/kisiler`. Ayarları, kayıtlı konumları, sentry'yi ve kişileri yalnızca siz değiştirebilirsiniz.

**Botu 0.7 sürümüne güncelleyin**

Boyut sorusu, konumlu bildirimler ve başka kişilerin kullanması için botun yeni sürümü gerekir. Eski bot yol tarifini göndermeye devam eder. Cloudflare'de yeni bir ayar gerekmez.

1. Bilgisayarda [bot/src/index.js](../bot/src/index.js) sayfasını açın ve **Copy raw file** düğmesine basın.
2. GitHub'da Cloudflare'in oluşturduğu kendi kopyanızı (`byd-trip-bot`) açın → `src` → `index.js` → kalem simgesi.
3. Eski metnin tamamını silin, yenisini yapıştırın, **Commit changes**'e basın. Cloudflare bir iki dakika içinde yeni sürümü kurar. Eşleştirme ve kayıtlı yerler kalır.
4. Telegram'da bota `/kisiler` yazın. **➕ Kişi davet et** düğmesi çıkıyorsa güncellenmiştir.

## 8. Dashcam ve sentry

1. Aracı P'ye alın, **Video** ekranını açın ve **ADB izni iste**'ye basın. Ünitenin sorusunda "her zaman izin ver" kutusunu işaretleyip izin verin. İzin olmadan dashcam uygulamanın içinde çalışmayı dener, sentry ise çalışmaz.
2. Önce **Canlı görüntü**'ye basın. Dört kamerayı görmelisiniz. Görmüyorsanız **Ayarlar** → **Teşhis** → **Kameradan tek kare al** çıktısını gönderin.
3. **Dashcam**'i açın. Ses kaydı kapalı gelir.
4. **Algılamayı dene**'yi açıp aracın çevresinde yürüyün, hassasiyeti ayarlayın, sonra kapatın.
5. **Sentry**'yi açın. Araç kapatıldıktan 30 saniye sonra başlar; en çok 4 saat çalışır. 12 V aküsü 1 dakika 12,8 V altında kalırsa ya da batarya %15'e inerse kendiliğinden durur.
6. İsterseniz **Web arayüzü**'nü açın ve bir parola belirleyin; adres ekranda yazar.

İlk denemeyi yanınızdayken, 30 dakikalık kısa bir parkla yapın.

## 9. Son kontrol

1. Multimedyayı kapatıp açın ve uygulamaya **dokunmadan** iki dakika bekleyin.
2. **Ayarlar** → **Son başlatmalar**: en üstte "multimedyayla kendiliğinden" yazmalı. "uygulama elle açıldı" yazıyorsa 2. ve 3. adımları kontrol edin.
3. D'ye alın, kısa bir tur atın, P'ye alın: yolculuk özeti görünmeli.
4. **Harita** ekranında aracın yeşil oku ve sokak adları görünmeli.
