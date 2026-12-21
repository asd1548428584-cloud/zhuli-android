package com.zhuli.assistant

import android.app.Application
import com.zhuli.assistant.di.AppContainer

class ZhuliApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
