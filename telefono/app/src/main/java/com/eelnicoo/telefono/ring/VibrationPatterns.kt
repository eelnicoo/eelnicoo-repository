package com.eelnicoo.telefono.ring

/**
 * Patrones de vibración para las llamadas. Hay uno para el modo sonido y otro
 * para el modo vibración (se eligen por separado en Ajustes).
 *
 * Los dos «iPhone» están medidos sobre grabaciones reales; el resto, a oído.
 * Todos usan hasta la amplitud máxima (255) del motor, escalada por la intensidad.
 */
object VibrationPatterns {

    class Pattern(
        val id: String,
        val name: String,
        val description: String,
        val timings: LongArray,
        val amplitudes: IntArray,
        /** Va nota a nota con un tono: en modo sonido se reinicia cada vez que el tono vuelve a empezar. */
        val syncWithTone: Boolean = false,
    )

    private fun build(vararg segments: Pair<Long, Int>) = segments.toList().let { list ->
        list.map { it.first }.toLongArray() to list.map { it.second }.toIntArray()
    }

    /**
     * La vibración del vídeo de referencia de un iPhone, medida sobre el audio
     * (cada pulso se oye en la grabación). Ciclo de 5,2 s:
     * golpe fuerte · 7 pulsos · zumbido que crece y decrece · 7 pulsos ·
     * zumbido medio · 5 pulsos · zumbido largo que se va apagando · silencio.
     * Los pulsos van cada ~110 ms y alternan fuerte y flojo, como en el original.
     */
    private fun iphone(fadeEnd: Boolean): Pattern {
        val t = ArrayList<Long>()
        val a = ArrayList<Int>()
        var now = 0L
        fun at(start: Long) { if (start > now) { t += start - now; a += 0; now = start } }
        fun hit(start: Long, dur: Long, amp: Int) { at(start); t += dur; a += amp; now += dur }
        fun fade(start: Long, dur: Long, from: Int, to: Int) {
            at(start)
            val steps = (dur / 25).toInt()
            for (i in 0 until steps) {
                // bajada recta y constante, de fuerte a suave, sin llegar a apagarse
                val x = i / (steps - 1f)
                t += 25L; a += (from + (to - from) * x).toInt()
            }
            now += steps * 25L
        }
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
        if (fadeEnd) {
            // Último zumbido largo: de más a menos, poco a poco.
            fade(3125, 655, 230, 70)
        } else {
            // Como en el vídeo: un golpe y luego zumbido suave constante.
            hit(3125, 30, 200); hit(3155, 625, 125)
        }
        at(IPHONE_CYCLE_MS)
        return if (fadeEnd) Pattern(
            "iphone", "iPhone (la de tu vídeo)",
            "Golpe, pulsos, zumbido que crece y uno largo que va de más a menos. Ciclo de 5,2 s",
            t.toLongArray(), a.toIntArray(),
        ) else Pattern(
            "iphone_original", "iPhone (tal cual el vídeo)",
            "Igual, pero el zumbido largo del final va siempre igual de suave",
            t.toLongArray(), a.toIntArray(),
        )
    }
    private const val IPHONE_CYCLE_MS = 5200L

    val IPHONE: Pattern = iphone(fadeEnd = true)
    val IPHONE_ORIGINAL: Pattern = iphone(fadeEnd = false)

    const val TONE_ID = "tono"

    /**
     * Va nota a nota con el tono que tengas puesto: la app analiza el audio
     * (ToneRhythms) y cada pulso se lanza mirando por dónde va el sonido.
     * No tiene tiempos fijos: se calculan para cada tono.
     */
    val TONE: Pattern = Pattern(
        TONE_ID, "Sincronizada con el tono",
        "Va nota a nota con el tono que tengas puesto (la app lo analiza)",
        LongArray(0), IntArray(0), syncWithTone = true,
    )

    val CLASSIC: Pattern = build(1000L to 255, 1000L to 0).let { (t, a) ->
        Pattern("clasica", "Clásica", "Zumbido largo y fuerte, pausa, y vuelta a empezar", t, a)
    }

    val ALL: List<Pattern> = listOf(
        TONE,
        IPHONE,
        IPHONE_ORIGINAL,
        CLASSIC,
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

    fun byId(id: String?, fallback: Pattern = IPHONE): Pattern = when (id) {
        "iphone_tono", "sincronizada" -> TONE // nombres de versiones anteriores
        else -> ALL.firstOrNull { it.id == id } ?: fallback
    }

    /** Escala las amplitudes a la intensidad elegida (10-100 %). */
    fun scaled(p: Pattern, intensityPercent: Int): IntArray = scaled(p.amplitudes, intensityPercent)

    fun scaled(amplitudes: IntArray, intensityPercent: Int): IntArray {
        val f = intensityPercent.coerceIn(10, 100) / 100f
        return IntArray(amplitudes.size) { i ->
            val v = amplitudes[i]
            if (v == 0) 0 else (v * f).toInt().coerceIn(1, 255)
        }
    }
}
