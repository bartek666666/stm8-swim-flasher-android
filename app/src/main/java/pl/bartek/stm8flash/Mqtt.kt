package pl.bartek.stm8flash

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket

/** Minimalny klient MQTT 3.1.1: jedno PUBLISH QoS 0 na połączenie (wystarcza do komend Zigbee2MQTT). */
object Mqtt {
    class MqttException(msg: String) : Exception(msg)

    fun publish(host: String, port: Int, user: String, pass: String, topic: String, payload: String) {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 5000)
            s.soTimeout = 5000
            val out = s.getOutputStream()
            val inp = DataInputStream(s.getInputStream())

            val v = ByteArrayOutputStream()
            v.str("MQTT"); v.write(4)                                   // protokół 3.1.1
            var flags = 0x02                                            // clean session
            if (user.isNotEmpty()) flags = flags or 0x80
            if (pass.isNotEmpty()) flags = flags or 0x40
            v.write(flags); v.write(0); v.write(30)                     // keep-alive 30 s
            v.str("stm8flash-" + System.currentTimeMillis() % 100000)
            if (user.isNotEmpty()) v.str(user)
            if (pass.isNotEmpty()) v.str(pass)
            out.write(packet(0x10, v.toByteArray()))

            val ack = ByteArray(4)
            inp.readFully(ack)
            if (ack[0].toInt() != 0x20) throw MqttException("broker: unexpected reply")
            when (ack[3].toInt()) {
                0 -> {}
                4, 5 -> throw MqttException("broker: bad user name or password")
                else -> throw MqttException("broker refused connection (code ${ack[3]})")
            }

            val p = ByteArrayOutputStream()
            p.str(topic); p.write(payload.toByteArray())
            out.write(packet(0x30, p.toByteArray()))
            out.write(byteArrayOf(0xE0.toByte(), 0))                    // DISCONNECT
            out.flush()
        }
    }

    private fun ByteArrayOutputStream.str(s: String) {
        val b = s.toByteArray()
        write(b.size shr 8); write(b.size and 0xFF); write(b)
    }

    private fun packet(type: Int, body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(type)
        var len = body.size
        do {                                                            // długość pozostała: varint
            var d = len % 128
            len /= 128
            if (len > 0) d = d or 0x80
            o.write(d)
        } while (len > 0)
        o.write(body)
        return o.toByteArray()
    }
}
