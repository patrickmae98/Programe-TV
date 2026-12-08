package com.example.m3utv

import java.io.BufferedInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * Servidor HTTP minimo para enviar la lista desde el movil/PC.
 * Solo debe estar activo mientras se muestra la pantalla de configuracion.
 */
class LocalServer(
    private val onUrl: (String) -> Unit,
    private val onText: (String) -> Unit
) {
    private var server: ServerSocket? = null
    @Volatile private var running = false

    /** Arranca el servidor y devuelve la direccion para mostrar, o null si falla. */
    fun start(): String? {
        var s: ServerSocket? = null
        for (p in 8080..8090) {
            try { s = ServerSocket(p); break } catch (e: IOException) { /* probar siguiente puerto */ }
        }
        if (s == null) return null
        val sock = s
        server = sock
        running = true
        thread(isDaemon = true, name = "m3u-server") {
            while (running) {
                try {
                    val c = sock.accept()
                    thread(isDaemon = true) { handle(c) }
                } catch (e: IOException) {
                    break
                }
            }
        }
        val ip = localIp() ?: return "puerto ${sock.localPort}"
        return "http://$ip:${sock.localPort}"
    }

    fun stop() {
        running = false
        try { server?.close() } catch (e: IOException) { }
        server = null
    }

    private fun localIp(): String? {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) break
        }
        return sb.toString()
    }

    private fun handle(sock: Socket) {
        try {
            sock.use { s ->
                s.soTimeout = 10000
                val input = BufferedInputStream(s.getInputStream())
                val out = s.getOutputStream()

                val requestLine = readLine(input) ?: return
                var len = 0
                while (true) {
                    val h = readLine(input) ?: break
                    if (h.isEmpty()) break
                    if (h.lowercase().startsWith("content-length:")) {
                        len = h.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                }
                val method = requestLine.substringBefore(" ")
                val path = requestLine.substringAfter(" ").substringBefore(" ")

                if (method == "POST" && path == "/load") {
                    if (len > MAX_BODY) {
                        respond(out, 413, page("La lista es demasiado grande. Usa la URL."))
                        return
                    }
                    val body = ByteArray(len)
                    var read = 0
                    while (read < len) {
                        val n = input.read(body, read, len - read)
                        if (n < 0) break
                        read += n
                    }
                    val params = String(body, 0, read, Charsets.UTF_8).split("&")
                        .filter { it.contains("=") }
                        .associate {
                            URLDecoder.decode(it.substringBefore("="), "UTF-8") to
                                URLDecoder.decode(it.substringAfter("="), "UTF-8")
                        }
                    val url = params["url"]?.trim().orEmpty()
                    val text = params["text"]?.trim().orEmpty()
                    when {
                        text.isNotEmpty() -> onText(text)
                        url.isNotEmpty() -> onUrl(url)
                        else -> {
                            respond(out, 400, page("Introduce una URL o pega la lista."))
                            return
                        }
                    }
                    respond(out, 200, page("Enviado. Mira la tele."))
                } else {
                    respond(out, 200, page(null))
                }
            }
        } catch (e: Exception) {
            // conexion cerrada o mal formada: se ignora
        }
    }

    private fun respond(out: OutputStream, code: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val status = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 413 -> "Payload Too Large"; else -> "Error" }
        val head = "HTTP/1.1 $code $status\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun page(message: String?): String {
        val msg = if (message != null) "<p class=\"msg\">$message</p>" else ""
        return """
<!DOCTYPE html>
<html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>M3U TV</title>
<style>
body{font-family:system-ui,sans-serif;background:#101620;color:#eee;max-width:560px;margin:0 auto;padding:24px}
h1{margin-top:0} label{display:block;margin:16px 0 6px;color:#aab}
input,textarea{width:100%;box-sizing:border-box;padding:12px;border-radius:8px;border:1px solid #345;background:#1c273b;color:#fff;font-size:16px}
textarea{height:160px}
button{margin-top:20px;width:100%;padding:14px;border:0;border-radius:8px;background:#3d5afe;color:#fff;font-size:18px}
.msg{background:#1c273b;padding:12px;border-radius:8px;border-left:4px solid #3d5afe}
small{color:#889}
</style></head><body>
<h1>M3U TV</h1>
$msg
<form method="post" action="/load">
<label>URL de tu lista M3U</label>
<input type="url" name="url" placeholder="https://.../lista.m3u">
<label>...o pega aqu&iacute; el contenido de la lista</label>
<textarea name="text" placeholder="#EXTM3U"></textarea>
<button type="submit">Enviar a la TV</button>
</form>
<p><small>Si rellenas las dos cosas, se usa el contenido pegado.</small></p>
</body></html>
""".trimIndent()
    }

    companion object {
        private const val MAX_BODY = 8 * 1024 * 1024
    }
}
