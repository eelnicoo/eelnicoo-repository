package com.eelnicoo.telefono.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray

/** Ajustes de la app. Todo se guarda en el propio móvil (SharedPreferences). */
class Prefs private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("ajustes", Context.MODE_PRIVATE)

    /** Cambia cada vez que se toca un ajuste, para que la interfaz se refresque. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private fun bump() { _version.value++ }

    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)
    private fun setBool(key: String, v: Boolean) { sp.edit().putBoolean(key, v).apply(); bump() }

    // --- Timbre ---
    /** Vibración cuando el móvil está en modo sonido (suena y vibra). */
    var vibrationPatternRing: String
        get() = sp.getString("vib_pattern_ring", "tono")!!
        set(v) { sp.edit().putString("vib_pattern_ring", v).apply(); bump() }

    /** Vibración cuando el móvil está en modo vibración. */
    var vibrationPatternSilent: String
        get() = sp.getString("vib_pattern_silent", "iphone")!!
        set(v) { sp.edit().putString("vib_pattern_silent", v).apply(); bump() }

    var vibrationIntensity: Int
        get() = sp.getInt("vib_intensity", 100)
        set(v) { sp.edit().putInt("vib_intensity", v).apply(); bump() }

    var vibrateWhenRinging: Boolean
        get() = bool("vib_ring", true)
        set(v) = setBool("vib_ring", v)

    var vibrateWhenSilent: Boolean
        get() = bool("vib_silent", true)
        set(v) = setBool("vib_silent", v)

    /** null = tono propio de la app; "system" = tono del sistema; otro = URI elegida. */
    var ringtoneUri: String?
        get() = sp.getString("ringtone_uri", null)
        set(v) { sp.edit().putString("ringtone_uri", v).apply(); bump() }

    var ringtoneName: String
        get() = sp.getString("ringtone_name", "Marimba Teléfono")!!
        set(v) { sp.edit().putString("ringtone_name", v).apply(); bump() }

    /** Agudos y graves en la vibración (Android 16, si el móvil lo admite). */
    var hdVibration: Boolean
        get() = bool("hd_vibration", false)
        set(v) = setBool("hd_vibration", v)

    /** Vibración propia (un zumbido corto) para las notificaciones de las apps. */
    var notificationVibration: Boolean
        get() = bool("notif_vibration", false)
        set(v) = setBool("notif_vibration", v)

    /** Cuánto espera la vibración de notificaciones para ir a la vez que su sonido (ms). */
    var notificationVibrationDelay: Int
        get() = sp.getInt("notif_vib_delay", 300)
        set(v) { sp.edit().putInt("notif_vib_delay", v).apply(); bump() }

    /** En modo vibración, el altavoz acompaña muy bajito a la vibración (el zumbido del motor). */
    var vibrationSound: Boolean
        get() = bool("vib_sound", true)
        set(v) = setBool("vib_sound", v)

    /** Volumen de ese zumbido, de 1 a 100 (35: casi no se oye). */
    var vibrationSoundLevel: Int
        get() = sp.getInt("vib_sound_level", 35)
        set(v) { sp.edit().putInt("vib_sound_level", v).apply(); bump() }

    var flipToSilence: Boolean
        get() = bool("flip_silence", true)
        set(v) = setBool("flip_silence", v)

    // --- Filtro de llamadas ---
    var silenceUnknown: Boolean
        get() = bool("silence_unknown", false)
        set(v) = setBool("silence_unknown", v)

    var repeatedCalls: Boolean
        get() = bool("repeated_calls", true)
        set(v) = setBool("repeated_calls", v)

    var blockHidden: Boolean
        get() = bool("block_hidden", false)
        set(v) = setBool("block_hidden", v)

    var quickReplies: List<String>
        get() {
            val raw = sp.getString("quick_replies", null) ?: return DEFAULT_REPLIES
            return runCatching {
                val arr = JSONArray(raw)
                List(arr.length()) { arr.getString(it) }
            }.getOrDefault(DEFAULT_REPLIES)
        }
        set(v) { sp.edit().putString("quick_replies", JSONArray(v).toString()).apply(); bump() }

    // --- Grabación de llamadas ---
    var recordCalls: Boolean
        get() = bool("record_calls", false)
        set(v) = setBool("record_calls", v)

    /** "nunca" (solo a mano), "desconocidos" o "todas". */
    var autoRecord: String
        get() = sp.getString("auto_record", "desconocidos")!!
        set(v) { sp.edit().putString("auto_record", v).apply(); bump() }

    /** Grabar con Shizuku (las dos voces) cuando esté disponible. */
    var useShizuku: Boolean
        get() = bool("rec_shizuku", true)
        set(v) = setBool("rec_shizuku", v)

    var speakerWhenRecording: Boolean
        get() = bool("rec_speaker", false)
        set(v) = setBool("rec_speaker", v)

    var autoAnalyzeRecordings: Boolean
        get() = bool("rec_auto_analyze", true)
        set(v) = setBool("rec_auto_analyze", v)

    /** Contactos que nunca se graban solos (solo si le das tú). Pares número → nombre. */
    var neverRecord: List<Pair<String, String>>
        get() = runCatching {
            val arr = JSONArray(sp.getString("never_record", "[]"))
            List(arr.length()) { arr.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } }
        }.getOrDefault(emptyList())
        set(v) {
            val arr = JSONArray(); v.forEach { (n, name) -> arr.put(JSONArray().put(n).put(name)) }
            sp.edit().putString("never_record", arr.toString()).apply(); bump()
        }

    // --- Experimental ---
    /** Enseñar con la pantalla de Teléfono las llamadas de otras apps (WhatsApp...). */
    var voipCalls: Boolean
        get() = bool("voip_calls", false)
        set(v) = setBool("voip_calls", v)

    // --- IA local ---
    var modelPath: String?
        get() = sp.getString("model_path", null)
        set(v) { sp.edit().putString("model_path", v).apply(); bump() }

    var modelName: String?
        get() = sp.getString("model_name", null)
        set(v) { sp.edit().putString("model_name", v).apply(); bump() }

    /** "cpu" o "gpu". */
    var aiBackend: String
        get() = sp.getString("ai_backend", "cpu")!!
        set(v) { sp.edit().putString("ai_backend", v).apply(); bump() }

    var aiUnloadMinutes: Int
        get() = sp.getInt("ai_unload_min", 2)
        set(v) { sp.edit().putInt("ai_unload_min", v).apply(); bump() }

    var postCallNotes: Boolean
        get() = bool("post_call_notes", true)
        set(v) = setBool("post_call_notes", v)

    var aiDigest: String?
        get() = sp.getString("ai_digest", null)
        set(v) { sp.edit().putString("ai_digest", v).apply(); bump() }

    var aiDigestTime: Long
        get() = sp.getLong("ai_digest_time", 0L)
        set(v) { sp.edit().putLong("ai_digest_time", v).apply(); bump() }

    var onboardingDone: Boolean
        get() = bool("onboarding_done", false)
        set(v) = setBool("onboarding_done", v)

    companion object {
        val DEFAULT_REPLIES = listOf(
            "Ahora no puedo hablar, te llamo en un rato.",
            "Estoy conduciendo, te llamo en cuanto pueda.",
            "¿Me lo cuentas por mensaje?",
            "Estoy en una reunión. Luego te llamo.",
        )

        @Volatile private var instance: Prefs? = null
        fun get(context: Context): Prefs =
            instance ?: synchronized(this) { instance ?: Prefs(context).also { instance = it } }
    }
}
