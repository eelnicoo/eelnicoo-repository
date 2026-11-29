package com.eelnicoo.telefono.ai

import android.content.Context
import com.eelnicoo.telefono.data.CallEntry
import com.eelnicoo.telefono.data.CallNote
import com.eelnicoo.telefono.data.Contact
import com.eelnicoo.telefono.data.Notes
import com.eelnicoo.telefono.data.Phonebook
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

sealed class AssistantAction {
    abstract val label: String
    data class Dial(val number: String, override val label: String) : AssistantAction()
    data class Sms(val number: String, val body: String, override val label: String) : AssistantAction()
}

data class AssistantReply(val text: String, val actions: List<AssistantAction> = emptyList(), val usedAi: Boolean = true)

/** Lo que pendiente de devolver: llamadas perdidas sin respuesta posterior. */
data class Unreturned(val number: String, val name: String?, val count: Int, val last: Long)

/** Las «habilidades» del asistente. Lo sencillo se resuelve sin cargar la IA. */
object Assistant {
    private val es = Locale.forLanguageTag("es-ES")

    // --- Sin IA ---

    /** Llamadas perdidas de los últimos 3 días a las que no has devuelto la llamada. */
    fun unreturned(calls: List<CallEntry>): List<Unreturned> {
        val since = System.currentTimeMillis() - 3 * 24 * 3600_000L
        val out = LinkedHashMap<String, Unreturned>()
        val answeredAfter = HashMap<String, Long>()
        // calls viene de más nueva a más vieja
        for (c in calls) {
            val k = Phonebook.key(c.number)
            if (k.isEmpty()) continue
            if (!c.isMissed) {
                answeredAfter[k] = maxOf(answeredAfter[k] ?: 0L, c.date)
                continue
            }
            if (c.date < since) continue
            if ((answeredAfter[k] ?: 0L) > c.date) continue
            val prev = out[k]
            out[k] = if (prev == null) Unreturned(c.number, c.name, 1, c.date) else prev.copy(count = prev.count + 1)
        }
        return out.values.toList()
    }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(es), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").trim()

    /** «llama a Pablo», «llamar a mamá», «marca a Lucía»… → botón de llamar, sin IA. */
    fun quickIntent(input: String, contacts: List<Contact>): AssistantReply? {
        val m = Regex("^(?:llama(?:r|me)?|marca(?:r)?|telefonea(?:r)?)\\s+(?:a\\s+)?(.+?)[.!?]*$")
            .find(norm(input)) ?: return null
        val who = m.groupValues[1].removePrefix("la ").removePrefix("el ").trim()
        if (who.isEmpty()) return null
        if (who.any { it.isDigit() } && who.count { it.isDigit() } >= 3) {
            val number = who.filter { it.isDigit() || it == '+' }
            return AssistantReply("¿Llamo al ${Phonebook.format(number)}?", listOf(AssistantAction.Dial(number, "Llamar")), false)
        }
        val scored = contacts.mapNotNull { c ->
            val n = norm(c.name)
            val score = when {
                n == who -> 3
                n.startsWith(who) || n.split(" ").any { it == who } -> 2
                n.contains(who) -> 1
                else -> 0
            }
            if (score > 0) c to score else null
        }.sortedByDescending { it.second }
        if (scored.isEmpty()) return AssistantReply("No encuentro a «$who» en tus contactos.", usedAi = false)
        val best = scored.filter { it.second == scored.first().second }.take(3).map { it.first }
        val actions = best.flatMap { c ->
            c.numbers.take(2).map { AssistantAction.Dial(it, if (c.numbers.size > 1) "${c.name} · ${Phonebook.format(it)}" else c.name) }
        }
        val text = if (best.size == 1) "Llamar a ${best.first().name}" else "He encontrado varios. ¿A quién llamo?"
        return AssistantReply(text, actions, false)
    }

    // --- Con IA ---

    private fun dayLabel(t: Long): String {
        val now = Calendar.getInstance()
        val c = Calendar.getInstance().apply { timeInMillis = t }
        val time = SimpleDateFormat("HH:mm", es).format(Date(t))
        val sameYear = now.get(Calendar.YEAR) == c.get(Calendar.YEAR)
        val diff = now.get(Calendar.DAY_OF_YEAR) - c.get(Calendar.DAY_OF_YEAR)
        return when {
            sameYear && diff == 0 -> "hoy $time"
            sameYear && diff == 1 -> "ayer $time"
            sameYear && diff < 7 -> SimpleDateFormat("EEEE HH:mm", es).format(Date(t))
            else -> SimpleDateFormat("d/MM HH:mm", es).format(Date(t))
        }
    }

    private fun typeLabel(c: CallEntry) = when {
        c.isMissed -> "perdida"
        c.isOutgoing -> "saliente"
        else -> "entrante"
    }

    /** Contexto que se le da al modelo: llamadas, contactos frecuentes y notas. Todo local. */
    fun context(ctx: Context, calls: List<CallEntry>, contacts: List<Contact>): String = buildString {
        val now = SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", es).format(Date())
        appendLine("Fecha y hora actual: $now.")
        appendLine()
        appendLine("Llamadas recientes (de la más nueva a la más vieja):")
        calls.take(35).forEach { c ->
            val who = c.name?.let { "$it (${Phonebook.format(c.number)})" } ?: Phonebook.format(c.number).ifBlank { "número oculto" }
            val dur = if (c.durationSec > 0) " · ${(c.durationSec + 59) / 60} min" else ""
            appendLine("- ${dayLabel(c.date)} · $who · ${typeLabel(c)}$dur")
        }
        val freq = calls.filter { it.name != null }.groupingBy { it.name!! }.eachCount()
            .entries.sortedByDescending { it.value }.take(8).map { it.key }
        val favs = (contacts.filter { it.starred }.map { it.name } + freq).distinct().take(10)
        if (favs.isNotEmpty()) {
            appendLine()
            appendLine("Contactos importantes:")
            favs.forEach { name ->
                val n = contacts.firstOrNull { it.name == name }?.numbers?.firstOrNull()
                    ?: calls.firstOrNull { it.name == name }?.number
                appendLine("- $name${n?.let { " (${Phonebook.format(it)})" } ?: ""}")
            }
        }
        val notes = Notes.load(ctx).take(10)
        if (notes.isNotEmpty()) {
            appendLine()
            appendLine("Notas de llamadas:")
            notes.forEach { n ->
                val who = n.name ?: Phonebook.format(n.number)
                val todo = n.todo?.takeIf { !n.done }?.let { " (pendiente: $it)" } ?: ""
                appendLine("- ${dayLabel(n.time)} · $who: ${n.summary ?: n.text}$todo")
            }
        }
    }

    /** Instrucción corta: algunos modelos pequeños hacen poco caso a instrucciones largas de sistema. */
    const val CHAT_SYSTEM = "Eres el asistente de llamadas de la app Teléfono. Funcionas dentro del móvil, sin internet. " +
        "Respondes siempre en español, de tú, en una a tres frases. Usas solo los datos que te pasan; si algo no está en los datos, lo dices."

    /**
     * La pregunta va en el mismo mensaje que los datos (más fiable con modelos
     * pequeños que repartirlo entre sistema e historial). [previous] es la última
     * pregunta y respuesta, para poder hacer preguntas de seguimiento.
     */
    fun chatPrompt(data: String, stats: String, question: String, previous: Pair<String, String>?) = buildString {
        appendLine("DATOS DEL TELÉFONO")
        appendLine(data.trim())
        if (stats.isNotBlank()) {
            appendLine()
            appendLine("ESTADÍSTICAS YA CALCULADAS (son exactas, úsalas en vez de contar tú):")
            appendLine(stats.trim())
        }
        if (previous != null) {
            appendLine()
            appendLine("Antes te preguntó: «${previous.first}» y respondiste: «${previous.second}».")
        }
        appendLine()
        appendLine("PREGUNTA: $question")
        appendLine()
        append(
            "Responde directamente a la PREGUNTA con los datos. No preguntes qué quiere hacer. " +
                "Si conviene llamar a alguien, termina con [[LLAMAR:número]] usando el número exacto de los datos; " +
                "si conviene un SMS, con [[SMS:número|texto]]."
        )
    }

    private val dialRe = Regex("\\[\\[?\\s*LLAMAR\\s*:\\s*([+0-9 ()\\-]{3,})\\s*]]?", RegexOption.IGNORE_CASE)
    private val smsRe = Regex("\\[\\[?\\s*SMS\\s*:\\s*([+0-9 ()\\-]{3,})\\s*\\|\\s*([^\\]]+)]]?", RegexOption.IGNORE_CASE)

    fun parse(text: String, calls: List<CallEntry>, contacts: List<Contact>): AssistantReply {
        fun nameOf(number: String): String {
            val k = Phonebook.key(number)
            return contacts.firstOrNull { c -> c.numbers.any { Phonebook.key(it) == k } }?.name
                ?: calls.firstOrNull { Phonebook.key(it.number) == k }?.name
                ?: Phonebook.format(number)
        }
        val actions = ArrayList<AssistantAction>()
        dialRe.findAll(text).forEach {
            val n = it.groupValues[1].filter { ch -> ch.isDigit() || ch == '+' }
            actions += AssistantAction.Dial(n, "Llamar a ${nameOf(n)}")
        }
        smsRe.findAll(text).forEach {
            val n = it.groupValues[1].filter { ch -> ch.isDigit() || ch == '+' }
            actions += AssistantAction.Sms(n, it.groupValues[2].trim(), "SMS a ${nameOf(n)}")
        }
        val clean = text.replace(dialRe, "").replace(smsRe, "").trim()
        return AssistantReply(clean, actions.distinctBy { it.label })
    }

    /** Resume una nota de llamada y saca la tarea pendiente, si la hay. */
    suspend fun processNote(note: CallNote, use: AiUse = AiUse.BACKGROUND): Pair<String, String?> {
        val who = note.name ?: Phonebook.format(note.number)
        val out = AiManager.generate(
            system = """
Eres el asistente de la app Teléfono. Te paso una nota que el usuario escribió al terminar una llamada.
Contesta en español con exactamente dos líneas, sin nada más:
RESUMEN: una frase corta con lo importante
PENDIENTE: la tarea concreta que tiene que hacer el usuario, o «ninguno»
""".trim(),
            prompt = "Llamada con $who (${dayLabel(note.time)}). Nota: ${note.text}",
            use = use,
            maxTokens = 120,
        )
        val summary = Regex("RESUMEN\\s*:\\s*(.+)", RegexOption.IGNORE_CASE).find(out)?.groupValues?.get(1)?.trim()
            ?: out.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: note.text
        val todo = Regex("PENDIENTE\\s*:\\s*(.+)", RegexOption.IGNORE_CASE).find(out)?.groupValues?.get(1)?.trim()
            ?.trimEnd('.')
            ?.takeUnless { norm(it).startsWith("ningun") || norm(it) == "no" || it.isBlank() }
        return summary to todo
    }

    /** Resumen corto de lo que tienes pendiente (lo prepara mientras el móvil carga). */
    suspend fun digest(ctx: Context, calls: List<CallEntry>, use: AiUse = AiUse.BACKGROUND): String? {
        val missed = unreturned(calls)
        val todos = Notes.load(ctx).filter { it.todo != null && !it.done }.take(6)
        if (missed.isEmpty() && todos.isEmpty()) return null
        val data = buildString {
            if (missed.isNotEmpty()) {
                appendLine("Llamadas perdidas sin devolver:")
                missed.forEach { appendLine("- ${it.name ?: Phonebook.format(it.number)}: ${it.count} vez/veces, la última ${dayLabel(it.last)}") }
            }
            if (todos.isNotEmpty()) {
                appendLine("Tareas que salieron de llamadas:")
                todos.forEach { appendLine("- ${it.name ?: Phonebook.format(it.number)}: ${it.todo}") }
            }
        }
        return AiManager.generate(
            system = "Eres el asistente de la app Teléfono. Con los datos que te paso, escribe en español y de tú 2 o 3 frases que le digan al usuario a quién debería llamar y qué tiene pendiente, empezando por lo más urgente. Sin listas, sin saludos y sin inventar nada.",
            prompt = data,
            use = use,
            maxTokens = 160,
        ).takeIf { it.isNotBlank() }
    }
}
