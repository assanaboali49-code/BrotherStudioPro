package com.brotherstudiopro.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object BrotherScanEngine {

    enum class Source(val esclValue: String, val duplex: Boolean) {
        PLATEN("Platen", false),
        FEEDER("Feeder", false),
        DUPLEX("Feeder", true)
    }

    data class ScanOutput(val files: List<String>, val protocolUsed: String)

    suspend fun scanEscl(
        context: Context,
        ip: String,
        source: Source,
        colorMode: String = "RGB24",
        dpi: Int = 300
    ): Result<ScanOutput> = withContext(Dispatchers.IO) {
        val cleanIp = ip.removePrefix("http://").removePrefix("https://").trim()
        val bases = listOf("http://$cleanIp", "https://$cleanIp")
        val errors = mutableListOf<String>()
        for (base in bases) {
            val res = tryScanBase(context, cleanIp, base, source, colorMode, dpi)
            if (res.isSuccess) return@withContext res
            errors.add("$base -> ${res.exceptionOrNull()?.message}")
        }
        Result.failure(Exception(errors.joinToString(" | ")))
    }

    private fun tryScanBase(
        context: Context,
        ip: String,
        base: String,
        source: Source,
        colorMode: String,
        dpi: Int
    ): Result<ScanOutput> {
        return try {
            val url = URL("$base/eSCL/ScanJobs")
            val xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <scan:ScanSettings xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm"
                                   xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03">
                    <pwg:Version>2.0</pwg:Version>
                    <scan:Intent>Document</scan:Intent>
                    <scan:InputSource>${source.esclValue}</scan:InputSource>
                    <scan:Duplex>${source.duplex}</scan:Duplex>
                    <scan:ColorMode>$colorMode</scan:ColorMode>
                    <scan:XResolution>$dpi</scan:XResolution>
                    <scan:YResolution>$dpi</scan:YResolution>
                    <pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat>
                </scan:ScanSettings>
            """.trimIndent()

            val conn = openConnection(url).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 7000
                readTimeout = 20000
                setRequestProperty("Content-Type", "text/xml; charset=utf-8")
            }
            conn.outputStream.use { it.write(xml.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_CREATED && code != HttpURLConnection.HTTP_OK) {
                return Result.failure(Exception("HTTP $code"))
            }

            var loc = conn.getHeaderField("Location") ?: return Result.failure(Exception("No Location"))
            if (loc.startsWith("/")) loc = "$base$loc"

            val saved = mutableListOf<String>()
            var page = 0
            var busy = 0
            while (true) {
                val docUrl = URL(if (loc.endsWith("/")) "${loc}NextDocument" else "$loc/NextDocument")
                val docConn = openConnection(docUrl).apply {
                    requestMethod = "GET"
                    connectTimeout = 7000
                    readTimeout = 60000
                }
                when (docConn.responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        busy = 0
                        page++
                        val name = "Brother_${ip.replace('.', '_')}_${System.currentTimeMillis()}_p$page.jpg"
                        saveJpeg(context, name, docConn.inputStream.readBytes())
                        saved.add(name)
                    }
                    HttpURLConnection.HTTP_UNAVAILABLE -> {
                        busy++
                        if (busy > 15) break
                        Thread.sleep(1000)
                    }
                    HttpURLConnection.HTTP_NOT_FOUND, HttpURLConnection.HTTP_NO_CONTENT -> break
                    else -> {
                        if (saved.isEmpty()) return Result.failure(Exception("Doc HTTP ${docConn.responseCode}"))
                        break
                    }
                }
            }
            if (saved.isEmpty()) return Result.failure(Exception("0 pages"))
            Result.success(ScanOutput(saved, "eSCL ($base)"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun openConnection(url: URL): HttpURLConnection {
        val conn = url.openConnection() as HttpURLConnection
        if (conn is HttpsURLConnection) {
            val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            })
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, trustAll, SecureRandom())
            conn.sslSocketFactory = ctx.socketFactory
            conn.setHostnameVerifier { _, _ -> true }
        }
        return conn
    }

    private fun saveJpeg(context: Context, name: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "image/jpeg")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/BrotherStudioPro/Scans")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            uri?.let { context.contentResolver.openOutputStream(it)?.use { out -> out.write(bytes) } }
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BrotherStudioPro/Scans")
            if (!dir.exists()) dir.mkdirs()
            FileOutputStream(File(dir, name)).use { it.write(bytes) }
        }
    }
}
