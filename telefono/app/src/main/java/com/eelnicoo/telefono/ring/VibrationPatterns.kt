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
            "sincronizada", "Sincronizada con la marimba",
            "Sigue nota a nota el tono propio de la app",
            t.toLongArray(), a.toIntArray(), syncWithTone = true,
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

    /**
     * Vibración sincronizada con el tono de iPhone (el audio de 5,46 s que pasó el
     * usuario): un pulso en cada una de sus 27 notas, más largo y fuerte en los
     * acentos, y un final que se apaga poco a poco como el último acorde.
     */
    private fun iphoneTone(): Pattern {
        val t = ArrayList<Long>()
        val a = ArrayList<Int>()
        var now = 0L
        fun at(start: Long) { if (start > now) { t += start - now; a += 0; now = start } }
        fun hit(start: Long, dur: Long, amp: Int) { at(start); t += dur; a += amp; now += dur }
        listOf(
            Triple(280L, 80L, 255), Triple(390L, 40L, 150), Triple(495L, 40L, 170), Triple(615L, 40L, 170),
            Triple(720L, 80L, 255), Triple(835L, 40L, 170), Triple(950L, 40L, 150), Triple(1060L, 40L, 170),
            Triple(1170L, 100L, 225), Triple(1395L, 40L, 170), Triple(1510L, 40L, 150), Triple(1615L, 40L, 170),
            Triple(1730L, 40L, 170), Triple(1845L, 80L, 255), Triple(1955L, 60L, 225), Triple(2070L, 55L, 225),
            Triple(2160L, 40L, 150), Triple(2295L, 80L, 170), Triple(2515L, 55L, 225), Triple(2600L, 40L, 150),
            Triple(2755L, 40L, 170), Triple(2850L, 80L, 255), Triple(2965L, 40L, 170), Triple(3075L, 40L, 170),
            Triple(3185L, 60L, 225), Triple(3300L, 60L, 225),
        ).forEach { (s, d, amp) -> hit(s, d, amp) }
        // Última nota: golpe y cola que se apaga
        hit(3410, 120, 255)
        for (i in 0 until 16) { t += 25L; a += (200 - i * 9); now += 25 }
        at(IPHONE_TONE_CYCLE_MS)
        return Pattern(
            "iphone_tono", "iPhone con tono (sincronizada)",
            "Va nota a nota con tu tono de iPhone. Elige ese audio como tono para que cuadren",
            t.toLongArray(), a.toIntArray(), syncWithTone = true,
        )
    }
    private const val IPHONE_TONE_CYCLE_MS = 5458L

    val IPHONE_TONE: Pattern = iphoneTone()

    val CLASSIC: Pattern = build(1000L to 255, 1000L to 0).let { (t, a) ->
        Pattern("clasica", "Clásica", "Zumbido largo y fuerte, pausa, y vuelta a empezar", t, a)
    }

    val ALL: List<Pattern> = listOf(
        IPHONE_TONE,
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

    fun byId(id: String?, fallback: Pattern = IPHONE): Pattern = ALL.firstOrNull { it.id == id } ?: fallback

    /** Escala las amplitudes a la intensidad elegida (10-100 %). */
    fun scaled(p: Pattern, intensityPercent: Int): IntArray {
        val f = intensityPercent.coerceIn(10, 100) / 100f
        return IntArray(p.amplitudes.size) { i ->
            val v = p.amplitudes[i]
            if (v == 0) 0 else (v * f).toInt().coerceIn(1, 255)
        }
    }
}
