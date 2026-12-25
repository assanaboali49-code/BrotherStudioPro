package com.brotherstudiopro.app

import android.app.Service
import android.content.Intent
import android.os.Environment
import android.os.IBinder
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class EmbeddedFtpService : Service() {

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running.getAndSet(true)) {
            Thread { runFtpServer(2121) }.start()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun runFtpServer(port: Int) {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "BrotherStudioPro/FTP"
        )
        if (!dir.exists()) dir.mkdirs()
        try {
            serverSocket = ServerSocket(port)
            while (running.get()) {
                val client = serverSocket?.accept() ?: break
                Thread { handleClient(client, dir) }.start()
            }
        } catch (_: Exception) {}
    }

    private fun handleClient(client: Socket, dir: File) {
        try {
            client.use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val writer = PrintWriter(sock.getOutputStream(), true)
                writer.println("220 BrotherStudioPro FTP Ready")
                var pasvServer: ServerSocket? = null
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    val cmd = line.trim()
                    val upper = cmd.uppercase()
                    when {
                        upper.startsWith("USER") -> writer.println("331 OK")
                        upper.startsWith("PASS") -> writer.println("230 Logged in")
                        upper.startsWith("SYST") -> writer.println("215 UNIX Type: L8")
                        upper.startsWith("PWD") -> writer.println("257 \"/\"")
                        upper.startsWith("TYPE") -> writer.println("200 Type set")
                        upper.startsWith("FEAT") -> writer.println("211 End")
                        upper.startsWith("PASV") -> {
                            pasvServer?.close()
                            pasvServer = ServerSocket(0)
                            val p = pasvServer.localPort
                            val ip = (getLocalIpv4() ?: "127.0.0.1").replace('.', ',')
                            writer.println("227 Entering Passive Mode ($ip,${p / 256},${p % 256})")
                        }
                        upper.startsWith("STOR ") -> {
                            val rawName = cmd.substring(5).trim().substringAfterLast('/').substringAfterLast('\\')
                            val safeName = if (rawName.isBlank()) "scan_${System.currentTimeMillis()}.pdf" else rawName
                            val dataSock = pasvServer?.accept()
                            if (dataSock != null) {
                                writer.println("150 Opening data connection")
                                dataSock.use { ds ->
                                    FileOutputStream(File(dir, safeName)).use { fos ->
                                        ds.getInputStream().copyTo(fos)
                                    }
                                }
                                writer.println("226 Transfer complete")
                            } else {
                                writer.println("425 Can't open data connection")
                            }
                            pasvServer?.close()
                            pasvServer = null
                        }
                        upper.startsWith("QUIT") -> { writer.println("221 Bye"); break }
                        else -> writer.println("200 OK")
                    }
                }
            }
        } catch (_: Exception) {}
    }

    companion object {
        fun getLocalIpv4(): String? = try {
            NetworkInterface.getNetworkInterfaces()?.toList()
                ?.flatMap { it.inetAddresses.toList() }
                ?.firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                ?.hostAddress
        } catch (_: Exception) { null }
    }
}
