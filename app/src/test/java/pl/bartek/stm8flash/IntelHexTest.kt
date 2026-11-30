package pl.bartek.stm8flash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class IntelHexTest {
    private val dev = Stm8Device.STM8L052C6

    @Test fun parsesSimpleRecords() {
        val hex = ":0480000082008083F7\n:00000001FF\n"
        val img = IntelHex.parse(hex, dev.flashStart, dev.flashSize)
        assertEquals(0x8000, img.start)
        assertEquals(4, img.dataBytes)
        assertEquals(listOf(0x82, 0x00, 0x80, 0x83), img.data.map { it.toInt() and 0xFF })
    }

    @Test fun rejectsBadChecksum() {
        assertThrows(IntelHex.FormatException::class.java) {
            IntelHex.parse(":0480000082008083F6\n:00000001FF\n", dev.flashStart, dev.flashSize)
        }
    }

    @Test fun rejectsDataOutsideFlash() {
        // 4 B pod 0x1000 (EEPROM)
        assertThrows(IntelHex.FormatException::class.java) {
            IntelHex.parse(":0410000001020304E2\n:00000001FF\n", dev.flashStart, dev.flashSize)
        }
    }

    @Test fun rejectsMissingEof() {
        assertThrows(IntelHex.FormatException::class.java) {
            IntelHex.parse(":0480000082008083F7\n", dev.flashStart, dev.flashSize)
        }
    }

    /** Prawdziwy obraz FW (`make` w katalogu fw) — wektor resetu na 0x8000 zaczyna się od 0x82 (INT). */
    @Test fun parsesFirmwareImage() {
        val f = File(System.getProperty("fw.ihx") ?: "")
        assumeTrue("fw build/trvfw.ihx not built", f.isFile)
        val img = IntelHex.parse(f.readText(), dev.flashStart, dev.flashSize)
        val expected = f.readLines().filter { it.startsWith(":") && it.substring(7, 9) == "00" }
            .sumOf { it.substring(1, 3).toInt(16) }
        assertEquals(expected, img.dataBytes)
        assertEquals(0x8000, img.start)
        assertEquals(0x82, img.data[0].toInt() and 0xFF)
    }
}
