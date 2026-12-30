package com.tva.app

import android.app.Application
import com.tva.companion.tempad.TemPadServer
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class TvaApplication : Application() {

    @Inject
    lateinit var temPadServer: TemPadServer

    override fun onCreate() {
        super.onCreate()
        temPadServer.startIfNeeded()
    }

    override fun onTerminate() {
        temPadServer.stop()
        super.onTerminate()
    }
}
