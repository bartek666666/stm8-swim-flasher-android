package pl.bartek.stm8flash

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Operacje na głowicy (wątek tła). Każda: otwarcie SWIM → praca → reset MCU → zamknięcie, żeby głowica
 * po każdej operacji wróciła do normalnej pracy. Zapis tylko flash — option bytes i EEPROM wyłącznie do odczytu.
 */
class Flasher(
    private val manager: UsbManager,
    private val usb: UsbDevice,
    private val dev: Stm8Device,
    private val log: (String) -> Unit,
    private val progress: (Int) -> Unit,
) {
    private fun <T> session(body: (StLink) -> T): T {
        StLink(manager, usb).use { st ->
            st.open()
            log(st.version)
            try {
                return body(st)
            } finally {
                try { st.reset(); log("MCU reset") } catch (e: Exception) { log("reset failed: ${e.message}") }
            }
        }
    }

    fun info() = session { st ->
        val opt = st.readRange(dev.optStart, 256).copyOf(dev.optSize)
        val rop = opt[0].toInt() and 0xFF
        log("SWIM OK — ${dev.name} answers")
        log("ROP (0x4800) = 0x%02X → %s".format(rop, if (rop == 0xAA) "read-out protection OFF" else "read-out protection ON"))
        log("option bytes: " + opt.joinToString(" ") { "%02X".format(it) })
    }

    /** Kopia opt + flash + EEPROM do [baseDir]/RRRRMMDD-HHMMSS/. */
    fun backup(baseDir: File): File = session { st ->
        val dir = File(baseDir, SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()))
        if (!dir.mkdirs()) throw IllegalStateException("cannot create $dir")
        log("reading option bytes…")
        File(dir, "opt.bin").writeBytes(st.readRange(dev.optStart, 256).copyOf(dev.optSize))
        log("reading EEPROM…")
        File(dir, "eeprom.bin").writeBytes(st.readRange(dev.eepromStart, dev.eepromSize))
        log("reading flash (${dev.flashSize / 1024} KB)…")
        File(dir, "flash.bin").writeBytes(st.readRange(dev.flashStart, dev.flashSize, progress))
        log("backup saved: $dir")
        dir
    }

    /** Wgranie obrazu flash + weryfikacja odczytem. */
    fun write(img: HexImage) = session { st ->
        log("writing ${img.dataBytes} bytes at 0x%X (only changed blocks)…".format(img.start))
        val blocks = st.writeFlash(dev, img.start, img.data, progress)
        log("$blocks block(s) of ${dev.blockSize} B programmed")
        log("verifying…")
        val back = st.readRange(img.start, img.data.size, progress)
        val bad = (img.data.indices).firstOrNull { back[it] != img.data[it] }
        if (bad != null) throw StLink.SwimException("verify FAILED at 0x%X".format(img.start + bad))
        log("verify OK (${img.data.size} bytes)")
    }

    fun reset() = session { log("resetting…") }
}
