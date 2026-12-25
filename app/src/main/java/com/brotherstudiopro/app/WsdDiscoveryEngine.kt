package com.brotherstudiopro.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID

object WsdDiscoveryEngine {

    suspend fun probeDevice(ip: String): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        sb.appendLine("الجهاز: $ip")
        val hits = sendWsDiscoveryProbe()
        sb.appendLine("WSD (UDP 3702): ${if (hits.isEmpty()) "لا يوجد رد مباشر" else hits.joinToString()}")
        val ports = listOf(9100 to "Raw", 631 to "IPP", 80 to "HTTP", 443 to "HTTPS", 21 to "FTP")
        for ((p, label) in ports) {
            sb.appendLine("Port $p ($label): ${if (isPortOpen(ip, p, 1200)) "مفتوح" else "مغلق"}")
        }
        sb.toString()
    }

    private fun sendWsDiscoveryProbe(): List<String> {
        val hits = mutableListOf<String>()
        val msgId = "urn:uuid:${UUID.randomUUID()}"
        val soap = """
            <?xml version="1.0" encoding="utf-8"?>
            <soap:Envelope xmlns:soap="http://www.w3.org/2003/05/soap-envelope"
                           xmlns:wsa="http://schemas.xmlsoap.org/ws/2004/08/addressing"
                           xmlns:wsd="http://schemas.xmlsoap.org/ws/2005/04/discovery">
              <soap:Header>
                <wsa:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</wsa:Action>
                <wsa:MessageID>$msgId</wsa:MessageID>
                <wsa:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</wsa:To>
              </soap:Header>
              <soap:Body>
                <wsd:Probe><wsd:Types>wsdp:Device</wsd:Types></wsd:Probe>
              </soap:Body>
            </soap:Envelope>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        try {
            DatagramSocket().use { sock ->
                sock.soTimeout = 1800
                val group = InetAddress.getByName("239.255.255.250")
                sock.send(DatagramPacket(soap, soap.size, group, 3702))
                val buf = ByteArray(4096)
                val start = System.currentTimeMillis()
                while (System.currentTimeMillis() - start < 1800) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        hits.add(pkt.address.hostAddress ?: "unknown")
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                }
            }
        } catch (_: Exception) {}
        return hits.distinct()
    }

    private fun isPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean =
        try {
            Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs); true }
        } catch (_: Exception) {
            false
        }
}
