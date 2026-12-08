package lk.pulseping

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.DatagramPacket

internal object DnsProbe {
    private const val DNS_HEADER_LENGTH = 12
    private const val DNS_RESPONSE_FLAG = 0x80
    private const val DNS_PROBE_HOST = "one.one.one.one"

    fun createQuery(queryId: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeShort(queryId)
            output.writeShort(0x0100)
            output.writeShort(1)
            output.writeShort(0)
            output.writeShort(0)
            output.writeShort(0)
            DNS_PROBE_HOST.split('.').forEach { label ->
                val encoded = label.toByteArray(Charsets.US_ASCII)
                output.writeByte(encoded.size)
                output.write(encoded)
            }
            output.writeByte(0)
            output.writeShort(1)
            output.writeShort(1)
        }
        return bytes.toByteArray()
    }

    fun isValidResponse(packet: DatagramPacket, queryId: Int): Boolean {
        if (packet.length < DNS_HEADER_LENGTH) return false
        val responseId = ((packet.data[0].toInt() and 0xff) shl 8) or
            (packet.data[1].toInt() and 0xff)
        return responseId == queryId && (packet.data[2].toInt() and DNS_RESPONSE_FLAG) != 0
    }
}
