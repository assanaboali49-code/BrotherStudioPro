package com.brotherstudiopro.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

object BrotherPrintEngine {

    suspend fun printRaw9100(ip: String, stream: InputStream, copies: Int = 1, port: Int = 9100): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val data = stream.readBytes()
                repeat(copies.coerceAtLeast(1)) {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(ip, port), 8000)
                        socket.getOutputStream().use { out ->
                            out.write(data)
                            out.flush()
                        }
                    }
                }
                Result.success("تم الإرسال عبر Raw 9100 ($copies نسخة)")
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun printIpp631(ip: String, pdfBytes: ByteArray, copies: Int = 1): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val url = URL("http://$ip:631/ipp/print")
                val header = buildIppHeader(url.toString(), copies)
                val body = header + pdfBytes

                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 8000
                    readTimeout = 20000
                    setRequestProperty("Content-Type", "application/ipp")
                }
                conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                conn.disconnect()
                if (code in 200..299) {
                    Result.success("تم الإرسال عبر IPP 631 (HTTP $code)")
                } else {
                    Result.failure(Exception("فشل IPP 631: HTTP $code"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun buildIppHeader(uri: String, copies: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x02, 0x00, 0x00, 0x02, 0x00, 0x00, 0x00, 0x01))
        out.write(0x01)
        writeAttr(out, 0x47, "attributes-charset", "utf-8")
        writeAttr(out, 0x48, "attributes-natural-language", "en")
        writeAttr(out, 0x45, "printer-uri", uri)
        writeAttr(out, 0x42, "requesting-user-name", "BrotherStudioPro")
        writeAttr(out, 0x49, "document-format", "application/pdf")
        out.write(0x02)
        out.write(0x21)
        val name = "copies".toByteArray(Charsets.UTF_8)
        out.write((name.size shr 8) and 0xFF); out.write(name.size and 0xFF)
        out.write(name)
        out.write(0x00); out.write(0x04)
        val c = copies.coerceIn(1, 99)
        out.write((c ushr 24) and 0xFF); out.write((c ushr 16) and 0xFF)
        out.write((c ushr 8) and 0xFF); out.write(c and 0xFF)
        out.write(0x03)
        return out.toByteArray()
    }

    private fun writeAttr(out: ByteArrayOutputStream, tag: Int, name: String, value: String) {
        out.write(tag)
        val n = name.toByteArray(Charsets.UTF_8)
        val v = value.toByteArray(Charsets.UTF_8)
        out.write((n.size shr 8) and 0xFF); out.write(n.size and 0xFF)
        out.write(n)
        out.write((v.size shr 8) and 0xFF); out.write(v.size and 0xFF)
        out.write(v)
    }
}
