package com.eelnicoo.telefono.ai

import android.content.Context
import com.eelnicoo.telefono.data.CallEntry
import com.eelnicoo.telefono.data.Contact
import com.eelnicoo.telefono.data.Phonebook
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Lo que has hablado con una persona en un periodo. */
data class PersonStat(
    val key: String,
    val name: String,
    val number: String,
    val calls: Int,
    val outgoing: Int,
    val incoming: Int,
    val missed: Int,
    val seconds: Long,
    val last: Long,
)

/**
 * Las preguntas «de datos» (con quién hablo más, quién me ha llamado, perdidas,
 * cuánto he hablado con alguien...) se contestan aquí, calculando sobre TODO el
 * registro. Es instantáneo, siempre acierta y no hace falta cargar la IA: un
 * modelo pequeño no sabe contar bien cientos de llamadas.
 */
object CallStats {
    private val es = Locale.forLanguageTag("es-ES")
    private const val DAY = 24 * 3600_000L

    fun norm(s: String) = Normalizer.normalize(s.lowercase(es), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[¿?¡!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()

    data class Period(val since: Long, val until: Long, val label: String)

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** «hoy», «ayer», «esta semana», «este mes», «este año», «siempre»... */
    fun period(n: String, default: String): Period {
        val now = System.currentTimeMillis()
        val today = startOfToday()
        val w = " $n "
        val which = when {
            " hoy " in w -> "hoy"
            " ayer " in w -> "ayer"
            Regex(" (ano|anos|anyo|year) ").containsMatchIn(w) -> "ano"
            " mes " in w || " meses " in w -> "mes"
            " semana " in w || " semanas " in w -> "semana"
            Regex(" (siempre|nunca|historia|historial|registro) ").containsMatchIn(w) -> "siempre"
            else -> default
        }
        return when (which) {
            "hoy" -> Period(today, now, "hoy")
            "ayer" -> Period(today - DAY, today, "ayer")
            "semana" -> Period(now - 7 * DAY, now, "en los últimos 7 días")
            "mes" -> Period(now - 30 * DAY, now, "en el último mes")
            "ano" -> Period(now - 365 * DAY, now, "en el último año")
            else -> Period(0, now, "en todo tu registro")
        }
    }

    fun byPerson(calls: List<CallEntry>): List<PersonStat> {
        val map = LinkedHashMap<String, PersonStat>()
        for (c in calls) {
            val k = Phonebook.key(c.number)
            if (k.isEmpty()) continue
            val p = map[k] ?: PersonStat(k, c.displayName, c.number, 0, 0, 0, 0, 0, 0)
            map[k] = p.copy(
                name = if (c.name != null) c.name else p.name,
                calls = p.calls + if (c.isMissed) 0 else 1,
                outgoing = p.outgoing + if (c.isOutgoing) 1 else 0,
                incoming = p.incoming + if (!c.isOutgoing && !c.isMissed) 1 else 0,
                missed = p.missed + if (c.isMissed) 1 else 0,
                seconds = p.seconds + c.durationSec,
                last = maxOf(p.last, c.date),
            )
        }
        return map.values.toList()
    }

    fun duration(sec: Long): String {
        val h = sec / 3600; val m = (sec % 3600) / 60
        return when {
            h > 0 -> "$h h ${m} min"
            m > 0 -> "$m min"
            else -> "$sec s"
        }
    }

    private fun times(n: Int) = if (n == 1) "1 llamada" else "$n llamadas"

    fun whenLabel(t: Long): String {
        val today = startOfToday()
        val hm = SimpleDateFormat("HH:mm", es).format(Date(t))
        return when {
            t >= today -> "hoy a las $hm"
            t >= today - DAY -> "ayer a las $hm"
            t >= today - 6 * DAY -> SimpleDateFormat("EEEE", es).format(Date(t)) + " a las $hm"
            else -> SimpleDateFormat("d 'de' MMMM 'de' yyyy", es).format(Date(t))
        }
    }

    private fun joinNames(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " y " + items.last()
    }

    private fun findPerson(who: String, stats: List<PersonStat>, contacts: List<Contact>): Pair<String, String>? {
        val q = norm(who).removePrefix("la ").removePrefix("el ").trim()
        if (q.isEmpty()) return null
        fun score(name: String): Int {
            val n = norm(name)
            return when {
                n == q -> 3
                n.startsWith(q) || n.split(" ").any { it == q } -> 2
                n.contains(q) -> 1
                else -> 0
            }
        }
        val fromCalls = stats.map { it to score(it.name) }.filter { it.second > 0 }.maxWithOrNull(compareBy({ it.second }, { it.first.calls }))
        if (fromCalls != null) return fromCalls.first.name to fromCalls.first.number
        val c = contacts.map { it to score(it.name) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        return c?.let { it.name to it.numbers.first() }
    }

    /**
     * Intenta contestar sin IA. Devuelve null si la pregunta no es de este tipo.
     * Hace consultas al registro: llamar fuera del hilo principal.
     */
    fun localAnswer(ctx: Context, input: String, contacts: List<Contact>): AssistantReply? {
        val n = norm(input)
        if (n.isEmpty()) return null

        if (Regex("^(hola|holi|buenas|hey|ey|buenos dias|buenas tardes|buenas noches|que tal|hola que tal)( .{0,12})?$").matches(n)) {
            return AssistantReply(
                "¡Hola! Pregúntame por tus llamadas: quién te ha llamado hoy, con quién hablas más, a quién tienes que " +
                    "devolver la llamada o cuánto has hablado con alguien. También puedes decirme «llama a…».",
                usedAi = false,
            )
        }

        val all by lazy { Phonebook.callsSince(ctx, 0) }

        // ¿Con quién he hablado / llamado más?
        val mentionsMost = Regex("\\b(mas|mayor|top|ranking)\\b").containsMatchIn(n)
        val mentionsTalk = Regex("\\b(habl|llam|convers|charl)").containsMatchIn(n)
        if (mentionsMost && mentionsTalk && Regex("\\b(quien|quienes|persona|contacto|contactos|gente)\\b").containsMatchIn(n)) {
            val p = period(n, default = "siempre")
            val stats = byPerson(all.filter { it.date in p.since..p.until })
            if (stats.isEmpty()) return AssistantReply("No tengo llamadas ${p.label}.", usedAi = false)
            val wantsTime = Regex("\\b(tiempo|rato|minutos|horas|hablad|hable|hablo)").containsMatchIn(n)
            val byCalls = stats.sortedWith(compareByDescending<PersonStat> { it.calls }.thenByDescending { it.seconds })
            val byTime = stats.sortedByDescending { it.seconds }
            val list = if (wantsTime) byTime else byCalls
            val lead = list.first()
            val label = p.label.replaceFirstChar { it.uppercase() }
            val sb = StringBuilder()
            if (wantsTime) {
                sb.append("$label, con quien más has hablado es ${lead.name}: ${duration(lead.seconds)} en ${times(lead.calls)}.")
            } else {
                sb.append("$label, con quien más llamadas tienes es ${lead.name}: ${times(lead.calls)} (${duration(lead.seconds)} hablando).")
            }
            val next = list.drop(1).take(2)
            if (next.isNotEmpty()) {
                sb.append(" Le siguen ").append(
                    joinNames(next.map { if (wantsTime) "${it.name} (${duration(it.seconds)})" else "${it.name} (${it.calls})" })
                ).append(".")
            }
            val other = if (wantsTime) byCalls.first() else byTime.first()
            if (other.key != lead.key) {
                sb.append(
                    if (wantsTime) " Aunque a quien más veces has llamado es ${other.name} (${times(other.calls)})."
                    else " Pero con quien más rato has hablado es ${other.name} (${duration(other.seconds)})."
                )
            }
            return AssistantReply(sb.toString(), listOf(AssistantAction.Dial(lead.number, "Llamar a ${lead.name}")), usedAi = false)
        }

        // ¿Quién me ha llamado (hoy / ayer / esta semana)?
        if (Regex("quien(es)? (me )?(ha|han)? ?(llamad|llamo|llamaron)|me (ha|han) llamado|llamadas de (hoy|ayer)|quien llamo").containsMatchIn(n)) {
            val p = period(n, default = "hoy")
            val inc = all.filter { !it.isOutgoing && it.date in p.since..p.until }
            if (inc.isEmpty()) return AssistantReply("${p.label.replaceFirstChar { it.uppercase() }} no te ha llamado nadie.", usedAi = false)
            val stats = byPerson(inc).sortedByDescending { it.last }
            val parts = stats.take(8).map { s ->
                val extra = when {
                    s.missed > 0 && s.calls == 0 -> if (s.missed == 1) "perdida" else "${s.missed} perdidas"
                    s.missed > 0 -> "${s.calls + s.missed}, ${s.missed} perdida${if (s.missed > 1) "s" else ""}"
                    s.calls > 1 -> "${s.calls}"
                    else -> ""
                }
                if (extra.isEmpty()) s.name else "${s.name} ($extra)"
            }
            val more = if (stats.size > 8) " y ${stats.size - 8} más" else ""
            val actions = stats.filter { it.missed > 0 }.take(3).map { AssistantAction.Dial(it.number, "Llamar a ${it.name}") }
            return AssistantReply(
                "${p.label.replaceFirstChar { it.uppercase() }} te ha${if (stats.size > 1) "n" else ""} llamado: ${joinNames(parts)}$more.",
                actions, usedAi = false,
            )
        }

        // Perdidas / a quién tengo que devolver la llamada
        if (Regex("\\b(perdid|devolver|devuelvo|devolverle|sin contestar|no conteste)").containsMatchIn(n)) {
            val un = Assistant.unreturned(Phonebook.recentCalls(ctx, 300))
            if (un.isEmpty()) return AssistantReply("No tienes llamadas perdidas sin devolver de los últimos 3 días.", usedAi = false)
            val parts = un.take(6).map { u ->
                val name = u.name ?: Phonebook.format(u.number)
                "$name (${if (u.count > 1) "${u.count} veces, " else ""}${whenLabel(u.last)})"
            }
            return AssistantReply(
                "Tienes pendiente devolver la llamada a ${joinNames(parts)}.",
                un.take(4).map { AssistantAction.Dial(it.number, "Llamar a ${it.name ?: Phonebook.format(it.number)}") },
                usedAi = false,
            )
        }

        // ¿Cuánto he hablado / cuántas veces he llamado a X?
        Regex("cuant[oa]s? (veces |tiempo |rato |llamadas )?(he |hemos |me ha )?(hablado|llamado|habl|llam)\\w* (con|a|de) (.+)").find(n)?.let { m ->
            val whoRaw = m.groupValues[5]
            val p = period(n, default = "siempre")
            val who = whoRaw.replace(Regex("\\b(hoy|ayer|esta|este|ultimo|ultima|en|el|la|semana|mes|ano|anos|siempre|todo)\\b.*$"), "").trim()
            val stats = byPerson(all.filter { it.date in p.since..p.until })
            val (name, number) = findPerson(who, stats, contacts)
                ?: return AssistantReply("No encuentro a «$who» en tus llamadas ni en tus contactos.", usedAi = false)
            val s = stats.firstOrNull { it.key == Phonebook.key(number) }
            val label = p.label.replaceFirstChar { it.uppercase() }
            if (s == null || (s.calls == 0 && s.missed == 0)) {
                return AssistantReply("$label no has hablado con $name.", listOf(AssistantAction.Dial(number, "Llamar a $name")), usedAi = false)
            }
            val missed = if (s.missed > 0) " Además hay ${s.missed} perdida${if (s.missed > 1) "s" else ""}." else ""
            return AssistantReply(
                "$label has hablado con $name ${times(s.calls)}, ${duration(s.seconds)} en total " +
                    "(${s.outgoing} tuyas y ${s.incoming} suyas).$missed",
                listOf(AssistantAction.Dial(number, "Llamar a $name")), usedAi = false,
            )
        }

        // ¿Cuándo hablé por última vez con X?
        Regex("(ultima|ultimo) (vez|llamada)\\w*.* (con|de|a) (.+)|cuando (fue|hable|llame|me llamo|hablamos)\\w*.* (con|a) (.+)").find(n)?.let { m ->
            val whoRaw = m.groupValues[4].ifEmpty { m.groupValues[7] }
            val stats = byPerson(all)
            val (name, number) = findPerson(whoRaw, stats, contacts)
                ?: return AssistantReply("No encuentro a «$whoRaw» en tus llamadas ni en tus contactos.", usedAi = false)
            val last = all.firstOrNull { Phonebook.key(it.number) == Phonebook.key(number) }
                ?: return AssistantReply("No tienes ninguna llamada con $name en el registro.", listOf(AssistantAction.Dial(number, "Llamar a $name")), usedAi = false)
            val type = when {
                last.isMissed -> "una llamada perdida suya"
                last.isOutgoing -> if (last.durationSec > 0) "le llamaste tú, ${duration(last.durationSec)}" else "le llamaste tú y no lo cogió"
                else -> "te llamó, ${duration(last.durationSec)}"
            }
            return AssistantReply(
                "La última con $name fue ${whenLabel(last.date)}: $type.",
                listOf(AssistantAction.Dial(number, "Llamar a $name")), usedAi = false,
            )
        }
        return null
    }

    /** Resumen ya calculado para dárselo a la IA (así no tiene que contar ella). */
    fun summaryForAi(ctx: Context): String = buildString {
        val all = Phonebook.callsSince(ctx, System.currentTimeMillis() - 365 * DAY)
        listOf(7 to "últimos 7 días", 30 to "último mes", 365 to "último año").forEach { (days, label) ->
            val since = System.currentTimeMillis() - days * DAY
            val st = byPerson(all.filter { it.date >= since })
            if (st.isEmpty()) return@forEach
            val total = st.sumOf { it.calls }
            val byCalls = st.sortedByDescending { it.calls }.take(5).joinToString(", ") { "${it.name} (${it.calls})" }
            val byTime = st.sortedByDescending { it.seconds }.take(5).joinToString(", ") { "${it.name} (${duration(it.seconds)})" }
            appendLine("- $label: $total llamadas. Con más llamadas: $byCalls. Con más tiempo hablando: $byTime.")
        }
    }
}
