package com.eelnicoo.telefono

import android.app.Application
import com.eelnicoo.telefono.ai.AiJobs
import com.eelnicoo.telefono.ai.AiManager
import com.eelnicoo.telefono.call.CallNotifications

class TelefonoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CallNotifications.createChannels(this)
        AiManager.init(this)
        AiJobs.schedulePeriodic(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AiManager.onTrimMemory(level)
    }
}
