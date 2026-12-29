package de.memoryscan.app.scan

/**
 * Farbanpassung als eine 4x5-Matrix (RGBA, Verschiebung in 0..255).
 * Vorschau und gespeicherte Datei verwenden dieselbe Matrix und sehen deshalb gleich aus.
 * Alle Regler gehen von -1 bis 1, 0 bedeutet unverändert.
 */
data class ColorAdjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val blackWhite: Boolean = false,
) {
    val isNeutral: Boolean get() = this == ColorAdjust()

    fun matrix(): FloatArray {
        val s = if (blackWhite) 0f else 1f + saturation
        val c = if (contrast >= 0) 1f + contrast else 1f + contrast * 0.7f
        val offset = 127.5f * (1f - c) + brightness * 100f
        // Schwarzweiß soll auch mit verschobener Farbtemperatur neutral grau bleiben.
        val w = if (blackWhite) 0f else warmth
        val gains = floatArrayOf(1f + 0.2f * w, 1f, 1f - 0.2f * w)
        val luma = floatArrayOf(0.299f, 0.587f, 0.114f)
        val m = FloatArray(20)
        for (row in 0..2) {
            for (col in 0..2) {
                val saturated = luma[col] * (1f - s) + if (row == col) s else 0f
                m[row * 5 + col] = c * gains[row] * saturated
            }
            m[row * 5 + 4] = offset
        }
        m[18] = 1f
        return m
    }
}
