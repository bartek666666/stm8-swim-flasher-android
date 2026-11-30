package pl.bartek.stm8flash

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager

/**
 * ST-Link V2 / V2-1 w trybie SWIM — port `stlinkv2.c` ze stm8flash (Valentin Dudouyt i in., GPL-2.0)
 * na Android USB Host API. Kolejność komend, rejestry i czasy 1:1 z oryginałem; różnice: timeout transferu
 * zamiast nieskończonego czekania, zapis tylko flash (bez EEPROM / option bytes).
 */
class StLink(private val manager: UsbManager, val device: UsbDevice) : AutoCloseable {
    class SwimException(msg: String) : Exception(msg)

    private lateinit var conn: UsbDeviceConnection
    private lateinit var epOut: UsbEndpoint
    private lateinit var epIn: UsbEndpoint
    private var readBufSize = 6144
    var version = ""; private set

    /** Otwiera USB, wchodzi w SWIM, zatrzymuje CPU (jak `stlink2_open`). */
    fun open() {
        val intf = device.getInterface(0)
        // V2: OUT 0x02 / IN 0x81; V2-1 i V3: OUT 0x01 / IN 0x81
        val outAddr = if (device.productId == PID_V2) 0x02 else 0x01
        var o: UsbEndpoint? = null
        var i: UsbEndpoint? = null
        for (k in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(k)
            if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
            if (ep.address == outAddr) o = ep
            if (ep.address == 0x81) i = ep
        }
        epOut = o ?: throw SwimException("ST-Link: no OUT endpoint")
        epIn = i ?: throw SwimException("ST-Link: no IN endpoint")
        conn = manager.openDevice(device) ?: throw SwimException("USB: cannot open device (permission?)")
        if (!conn.claimInterface(intf, true)) throw SwimException("USB: cannot claim interface")

        cmd(GET_VERSION)
        val v = recv(6)
        val ver = ((v[0].u) shl 8) or v[1].u
        version = "ST-Link v%d, JTAG v%d, SWIM v%d".format((ver shr 12) and 0x3F, (ver shr 6) and 0x3F, ver and 0x3F)

        cmd(GET_CURRENT_MODE)
        val mode = recv(2)[0].u
        when (mode) {
            MODE_DEBUG -> cmd(DEBUG, DEBUG_EXIT)
            MODE_BOOTLOADER, MODE_DFU, MODE_MASS -> cmd(DFU, DFU_EXIT)
        }
        if (mode != MODE_SWIM) cmd(SWIM, SWIM_ENTER)

        cmd(SWIM, SWIM_READBUFSIZE)
        val rb = recv(2)
        readBufSize = (rb[0].u or (rb[1].u shl 8)).takeIf { it > 0 } ?: 6144

        cmd(SWIM, SWIM_READ_CAP, 0x01)
        recv(8)

        swim(SWIM, SWIM_ASSERT_RESET)
        swim(SWIM, SWIM_ENTER_SEQ)
        // maskuj przerwania, dostęp do całej pamięci, priorytet SWIM, zatrzymaj CPU
        writeByte(0xA1, SWIM_CSR)
        swim(SWIM, SWIM_DEASSERT_RESET)
        Thread.sleep(1)
        highSpeed()
    }

    /** Reset MCU (CSR.RST + GEN_RST) — program rusza od nowa. */
    fun reset() {
        writeByte(readByte(SWIM_CSR) or 0x04, SWIM_CSR)
        swim(SWIM, SWIM_GEN_RST)
        Thread.sleep(1)
    }

    override fun close() {
        if (!::conn.isInitialized) return
        try { cmd(SWIM, SWIM_EXIT) } catch (_: Exception) {}
        conn.releaseInterface(device.getInterface(0))
        conn.close()
    }

    fun readRange(start: Int, length: Int, progress: (Int) -> Unit = {}): ByteArray {
        val out = ByteArray(length)
        var done = 0
        while (done < length) {
            val size = minOf(readBufSize, length - done)
            val a = start + done
            swim(SWIM, SWIM_READMEM, hi(size), lo(size), 0x00, ex(a), hi(a), lo(a))
            cmd(SWIM, SWIM_READBUF)
            recvInto(out, done, size)
            done += size
            progress(done * 100 / length)
        }
        return out
    }

    /**
     * Zapis flash blokami (jak `stlink2_swim_write_range` dla FLASH): odczyt obecnej zawartości, zapis tylko
     * zmienionych bloków, tryb szybki dla pustych (same 0x00). [start] musi być na granicy bloku.
     * Zwraca liczbę zapisanych bloków.
     */
    fun writeFlash(dev: Stm8Device, start: Int, data: ByteArray, progress: (Int) -> Unit = {}): Int {
        val blk = dev.blockSize
        require((start - dev.flashStart) % blk == 0) { "start not block-aligned" }
        val rounded = (data.size + blk - 1) / blk * blk
        writeByte(0x00, dev.clkCkdivr)
        writeByte(0x56, dev.flashPukr)                         // odblokowanie pamięci programu
        writeByte(0xAE, dev.flashPukr)

        val current = readRange(start, rounded)
        val buf = current.copyOf()
        System.arraycopy(data, 0, buf, 0, data.size)           // ogon ostatniego bloku = obecna zawartość

        var written = 0
        val blocks = rounded / blk
        for (n in 0 until blocks) {
            val i = n * blk
            var same = true
            var empty = true
            for (j in 0 until blk) {
                if (current[i + j] != buf[i + j]) same = false
                if (current[i + j].toInt() != 0) empty = false
            }
            if (!same) {
                val prgmode = if (empty) 0x10 else 0x01        // fast block programming tylko dla pustego bloku
                // zatrzymaj CPU przed trybem blokowym (reset programowy w trakcie psuje zapis)
                writeByte(readByte(dev.flashDmCsr2) or 0x08, dev.flashDmCsr2)
                writeByte(prgmode, dev.flashCr2)
                val a = start + i
                val block = buf.copyOfRange(i, i + blk)
                swimWithData(block, SWIM, SWIM_WRITEMEM, hi(blk), lo(blk), eh(a), ex(a), hi(a), lo(a))
                Thread.sleep(if (prgmode == 0x10) 3L else 6L)
                var ok = false
                for (r in 0 until 5) {
                    val iapsr = readByte(dev.flashIapsr)
                    if (iapsr and 0x04 != 0) { ok = true; break }   // EOP
                    if (iapsr and 0x01 != 0)
                        throw SwimException("block 0x%04X write protected (UBC) or read-out protection on".format(a))
                    Thread.sleep(10)
                }
                if (!ok) throw SwimException("block 0x%04X: no end-of-programming flag".format(a))
                written++
            }
            progress((n + 1) * 100 / blocks)
        }
        val iapsr = readByte(dev.flashIapsr)
        writeByte(iapsr and 0x0A.inv(), dev.flashIapsr)        // zdejmij PUL/DUL
        return written
    }

    // ---- SWIM: pojedyncze bajty ----

    fun readByte(addr: Int): Int {
        swim(SWIM, SWIM_READMEM, 0x00, 0x01, 0x00, ex(addr), hi(addr), lo(addr))
        cmd(SWIM, SWIM_READBUF)
        return recv(1)[0].u
    }

    private fun writeByte(value: Int, addr: Int) =
        swim(SWIM, SWIM_WRITEMEM, 0x00, 0x01, 0x00, ex(addr), hi(addr), lo(addr), value and 0xFF)

    // przejście na szybki format bitów SWIM (UM0470 3.3)
    private fun highSpeed() {
        var csr = 0
        for (r in 0..10) {
            csr = readByte(SWIM_CSR)
            if (csr and 0x02 != 0) break                        // HSIT
            Thread.sleep(1)
        }
        swim(SWIM, SWIM_RESET)
        if (csr and 0x02 != 0) {
            writeByte(csr or 0x10, SWIM_CSR)
            swim(SWIM, SWIM_SPEED, 1)
        }
    }

    // ---- transport ----

    /** Komenda 16 B; pierwsze bajty [data] dopięte do pakietu komendy, reszta osobnym transferem. */
    private fun cmdWithData(data: ByteArray?, vararg args: Int) {
        val c = ByteArray(16)
        var n = 0
        for (a in args) c[n++] = a.toByte()
        var used = 0
        if (data != null) while (used < data.size && n < 16) c[n++] = data[used++]
        send(c)
        if (data != null && used < data.size) send(data.copyOfRange(used, data.size))
    }

    private fun cmd(vararg args: Int) = cmdWithData(null, *args)

    private fun swim(vararg args: Int) = swimWithData(null, *args)

    /** Komenda SWIM + odpytywanie statusu aż OK; 4 identyczne statusy z rzędu = błąd (jak `swim_cmd_internal`). */
    private fun swimWithData(data: ByteArray?, vararg args: Int) {
        cmdWithData(data, *args)
        var stalls = 0
        var prev: ByteArray? = null
        while (stalls < 4) {
            cmd(SWIM, SWIM_READSTATUS)
            val st = recv(4)
            if (st[0].u == SWIM_OK) return
            if (prev != null && prev.contentEquals(st)) stalls++ else stalls = 0
            prev = st
            Thread.sleep(10)
        }
        val code = prev!![0].u
        throw SwimException(
            if (code == SWIM_NO_RESPONSE) "SWIM error 0x04 — MCU not responding (asleep? touch a key or turn display_always_on ON; check wiring)"
            else "SWIM error 0x%02X".format(code))
    }

    private fun send(b: ByteArray) {
        var off = 0
        while (off < b.size) {
            val n = conn.bulkTransfer(epOut, b, off, b.size - off, TIMEOUT_MS)
            if (n <= 0) throw SwimException("USB write failed")
            off += n
        }
    }

    private fun recv(len: Int): ByteArray = ByteArray(len).also { recvInto(it, 0, len) }

    private fun recvInto(b: ByteArray, at: Int, len: Int) {
        var off = 0
        while (off < len) {
            val n = conn.bulkTransfer(epIn, b, at + off, minOf(len - off, MAX_XFER), TIMEOUT_MS)
            if (n <= 0) throw SwimException("USB read failed")
            off += n
        }
    }

    private val Byte.u get() = toInt() and 0xFF
    private fun eh(x: Int) = (x ushr 24) and 0xFF
    private fun ex(x: Int) = (x shr 16) and 0xFF
    private fun hi(x: Int) = (x shr 8) and 0xFF
    private fun lo(x: Int) = x and 0xFF

    companion object {
        const val VID = 0x0483
        const val PID_V2 = 0x3748
        const val PID_V21 = 0x374B
        fun isStLink(d: UsbDevice) = d.vendorId == VID && (d.productId == PID_V2 || d.productId == PID_V21)

        private const val TIMEOUT_MS = 3000
        private const val MAX_XFER = 16384

        private const val SWIM_CSR = 0x7F80
        private const val SWIM_OK = 0x00
        private const val SWIM_NO_RESPONSE = 0x04

        private const val MODE_DFU = 0x00
        private const val MODE_MASS = 0x01
        private const val MODE_DEBUG = 0x02
        private const val MODE_SWIM = 0x03
        private const val MODE_BOOTLOADER = 0x04

        private const val GET_VERSION = 0xF1
        private const val DEBUG = 0xF2
        private const val DFU = 0xF3
        private const val SWIM = 0xF4
        private const val GET_CURRENT_MODE = 0xF5
        private const val DEBUG_EXIT = 0x21
        private const val DFU_EXIT = 0x07

        private const val SWIM_ENTER = 0x00
        private const val SWIM_EXIT = 0x01
        private const val SWIM_READ_CAP = 0x02
        private const val SWIM_SPEED = 0x03
        private const val SWIM_ENTER_SEQ = 0x04
        private const val SWIM_GEN_RST = 0x05
        private const val SWIM_RESET = 0x06
        private const val SWIM_ASSERT_RESET = 0x07
        private const val SWIM_DEASSERT_RESET = 0x08
        private const val SWIM_READSTATUS = 0x09
        private const val SWIM_WRITEMEM = 0x0A
        private const val SWIM_READMEM = 0x0B
        private const val SWIM_READBUF = 0x0C
        private const val SWIM_READBUFSIZE = 0x0D
    }
}
