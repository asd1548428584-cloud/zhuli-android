package com.zhuli.assistant

import android.app.Application
import com.zhuli.assistant.di.AppContainer
import com.zhuli.assistant.background.BackgroundScheduler
import com.zhuli.assistant.background.AppJobHandlers

class ZhuliApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.installCaptureRuntime()
        AppJobHandlers.install(container)
        BackgroundScheduler.ensureScheduled(this)
    }
}
