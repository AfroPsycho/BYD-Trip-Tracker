# APK imzalama (Türkçe) / APK signing (English)

## Neden önemli

Android, bir uygulamayı yalnızca **aynı anahtarla imzalanmış** yeni sürümle yerinde günceller. Anahtarı kaybederseniz ya da her sürümde farklı anahtar kullanırsanız araçta uygulamayı önce silip yeniden kurmanız gerekir (yolculuk geçmişi silinir). Bu yüzden anahtarı **bir kez** üretin, **yedekleyin** ve GitHub'a gizli bilgi (Secrets) olarak ekleyin.

## 1) Anahtarı üretin (bilgisayarınızda, bir kez)

JDK kuruluyken:

```
keytool -genkeypair -v -keystore byd-trip-tracker.jks -alias bydtrip \
  -keyalg RSA -keysize 4096 -validity 36500
```

Sorulan parolayı not alın. Dosyayı (`byd-trip-tracker.jks`) **güvenli bir yere yedekleyin** (parola yöneticisi, şifreli USB). **Depoya eklemeyin**: `.gitignore` zaten `*.jks` dosyalarını dışarıda tutar.

## 2) GitHub Secrets

Depo → Settings → Secrets and variables → Actions → *New repository secret*:

| Ad | Değer |
|---|---|
| `KEYSTORE_BASE64` | `base64 -w0 byd-trip-tracker.jks` çıktısı (macOS: `base64 -i byd-trip-tracker.jks`) |
| `KEYSTORE_PASSWORD` | Anahtar deposu parolası |
| `KEY_ALIAS` | `bydtrip` (isteğe bağlı, varsayılan budur) |
| `KEY_PASSWORD` | Anahtar parolası (isteğe bağlı, varsayılan `KEYSTORE_PASSWORD`) |

## 3) Sürüm yayınlama

```
git tag v0.1.0
git push origin v0.1.0
```

Actions APK'yı imzalar ve Releases sayfasına `BYD-Trip-Tracker-0.1.0.apk` ile `.sha256` dosyasını ekler. Etiketli bir sürüm anahtar olmadan derlenmez (bilerek: yanlış imzalı güncelleme yayınlanmasın).

Anahtar yokken `main` dalındaki derlemeler **debug imzalı** APK üretir ve Actions → Artifacts altında bulunur. Bunlar denemelik içindir; araca bunlarla başlarsanız ileride imzalı sürüme geçerken uygulamayı silip yeniden kurmanız gerekir.

---

## English

Android only updates an app in place when the new APK is signed with the **same key**. Lose the key, or change it, and the car needs an uninstall first (trip history is lost). Generate it once, back it up, and store it as GitHub Secrets.

1. `keytool -genkeypair -v -keystore byd-trip-tracker.jks -alias bydtrip -keyalg RSA -keysize 4096 -validity 36500`. Back the `.jks` up somewhere safe. Never commit it.
2. Add the secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`. `KEY_ALIAS` (default `bydtrip`) and `KEY_PASSWORD` (default: the store password) are optional.
3. `git tag v0.1.0 && git push origin v0.1.0`. Actions signs the APK and attaches it, with its SHA-256, to the release. Tag builds fail on purpose when the key is missing.

Without the key, branch builds produce debug-signed APKs under Actions → Artifacts. Use them for trying only.
