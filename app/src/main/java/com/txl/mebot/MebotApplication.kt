package com.txl.mebot

import android.app.Application
import com.txl.mebot.data.AppContainer

class MebotApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.startMaintenance()
    }

    override fun onTerminate() { container.stopMaintenance(); super.onTerminate() }
}
