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

    /**
     * La vibración del vídeo de referencia de un iPhone, medida sobre el audio
     * (cada pulso se oye en la grabación). Ciclo de 5,2 s:
     * golpe fuerte · 7 pulsos · zumbido que crece y decrece · 7 pulsos ·
     * zumbido medio · 5 pulsos · zumbido largo y suave · silencio.
     * Los pulsos van cada ~110 ms y alternan fuerte y flojo, como en el original.
     */
    private fun iphone(): Pattern {
        val t = ArrayList<Long>()
        val a = ArrayList<Int>()
        var now = 0L
        fun at(start: Long) { if (start > now) { t += start - now; a += 0; now = start } }
        fun hit(start: Long, dur: Long, amp: Int) { at(start); t += dur; a += amp; now += dur }
        fun swell(start: Long, dur: Long, low: Int, high: Int) {
            at(start)
            val steps = (dur / 25).toInt()
            for (i in 0 until steps) {
                val x = i / (steps - 1f)
                val tri = 1f - kotlin.math.abs(2f * x - 1f)
                t += 25L; a += (low + (high - low) * tri).toInt()
            }
            now += steps * 25L
        }
        hit(0, 145, 255)
        listOf(220L to 175, 330L to 185, 435L to 205, 545L to 170, 660L to 210, 775L to 165, 875L to 145)
            .forEach { (s, amp) -> hit(s, if (amp >= 200) 40 else 35, amp) }
        swell(935, 375, 170, 255)
        listOf(1330L to 120, 1445L to 135, 1555L to 210, 1670L to 150, 1775L to 210, 1890L to 155, 2000L to 210)
            .forEach { (s, amp) -> hit(s, if (amp >= 200) 40 else 28, amp) }
        hit(2220, 30, 190); hit(2250, 240, 135)
        listOf(2565L to 215, 2680L to 140, 2795L to 210, 2900L to 135, 3010L to 205)
            .forEach { (s, amp) -> hit(s, if (amp >= 200) 38 else 28, amp) }
        hit(3125, 30, 200); hit(3155, 625, 125)
        at(IPHONE_CYCLE_MS)
        return Pattern(
            "iphone", "iPhone (la de tu vídeo)",
            "Golpe, pulsos, zumbido que crece y otro largo. Ciclo de 5,2 s",
            t.toLongArray(), a.toIntArray(),
        )
    }
    private const val IPHONE_CYCLE_MS = 5200L

    val IPHONE: Pattern = iphone()

    val CLASSIC: Pattern = build(1000L to 255, 1000L to 0).let { (t, a) ->
        Pattern("clasica", "Clásica", "Zumbido largo y fuerte, pausa, y vuelta a empezar", t, a)
    }

    val ALL: List<Pattern> = listOf(
        IPHONE,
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

    fun byId(id: String?): Pattern = ALL.firstOrNull { it.id == id } ?: IPHONE

    /** Escala las amplitudes a la intensidad elegida (10-100 %). */
    fun scaled(p: Pattern, intensityPercent: Int): IntArray {
        val f = intensityPercent.coerceIn(10, 100) / 100f
        return IntArray(p.amplitudes.size) { i ->
            val v = p.amplitudes[i]
            if (v == 0) 0 else (v * f).toInt().coerceIn(1, 255)
        }
    }
}
