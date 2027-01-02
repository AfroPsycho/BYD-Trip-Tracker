# Kamera motoru denemeleri (tek araç oturumu)

Dosya: `btt_test.jar` (bu dalda). SHA-256: `23bfafc4dbb46281d27b1fa5dd50654cb795c9a24d4f5b707aa3f6531eea47fa`
Kod: `surum-0.5` dalı, 369ea6c. Kurulum gerekmez, ayar değişmez, araca komut gitmez, Telegram'a bir şey gönderilmez.

Hazırlık: araç P'de, uygulamada Video > Canlı kapalı.

    T=/data/local/tmp/btt_test; mkdir -p $T/v $T/r $T/s     # jar'ı $T altına it
    A=$(pm path io.github.afropsycho.bydtriptracker | head -n1 | sed 's/package://')
    P=io.github.afropsycho.bydtriptracker.video
    run() { CLASSPATH=$T/btt_test.jar:$A app_process /system/bin "$@"; }

Uygulamanın `/data/local/tmp/btt` ve `files/video` klasörlerine dokunma. Yalnızca kendi başlattığın süreci kapat.

## K1. Yoklama: önce bu, her şeyi bir seferde döker (1-2 dk, dosya yazmaz)
`run $P.ProbeTest` ; mikrofon da onaylandıysa `run $P.ProbeTest mic` (ses kaydedilmez, yalnızca en yüksek düzey yazılır).

| Bölüm | Geçti sayılır | Kalırsa |
|---|---|---|
| settings | `brightness=` sayı, hata yok | sarsıntı algılama ADB motorunda kapalı kalır |
| sensors | type 1 için `events` > 50 | aynı |
| wake lock | `held true` | kapalıyken uyuma riski, K4'te bak |
| fill | `mValidCamera = [pano_h]` | alan adları farklı, tam çıktı gerekli |
| open by constructor 0 | `open=true 5120x960` | tam yığın + logcat (bmmcameraserver, avc) |
| camera as the engine does | frames > 30, colours > 1 | colours 1 ise görüntü siyah |
| encoder sizes / encoder fine | `error=''` iki boyutta da | desteklenen en büyük boyutu not et |
| car | gear P, volts dolu, lastikler dolu | boş kalan değerleri not et |

## K2. Motor (40 sn)
`$T/v/config.json`: `{"test":true,"host":"adb","motion":"MEDIUM","shock":"MEDIUM"}` ; `run --nice-name=btt_test $P.SentryMain $T/v`
Geçti: status.json mode TEST, fps >= 15, size dolu, error boş, volts dolu, jolt > 0. Aracın önünde yürüyünce `seen` MOTION, kapı kapanınca SHOCK yazar.
Bu sırada 15 sn aracın kendi 360 görüntüsünü aç ve kapat: araç görüntüsü bozulmamalı, motor en geç 1 dk içinde yeniden fps vermeli. Bozulursa motoru hemen kapat, bu en önemli bulgudur.
Kapatma: config'te `"host":"none"`; 3 sn içinde çıkış kodu 0.

## K3. Kayıt (15 sn, sessiz)
`run $P.RecordTest $T/r` : `FILE ...mp4 boyut` > 1 MB, error boş. Mac'e çekip açıldığını doğrula, sonra sil.

## K4. Araç kapalıyken sentry (10-15 dk, asıl soru)
`$T/s/config.json`: `{"sentry":true,"host":"adb","sentryHours":1,"motion":"MEDIUM","shock":"MEDIUM"}`
Kabuktan kopuk başlat: `trap '' HUP; CLASSPATH=$T/btt_test.jar:$A nohup setsid app_process /system/bin --nice-name=btt_test io.github.afropsycho.bydtriptracker.video.SentryMain $T/s >$T/s.log 2>&1 </dev/null & sleep 3`
Aracı kapat, kilitle, 10 dk sonra çevresinde yürü, aracı aç. Motor 12 V 1 dk 12,8 V altında kalırsa ya da batarya %15'e inerse kendisi durur.
Geçti: `$T/s/engine.log` içinde `sentry on`, çok sayıda `slept` yok, `start` tek (süreç ölmemiş), en az bir FLAGGED klip; `$T/s/volts.csv` gerilimin seyri.
Kalırsa not et: süreç ne zaman öldü (log son satırı), uyudu mu (`slept`), Wi-Fi/hotspot ne zaman gitti.
Araç açılınca sentry kendiliğinden durur; süreci `"host":"none"` ile kapat.

## K5. Başlatma satırı
Parkta 10/10 geçti. Yalnızca araç yeni açıldığında bir kez yinele (ilk 1 dk, sistem yoğunken).

## İlk düzeltme tutmazsa aynı oturumda
1. `fill` boş: K1 `camera list before` çıktısındaki alanlara göre yol seçilir; kurucu + private open() listeye bakmadığı için K1 onu ayrıca dener.
2. Kurucu açıyor ama motor açmıyor: sorun liste denetiminde, kodda sıra değişir; yeni jar 2-3 dk içinde aynı dala konur.
3. `open=false` ya da izin reddi (uid 2000): kabuk kamerayı açamıyor. O zaman soru, uygulama sürecinin araç kapanınca yaşatılıp yaşatılamayacağıdır: kapanışta `logcat` ile uygulamayı kimin, hangi nedenle durdurduğunu al (force-stop, hangi paket) ve `dumpsys deviceidle whitelist`, `cmd appops get io.github.afropsycho.bydtriptracker` çıktısını kaydet (yalnızca oku).
4. Görüntü geliyor ama kodlayıcı hata veriyor: `encoder sizes` çıktısındaki en büyük boyut yeterli.

Bitince: `rm -rf /data/local/tmp/btt_test`, bağlantıyı kes. Paylaşma: kamera görüntüsü, şasi numarası, konum, bot bilgisi.
