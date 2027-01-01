# BYD Trip Tracker Telegram botu / Telegram bot

[![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/AfroPsycho/BYD-Trip-Tracker/tree/main/bot)

**Türkçe.** Telefondan araca hedef gönderen kişisel bot. Cloudflare Workers'ın ücretsiz planında, sizin hesabınızda çalışır. Adım adım kurulum: [docs/KURULUM.md](../docs/KURULUM.md).

- Google Maps linki (çok duraklı olabilir), enlem boylam, Telegram konumu ya da kayıtlı bir yerin adını yazın.
- Komutlar: `/konumlar`, `/iptal`, `/sure 15`, `/durum`, `/arac` (yeni eşleştirme kodu), `/unut` (her şeyi sil).
- Araç için: `/konum`, `/yolculuk`, `/sarj`, `/bayraklar` (bayraklı videolar), `/sentry`. Video yalnızca siz seçerseniz gönderilir.
- Botu yalnızca sahibi kullanabilir. Botta kayıtlı yerler, son park yeri son gönderilen konum, aracın son durumu, son sürüşün ve son şarjların özeti saklanır; hepsi sizin Cloudflare hesabınızdadır.
- Bot anahtarı yalnızca Cloudflare'de `BOT_TOKEN` gizli değeri olarak durur. GitHub'a, sohbete ya da ekran görüntüsüne koymayın.

**English.** A personal bot that sends destinations from your phone to the car. It runs in your own Cloudflare account on the free plan. The bot speaks Turkish only.

1. In Telegram, open @BotFather, send `/newbot` and keep the token.
2. Press the button above, sign in to Cloudflare and paste the token as `BOT_TOKEN`.
3. Open the address of the new Worker (`….workers.dev`) and press the button there. Whoever starts the bot first owns it.
4. Send `/arac` to the bot, and enter its address and code in the car under Settings → Telegram.

The bot stores your saved places, the last parking place the last destination, the last state of the car and a summary of the last drive and charges, all in your own Cloudflare account.

Tests: `node --test test/*.test.js`
