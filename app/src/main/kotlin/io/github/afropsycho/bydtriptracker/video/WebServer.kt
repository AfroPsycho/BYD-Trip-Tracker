// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.Near
import io.github.afropsycho.bydtriptracker.core.video.VideoGroup
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The password of the web pages is kept only as this. */
object WebPassword {
    fun salt(): String = random(16)

    fun hash(password: String, salt: String): String =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt.toByteArray(), 20_000, 256)).encoded
            .joinToString("") { "%02x".format(it) }

    fun random(bytes: Int): String = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
}

/**
 * A small web page for a phone or computer in the same network: the list of recordings, watching,
 * downloading, and the cameras live. Read only, apart from logging in. Only for addresses of the local network.
 */
class WebServer(private val files: VideoFiles, private val config: () -> EngineConfig, private val status: () -> EngineStatus) : Closeable {
    private val socket = ServerSocket(PORT, 8)
    private val pool = Executors.newFixedThreadPool(8)
    private val sessions = LinkedHashSet<String>()
    private var wrong = 0
    private var lockedUntil = 0L

    fun start() {
        Thread({
            while (!socket.isClosed) {
                val s = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                try {
                    pool.execute { s.use { serve(it) } }
                } catch (_: RejectedExecutionException) {
                    s.close()
                }
            }
        }, "web").apply {
            isDaemon = true
            start()
        }
    }

    fun address(): String = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !MOBILE.containsMatchIn(it.name) }
            .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("ap")) 0 else 1 }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.let { "http://${it.hostAddress}:$PORT" } ?: ""
    } catch (_: IOException) {
        ""
    }

    override fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
        }
        pool.shutdownNow()
    }

    private class Request(val method: String, val path: String, val query: String, val headers: Map<String, String>, val body: String)

    /** Only a device of the very network the call came in by, never one behind a router or the mobile network. */
    private fun near(s: Socket): Boolean {
        val a = s.inetAddress
        if (a.isLoopbackAddress) return true
        val own = NetworkInterface.getByInetAddress(s.localAddress) ?: return false
        if (MOBILE.containsMatchIn(own.name)) return false
        return own.interfaceAddresses.any { Near.same(it.address.address, a.address, it.networkPrefixLength.toInt()) }
    }

    private fun serve(s: Socket) {
        try {
            if (!near(s)) return
            s.soTimeout = 15_000
            val r = read(s.getInputStream()) ?: return
            val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
            answer(r, out)
            out.flush()
        } catch (_: IOException) {
        } catch (_: RuntimeException) {
        }
    }

    private fun read(input: InputStream): Request? {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b < 0 || head.length > 16_000) return null
            head.append(b.toChar())
        }
        val lines = head.trim().split("\r\n")
        val first = lines[0].split(' ')
        if (first.size < 2) return null
        val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':', "").trim() }
        val n = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, 2_000)
        val body = ByteArray(n)
        var at = 0
        while (at < n) {
            val k = input.read(body, at, n - at)
            if (k < 0) return null
            at += k
        }
        return Request(first[0], first[1].substringBefore('?'), first[1].substringAfter('?', ""), headers, String(body))
    }

    private fun answer(r: Request, out: OutputStream) {
        val tr = config().lang == "tr"
        if (r.method == "POST" && r.path == "/login") return login(r, out, tr)
        val cookie = r.headers["cookie"].orEmpty().split(';').map { it.trim() }.firstOrNull { it.startsWith("s=") }?.drop(2)
        val known = cookie != null && synchronized(sessions) { cookie in sessions }
        if (r.method != "GET" && r.method != "HEAD") return send(out, 405, "text/plain", ByteArray(0))
        if (!known) return if (r.path == "/") send(out, 200, HTML, loginPage(tr, null)) else send(out, 403, "text/plain", ByteArray(0))
        when {
            r.path == "/" -> send(out, 200, HTML, page(tr))
            r.path == "/list" -> send(out, 200, "application/json", list().toByteArray())
            r.path == "/live.jpg" -> {
                files.wantLook()
                val f = files.live
                if (f.exists() && System.currentTimeMillis() - f.lastModified() < 15_000) send(out, 200, "image/jpeg", f.readBytes()) else send(out, 404, "text/plain", ByteArray(0))
            }
            r.path.startsWith("/v/") -> {
                // Only names of our own form can name a file.
                val c = Clip.parse(r.path.drop(3))
                val f = c?.let { files.file(it) }
                if (f == null || !f.exists()) send(out, 404, "text/plain", ByteArray(0)) else video(r, f, out)
            }
            else -> send(out, 404, "text/plain", ByteArray(0))
        }
    }

    private fun login(r: Request, out: OutputStream, tr: Boolean) {
        val given = r.body.split('&').firstOrNull { it.startsWith("p=") }?.drop(2)?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        val c = config()
        val ok = synchronized(this) {
            if (System.currentTimeMillis() < lockedUntil) {
                null
            } else {
                val right = c.webHash.isNotEmpty() && MessageDigest.isEqual(WebPassword.hash(given, c.salt).toByteArray(), c.webHash.toByteArray())
                if (right) {
                    wrong = 0
                } else if (++wrong >= 8) {
                    wrong = 0
                    lockedUntil = System.currentTimeMillis() + 60_000
                }
                right
            }
        }
        if (ok != true) {
            val why = if (ok == null) (if (tr) "Çok fazla yanlış deneme. Bir dakika bekleyin." else "Too many wrong tries. Wait a minute.") else if (tr) "Parola yanlış." else "Wrong password."
            return send(out, 200, HTML, loginPage(tr, why))
        }
        val id = WebPassword.random(24)
        synchronized(sessions) {
            sessions.add(id)
            if (sessions.size > 20) sessions.remove(sessions.first())
        }
        send(out, 303, "text/plain", ByteArray(0), "Location: /\r\nSet-Cookie: s=$id; HttpOnly; SameSite=Strict; Path=/\r\n")
    }

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray, more: String = "") {
        out.write(
            ("HTTP/1.1 $code ${if (code < 400) "OK" else "No"}\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\nCache-Control: no-store\r\n" +
                "X-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nContent-Security-Policy: default-src 'self' 'unsafe-inline'; form-action 'self'\r\n$more\r\n").toByteArray(),
        )
        out.write(body)
    }

    private fun video(r: Request, f: File, out: OutputStream) {
        val size = f.length()
        val range = Regex("bytes=(\\d*)-(\\d*)").matchEntire(r.headers["range"] ?: "")?.groupValues
        var from = 0L
        var to = size - 1
        if (range != null) {
            val a = range[1].toLongOrNull()
            val b = range[2].toLongOrNull()
            if (a != null) {
                from = a
                if (b != null) to = minOf(b, to)
            } else if (b != null) {
                from = maxOf(0, size - b)
            }
            if (from > to) {
                out.write("HTTP/1.1 416 No\r\nContent-Range: bytes */$size\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
        }
        val down = if (r.query == "d") "Content-Disposition: attachment; filename=\"${f.name}\"\r\n" else ""
        out.write(
            ("HTTP/1.1 ${if (range != null) "206 Partial" else "200 OK"}\r\nContent-Type: video/mp4\r\nAccept-Ranges: bytes\r\nContent-Length: ${to - from + 1}\r\n" +
                (if (range != null) "Content-Range: bytes $from-$to/$size\r\n" else "") + down + "X-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n").toByteArray(),
        )
        if (r.method == "HEAD") return
        RandomAccessFile(f, "r").use { x ->
            x.seek(from)
            val b = ByteArray(64 * 1024)
            var left = to - from + 1
            while (left > 0) {
                val n = x.read(b, 0, minOf(left, b.size.toLong()).toInt())
                if (n < 0) break
                out.write(b, 0, n)
                left -= n
            }
        }
    }

    private fun list(): String {
        val s = status()
        val groups = JSONArray()
        for (g in VideoGroup.of(files.clips())) {
            val first = g.clips.first()
            groups.put(
                JSONObject().put("at", g.startMs).put("ms", g.durationMs).put("kind", if (first.sentry) "s" else first.kind.letter.toString()).put("reason", first.reason.name)
                    .put("files", JSONArray(g.clips.map { it.name })),
            )
        }
        return JSONObject().put("groups", groups).put("mode", s.mode.name).put("used", s.usedBytes).put("free", s.freeBytes).put("volts", s.volts ?: JSONObject.NULL).toString()
    }

    private fun loginPage(tr: Boolean, error: String?): ByteArray = (
        HEAD + "<form method=post action=/login><h1>BYD Trip Tracker</h1>" + (if (error != null) "<p class=e>$error</p>" else "") +
            "<input type=password name=p autofocus placeholder=\"${if (tr) "Parola" else "Password"}\"><button>${if (tr) "Giriş" else "Log in"}</button></form>"
        ).toByteArray()

    private fun page(tr: Boolean): ByteArray {
        val words = if (tr) {
            JSONObject().put("live", "Canlı").put("stop", "Canlıyı kapat").put("sentry", "Sentry").put("flagged", "Bayraklı").put("drives", "Sürüşler").put("kept", "Saklanan").put("none", "Kayıt yok.")
                .put("down", "İndir").put("SHOCK", "Darbe").put("KNOCK", "Darbe").put("MOTION", "Hareket").put("BRAKE", "Sert fren").put("BUTTON", "Düğme").put("NONE", "").put("min", "dk").put("sec", "sn")
        } else {
            JSONObject().put("live", "Live").put("stop", "Stop live").put("sentry", "Sentry").put("flagged", "Flagged").put("drives", "Drives").put("kept", "Kept").put("none", "Nothing recorded.")
                .put("down", "Download").put("SHOCK", "Knock").put("KNOCK", "Knock").put("MOTION", "Motion").put("BRAKE", "Hard braking").put("BUTTON", "Button").put("NONE", "").put("min", "min").put("sec", "s")
        }
        return (HEAD + BODY.replace("WORDS", words.toString()).replace("LANG", if (tr) "tr-TR" else "en-GB")).toByteArray()
    }

    private companion object {
        const val PORT = 8765

        /** The names Android gives to the modem. The page is never offered there. */
        private val MOBILE = Regex("^(rmnet|ccmni|ppp|seth|wwan|tun|v4-)")
        const val HTML = "text/html; charset=utf-8"
        const val HEAD = "<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width\"><title>BYD Trip Tracker</title><style>" +
            "body{font:16px system-ui;background:#101418;color:#e6eaee;max-width:60em;margin:0 auto;padding:1em}button,input,a.b{font:inherit;padding:.6em 1em;border-radius:.5em;border:1px solid #3a4550;" +
            "background:#1b232b;color:inherit;text-decoration:none}video,img{width:100%;border-radius:.5em;background:#000}.r{display:flex;gap:.6em;align-items:center;justify-content:space-between;padding:.5em 0;" +
            "border-bottom:1px solid #262f38}.e{color:#ff8a80}form{display:grid;gap:1em;max-width:20em;margin:20vh auto}h1,h2{font-size:1.2em}.s{opacity:.7}</style>"

        const val BODY = """<h1>BYD Trip Tracker <span class=s id=st></span></h1><p><button id=lb></button></p><img id=li hidden><video id=v controls playsinline hidden></video><div id=l></div><script>
const W=WORDS,$=i=>document.getElementById(i),el=(t,x)=>{const e=document.createElement(t);if(x!=null)e.textContent=x;return e};
let live=false,queue=[];
const dur=m=>m<60000?Math.round(m/1000)+' '+W.sec:Math.round(m/60000)+' '+W.min;
function play(f){queue=f.slice();next()}
function next(){const n=queue.shift();if(!n)return;const v=$('v');v.hidden=false;v.src='/v/'+n;v.play();v.scrollIntoView({block:'nearest'})}
$('v').onended=next;
function tick(){if(!live)return;const i=new Image();i.onload=()=>{$('li').src=i.src;$('li').hidden=false;setTimeout(tick,900)};i.onerror=()=>setTimeout(tick,1500);i.src='/live.jpg?'+Date.now()}
$('lb').textContent=W.live;$('lb').onclick=()=>{live=!live;$('lb').textContent=live?W.stop:W.live;if(!live)$('li').hidden=true;tick()};
fetch('/list').then(r=>r.json()).then(d=>{$('st').textContent=d.mode+(d.volts?' · '+d.volts.toFixed(1)+' V':'');const l=$('l');if(!d.groups.length)l.append(el('p',W.none));
for(const[k,t]of[['s',W.sentry],['f',W.flagged],['k',W.kept],['d',W.drives]]){const g=d.groups.filter(x=>x.kind==k);if(!g.length)continue;l.append(el('h2',t));
for(const x of g){const r=el('div');r.className='r';r.append(el('span',new Date(x.at).toLocaleString('LANG')+' · '+dur(x.ms)+(W[x.reason]?' · '+W[x.reason]:'')));
const s=el('span'),b=el('button','▶');b.onclick=()=>play(x.files);s.append(b);if(x.files.length==1){const a=el('a',W.down);a.className='b';a.href='/v/'+x.files[0]+'?d';s.append(' ',a)}
else{const a=el('button',W.down);a.onclick=()=>x.files.forEach((n,i)=>setTimeout(()=>{const y=el('a');y.href='/v/'+n+'?d';y.click()},i*1200));s.append(' ',a)}r.append(s);l.append(r)}}});
</script>"""
    }
}
