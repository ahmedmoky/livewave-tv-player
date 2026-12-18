package tv.mazaj.smartlist

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

/** A tiny web server on the TV: open its address from a computer or phone and send the M3U list. */
class UploadServer(private val ctx: Context, private val onSaved: (Int) -> Unit) {
    var port = 0
        private set
    private var server: ServerSocket? = null

    fun start(): Boolean {
        for (p in 8080..8090) {
            try {
                server = ServerSocket(p)
                port = p
                break
            } catch (e: IOException) { }
        }
        val s = server ?: return false
        Thread {
            while (!s.isClosed) {
                try {
                    val c = s.accept()
                    Thread { handle(c) }.start()
                } catch (e: IOException) {
                    break
                }
            }
        }.start()
        return true
    }

    fun stop() { runCatching { server?.close() } }

    private fun handle(socket: Socket) {
        socket.use { sock ->
            try {
                sock.soTimeout = 20000
                val inp = sock.getInputStream()
                val head = readHead(inp) ?: return
                val lines = head.split("\r\n")
                val parts = lines[0].split(" ")
                val method = parts.getOrElse(0) { "" }
                val path = parts.getOrElse(1) { "/" }
                var len = 0
                for (l in lines) if (l.startsWith("content-length:", ignoreCase = true)) len = l.substringAfter(':').trim().toIntOrNull() ?: 0
                val body = if (len > 0) readBody(inp, len.coerceAtMost(30_000_000)) else ByteArray(0)
                val out = sock.getOutputStream()
                when {
                    method == "GET" && path == "/" -> reply(out, 200, "text/html", PAGE)
                    method == "POST" && path == "/upload" -> saved(out, String(body, Charsets.UTF_8))
                    method == "POST" && path == "/url" -> {
                        val text = runCatching { fetch(String(body, Charsets.UTF_8).trim()) }
                        if (text.isSuccess) saved(out, text.getOrThrow())
                        else reply(out, 400, "text/plain", "تعذّر تحميل الرابط")
                    }
                    else -> reply(out, 404, "text/plain", "not found")
                }
            } catch (e: Exception) { }
        }
    }

    private fun saved(out: java.io.OutputStream, text: String) {
        val n = Store.save(ctx, text)
        if (n > 0) {
            reply(out, 200, "text/plain", n.toString())
            onSaved(n)
        } else reply(out, 400, "text/plain", "الملف لا يحتوي على قنوات")
    }

    private fun readHead(inp: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 16384) {
            val b = inp.read()
            if (b < 0) return null
            sb.append(b.toChar())
            if (sb.endsWith("\r\n\r\n")) return sb.toString()
        }
        return null
    }

    private fun readBody(inp: InputStream, len: Int): ByteArray {
        val bos = ByteArrayOutputStream(len)
        val buf = ByteArray(16384)
        var left = len
        while (left > 0) {
            val r = inp.read(buf, 0, minOf(buf.size, left))
            if (r < 0) break
            bos.write(buf, 0, r)
            left -= r
        }
        return bos.toByteArray()
    }

    private fun reply(out: java.io.OutputStream, code: Int, type: String, text: String) {
        val data = text.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code OK\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(data)
        out.flush()
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        return c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
    }

    companion object {
        const val UA = "VLC/3.0.20 LibVLC/3.0.20"

        /** The TV's address on the Wi-Fi/LAN, or null when it has none. */
        fun localIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()

        private const val PAGE = """<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Smart List TV</title>
<style>body{font-family:sans-serif;background:#0b0b0f;color:#fff;max-width:560px;margin:30px auto;padding:0 16px}
h1{font-size:22px}.box{background:#1f1f27;border-radius:12px;padding:18px;margin:16px 0}
button{font-size:16px;background:#e50914;color:#fff;border:0;border-radius:8px;padding:10px 18px}
input[type=text]{width:100%;box-sizing:border-box;padding:10px;border-radius:8px;border:0;font-size:16px;margin-bottom:10px;direction:ltr}
#msg{margin-top:12px;min-height:22px}</style></head><body>
<h1>Smart List TV</h1>
<div class="box"><b>ارفع ملف القنوات (M3U)</b><br><br><input type="file" id="f" accept=".m3u,.m3u8,.txt"><br><br><button onclick="up()">رفع الملف</button></div>
<div class="box"><b>أو الصق رابط قايمة</b><br><br><input type="text" id="u" placeholder="http://"><button onclick="url()">تحميل من الرابط</button></div>
<div id="msg"></div>
<script>
function show(r){r.text().then(function(t){var m=document.getElementById('msg');m.style.color=r.ok?'#7ddc9a':'#ff7b7b';m.textContent=r.ok?('تم الرفع: '+t+' قناة'):('فشل: '+t)})}
function up(){var f=document.getElementById('f').files[0];if(!f){alert('اختار ملف');return}fetch('/upload',{method:'POST',body:f}).then(show)}
function url(){var u=document.getElementById('u').value.trim();if(!u)return;fetch('/url',{method:'POST',body:u}).then(show)}
</script></body></html>"""
    }
}
