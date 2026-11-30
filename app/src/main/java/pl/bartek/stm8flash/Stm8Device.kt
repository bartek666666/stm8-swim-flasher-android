package pl.bartek.stm8flash

/**
 * Parametry układu — jak `stm8_devices[]` w stm8flash (`stm8.c`). Na razie tylko STM8L052C6 (głowica HY368 V3.2);
 * kolejne układy = kolejne wpisy w [ALL].
 */
data class Stm8Device(
    val name: String,
    val flashStart: Int,
    val flashSize: Int,
    val blockSize: Int,
    val eepromStart: Int,
    val eepromSize: Int,
    val optStart: Int,
    val optSize: Int,
    // rejestry (REGS_STM8L)
    val clkCkdivr: Int,
    val flashPukr: Int,
    val flashDukr: Int,
    val flashIapsr: Int,
    val flashCr2: Int,
    val flashDmCsr2: Int,
) {
    companion object {
        val STM8L052C6 = Stm8Device(
            name = "STM8L052C6",
            flashStart = 0x8000, flashSize = 32 * 1024, blockSize = 128,
            eepromStart = 0x1000, eepromSize = 256,
            optStart = 0x4800, optSize = 13,
            clkCkdivr = 0x50C0, flashPukr = 0x5052, flashDukr = 0x5053,
            flashIapsr = 0x5054, flashCr2 = 0x5051, flashDmCsr2 = 0x7F99,
        )
        val ALL = listOf(STM8L052C6)
    }
}
