package com.rideconsole.app.protocol

/** Models and the name codes that identify them (IMPLEMENTATION_NOTES.md section 5). */
enum class BikeModel(
    val displayName: String,
    private val codes: List<String>,
    val isTft: Boolean = false,
    val isElectric: Boolean = false,
    /** Byte 25 is a temperature instead of the start of the consumption (PROTOCOL.md section 10). */
    val sendsTemperature: Boolean = false,
) {
    E_ACCESS("e-ACCESS", listOf("CE"), isTft = true, isElectric = true),
    ACCESS_TFT("Access-TFT Edition", listOf("CS0"), isTft = true),
    BURGMAN_TFT("Burgman Street-TFT Edition", listOf("CS1"), isTft = true),
    ACCESS("Access", listOf("BS4", "AS21")),
    ACCESS_125("Access 125", listOf("AS01", "AS02")),
    BURGMAN("Burgman Street", listOf("AS11", "AS12", "BS11", "BS12", "BS51")),
    AVENIS("Avenis", listOf("BS21", "BS22")),
    BURGMAN_EX("Burgman Street EX", listOf("BS31", "BS32")),
    V_STROM_SX("V-STROM SX", listOf("BM01")),
    GIXXER("GIXXER / GIXXER SF", listOf("BM11")),
    GIXXER_250("GIXXER 250 / SF 250 / FFV", listOf("BM21", "BM22"), sendsTemperature = true),
    UNKNOWN("Unknown model", emptyList());

    companion object {
        fun fromName(name: String): BikeModel =
            entries.firstOrNull { model -> model.codes.any { name.startsWith(it, startIndex = 1) } }
                ?: UNKNOWN
    }
}

/** Everything the Bluetooth name tells us about how to talk to the bike. */
data class BikeProfile(val name: String) {
    val model: BikeModel = BikeModel.fromName(name)

    /** Older consoles: the second character of the name is `A` (PROTOCOL.md section 2). */
    val invertedChecksum: Boolean = name.getOrNull(1) == 'A'

    companion object {
        private val MARKERS = listOf("SC", "SB", "SA")

        /** The scan filter from IMPLEMENTATION_NOTES.md section 2. */
        fun isBikeName(name: String?): Boolean =
            name != null && name.length == 12 && MARKERS.any { it in name }
    }
}
