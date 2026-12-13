package com.maxrave.domain.data.player

/** The output a curve belongs to: what it is stored under ([AudioOutput.key]), and how to name it. */
data class OutputRef(
    val key: String,
    val name: String,
    val kind: AudioOutputKind,
)

fun AudioOutput.toRef(): OutputRef = OutputRef(key, name, kind)

/** An equalizer curve together with where it is stored, so an edit goes back to the curve it was made on. */
data class EqualizerSettings(
    val bandsDb: List<Float>,
    val preampDb: Float,
    /** The AutoEq profile last imported, as [autoEqProfile] writes it, or empty. */
    val autoEqProfile: String,
    /** The output this curve plays on, or null while one curve serves all. Arrives with its curve, never apart. */
    val output: OutputRef? = null,
    /** Whether each output keeps a curve of its own: the switch, and the curve shown under it, always agree. */
    val perOutput: Boolean = false,
    /**
     * False while each output has its own curve and the output in use is not known yet: the shared curve
     * plays, and an edit would have no place to go.
     */
    val editable: Boolean = true,
) {
    /** Where an edit of this curve is stored: an output's key, or null for the shared curve. */
    val target: String? get() = output?.key

    companion object {
        fun parseBands(stored: String): List<Float> = stored.split(",").mapNotNull { it.trim().toFloatOrNull() }

        /** Blank when flat, so "no equalizer" and "an equalizer set to zero" are the same stored state. */
        fun formatBands(bandsDb: List<Float>): String = if (bandsDb.all { it == 0f }) "" else bandsDb.joinToString(",")

        /** Label and gains in one string: the label only shows while the curve still holds exactly those gains. */
        fun autoEqProfile(
            label: String,
            bandsDb: List<Float>,
        ): String = if (label.isBlank()) "" else label + "\n" + bandsDb.joinToString(",")
    }
}
