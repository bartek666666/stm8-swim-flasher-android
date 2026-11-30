package pl.bartek.stm8flash

/** Obraz flash z pliku Intel HEX: [data] zaczyna się od [start], luki wypełnione zerami (jak stm8flash). */
class HexImage(val start: Int, val data: ByteArray, val dataBytes: Int)

object IntelHex {
    class FormatException(msg: String) : Exception(msg)

    /**
     * Parsuje rekordy 00 (dane), 01 (koniec), 02/04 (adres rozszerzony), sprawdza sumy kontrolne.
     * Dane spoza [regionStart, regionStart + regionSize) = błąd (np. plik dla innego układu albo z EEPROM).
     */
    fun parse(text: String, regionStart: Int, regionSize: Int): HexImage {
        val buf = ByteArray(regionSize)
        var base = 0
        var end = 0
        var count = 0
        var eof = false
        for ((n, raw) in text.lineSequence().withIndex()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val ln = n + 1
            if (line[0] != ':' || line.length < 11 || line.length % 2 == 0) throw FormatException("line $ln: not an Intel HEX record")
            val b = try {
                ByteArray((line.length - 1) / 2) { line.substring(1 + it * 2, 3 + it * 2).toInt(16).toByte() }
            } catch (e: NumberFormatException) { throw FormatException("line $ln: bad hex digit") }
            val len = b[0].toInt() and 0xFF
            if (b.size != len + 5) throw FormatException("line $ln: length mismatch")
            if (b.fold(0) { s, x -> s + (x.toInt() and 0xFF) } and 0xFF != 0) throw FormatException("line $ln: checksum error")
            val addr = ((b[1].toInt() and 0xFF) shl 8) or (b[2].toInt() and 0xFF)
            when (b[3].toInt() and 0xFF) {
                0x00 -> {
                    val a = base + addr - regionStart
                    if (a < 0 || a + len > regionSize)
                        throw FormatException("line $ln: data at 0x%X outside flash".format(base + addr))
                    System.arraycopy(b, 4, buf, a, len)
                    if (a + len > end) end = a + len
                    count += len
                }
                0x01 -> { eof = true; break }
                0x02 -> base = (((b[4].toInt() and 0xFF) shl 8) or (b[5].toInt() and 0xFF)) shl 4
                0x04 -> base = (((b[4].toInt() and 0xFF) shl 8) or (b[5].toInt() and 0xFF)) shl 16
                else -> {}                                      // 03/05: adres startu — bez znaczenia dla zapisu
            }
        }
        if (!eof) throw FormatException("missing end-of-file record")
        if (count == 0) throw FormatException("no data")
        return HexImage(regionStart, buf.copyOf(end), count)
    }
}
