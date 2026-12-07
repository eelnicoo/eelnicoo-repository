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
        /**
         * Versión con agudos y graves (Android 16, «envelope effects»): además de la fuerza,
         * cada tramo lleva su «sharpness» (0 = grave, 1 = agudo). Si el móvil no lo admite,
         * se usa [timings]/[amplitudes].
         */
        val envelope: List<EnvPoint>? = null,
    )

    /** Un punto de la envolvente: llega a [intensity] y [sharpness] en [durationMs]. */
    class EnvPoint(val intensity: Float, val sharpness: Float, val durationMs: Long)

    /** Un tramo de vibración: de [from] a [to] (0-255) durante [dur] ms, con su agudeza. */
    private class Ev(
        val start: Long, val dur: Long, val from: Int, val to: Int, val sharp: Float,
        /** Si no es null, a mitad del tramo baja hasta esta fuerza y agudeza y vuelve a subir («se tambalea»). */
        val dipAmp: Int? = null, val dipSharp: Float? = null,
    )

    /** Construye a la vez la versión normal (solo fuerza) y la de agudos y graves. */
    private fun fromEvents(id: String, name: String, desc: String, events: List<Ev>, cycle: Long): Pattern {
        val t = ArrayList<Long>(); val a = ArrayList<Int>()
        var now = 0L
        for (e in events) {
            if (e.start > now) { t += e.start - now; a += 0; now = e.start }
            if (e.dipAmp != null) {
                val steps = (e.dur / 25).toInt().coerceAtLeast(2)
                for (i in 0 until steps) {
                    val x = i / (steps - 1f)
                    val v = if (x < 0.5f) e.from + (e.dipAmp - e.from) * (x * 2f) else e.dipAmp + (e.to - e.dipAmp) * ((x - 0.5f) * 2f)
                    t += e.dur / steps; a += v.toInt()
                }
            } else if (e.from == e.to) { t += e.dur; a += e.from }
            else {
                val steps = (e.dur / 25).toInt().coerceAtLeast(1)
                for (i in 0 until steps) {
                    val x = if (steps == 1) 0f else i / (steps - 1f)
                    t += e.dur / steps; a += (e.from + (e.to - e.from) * x).toInt()
                }
            }
            now = e.start + e.dur
        }
        if (cycle > now) { t += cycle - now; a += 0 }

        // Envolvente: cada punto dura al menos 20 ms (lo que exigen los móviles que lo admiten)
        // y todo termina en intensidad 0.
        val env = ArrayList<EnvPoint>()
        now = 0L
        for (e in events) {
            if (e.start - now >= 20) env += EnvPoint(0f, e.sharp, e.start - now)
            val up = 20L
            val body = e.dur - 2 * up
            env += EnvPoint(envI(e.from), e.sharp, up)
            if (e.dipAmp != null && body >= 40) {
                env += EnvPoint(envI(e.dipAmp), e.dipSharp ?: e.sharp, body / 2)
                env += EnvPoint(envI(e.to), e.sharp, body - body / 2)
                env += EnvPoint(0f, e.sharp, up)
            } else if (body >= 20) {
                env += EnvPoint(envI(e.to), e.sharp, body)
                env += EnvPoint(0f, e.sharp, up)
            } else {
                env += EnvPoint(0f, e.sharp, (e.dur - up).coerceAtLeast(20))
            }
            now = e.start + e.dur
        }
        if (cycle - now >= 20) env += EnvPoint(0f, events.last().sharp, cycle - now)
        return Pattern(id, name, desc, t.toLongArray(), a.toIntArray(), envelope = env)
    }

    // Sin irse a los extremos: cuanto más lejos de la frecuencia propia del motor, más flojo vibra.
    const val AGUDA = 0.68f
    const val GRAVE = 0.4f
    /** Los toquecitos de la pausa, aún más graves. */
    const val TOQUE = 0.3f

    /** En la versión con agudos y graves todo va un 25 % más fuerte (hasta el máximo). */
    private fun envI(amp: Int) = (amp / 255f * 1.25f).coerceAtMost(1f)

    /**
     * La vibración del iPhone tal como la describe el usuario:
     * aguda · 5 rápidas fuertes · aguda · 4 rápidas fuertes · aguda · 4 rápidas fuertes ·
     * aguda final que va a menos. Pulsos cada ~110 ms (lo medido en el vídeo) y luego silencio.
     */
    private fun iphoneDescribed(): Pattern {
        val ev = ArrayList<Ev>()
        fun aguda(start: Long, dur: Long, from: Int, to: Int = from) { ev += Ev(start, dur, from, to, AGUDA) }
        fun golpes(first: Long, count: Int) { for (i in 0 until count) ev += Ev(first + i * 110L, 45, 255, 255, GRAVE) }
        aguda(0, 150, 210)
        golpes(230, 5)
        aguda(775, 375, 215)
        golpes(1230, 4)
        aguda(1665, 270, 215)
        golpes(2015, 4)
        aguda(2450, 655, 230, 60)
        return fromEvents(
            "iphone_v1", "iPhone (versión anterior)",
            "Aguda · 5 golpes · aguda · 4 golpes · aguda · 4 golpes · aguda que va a menos",
            ev, 4520,
        )
    }

    /**
     * La vibración del segundo vídeo de iPhone, medida sobre su audio (más limpio que
     * el primero). Ciclo de 5 s:
     * aguda (0,22 s) · aguda que «se tambalea» (baja de tono y fuerza a la mitad, 0,5 s) ·
     * 5 golpes · aguda (0,3 s) · 4 golpes · aguda larga que va a menos (0,77 s) ·
     * pausa con dos toquecitos suaves y graves en medio.
     * Agudas ≈151 Hz, golpes ≈130 Hz y toques ≈106 Hz en el original.
     */
    private fun iphoneVideo2(): Pattern {
        val ev = ArrayList<Ev>()
        ev += Ev(0, 220, 230, 230, AGUDA)
        ev += Ev(245, 500, 230, 230, AGUDA, dipAmp = 110, dipSharp = GRAVE)
        listOf(885L to 235, 997L to 185, 1110L to 205, 1222L to 235, 1335L to 220)
            .forEach { (st, amp) -> ev += Ev(st, 50, amp, amp, GRAVE) }
        ev += Ev(1555, 305, 240, 240, AGUDA)
        listOf(2010L to 225, 2125L to 240, 2230L to 220, 2340L to 240)
            .forEach { (st, amp) -> ev += Ev(st, 50, amp, amp, GRAVE) }
        ev += Ev(2455, 765, 235, 60, AGUDA)
        // Los «toques por en medio» de la pausa
        ev += Ev(4345, 40, 165, 165, TOQUE)
        ev += Ev(4795, 40, 165, 165, TOQUE)
        return fromEvents(
            "iphone", "iPhone",
            "Aguda · aguda que se tambalea · 5 golpes · aguda · 4 golpes · aguda que va a menos · dos toques en la pausa",
            ev, 5000,
        )
    }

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
            "iphone_original", "iPhone (medida del vídeo)",
            "La primera versión, medida pulso a pulso sobre el audio del vídeo",
            t.toLongArray(), a.toIntArray(),
        )
    }
    private const val IPHONE_CYCLE_MS = 5200L

    val IPHONE: Pattern = iphoneVideo2()
    val IPHONE_V1: Pattern = iphoneDescribed()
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
        IPHONE_V1,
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
