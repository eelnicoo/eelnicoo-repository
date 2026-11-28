package com.eelnicoo.telefono.ring

/**
 * Patrones de vibración para las llamadas.
 *
 * Apple no publica los tiempos exactos de sus vibraciones, así que estos están
 * hechos a oído y se pueden probar uno a uno en Ajustes. Todos usan la
 * amplitud máxima (255) del motor del Pixel, escalada por la intensidad elegida.
 */
object VibrationPatterns {

    class Pattern(
        val id: String,
        val name: String,
        val description: String,
        val timings: LongArray,
        val amplitudes: IntArray,
    )

    /** Instantes (ms) de las notas del tono «Marimba Teléfono» que marcan la vibración. 0 = nota, 1 = acento, 2 = final. */
    private val SYNC_ONSETS = listOf(
        0 to 1, 270 to 0, 540 to 1, 810 to 0, 1080 to 1, 1350 to 0, 1620 to 1,
        1890 to 0, 2160 to 1, 2430 to 0, 2565 to 1, 2700 to 1, 2970 to 2,
    )
    const val RINGTONE_CYCLE_MS = 4050L

    private fun build(vararg segments: Pair<Long, Int>) = segments.toList().let { list ->
        list.map { it.first }.toLongArray() to list.map { it.second }.toIntArray()
    }

    private fun synced(): Pattern {
        val t = ArrayList<Long>()
        val a = ArrayList<Int>()
        var now = 0L
        for ((on, accent) in SYNC_ONSETS) {
            if (on > now) { t += (on - now); a += 0 }
            val dur = when (accent) { 0 -> 60L; 1 -> 95L; else -> 380L }
            t += dur; a += if (accent == 0) 210 else 255
            now = on + dur
        }
        t += (RINGTONE_CYCLE_MS - now); a += 0
        return Pattern(
            "sincronizada", "Sincronizada con el tono",
            "Sigue el ritmo de la marimba, nota a nota",
            t.toLongArray(), a.toIntArray(),
        )
    }

    val CLASSIC: Pattern = build(1000L to 255, 1000L to 0).let { (t, a) ->
        Pattern("clasica", "Clásica (estilo iPhone)", "Zumbido largo y fuerte, pausa, y vuelta a empezar", t, a)
    }

    val ALL: List<Pattern> = listOf(
        CLASSIC,
        synced(),
        build(85L to 255, 110L to 0, 150L to 255, 855L to 0).let { (t, a) ->
            Pattern("latido", "Latido", "Dos golpes, como un corazón", t, a)
        },
        build(160L to 255, 140L to 0).let { (t, a) ->
            Pattern("rapida", "Rápida", "Pulsos cortos sin parar", t, a)
        },
        build(
            100L to 255, 100L to 0, 100L to 255, 100L to 0, 100L to 255, 220L to 0,
            330L to 255, 120L to 0, 330L to 255, 120L to 0, 330L to 255, 220L to 0,
            100L to 255, 100L to 0, 100L to 255, 100L to 0, 100L to 255, 1000L to 0,
        ).let { (t, a) -> Pattern("sos", "S.O.S.", "· · · — — — · · ·", t, a) },
        build(45L to 255, 380L to 0).let { (t, a) ->
            Pattern("staccato", "Staccato", "Toques secos y espaciados", t, a)
        },
    )

    fun byId(id: String?): Pattern = ALL.firstOrNull { it.id == id } ?: CLASSIC

    /** Escala las amplitudes a la intensidad elegida (10-100 %). */
    fun scaled(p: Pattern, intensityPercent: Int): IntArray {
        val f = intensityPercent.coerceIn(10, 100) / 100f
        return IntArray(p.amplitudes.size) { i ->
            val v = p.amplitudes[i]
            if (v == 0) 0 else (v * f).toInt().coerceIn(1, 255)
        }
    }
}
