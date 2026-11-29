package com.eelnicoo.telefono

import android.app.Application
import com.eelnicoo.telefono.ai.AiJobs
import com.eelnicoo.telefono.ai.AiManager
import com.eelnicoo.telefono.call.CallNotifications
import com.eelnicoo.telefono.data.Prefs
import com.eelnicoo.telefono.rec.ShizukuRecorder
import com.eelnicoo.telefono.ring.Ringer
import com.eelnicoo.telefono.ring.ToneRhythms
import kotlin.concurrent.thread

class TelefonoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CallNotifications.createChannels(this)
        AiManager.init(this)
        runCatching { ShizukuRecorder.init(this) }
        AiJobs.schedulePeriodic(this)
        // Deja analizado el tono actual para que la vibración sincronizada esté lista al primer timbre.
        thread(name = "analiza-tono", priority = Thread.MIN_PRIORITY) {
            ToneRhythms.analyze(this, Ringer.resolveRingtone(this, Prefs.get(this).ringtoneUri))
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AiManager.onTrimMemory(level)
    }
}
