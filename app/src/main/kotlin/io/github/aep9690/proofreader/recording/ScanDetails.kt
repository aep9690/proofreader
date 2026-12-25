package io.github.aep9690.proofreader.recording

/** What a recording shows. [id] is stored in meta.json; don't change it. */
enum class ScanType(
    val id: String,
    val label: String,
) {
    EMPTY_BOWL("empty_bowl", "Empty bowl"),
    START("start_of_rise", "Start"),
    RISING("rising", "Rising"),
    DONE("end_of_rise", "Done"),
    OTHER("other", "Other"),
}

/** What the user says about a recording; editable until Stop. */
data class ScanDetails(
    val type: ScanType,
    val notes: String = "",
    val doughWeightG: Double? = null,
    val temperatures: Temperatures = Temperatures(),
    /** Id of the experiment on the To do screen it belongs to; null if none. */
    val experiment: String? = null,
)

/** Measured temperatures, °C; null if not measured. */
data class Temperatures(
    val ambientC: Double? = null,
    val bowlC: Double? = null,
    val doughC: Double? = null,
)

/** The user's judgement that the dough is ready, for example from a poke test. */
data class ReadyMark(
    val appVersion: String,
    /** UTC, ISO 8601. */
    val readyAt: String,
    val notes: String,
    val doughWeightG: Double?,
    val temperatures: Temperatures,
    val experiment: String? = null,
)

/** Reads the number fields of the capture screen. */
object ScanInput {
    /** The lower limit also catches "1,080", which reads as 1.08. */
    private val WEIGHT_G = 50.0..20_000.0
    private val TEMP_F = 30.0..130.0
    private const val F_AT_0_C = 32
    private const val F_PER_C = 1.8

    /** Dough weight in grams, or null if [text] isn't a plausible weight. */
    fun weightG(text: String): Double? = number(text)?.takeIf { it in WEIGHT_G }

    /** Temperature typed in °F, as °C; null if it isn't plausible for dough, a bowl or a kitchen. */
    fun fahrenheitToC(text: String): Double? = number(text)?.takeIf { it in TEMP_F }?.let { (it - F_AT_0_C) / F_PER_C }

    /** Accepts a decimal comma too. */
    private fun number(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()
}
